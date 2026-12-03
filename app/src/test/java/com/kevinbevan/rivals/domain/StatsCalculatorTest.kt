package com.kevinbevan.rivals.domain

import com.kevinbevan.rivals.model.FrameEvent
import com.kevinbevan.rivals.model.Frame
import com.kevinbevan.rivals.model.GameType
import com.kevinbevan.rivals.model.Session
import com.kevinbevan.rivals.model.Status
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

/**
 * Plays whole sessions through [ScoreRules] and the [FakeStore], then checks the stats against
 * a hand count, so the calculator is tested on exactly the documents the app writes.
 */
class StatsCalculatorTest {
    private val a = "uidA"
    private val b = "uidB"

    private lateinit var store: FakeStore
    private lateinit var rules: ScoreRules
    private var nextId = 0
    private val startTimes = mutableMapOf<String, Instant>()

    @Before
    fun setUp() {
        store = FakeStore()
        nextId = 0
        rules = ScoreRules { "id${++nextId}" }
    }

    private fun session(startedAt: String, game: GameType?, end: Boolean = true, play: Play.() -> Unit): String {
        val outcome = rules.startSession(listOf(a, b), a, game)
        store.apply(outcome.plan)
        startTimes[outcome.sessionId] = Instant.parse(startedAt)
        Play(outcome.sessionId).play()
        if (end) store.apply(rules.endSession(store.session(outcome.sessionId)))
        return outcome.sessionId
    }

    private inner class Play(val id: String) {
        fun racks(vararg winners: String) = winners.forEach { rack(it) }

        fun rack(winner: String, vararg events: FrameEvent) {
            store.apply(rules.recordFrame(store.session(id), winner, a))
            if (events.isNotEmpty()) {
                store.apply(rules.setFrameEvents(store.session(id), store.lastFrame(id)!!, events.toSet()))
            }
        }
    }

    private fun stats(me: String = a, rival: String = b): Stats {
        val sessionIds = store.docs.keys.filterIsInstance<DocPath.SessionDoc>().map { it.sessionId }
        val sessions = sessionIds.map { store.session(it).copy(startedAt = startTimes[it]) }
        val frames = sessionIds.flatMap { id -> store.frames(id).map { SessionFrame(id, it) } }
        return StatsCalculator.compute(me, rival, sessions, frames)
    }

    @Test
    fun nothingPlayedIsAllZeroes() {
        val s = stats()
        assertEquals(NightsRecord(), s.sessions)
        assertEquals(Record(), s.frames)
        assertEquals(emptyMap<GameType, GameTypeStats>(), s.byGameType)
        assertEquals(Streak(null, 0), s.currentStreak)
        assertEquals(mapOf(a to 0, b to 0), s.longestStreaks)
        assertEquals(FrameEvent.entries.associateWith { Count() }, s.specials)
    }

    @Test
    fun aRealisticFortnight() {
        // Monday, 9-ball: a wins 4 – 2, with a break and run.
        session("2026-09-07T19:00:00Z", GameType.NINE_BALL) {
            racks(a, b, a)
            rack(a, FrameEvent.BREAK_AND_RUN)
            racks(b, a)
        }
        // Wednesday, 10-ball: b wins 3 – 1, a golden break for b.
        session("2026-09-09T19:00:00Z", GameType.TEN_BALL) {
            racks(b, a)
            rack(b, FrameEvent.GOLDEN_BREAK)
            racks(b)
        }
        // Friday, no game named: tied 2 – 2.
        session("2026-09-11T19:00:00Z", null) { racks(a, b, b, a) }
        // The next Monday, 9-ball: a wins 2 – 0.
        session("2026-09-14T19:00:00Z", GameType.NINE_BALL) { racks(a, a) }

        val s = stats()
        assertEquals(NightsRecord(won = 2, lost = 1, drawn = 1), s.sessions)
        assertEquals(Record(won = 9, lost = 7), s.frames)
        assertEquals(
            mapOf(
                GameType.NINE_BALL to GameTypeStats(NightsRecord(won = 2), Record(won = 6, lost = 2)),
                GameType.TEN_BALL to GameTypeStats(NightsRecord(lost = 1), Record(won = 1, lost = 3)),
            ),
            s.byGameType,
        )
        // Ties don't break a run: a, b, a.
        assertEquals(Streak(a, 1), s.currentStreak)
        assertEquals(mapOf(a to 1, b to 1), s.longestStreaks)
        assertEquals(Count(mine = 1), s.specials[FrameEvent.BREAK_AND_RUN])
        assertEquals(Count(theirs = 1), s.specials[FrameEvent.GOLDEN_BREAK])
        assertEquals(Count(), s.specials[FrameEvent.THREE_FOULS])
    }

