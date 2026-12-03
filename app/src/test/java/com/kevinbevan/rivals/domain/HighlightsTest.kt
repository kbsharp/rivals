package com.kevinbevan.rivals.domain

import com.kevinbevan.rivals.model.Frame
import com.kevinbevan.rivals.model.FrameEvent
import com.kevinbevan.rivals.model.FrameEvent.BREAK_AND_RUN
import com.kevinbevan.rivals.model.FrameEvent.GOLDEN_BREAK
import com.kevinbevan.rivals.model.FrameEvent.THREE_FOULS
import com.kevinbevan.rivals.model.Session
import com.kevinbevan.rivals.model.SessionWithFrames
import com.kevinbevan.rivals.model.Status
import org.junit.Assert.assertEquals
import org.junit.Test

class HighlightsTest {
    private val a = "a"
    private val b = "b"

    private fun session(ended: Boolean, vararg frames: Pair<String, Set<FrameEvent>>): SessionWithFrames {
        val wins = frames.groupingBy { it.first }.eachCount()
        val winner = if (ended) ScoreRules.leader(wins) else null
        return SessionWithFrames(
            Session(
                "s", listOf(a, b), if (ended) Status.ENDED else Status.ACTIVE, startedAt = null,
                createdBy = a, frameWins = wins, winnerId = winner,
            ),
            frames.mapIndexed { i, (w, e) -> Frame("f$i", i + 1, w, recordedBy = a, events = e) },
        )
    }

    private fun f(winner: String, vararg events: FrameEvent) = winner to events.toSet()

    @Test
    fun kevinWinningFromFiveDownAgainstJulianIsARoachComeback() {
        val k = RoachMode.ROACH
        val j = RoachMode.RIVALS.first()
        val frames = (List(5) { f(j) } + List(6) { f(k) }).toTypedArray()
        val item = session(true, *frames).let { it.copy(session = it.session.copy(playerIds = listOf(k, j))) }
        assertEquals(Highlight.Comeback(k, 0 to 5, roach = true), highlightsOf(item).first())
        // Anyone else is just a comeback.
        val other = session(true, *(List(5) { f(b) } + List(6) { f(a) }).toTypedArray())
        assertEquals(Highlight.Comeback(a, 0 to 5), highlightsOf(other).first())
    }

    @Test
    fun aShutoutIsToldOnceNotAlsoAsARun() {
        val h = highlightsOf(session(true, f(a), f(a), f(a)))
        assertEquals(listOf(Highlight.Shutout(a, 3)), h)
    }

    @Test
    fun aComebackWinIsToldWithItsRun() {
        val h = highlightsOf(session(true, f(a), f(a), f(b), f(b), f(b)))
        assertEquals(listOf(Highlight.Comeback(b, 0 to 2), Highlight.Run(b, 3)), h)
    }

    @Test
    fun oneFrameBehindIsNotAComeback() {
        val h = highlightsOf(session(true, f(b), f(a), f(a), f(a)))
        assertEquals(listOf(Highlight.Run(a, 3)), h)
    }

    @Test
    fun anUnfinishedSessionOnlyHasRunsAndTags() {
        val h = highlightsOf(session(false, f(a), f(a), f(a, GOLDEN_BREAK), f(b)))
        assertEquals(listOf(Highlight.Run(a, 3), Highlight.Tagged(a, GOLDEN_BREAK, 3)), h)
    }

    @Test
    fun consecutiveBreakAndRunsByOnePlayerAreAPack() {
        val h = highlightsOf(
            session(
                false,
                f(a, BREAK_AND_RUN), f(a, BREAK_AND_RUN, GOLDEN_BREAK), f(b, BREAK_AND_RUN), f(a, BREAK_AND_RUN),
            ),
        )
        assertEquals(
            listOf(
                Highlight.Pack(a, 1, 2),
                Highlight.Tagged(a, GOLDEN_BREAK, 2),
                Highlight.Tagged(b, BREAK_AND_RUN, 3),
                Highlight.Tagged(a, BREAK_AND_RUN, 4),
            ),
            h,
        )
    }

    @Test
    fun totalsCountEachPlayersTagsAndSkipEventsNobodyHad() {
        val s = session(false, f(a, BREAK_AND_RUN), f(b, THREE_FOULS), f(a, BREAK_AND_RUN))
        assertEquals(
            mapOf(BREAK_AND_RUN to Count(2, 0), THREE_FOULS to Count(0, 1)),
            eventTotals(s.frames, a),
        )
    }
}
