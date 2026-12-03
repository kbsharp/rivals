package com.kevinbevan.rivals.domain

import com.kevinbevan.rivals.model.Frame
import com.kevinbevan.rivals.model.FrameEvent
import com.kevinbevan.rivals.model.GameType
import com.kevinbevan.rivals.model.Session
import com.kevinbevan.rivals.model.Status
import com.kevinbevan.rivals.model.winsOf

/** A frame, with the session it belongs to. */
data class SessionFrame(val sessionId: String, val frame: Frame)

/** Won and lost, from one player's side. */
data class Record(val won: Int = 0, val lost: Int = 0) {
    val played: Int get() = won + lost
    /** `null` when nothing has been played. */
    val winRate: Double? get() = if (played == 0) null else won.toDouble() / played
}

/** Sessions won, lost and tied, from one player's side. */
data class NightsRecord(val won: Int = 0, val lost: Int = 0, val drawn: Int = 0)

/** A run of consecutive session wins. [playerId] is `null` when there's no run (none won yet). */
data class Streak(val playerId: String?, val length: Int)

/** How many times each side did something, e.g. a break and run. */
data class Count(val mine: Int = 0, val theirs: Int = 0)

data class GameTypeStats(val sessions: NightsRecord, val frames: Record)

/** Everything on the Stats screen, from [Stats.myId]'s side. */
data class Stats(
    val myId: String,
    val rivalId: String,
    /** Finished sessions. */
    val sessions: NightsRecord,
    /** Every rack, the running session's included. */
    val frames: Record,
    /** Only game types that have been played, in [GameType] order. */
    val byGameType: Map<GameType, GameTypeStats>,
    val currentStreak: Streak,
    /** Each player's longest run of session wins. */
    val longestStreaks: Map<String, Int>,
    /** Tagged frame events, credited to the frame winner. Every [FrameEvent] has an entry. */
    val specials: Map<FrameEvent, Count>,
    /** Sessions won from [RoachMode.TRIGGER] or more down; `null` where roach mode doesn't apply. */
    val roachComebacks: Count? = null,
)

/**
 * Works out [Stats] from every session and frame. Pure, so it's unit-tested without Firebase;
 * the screen recomputes it whenever any of them change. Rack counts come from the sessions'
 * tallies; the frames themselves are only needed for their tags.
 */
object StatsCalculator {

    fun compute(
        myId: String,
        rivalId: String,
        sessions: List<Session>,
        frames: List<SessionFrame>,
        roachTrigger: Int = RoachMode.TRIGGER,
    ): Stats {
        val sessionIds = sessions.map { it.id }.toSet()
        // Oldest first, by when the session started.
        val ordered = sessions.sortedWith(compareBy<Session, java.time.Instant?>(nullsLast()) { it.startedAt }.thenBy { it.id })
        val ended = ordered.filter { it.status == Status.ENDED }
        val knownFrames = frames.filter { it.sessionId in sessionIds }

        fun sessionRecord(ss: List<Session>) = ss.fold(NightsRecord()) { acc, s ->
            when (s.winnerId) {
                myId -> acc.copy(won = acc.won + 1)
                rivalId -> acc.copy(lost = acc.lost + 1)
                else -> acc.copy(drawn = acc.drawn + 1)
            }
        }
        fun frameRecord(ss: List<Session>) = Record(
            won = ss.sumOf { it.frameWins.winsOf(myId) },
            lost = ss.sumOf { it.frameWins.winsOf(rivalId) },
        )

        val byGameType = GameType.entries.mapNotNull { type ->
            val typed = ordered.filter { it.gameType == type && it.framesPlayed > 0 }
            if (typed.isEmpty()) null
            else type to GameTypeStats(sessionRecord(typed.filter { it.status == Status.ENDED }), frameRecord(typed))
        }.toMap()

        val winners = ended.mapNotNull { it.winnerId }
        return Stats(
            myId = myId,
            rivalId = rivalId,
            sessions = sessionRecord(ended),
            frames = frameRecord(ordered),
            byGameType = byGameType,
            currentStreak = currentStreak(winners),
            longestStreaks = listOf(myId, rivalId).associateWith { longestStreak(winners, it) },
            specials = FrameEvent.entries.associateWith { event ->
                val tagged = knownFrames.filter { event in it.frame.events }
                Count(tagged.count { it.frame.winnerId == myId }, tagged.count { it.frame.winnerId == rivalId })
            },
            roachComebacks = RoachMode.roachOf(listOf(myId, rivalId))?.let { roach ->
                val bySession = knownFrames.groupBy({ it.sessionId }, { it.frame })
                val n = ended.count { s ->
                    val winners = bySession[s.id].orEmpty().sortedBy { it.number }.map { it.winnerId }
                    RoachMode.isRoachComeback(roach, s.winnerId, winners, roachTrigger)
                }
                if (roach == myId) Count(mine = n) else Count(theirs = n)
            },
        )
    }

    /** The run of wins at the end of [winners] (oldest first). */
    fun currentStreak(winners: List<String>): Streak {
        val last = winners.lastOrNull() ?: return Streak(null, 0)
        return Streak(last, winners.takeLastWhile { it == last }.size)
    }

    fun longestStreak(winners: List<String>, playerId: String): Int {
        var best = 0
        var run = 0
        for (w in winners) {
            run = if (w == playerId) run + 1 else 0
            best = maxOf(best, run)
        }
        return best
    }
}
