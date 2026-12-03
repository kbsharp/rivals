package com.kevinbevan.rivals.emulator

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.kevinbevan.rivals.data.GuestRepository
import com.kevinbevan.rivals.data.LocalSessionStore
import com.kevinbevan.rivals.data.SessionRepository
import com.kevinbevan.rivals.domain.ScoreRules
import com.kevinbevan.rivals.model.GameType
import com.kevinbevan.rivals.model.RivalryStatus
import com.kevinbevan.rivals.model.Rivalry
import com.kevinbevan.rivals.model.Status
import com.kevinbevan.rivals.model.winsOf
import com.kevinbevan.rivals.data.isPermissionDenied
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.tasks.await
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The Phase 5 exit test, automated: two "phones" (separate Firebase clients) playing through
 * [com.kevinbevan.rivals.data.SessionRepository] against the Firestore and Auth emulators.
 *
 * Runs with real `firestore.rules`, so it also proves rivals can do everything they need to.
 */
@RunWith(AndroidJUnit4::class)
class SyncTest {
    private lateinit var a: TestClient
    private lateinit var b: TestClient
    private lateinit var rivalry: Rivalry

    @Before
    fun setUp(): Unit = runBlocking {
        Emulators.reset()
        a = TestClient(TestClient.PLAYER_A)
        b = TestClient(TestClient.PLAYER_B)
        a.signUp()
        b.signUp()
        rivalry = TestClient.becomeRivals(a, b)
    }

    @After
    fun tearDown() {
        a.close()
        b.close()
    }

    @Test
    fun eachActionShowsUpLiveOnTheOtherPhone(): Unit = runBlocking {
        val id = a.start(rivalry)
        val onB = b.sessions.observeSession(id)
        val onA = a.sessions.observeSession(id)

        onB.awaitValue("B sees the session") { it.value?.frameWins == mapOf(a.uid to 0, b.uid to 0) }

        a.sessions.recordFrame(id, winnerId = a.uid, recordedBy = a.uid)
        onB.awaitValue("B sees A's rack") { it.value?.frameWins?.winsOf(a.uid) == 1 }
        b.sessions.observeFrames(id).awaitValue("B sees the rack itself") { it.value.singleOrNull()?.number == 1 }

        // Only A's phone scores: B's rack is refused, and taken back on B, until B takes over.
        val refused = async(start = CoroutineStart.UNDISPATCHED) { b.sessions.writeErrors.first() }
        b.sessions.recordFrame(id, winnerId = b.uid, recordedBy = b.uid)
        assertTrue(withTimeout(15.seconds) { refused.await() }.isPermissionDenied())
        onB.awaitValue("B's refused rack is taken back") { it.value?.frameWins?.winsOf(b.uid) == 0 }

        b.sessions.takeOverScoring(id, b.uid)
        onA.awaitValue("A sees B take over") { it.value?.scorerId == b.uid }
        b.sessions.recordFrame(id, winnerId = b.uid, recordedBy = b.uid)
        b.sessions.recordFrame(id, winnerId = a.uid, recordedBy = b.uid)
        b.sessions.setGameType(id, GameType.TEN_BALL)
        onA.awaitValue("A sees B's racks and game") {
            it.value?.frameWins == mapOf(a.uid to 2, b.uid to 1) && it.value?.gameType == GameType.TEN_BALL
        }

        // B undoes the last rack, on A too.
        assertTrue(b.sessions.undoLastFrame(id))
        onA.awaitValue("A sees the undo") { it.value?.frameWins == mapOf(a.uid to 1, b.uid to 1) }
        a.sessions.observeFrames(id).awaitValue("A's rack list loses it") { it.value.size == 2 }

        // A, only watching now, can still end the session; B's screen would see it and leave.
        b.sessions.recordFrame(id, winnerId = a.uid, recordedBy = b.uid)
        onA.awaitValue("A sees 2 – 1") { it.value?.frameWins?.winsOf(a.uid) == 2 }
        a.sessions.endSession(id, endedBy = a.uid)
        val ended = onB.awaitValue("B sees the session end") { it.value?.status == Status.ENDED }.value!!
        assertEquals(a.uid, ended.winnerId)
    }

    @Test
    fun aSessionPlayedOfflineSyncsOnReconnect(): Unit = runBlocking {
        a.db.disableNetwork().await()

        // Everything below happens with A offline: nothing waits on the server.
        val id = a.start(rivalry)
        a.sessions.recordFrame(id, winnerId = a.uid, recordedBy = a.uid)
        a.sessions.recordFrame(id, winnerId = b.uid, recordedBy = a.uid)
        a.sessions.recordFrame(id, winnerId = a.uid, recordedBy = a.uid)
        assertTrue(a.sessions.undoLastFrame(id))
        a.sessions.recordFrame(id, winnerId = a.uid, recordedBy = a.uid)
        a.sessions.recordFrame(id, winnerId = b.uid, recordedBy = a.uid)

        a.sessions.observeFrames(id).awaitValue("A shows its offline play as unsynced") {
            it.hasPendingWrites && it.value.size == 4
        }
        b.sessions.observeSession(id).awaitValue("B has heard nothing yet") { it.value == null }

        a.db.enableNetwork().await()

        // The queued batches reach the server one by one, so B may pass through in-between
        // states; what matters is that it lands on exactly what A played.
        b.sessions.observeSession(id).awaitValue("B gets the session, fully played") {
            it.value?.frameWins == mapOf(a.uid to 2, b.uid to 2)
        }
        val frames = b.sessions.observeFrames(id).awaitValue("B gets every rack") { it.value.size == 4 }.value
        assertEquals(listOf(a.uid, b.uid, a.uid, b.uid), frames.map { it.winnerId })
        assertEquals(listOf(1, 2, 3, 4), frames.map { it.number })

        a.sessions.observeFrames(id).awaitValue("A's writes are confirmed") { !it.hasPendingWrites }
    }

