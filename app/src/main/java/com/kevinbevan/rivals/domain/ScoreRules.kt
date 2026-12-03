package com.kevinbevan.rivals.domain

import com.kevinbevan.rivals.domain.DocPath.FrameDoc
import com.kevinbevan.rivals.domain.DocPath.SessionDoc
import com.kevinbevan.rivals.model.Frame
import com.kevinbevan.rivals.model.FrameEvent
import com.kevinbevan.rivals.model.GameType
import com.kevinbevan.rivals.model.Session
import com.kevinbevan.rivals.model.Status
import com.kevinbevan.rivals.model.winsOf

/**
 * The scoring rules, as pure functions that produce [WritePlan]s.
 *
 * A session is one run of racks with no race: it goes on until someone ends it, and whoever is
 * ahead then wins it. Tallies are written as increments rather than absolute values, so two
 * phones recording at once (or offline) merge instead of overwriting each other. New document
 * ids come from [newId] so tests can make them deterministic.
 */
class ScoreRules(private val newId: () -> String) {

    /**
     * Creates an active session between two players. A rivals' session carries its [rivalryId];
     * a guest game has none but has typed-in [names].
     */
    fun startSession(
        playerIds: List<String>,
        createdBy: String,
        gameType: GameType?,
        venue: String? = null,
        rivalryId: String? = null,
        names: Map<String, String> = emptyMap(),
    ): StartOutcome {
        require(playerIds.size == 2 && playerIds.distinct().size == 2) {
            "A session needs exactly two different players, got $playerIds"
        }
        require(createdBy in playerIds) { "createdBy must be one of the players" }
        val sessionId = newId()
        val plan = listOf(
            Write.Set(
                SessionDoc(sessionId),
                buildMap {
                    put(Schema.PLAYER_IDS, playerIds)
                    put(Schema.STATUS, Status.ACTIVE.wire)
                    put(Schema.STARTED_AT, FieldOp.ServerTimestamp)
                    put(Schema.CREATED_BY, createdBy)
                    put(Schema.FRAME_WINS, playerIds.associateWith { 0 })
                    if (gameType != null) put(Schema.GAME_TYPE, gameType.wire)
                    if (!venue.isNullOrBlank()) put(Schema.VENUE, venue.trim())
                    if (rivalryId != null) put(Schema.RIVALRY_ID, rivalryId)
                    if (names.isNotEmpty()) put(Schema.NAMES, names)
                },
            ),
        )
        return StartOutcome(plan, sessionId)
    }

    data class StartOutcome(val plan: WritePlan, val sessionId: String)

    /** Records a rack won by [winnerId]: the frame and the session's tally, in one write. */
    fun recordFrame(
        session: Session,
        winnerId: String,
        recordedBy: String,
        breakerId: String? = null,
    ): WritePlan {
        checkActive(session)
        require(winnerId in session.playerIds) { "Winner $winnerId isn't in this session" }
        require(recordedBy in session.playerIds) { "Recorder $recordedBy isn't in this session" }
        require(breakerId == null || breakerId in session.playerIds) {
            "Breaker $breakerId isn't in this session"
        }
        return listOf(
            Write.Set(
                FrameDoc(session.id, newId()),
                buildMap {
                    put(Schema.NUMBER, session.framesPlayed + 1)
                    put(Schema.WINNER_ID, winnerId)
                    if (breakerId != null) put(Schema.BREAKER_ID, breakerId)
                    put(Schema.RECORDED_BY, recordedBy)
                    put(Schema.RECORDED_AT, FieldOp.ServerTimestamp)
                    put(Schema.PLAYER_IDS, session.playerIds)
                },
            ),
            Write.Update(SessionDoc(session.id), mapOf(Schema.frameWinsOf(winnerId) to FieldOp.Increment(1))),
        )
    }

