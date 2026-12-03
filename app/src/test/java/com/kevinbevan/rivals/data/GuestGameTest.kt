package com.kevinbevan.rivals.data

import com.kevinbevan.rivals.domain.DocPath.FrameDoc
import com.kevinbevan.rivals.domain.DocPath.SessionDoc
import com.kevinbevan.rivals.domain.GuestClaim
import com.kevinbevan.rivals.domain.PlanApplier
import com.kevinbevan.rivals.domain.Schema
import com.kevinbevan.rivals.domain.ScoreRules
import com.kevinbevan.rivals.model.FrameEvent
import com.kevinbevan.rivals.model.GameType
import com.kevinbevan.rivals.model.Rivalry
import com.kevinbevan.rivals.model.Status
import com.kevinbevan.rivals.model.winsOf
import java.io.File
import java.nio.file.Files
import java.time.Instant
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** Guest games on the phone: played through [SessionRepository], saved to JSON, claimed into a rivalry. */
class GuestGameTest {
    private var nextId = 0
    private val rules = ScoreRules(newId = { "id${nextId++}" })
    private val clock = Instant.parse("2026-09-22T19:30:00Z")
    private val nine = GameType.NINE_BALL
    private val a = GuestRepository.PLAYER_A
    private val b = GuestRepository.PLAYER_B

    private fun TestScope.store(file: File? = null) = LocalSessionStore(file, now = { clock }, scope = this)

    @Test
    fun aGuestGamePlaysLikeARivalsSession() = runTest {
        val store = store()
        val guests = GuestRepository(store, rules)
        val sessions = SessionRepository(store, rules)
        val id = guests.startGame("Tom" to " ", nine)

        val session = store.loadSession(id)
        assertEquals(mapOf(a to "Tom", b to "Player 2"), session.names)
        assertNull(session.rivalryId)
        assertEquals(clock, session.startedAt)

        sessions.recordFrame(id, a, recordedBy = a)
        sessions.recordFrame(id, a, recordedBy = a)
        assertTrue(sessions.toggleLastFrameEvent(id, FrameEvent.BREAK_AND_RUN))
        assertEquals(2, store.loadSession(id).frameWins.winsOf(a))
        assertEquals(setOf(FrameEvent.BREAK_AND_RUN), store.loadFrames(store.loadSession(id)).last().events)

        assertTrue(sessions.undoLastFrame(id))
        assertEquals(1, store.loadSession(id).frameWins.winsOf(a))
        sessions.recordFrame(id, b, recordedBy = a)
        sessions.recordFrame(id, b, recordedBy = a)
        sessions.endSession(id)
        assertEquals(Status.ENDED, store.loadSession(id).status)
        assertEquals(b, store.loadSession(id).winnerId)
    }

    @Test
    fun startingAgainResumesTheRunningGame() = runTest {
        val guests = GuestRepository(store(), rules)
        val first = guests.startGame("A" to "B", nine)
        assertEquals(first, guests.startGame("C" to "D", nine))
    }

    @Test
    fun gamesSurviveARestart() = runTest {
        val file = Files.createTempFile("guest", ".json").toFile().also { it.delete() }
        val store = store(file)
        val id = GuestRepository(store, rules).startGame("Tom" to "Sam", nine)
        SessionRepository(store, rules).recordFrame(id, b, recordedBy = a)
        advanceUntilIdle()

        val reopened = store(file)
        assertEquals(store.docs.value, reopened.docs.value)
        assertEquals(1, reopened.loadSession(id).frameWins.winsOf(b))
        assertEquals(1, reopened.loadFrames(reopened.loadSession(id)).size)
        assertEquals(clock, reopened.loadSession(id).startedAt)
        file.delete()
    }

    @Test
    fun aCorruptFileIsSetAsideNotFatal() = runTest {
        val dir = Files.createTempDirectory("guest").toFile()
        val file = File(dir, "guest-games.json").apply { writeText("{not json") }
        assertTrue(store(file).docs.value.isEmpty())
        assertFalse(file.exists())
        assertEquals(1, dir.listFiles()!!.count { it.name.startsWith("guest-games.json.corrupt") })
        dir.deleteRecursively()
    }

    @Test
    fun deletingAGameRemovesEverythingInIt() = runTest {
        val store = store()
        val guests = GuestRepository(store, rules)
        val id = guests.startGame("A" to "B", nine)
        SessionRepository(store, rules).recordFrame(id, a, recordedBy = a)
        guests.deleteGame(id)
        assertTrue(store.docs.value.isEmpty())
    }

