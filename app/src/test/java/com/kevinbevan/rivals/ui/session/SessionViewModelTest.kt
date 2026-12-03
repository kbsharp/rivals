package com.kevinbevan.rivals.ui.session

import com.kevinbevan.rivals.data.GuestRepository
import com.kevinbevan.rivals.data.LocalSessionStore
import com.kevinbevan.rivals.data.SessionRepository
import com.kevinbevan.rivals.domain.RoachMode
import com.kevinbevan.rivals.domain.ScoreRules
import com.kevinbevan.rivals.model.FrameEvent
import com.kevinbevan.rivals.model.GameType
import java.time.Instant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * The scoreboard's last-frame receipt and its notices, played on the phone's own store. The
 * "other phone" is the repository used directly, recording as the rival.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SessionViewModelTest {
    private var nextId = 0
    private val rules = ScoreRules(newId = { "id${nextId++}" })
    private var clock = Instant.parse("2026-09-26T19:30:00Z")
    private val a = GuestRepository.PLAYER_A
    private val b = GuestRepository.PLAYER_B

    @Before fun main() = Dispatchers.setMain(UnconfinedTestDispatcher())
    @After fun reset() = Dispatchers.resetMain()

    private class Board(val vm: SessionViewModel, val other: SessionRepository, val id: String, val reopen: () -> SessionViewModel) {
        val state get() = vm.uiState.value
    }

    /** A session between Kevin (this phone, [a]) and Julian (the other phone, [b]). */
    private fun TestScope.board(guest: Boolean = false, me: String = a): Board {
        val store = LocalSessionStore(null, now = { clock }, scope = this)
        val sessions = SessionRepository(store, rules)
        val id = GuestRepository(store, rules).startGame("Kevin" to "Julian", GameType.NINE_BALL)
        fun open(): SessionViewModel {
            val vm = SessionViewModel(id, guest = guest, currentUid = { me }, sessionRepository = sessions)
            backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect {} }
            advanceUntilIdle()
            return vm
        }
        return Board(open(), sessions, id, ::open)
    }

    @Test
    fun roachModeWakesAtFiveDownAndEndsWhenKevinTiesIt() = runTest {
        val k = RoachMode.ROACH
        val j = RoachMode.RIVALS.first()
        val store = LocalSessionStore(null, now = { clock }, scope = this)
        val sessions = SessionRepository(store, rules)
        val start = rules.startSession(listOf(k, j), k, GameType.NINE_BALL, names = mapOf(k to "Kevin", j to "Julian"))
        store.commit(start.plan)
        val vm = SessionViewModel(start.sessionId, guest = false, currentUid = { k }, sessionRepository = sessions)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect {} }
        advanceUntilIdle()
        suspend fun rack(winner: String) { sessions.recordFrame(start.sessionId, winner, recordedBy = k); advanceUntilIdle() }

        repeat(4) { rack(j) }
        assertNull(vm.uiState.value.roach)
        assertNull(vm.uiState.value.roachAlarm)
        rack(j)
        assertEquals(RoachBoard(k, roaches = 1), vm.uiState.value.roach)
        // Waking up is the board's pop-up, not a line at the foot.
        val alarm = vm.uiState.value.roachAlarm
        assertNotNull(alarm)
        assertNull(vm.uiState.value.notice)
        rack(k)
        assertEquals(alarm, vm.uiState.value.roachAlarm)
        repeat(3) { rack(k) }

        assertEquals(RoachBoard(k, roaches = 5), vm.uiState.value.roach)
        assertNull(vm.uiState.value.roachScatter)
        rack(k)
        assertNull(vm.uiState.value.roach)
        assertNull(vm.uiState.value.roachAlarm)
        assertNotNull(vm.uiState.value.roachScatter)
        assertEquals("Roach comeback · Kevin ties it 5 – 5", vm.uiState.value.notice!!.text)

        // An undo back to one down brings it back, quietly.
        vm.dismissNotice(vm.uiState.value.notice!!)
        vm.undo()
        advanceUntilIdle()
        assertEquals(RoachBoard(k, roaches = 5), vm.uiState.value.roach)
        assertFalse(vm.uiState.value.notice?.roach ?: false)
        assertNull(vm.uiState.value.roachAlarm)
    }

    @Test
    fun theReceiptNamesTheLastFrameAndWhichPhoneRecordedIt() = runTest {
        val board = board()
        assertNull(board.state.lastFrame)
        board.vm.recordFrame(a)
        advanceUntilIdle()
        assertEquals(FrameReceipt(1, a, "Kevin", theirPhone = false, events = emptySet()), board.state.lastFrame)

        clock = clock.plusSeconds(120)
        board.other.recordFrame(board.id, b, recordedBy = b)
        board.other.toggleLastFrameEvent(board.id, FrameEvent.BREAK_AND_RUN)
        advanceUntilIdle()
        val receipt = board.state.lastFrame!!
        assertEquals(2, receipt.number)
        assertEquals("Julian", receipt.winnerName)
        assertTrue(receipt.theirPhone)
        assertEquals(setOf(FrameEvent.BREAK_AND_RUN), receipt.events)
        assertNull(receipt.double)
    }

    @Test
    fun twoFramesFromBothPhonesWithinTenSecondsAreFlaggedAsADouble() = runTest {
        val board = board()
        board.vm.recordFrame(b)
        clock = clock.plusSeconds(4)
        board.other.recordFrame(board.id, b, recordedBy = b)
        advanceUntilIdle()
        assertEquals(DoubleFrame(first = 1, secondsApart = 4), board.state.lastFrame!!.double)

        // Undo clears it: the frame left is on its own.
        board.vm.undo()
        advanceUntilIdle()
        assertNull(board.state.lastFrame!!.double)
    }

    @Test
    fun anUndoIsNamedOnBothPhones() = runTest {
        val board = board()
        board.vm.recordFrame(a)
        board.vm.recordFrame(a)
        board.vm.recordFrame(b)
        advanceUntilIdle()

        board.vm.undo()
        advanceUntilIdle()
        assertEquals("Kevin undid rack 3 · 2 – 1 → 2 – 0", board.state.notice?.text)
        board.vm.dismissNotice(board.state.notice!!)
        assertNull(board.state.notice)

        // From the other phone: this one didn't ask, so it names the rival.
        board.other.undoLastFrame(board.id)
        advanceUntilIdle()
        val notice = board.state.notice
        assertNotNull(notice)
        assertEquals("Julian undid rack 2 · 2 – 0 → 1 – 0", notice!!.text)
        assertFalse(notice.warning)
    }

    @Test
    fun aGuestGameDoesntSayWhoUndid() = runTest {
        val board = board(guest = true)
        board.vm.recordFrame(b)
        advanceUntilIdle()
        assertFalse(board.state.lastFrame!!.theirPhone)
        board.vm.undo()
        advanceUntilIdle()
        assertEquals("Rack 1 undone · 0 – 1 → 0 – 0", board.state.notice?.text)
    }

    @Test
    fun theGameCanBeChangedMidSessionFromTheSheet() = runTest {
        val board = board()
        board.vm.recordFrame(a)
        board.vm.setGameType(GameType.TEN_BALL)
        advanceUntilIdle()
        assertEquals(GameType.TEN_BALL, board.state.gameType)
        board.vm.setGameType(null)
        advanceUntilIdle()
        assertNull(board.state.gameType)
        assertEquals(1, board.state.me!!.frames)
    }

    @Test
    fun theSessionEndsWithTheFinalPanelOnBothPhones() = runTest {
        val board = board()
        board.vm.recordFrame(a)
        board.other.toggleLastFrameEvent(board.id, FrameEvent.BREAK_AND_RUN)
        board.vm.recordFrame(a)
        board.vm.recordFrame(b)
        advanceUntilIdle()

        // Ended on the other phone: this one shows the final panel rather than leaving.
        clock = clock.plusSeconds(3_720)
        board.other.endSession(board.id)
        advanceUntilIdle()
        val fullTime = board.state.fullTime!!
        assertFalse(board.state.ended)
        assertEquals("Kevin wins the session 2\u00A0–\u00A01", fullTime.headline)
        assertEquals(a, fullTime.winnerId)
        assertEquals("3 racks. A break & run.", fullTime.summary)
        assertEquals(2, board.state.me!!.frames)
        assertNull("a quick game has no all-time score", fullTime.allTime)
    }

    @Test
    fun endingASessionWithNothingPlayedGoesHome() = runTest {
        val board = board()
        board.vm.endSession()
        advanceUntilIdle()
        assertTrue(board.state.ended)
        assertNull(board.state.fullTime)
    }

    @Test
    fun theOtherPhoneWatchesUntilItTakesOver() = runTest {
        // Kevin ([a]) started the session; this is Julian's phone.
        val board = board(me = b)
        assertFalse(board.state.scoring)
        assertEquals("Kevin", board.state.scorerName)

        board.vm.recordFrame(b)
        advanceUntilIdle()
        assertEquals(0, board.state.me!!.frames)
        assertEquals("Kevin is scoring", board.state.notice?.text)

        board.vm.takeOverScoring()
        advanceUntilIdle()
        assertTrue(board.state.scoring)
        assertNull(board.state.scorerName)
        assertEquals("You're scoring now", board.state.notice?.text)
        board.vm.recordFrame(b)
        advanceUntilIdle()
        assertEquals(1, board.state.me!!.frames)
    }

    @Test
    fun takingOverOnTheOtherPhoneIsAnnouncedHere() = runTest {
        val board = board()
        assertTrue(board.state.scoring)
        board.other.takeOverScoring(board.id, b)
        advanceUntilIdle()
        assertFalse(board.state.scoring)
        assertEquals("Julian", board.state.scorerName)
        assertEquals("Julian is scoring now", board.state.notice?.text)
    }

    @Test
    fun theWatchingPhoneCanStillEndTheSession() = runTest {
        val board = board(me = b)
        board.other.recordFrame(board.id, a, recordedBy = a)
        advanceUntilIdle()
        board.vm.endSession()
        advanceUntilIdle()
        assertNotNull(board.state.fullTime)
    }

    @Test
    fun theLengthOfTheSessionReadsAsHoursAndMinutes() {
        assertEquals("42 min", formatLength(java.time.Duration.ofMinutes(42)))
        assertEquals("3 h 02 m", formatLength(java.time.Duration.ofMinutes(182)))
    }
}