    /** Takes back [lastFrame], the session's most recent rack. Returns `null` when there's none. */
    fun undoLastFrame(session: Session, lastFrame: Frame?): WritePlan? {
        checkActive(session)
        if (lastFrame == null) return null
        check(session.frameWins.winsOf(lastFrame.winnerId) > 0) {
            "Frame ${lastFrame.id} isn't reflected in session ${session.id}'s tally"
        }
        return listOf(
            Write.Delete(FrameDoc(session.id, lastFrame.id)),
            Write.Update(SessionDoc(session.id), mapOf(Schema.frameWinsOf(lastFrame.winnerId) to FieldOp.Increment(-1))),
        )
    }

    /** Replaces the tagged [events] on [frame], e.g. marking it a break and run. */
    fun setFrameEvents(session: Session, frame: Frame, events: Set<FrameEvent>): WritePlan {
        checkActive(session)
        return listOf(
            Write.Update(
                FrameDoc(session.id, frame.id),
                mapOf(Schema.EVENTS to events.sortedBy { it.ordinal }.map { it.wire }),
            ),
        )
    }

    /** Names the game being played, or clears it ([gameType] `null`), at any point in the session. */
    fun setGameType(session: Session, gameType: GameType?): WritePlan {
        checkActive(session)
        return listOf(
            Write.Update(SessionDoc(session.id), mapOf(Schema.GAME_TYPE to (gameType?.wire ?: FieldOp.Delete))),
        )
    }

    /**
     * Ends the session; whoever is ahead wins it, and a tied session has no winner. If no rack
     * was played, the session is deleted outright rather than leaving a 0–0 in the history.
     *
     * Ending a rival's session also makes [endedBy] the scorer, so either phone can end it.
     */
    fun endSession(session: Session, endedBy: String? = null): WritePlan {
        check(session.status == Status.ACTIVE) { "Session ${session.id} has already ended" }
        if (session.framesPlayed == 0) return listOf(Write.Delete(SessionDoc(session.id)))
        return listOf(
            Write.Update(
                SessionDoc(session.id),
                buildMap {
                    put(Schema.STATUS, Status.ENDED.wire)
                    put(Schema.ENDED_AT, FieldOp.ServerTimestamp)
                    leader(session.frameWins)?.let { put(Schema.WINNER_ID, it) }
                    if (endedBy != null && endedBy != session.scorerId) put(Schema.SCORER_ID, endedBy)
                },
            ),
        )
    }

    /** [uid] records the racks from now on; the other phone watches. */
    fun takeOverScoring(session: Session, uid: String): WritePlan {
        require(uid in session.playerIds) { "Only a player can score" }
        return listOf(Write.Update(SessionDoc(session.id), mapOf(Schema.SCORER_ID to uid)))
    }

    /**
     * Deletes a finished session and its racks, e.g. one recorded by mistake. Frames go first
     * and the session last, so if a large delete is split across batches, a partial failure
     * never leaves frames behind an already-deleted session.
     */
    fun deleteSession(session: Session, frames: List<Frame>): WritePlan {
        check(session.status == Status.ENDED) { "End session ${session.id} before deleting it" }
        return frames.map { Write.Delete(FrameDoc(session.id, it.id)) } + Write.Delete(SessionDoc(session.id))
    }

    private fun checkActive(session: Session) {
        check(session.status == Status.ACTIVE) { "Session ${session.id} has ended" }
    }

    companion object {
        /** Who's ahead in [frameWins]; `null` when tied (or nothing's been played). */
        fun leader(frameWins: Map<String, Int>): String? {
            val sorted = frameWins.entries.sortedByDescending { it.value }
            val first = sorted.getOrNull(0) ?: return null
            if (first.value == 0) return null
            return first.key.takeIf { sorted.getOrNull(1)?.let { first.value > it.value } ?: true }
        }

        /** All-time session wins per player: ended sessions with a winner. */
        fun headToHead(sessions: List<Session>): Map<String, Int> =
            sessions.filter { it.status == Status.ENDED }
                .mapNotNull { it.winnerId }
                .groupingBy { it }
                .eachCount()
    }
}