    @Test
    fun theRivalsViewIsTheMirrorImage() {
        session("2026-09-07T19:00:00Z", GameType.NINE_BALL) { racks(a, a, b) }
        val mine = stats()
        val theirs = stats(me = b, rival = a)
        assertEquals(NightsRecord(won = 1), mine.sessions)
        assertEquals(NightsRecord(lost = 1), theirs.sessions)
        assertEquals(Record(won = 1, lost = 2), theirs.frames)
    }

    @Test
    fun streaksFollowTheOrderOfSessionsNotOfIds() {
        // Recorded out of order: the later-started session is written first.
        session("2026-09-14T19:00:00Z", null) { racks(b) }
        session("2026-09-07T19:00:00Z", null) { racks(a) }
        session("2026-09-08T19:00:00Z", null) { racks(a) }
        assertEquals(Streak(b, 1), stats().currentStreak)
        assertEquals(mapOf(a to 2, b to 1), stats().longestStreaks)
    }

    @Test
    fun aSessionInProgressCountsItsRacksButNotAsAResult() {
        session("2026-09-07T19:00:00Z", GameType.NINE_BALL, end = false) { racks(a, a, b) }
        val s = stats()
        assertEquals(NightsRecord(), s.sessions)
        assertEquals(Record(won = 2, lost = 1), s.frames)
        assertEquals(GameTypeStats(NightsRecord(), Record(won = 2, lost = 1)), s.byGameType[GameType.NINE_BALL])
        assertNull(s.currentStreak.playerId)
    }

    @Test
    fun roachComebacksAreCountedOnlyWhereRoachModeApplies() {
        val k = RoachMode.ROACH
        val j = RoachMode.RIVALS.first()
        val sessions = listOf(
            Session("s1", listOf(k, j), Status.ENDED, Instant.parse("2026-09-07T19:00:00Z"), createdBy = k,
                frameWins = mapOf(k to 6, j to 5), winnerId = k),
            Session("s2", listOf(k, j), Status.ENDED, Instant.parse("2026-09-08T19:00:00Z"), createdBy = k,
                frameWins = mapOf(k to 2, j to 0), winnerId = k),
        )
        val winners = List(5) { j } + List(6) { k }
        val frames = winners.mapIndexed { i, w -> SessionFrame("s1", Frame("f$i", i + 1, w, recordedBy = k)) } +
            listOf(k, k).mapIndexed { i, w -> SessionFrame("s2", Frame("g$i", i + 1, w, recordedBy = k)) }
        assertEquals(Count(mine = 1), StatsCalculator.compute(k, j, sessions, frames).roachComebacks)
        assertEquals(Count(theirs = 1), StatsCalculator.compute(j, k, sessions, frames).roachComebacks)
        assertNull(stats().roachComebacks)
    }

    @Test
    fun streakHelpers() {
        assertEquals(Streak(b, 2), StatsCalculator.currentStreak(listOf(a, a, b, b)))
        assertEquals(3, StatsCalculator.longestStreak(listOf(a, a, a, b, a), a))
        assertEquals(0, StatsCalculator.longestStreak(listOf(a), b))
    }

    @Test
    fun framesOfADeletedSessionAreIgnored() {
        val kept = session("2026-09-07T19:00:00Z", null) { rack(a, FrameEvent.BREAK_AND_RUN) }
        val stray = SessionFrame("gone", store.frames(kept).single().copy(id = "x"))
        val sessions = listOf(store.session(kept))
        val frames = store.frames(kept).map { SessionFrame(kept, it) } + stray
        val s = StatsCalculator.compute(a, b, sessions, frames)
        assertEquals(Count(mine = 1), s.specials[FrameEvent.BREAK_AND_RUN])
    }
}