    @Test
    fun claimingSwapsGuestIdsForUids() = runTest {
        val store = store()
        val guests = GuestRepository(store, rules)
        val sessions = SessionRepository(store, rules)
        val id = guests.startGame("Kev" to "Jules", nine)
        sessions.recordFrame(id, b, recordedBy = a)
        sessions.recordFrame(id, b, recordedBy = a)
        sessions.recordFrame(id, a, recordedBy = a)
        sessions.endSession(id)

        val rivalry = Rivalry.idFor("uidK", "uidJ")
        val plan = GuestClaim.plan(guests.docsOf(id), id, mapOf(a to "uidK", b to "uidJ"), rivalry)

        // The session first, so a split plan commits it before its frames.
        assertEquals(SessionDoc(id), plan.first().doc)
        val claimed = PlanApplier.apply(emptyMap(), plan, "ts")
        val s = sessionFrom(id, claimed.getValue(SessionDoc(id)))
        assertEquals(listOf("uidK", "uidJ"), s.playerIds)
        assertEquals(rivalry, s.rivalryId)
        assertEquals("uidK", s.createdBy)
        assertEquals(mapOf("uidK" to 1, "uidJ" to 2), s.frameWins)
        assertEquals("uidJ", s.winnerId)
        assertTrue(s.names.isEmpty())
        assertEquals(clock, s.startedAt)

        val frames = claimed.filterKeys { it is FrameDoc }
        assertEquals(3, frames.size)
        frames.values.forEach { f ->
            assertEquals(listOf("uidK", "uidJ"), f[Schema.PLAYER_IDS])
            assertEquals("uidK", f[Schema.RECORDED_BY])
            assertTrue(f[Schema.WINNER_ID] in listOf("uidK", "uidJ"))
        }
    }

    @Test
    fun claimingNeedsBothPlayersMappedToDifferentUids() = runTest {
        val store = store()
        val guests = GuestRepository(store, rules)
        val id = guests.startGame("A" to "B", nine)
        assertThrows(IllegalArgumentException::class.java) { GuestClaim.plan(guests.docsOf(id), id, mapOf(a to "u"), "r") }
        assertThrows(IllegalArgumentException::class.java) {
            GuestClaim.plan(guests.docsOf(id), id, mapOf(a to "u", b to "u"), "r")
        }
    }

    @Test
    fun gamesSavedWithMatchesAreMergedIntoOneScore() = runTest {
        val dir = Files.createTempDirectory("guest").toFile()
        val file = File(dir, "guest-games.json")
        fun frame(n: Int, winner: String) =
            """{"number":$n,"winnerId":"$winner","recordedBy":"$a","playerIds":["$a","$b"]}"""
        file.writeText(
            """{
              "sessions/s": {"playerIds":["$a","$b"],"status":"ended","createdBy":"$a","matchWins":{"$a":1,"$b":0},
                             "names":{"$a":"Tom","$b":"Sam"}},
              "sessions/s/matches/m1": {"number":1,"gameType":"9-ball","raceTo":2,"status":"ended","frameWins":{"$a":2,"$b":1}},
              "sessions/s/matches/m2": {"number":2,"gameType":"10-ball","raceTo":2,"status":"ended","frameWins":{"$a":0,"$b":1}},
              "sessions/s/matches/m1/frames/f1": ${frame(1, a)},
              "sessions/s/matches/m1/frames/f2": ${frame(2, b)},
              "sessions/s/matches/m1/frames/f3": ${frame(3, a)},
              "sessions/s/matches/m2/frames/f4": ${frame(1, b)}
            }""",
        )
        val store = store(file)
        val session = store.loadSession("s")
        assertEquals(mapOf(a to 2, b to 2), session.frameWins)
        assertEquals(GameType.TEN_BALL, session.gameType)
        assertNull(session.winnerId)
        assertEquals(mapOf(a to "Tom", b to "Sam"), session.names)
        val frames = store.loadFrames(session)
        assertEquals(listOf("f1", "f2", "f3", "f4"), frames.map { it.id })
        assertEquals(listOf(1, 2, 3, 4), frames.map { it.number })
        assertEquals(setOf(SessionDoc("s")) + frames.map { FrameDoc("s", it.id) }, store.docs.value.keys)
        dir.deleteRecursively()
    }
}
