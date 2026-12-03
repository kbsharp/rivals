package com.kevinbevan.rivals.data

import com.kevinbevan.rivals.domain.ScoreRules
import com.kevinbevan.rivals.model.Frame
import com.kevinbevan.rivals.model.FrameEvent
import com.kevinbevan.rivals.model.GameType
import com.kevinbevan.rivals.model.Session
import com.kevinbevan.rivals.model.Status
import java.time.Instant
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Playing a session: its racks, and the actions on them.
 *
 * Reads are [Flow]s from the [store]. Actions read the current state, ask [ScoreRules] for a
 * [com.kevinbevan.rivals.domain.WritePlan], and commit it as one write without waiting for a
 * server: Firestore applies it to its local cache straight away and syncs when it can, so
 * nothing here blocks on the network. Commit failures surface through [writeErrors].
 *
 * The same class runs rivals' sessions (in Firestore) and guest games (on the phone).
 */
class SessionRepository(
    private val store: SessionStore,
    private val rules: ScoreRules,
) {
    // Serialises actions, so a quick double tap plans against the state the first tap left.
    private val mutex = Mutex()

    val writeErrors: SharedFlow<Exception> get() = store.writeErrors

    // Reads

    fun observeSession(sessionId: String): Flow<Synced<Session?>> = store.observeSession(sessionId)

    fun observeFrames(sessionId: String): Flow<Synced<List<Frame>>> = store.observeFrames(sessionId)

    fun observeNames(session: Session): Flow<Map<String, String>> = store.observeNames(session)

    fun observeRoachTrigger(): Flow<Int> = store.observeRoachTrigger()

    // Actions

    /** Records a rack won by [winnerId]. */
    suspend fun recordFrame(sessionId: String, winnerId: String, recordedBy: String): Unit = mutex.withLock {
        store.commit(rules.recordFrame(store.loadSession(sessionId), winnerId, recordedBy))
    }

    /** Takes back the session's last rack. Returns false if there was nothing to undo. */
    suspend fun undoLastFrame(sessionId: String): Boolean = mutex.withLock {
        val session = store.loadSession(sessionId)
        val plan = rules.undoLastFrame(session, loadLastFrame(session)) ?: return false
        store.commit(plan)
        true
    }

    /** Tags or untags [event] on the session's last rack. Returns false if none has been played. */
    suspend fun toggleLastFrameEvent(sessionId: String, event: FrameEvent): Boolean = mutex.withLock {
        val session = store.loadSession(sessionId)
        val frame = loadLastFrame(session) ?: return false
        val events = if (event in frame.events) frame.events - event else frame.events + event
        store.commit(rules.setFrameEvents(session, frame, events))
        true
    }

    /** Names (or clears) the game being played. */
    suspend fun setGameType(sessionId: String, gameType: GameType?): Unit = mutex.withLock {
        store.commit(rules.setGameType(store.loadSession(sessionId), gameType))
    }

    /**
     * Ends the session. Returns true if nothing had been played, so it was deleted instead;
     * see [ScoreRules.endSession].
     */
    suspend fun endSession(sessionId: String, endedBy: String? = null): Boolean = mutex.withLock {
        val session = store.loadSession(sessionId)
        if (session.status == Status.ENDED) return false
        store.commit(rules.endSession(session, endedBy))
        session.framesPlayed == 0
    }

    /** Makes [uid]'s phone the one that records racks. */
    suspend fun takeOverScoring(sessionId: String, uid: String): Unit = mutex.withLock {
        val session = store.loadSession(sessionId)
        if (session.scorerId != uid) store.commit(rules.takeOverScoring(session, uid))
    }

    /** Deletes a finished session with all its racks. */
    suspend fun deleteSession(sessionId: String): Unit = mutex.withLock {
        val session = store.loadSession(sessionId)
        // A batch holds at most 500 writes; a long session's racks could exceed that.
        rules.deleteSession(session, store.loadFrames(session)).chunked(MAX_BATCH).forEach(store::commit)
    }

    private suspend fun loadLastFrame(session: Session): Frame? =
        store.loadFrames(session).maxWithOrNull(compareBy<Frame> { it.number }.thenBy { it.recordedAt })

    companion object {
        const val MAX_BATCH = 450

        /** Ended sessions, newest first. Sorted here rather than in a query, so no index is needed. */
        fun pastSessions(sessions: List<Session>): List<Session> =
            sessions.filter { it.status == Status.ENDED }
                .sortedWith(compareBy<Session, Instant?>(nullsLast(reverseOrder())) { it.startedAt }.thenBy { it.id })

        /**
         * The live session. Normally there's at most one; if two phones both started one
         * offline, the oldest wins so both phones agree.
         */
        fun oldestActive(sessions: List<Session>): Session? =
            sessions.filter { it.status == Status.ACTIVE }
                .minWithOrNull(compareBy<Session, Instant?>(nullsLast()) { it.startedAt }.thenBy { it.id })

        /** Venues from [sessions], most recent first, to offer when starting a new one. */
        fun recentVenues(sessions: List<Session>): List<String> =
            sessions.sortedByDescending { it.startedAt }
                .mapNotNull { it.venue?.trim()?.takeIf(String::isNotEmpty) }
                .distinctBy { it.lowercase() }
                .take(4)
    }
}
