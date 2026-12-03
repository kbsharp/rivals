package com.kevinbevan.rivals.domain

import com.kevinbevan.rivals.data.frameFrom
import com.kevinbevan.rivals.domain.DocPath.FrameDoc
import com.kevinbevan.rivals.domain.DocPath.SessionDoc
import com.kevinbevan.rivals.model.FrameEvent
import com.kevinbevan.rivals.model.GameType
import com.kevinbevan.rivals.model.Session
import com.kevinbevan.rivals.model.Status
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class ScoreRulesTest {
    private val a = "uidA"
    private val b = "uidB"

    private lateinit var store: FakeStore
    private lateinit var rules: ScoreRules
    private var nextId = 0

    @Before
    fun setUp() {
        store = FakeStore()
        nextId = 0
        rules = ScoreRules { "id${++nextId}" }
    }

    // Helpers that play the app's part: read current state, plan, commit.

    private fun start(gameType: GameType? = GameType.NINE_BALL, venue: String? = null): String {
        val outcome = rules.startSession(listOf(a, b), createdBy = a, gameType, venue)
        store.apply(outcome.plan)
        return outcome.sessionId
    }

    private fun win(sessionId: String, winner: String, breaker: String? = null): WritePlan =
        rules.recordFrame(store.session(sessionId), winner, recordedBy = a, breaker).also(store::apply)

    private fun undo(sessionId: String): Boolean {
        val plan = rules.undoLastFrame(store.session(sessionId), store.lastFrame(sessionId)) ?: return false
        store.apply(plan)
        return true
    }

    private fun end(sessionId: String, endedBy: String? = null) =
        store.apply(rules.endSession(store.session(sessionId), endedBy))

    private fun score(sessionId: String) = store.session(sessionId).frameWins

    // startSession

    @Test
    fun startSessionCreatesAnActiveSessionAtZero() {
        val id = start(venue = "  The Crown  ")
        val session = store.session(id)
        assertEquals(Status.ACTIVE, session.status)
        assertEquals(mapOf(a to 0, b to 0), session.frameWins)
        assertEquals(GameType.NINE_BALL, session.gameType)
        assertEquals("The Crown", session.venue)
        assertNull(session.winnerId)
        assertEquals(FakeStore.TIMESTAMP, store.docs.getValue(SessionDoc(id))[Schema.STARTED_AT])
        assertEquals(listOf(SessionDoc(id)), store.docs.keys.toList())
    }

    @Test
    fun aSessionNeedntNameAGame() {
        val id = start(gameType = null)
        assertNull(store.session(id).gameType)
        assertFalse(Schema.GAME_TYPE in store.docs.getValue(SessionDoc(id)))
    }

    @Test
    fun aRivalsSessionRecordsItsRivalryAndAGuestGameItsNames() {
        val rivals = rules.startSession(listOf(a, b), a, null, rivalryId = "a_b")
        store.apply(rivals.plan)
        assertEquals("a_b", store.session(rivals.sessionId).rivalryId)
        assertTrue(store.session(rivals.sessionId).names.isEmpty())

        val guest = rules.startSession(listOf(a, b), a, null, names = mapOf(a to "Tom", b to "Sam"))
        store.apply(guest.plan)
        assertEquals(null, store.session(guest.sessionId).rivalryId)
        assertEquals(mapOf(a to "Tom", b to "Sam"), store.session(guest.sessionId).names)
    }

    @Test
    fun startSessionOmitsBlankVenue() {
        val id = start(venue = " ")
        assertFalse(Schema.VENUE in store.docs.getValue(SessionDoc(id)))
    }

    @Test
    fun startSessionRejectsBadPlayers() {
        assertThrows(IllegalArgumentException::class.java) { rules.startSession(listOf(a, a), a, null) }
        assertThrows(IllegalArgumentException::class.java) { rules.startSession(listOf(a), a, null) }
        assertThrows(IllegalArgumentException::class.java) { rules.startSession(listOf(a, b), "c", null) }
    }

    // recordFrame

    @Test
    fun recordingARackWritesTheFrameAndIncrementsTheSession() {
        val id = start()
        val plan = win(id, b, breaker = a)
        val frame = store.frames(id).single()
        assertEquals(1, frame.number)
        assertEquals(b, frame.winnerId)
        assertEquals(a, frame.breakerId)
        assertEquals(a, frame.recordedBy)
        assertEquals(listOf(a, b), store.docs.getValue(FrameDoc(id, frame.id))[Schema.PLAYER_IDS])
        assertEquals(mapOf(a to 0, b to 1), score(id))
        assertEquals(Write.Update(SessionDoc(id), mapOf("frameWins.$b" to FieldOp.Increment(1))), plan[1])
    }

    @Test
    fun racksAreNumberedInOrderAndTheSessionNeverEndsOnItsOwn() {
        val id = start()
        repeat(12) { win(id, if (it % 3 == 0) b else a) }
        assertEquals((1..12).toList(), store.frames(id).map { it.number })
        assertEquals(mapOf(a to 8, b to 4), score(id))
        assertEquals(Status.ACTIVE, store.session(id).status)
    }

    @Test
    fun recordingRejectsStrangersAndEndedSessions() {
        val id = start()
        val session = store.session(id)
        assertThrows(IllegalArgumentException::class.java) { rules.recordFrame(session, "c", a) }
        assertThrows(IllegalArgumentException::class.java) { rules.recordFrame(session, a, "c") }
        assertThrows(IllegalArgumentException::class.java) { rules.recordFrame(session, a, a, breakerId = "c") }
        win(id, a)
        end(id)
        assertThrows(IllegalStateException::class.java) { rules.recordFrame(store.session(id), a, a) }
    }

    // undoLastFrame

    @Test
    fun undoWithNothingRecordedDoesNothing() {
        val id = start()
        val before = store.docs
        assertFalse(undo(id))
        assertEquals(before, store.docs)
    }

    @Test
    fun undoRemovesTheLastRackOnly() {
        val id = start()
        win(id, a)
        win(id, b)
        assertTrue(undo(id))
        assertEquals(listOf(a), store.frames(id).map { it.winnerId })
        assertEquals(mapOf(a to 1, b to 0), score(id))
    }

    @Test
    fun undoingEveryRackReturnsToTheStart() {
        val id = start()
        val fresh = store.docs
        repeat(5) { win(id, if (it % 2 == 0) a else b) }
        repeat(5) { assertTrue(undo(id)) }
        assertFalse(undo(id))
        assertEquals(fresh, store.docs)
    }

    @Test
    fun undoInAnEndedSessionIsRejected() {
        val id = start()
        win(id, a)
        end(id)
        assertThrows(IllegalStateException::class.java) {
            rules.undoLastFrame(store.session(id), store.lastFrame(id))
        }
    }

    // Tags

    @Test
    fun theLastRackCanBeTaggedAndUntagged() {
        val id = start()
        win(id, a)
        val frame = store.lastFrame(id)!!
        store.apply(rules.setFrameEvents(store.session(id), frame, setOf(FrameEvent.BREAK_AND_RUN)))
        assertEquals(setOf(FrameEvent.BREAK_AND_RUN), store.lastFrame(id)!!.events)
        store.apply(rules.setFrameEvents(store.session(id), frame, emptySet()))
        assertEquals(emptySet<FrameEvent>(), store.lastFrame(id)!!.events)
    }

    @Test
    fun eventsAreStoredInAStableOrderAndUnknownOnesAreDropped() {
        val id = start()
        win(id, a)
        val frame = store.lastFrame(id)!!
        val plan = rules.setFrameEvents(store.session(id), frame, setOf(FrameEvent.GOLDEN_BREAK, FrameEvent.BREAK_AND_RUN))
        assertEquals(listOf("break-and-run", "golden-break"), (plan.single() as Write.Update).fields[Schema.EVENTS])
        val read = frameFrom("f", mapOf(Schema.EVENTS to listOf("golden-break", "trick-shot")))
        assertEquals(setOf(FrameEvent.GOLDEN_BREAK), read.events)
    }

    @Test
    fun racksInAnEndedSessionCantBeTagged() {
        val id = start()
        win(id, a)
        val frame = store.lastFrame(id)!!
        end(id)
        assertThrows(IllegalStateException::class.java) {
            rules.setFrameEvents(store.session(id), frame, setOf(FrameEvent.BREAK_AND_RUN))
        }
    }

    // setGameType

    @Test
    fun theGameCanBeChangedOrClearedMidSession() {
        val id = start(gameType = null)
        win(id, a)
        store.apply(rules.setGameType(store.session(id), GameType.TEN_BALL))
        assertEquals(GameType.TEN_BALL, store.session(id).gameType)
        store.apply(rules.setGameType(store.session(id), null))
        assertNull(store.session(id).gameType)
        assertFalse(Schema.GAME_TYPE in store.docs.getValue(SessionDoc(id)))
        assertEquals(mapOf(a to 1, b to 0), score(id))
    }

    // endSession

    @Test
    fun endingASessionGivesItToTheLeader() {
        val id = start()
        win(id, a)
        win(id, b)
        win(id, b)
        end(id)
        val session = store.session(id)
        assertEquals(Status.ENDED, session.status)
        assertEquals(b, session.winnerId)
        assertEquals(FakeStore.TIMESTAMP, store.docs.getValue(SessionDoc(id))[Schema.ENDED_AT])
    }

    @Test
    fun aTiedSessionHasNoWinner() {
        val id = start()
        win(id, a)
        win(id, b)
        end(id)
        assertEquals(Status.ENDED, store.session(id).status)
        assertNull(store.session(id).winnerId)
    }

    @Test
    fun endingASessionWithNothingPlayedDeletesIt() {
        val id = start()
        end(id)
        assertTrue(store.docs.isEmpty())
    }

    @Test
    fun endingASessionAfterAnUndoneRackDeletesIt() {
        val id = start()
        win(id, a)
        undo(id)
        end(id)
        assertTrue(store.docs.isEmpty())
    }

    @Test
    fun endingASessionTwiceIsRejected() {
        val id = start()
        win(id, a)
        end(id)
        assertThrows(IllegalStateException::class.java) { rules.endSession(store.session(id)) }
    }

    // Scoring

    @Test
    fun theStarterScoresUntilTheOtherPlayerTakesOver() {
        val id = start()
        assertEquals(a, store.session(id).scorerId)
        assertFalse(Schema.SCORER_ID in store.docs.getValue(SessionDoc(id)))
        store.apply(rules.takeOverScoring(store.session(id), b))
        assertEquals(b, store.session(id).scorerId)
        assertThrows(IllegalArgumentException::class.java) { rules.takeOverScoring(store.session(id), "c") }
    }

    @Test
    fun endingASessionFromTheWatchingPhoneTakesOverScoring() {
        val id = start()
        win(id, a)
        end(id, endedBy = b)
        assertEquals(b, store.session(id).scorerId)
    }

    // deleteSession

    @Test
    fun deletingASessionRemovesEveryDocInIt() {
        val id = start()
        repeat(4) { win(id, a) }
        end(id)
        store.apply(rules.deleteSession(store.session(id), store.frames(id)))
        assertTrue(store.docs.isEmpty())
    }

    @Test
    fun deletingASessionThatIsStillRunningIsRejected() {
        val id = start()
        win(id, a)
        assertThrows(IllegalStateException::class.java) { rules.deleteSession(store.session(id), store.frames(id)) }
    }

    // Companions

    @Test
    fun theLeaderIsWhoeverHasMoreRacks() {
        assertEquals(a, ScoreRules.leader(mapOf(a to 3, b to 1)))
        assertEquals(b, ScoreRules.leader(mapOf(a to 3, b to 7)))
        assertNull(ScoreRules.leader(mapOf(a to 2, b to 2)))
        assertNull(ScoreRules.leader(mapOf(a to 0, b to 0)))
        assertNull(ScoreRules.leader(emptyMap()))
    }

    @Test
    fun headToHeadCountsFinishedSessionsWithAWinner() {
        fun s(winner: String?, status: Status = Status.ENDED) =
            Session("s", listOf(a, b), status, null, createdBy = a, winnerId = winner)
        val total = ScoreRules.headToHead(
            listOf(s(a), s(a), s(b), s(null), s(b, Status.ACTIVE)),
        )
        assertEquals(mapOf(a to 2, b to 1), total)
    }

    @Test
    fun plansOnlyUseDottedKeysInUpdates() {
        val id = start()
        val plan = win(id, a)
        assertTrue(plan.first().doc is FrameDoc)
        assertTrue(plan.filterIsInstance<Write.Set>().all { w -> w.fields.keys.none { '.' in it } })
    }
}