    @Test
    fun startingWhenASessionIsActiveJoinsIt(): Unit = runBlocking {
        val first = a.start(rivalry)
        b.sessions.observeSession(first).awaitValue("B sees A's session") { it.value != null }
        val second = b.start(rivalry)
        assertEquals(first, second)
    }

    @Test
    fun endingASessionWithNothingPlayedDeletesItEverywhere(): Unit = runBlocking {
        val id = a.start(rivalry)
        b.sessions.observeSession(id).awaitValue("B sees the session") { it.value != null }
        assertTrue(a.sessions.endSession(id))
        b.sessions.observeSession(id).awaitValue("B sees it deleted") { it.value == null }
    }

    @Test
    fun deletingAPastSessionRemovesItAndEverythingInIt(): Unit = runBlocking {
        val id = a.start(rivalry)
        repeat(3) { a.sessions.recordFrame(id, winnerId = a.uid, recordedBy = a.uid) }
        assertEquals(false, a.sessions.endSession(id))
        b.sessions.observeSession(id).awaitValue("B sees it ended") { it.value?.status == Status.ENDED }

        b.sessions.deleteSession(id)
        a.sessions.observeSession(id).awaitValue("A sees it deleted") { it.value == null }
        assertEquals(0, a.db.collectionGroup("frames").whereArrayContains("playerIds", a.uid).get().await().size())
    }

    @Test
    fun statsSeeEveryFrameAcrossSessions(): Unit = runBlocking {
        // Stats reads through collection-group queries, which the rules must allow.
        val first = a.start(rivalry)
        repeat(2) { a.sessions.recordFrame(first, winnerId = a.uid, recordedBy = a.uid) }
        a.sessions.endSession(first)
        val second = a.start(rivalry)
        a.sessions.recordFrame(second, winnerId = b.uid, recordedBy = a.uid)

        val frames = b.rivalries.observeAllFrames(b.uid).awaitValue("B sees all 3 frames") { it.size == 3 }
        assertEquals(mapOf(first to 2, second to 1), frames.groupingBy { it.sessionId }.eachCount())
        b.sessions.observeSession(first).awaitValue("B sees A won the first") { it.value?.winnerId == a.uid }
    }

    @Test
    fun aGuestGameSavedToTheRivalryShowsUpForTheRival(): Unit = runBlocking {
        // Played on A's phone with no account, as a quick game.
        val local = LocalSessionStore(file = null)
        val rules = ScoreRules(newId = { a.db.collection("_").document().id })
        val guests = GuestRepository(local, rules)
        val guestSessions = SessionRepository(local, rules)
        val game = guests.startGame("Kev" to "Jules", GameType.NINE_BALL)
        val (me, them) = GuestRepository.PLAYER_A to GuestRepository.PLAYER_B
        guestSessions.recordFrame(game, them, recordedBy = me)
        guestSessions.recordFrame(game, them, recordedBy = me)
        guestSessions.recordFrame(game, me, recordedBy = me)
        guestSessions.endSession(game)

        a.rivalries.claimGuestGame(guests.docsOf(game), game, mapOf(me to a.uid, them to b.uid), rivalry)

        val session = b.sessions.observeSession(game).awaitValue("B gets the saved game") {
            it.value?.status == Status.ENDED
        }.value!!
        assertEquals(rivalry.id, session.rivalryId)
        assertEquals(mapOf(a.uid to 1, b.uid to 2), session.frameWins)
        assertEquals(b.uid, session.winnerId)
        val frames = b.rivalries.observeAllFrames(b.uid).awaitValue("B's stats see its frames") { it.size == 3 }
        assertEquals(setOf(game), frames.map { it.sessionId }.toSet())
    }

    @Test
    fun aShareLinkMakesRivalsWithoutAnEmailInvite(): Unit = runBlocking {
        TestClient("sam@example.com").use { sam ->
            sam.signUp()
            val code = a.rivalries.createInvite(a.player)
            val invite = sam.rivalries.loadInvite(code)!!
            assertEquals(a.uid, invite.from)
            val id = sam.rivalries.acceptInvite(sam.uid, invite)

            val r = a.rivalries.observeRivalry(id).awaitValue("A sees Sam accepted") { it?.status == RivalryStatus.ACTIVE }!!
            assertEquals(setOf(a.uid, sam.uid), r.playerIds.toSet())
            assertEquals(null, sam.rivalries.loadInvite(code)) // used up
            // And they can play straight away.
            sam.start(r)
        }
    }

    @Test
    fun aDeclinedInviteIsGoneForBoth(): Unit = runBlocking {
        TestClient("sam@example.com").use { sam ->
            sam.signUp()
            a.rivalries.invite(a.uid, sam.uid)
            val id = Rivalry.idFor(a.uid, sam.uid)
            sam.rivalries.observeRivalry(id).awaitValue("Sam sees the invite") { it?.status == RivalryStatus.PENDING }
            sam.rivalries.remove(id)
            // (Mapped to a Boolean: awaitValue can't wait for a null.)
            a.rivalries.observeRivalry(id).map { it == null }.awaitValue("A sees it declined") { it }
        }
    }
}
