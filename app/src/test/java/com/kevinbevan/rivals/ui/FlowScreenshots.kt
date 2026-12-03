package com.kevinbevan.rivals.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.ForcedSize
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isPopup
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureScreenRoboImage
import com.kevinbevan.rivals.data.GameDefaults
import com.kevinbevan.rivals.domain.Count
import com.kevinbevan.rivals.domain.GameTypeStats
import com.kevinbevan.rivals.domain.NightsRecord
import com.kevinbevan.rivals.domain.ScoreRules
import com.kevinbevan.rivals.domain.Record
import com.kevinbevan.rivals.domain.Stats
import com.kevinbevan.rivals.domain.Streak
import com.kevinbevan.rivals.model.Frame
import com.kevinbevan.rivals.model.FrameEvent
import com.kevinbevan.rivals.model.GameType
import com.kevinbevan.rivals.model.Invite
import com.kevinbevan.rivals.model.Player
import com.kevinbevan.rivals.model.Session
import com.kevinbevan.rivals.model.Status
import com.kevinbevan.rivals.ui.history.DetailPlayer
import com.kevinbevan.rivals.ui.history.SessionDetailContent
import com.kevinbevan.rivals.ui.history.SessionDetailUiState
import com.kevinbevan.rivals.ui.home.GuestGame
import com.kevinbevan.rivals.ui.home.GuestSide
import com.kevinbevan.rivals.ui.home.HomeActions
import com.kevinbevan.rivals.ui.home.HomeContent
import com.kevinbevan.rivals.ui.home.HomeUiState
import com.kevinbevan.rivals.ui.home.InviteCard
import com.kevinbevan.rivals.ui.home.RivalCard
import com.kevinbevan.rivals.ui.invite.AddRivalContent
import com.kevinbevan.rivals.ui.invite.AddRivalUiState
import com.kevinbevan.rivals.ui.invite.InviteContent
import com.kevinbevan.rivals.ui.invite.InviteUiState
import com.kevinbevan.rivals.ui.rivalry.ActiveSessionSummary
import com.kevinbevan.rivals.ui.rivalry.RivalryContent
import com.kevinbevan.rivals.ui.rivalry.RivalryUiState
import com.kevinbevan.rivals.ui.rivalry.SessionItem
import com.kevinbevan.rivals.ui.session.DoubleFrame
import com.kevinbevan.rivals.ui.session.FrameReceipt
import com.kevinbevan.rivals.ui.session.FullTime
import com.kevinbevan.rivals.ui.session.Notice
import com.kevinbevan.rivals.ui.session.RoachBoard
import com.kevinbevan.rivals.ui.session.PlayerSide
import com.kevinbevan.rivals.ui.session.SessionActions
import com.kevinbevan.rivals.ui.session.SessionContent
import com.kevinbevan.rivals.ui.session.SessionUiState
import com.kevinbevan.rivals.ui.signin.SignInContent
import com.kevinbevan.rivals.ui.signin.SignInUiState
import com.kevinbevan.rivals.ui.theme.RivalsTheme
import java.io.File
import java.time.Instant
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner

/**
 * Not assertions: every state a player can open that [Screenshots] doesn't draw — each menu
 * open, each dialog, loading, pending and error states — in both themes, for the UX review
 * (`design/ux-plan.md`). A menu or dialog is shot on the whole display, over the screen it
 * came from, so it's seen where the player sees it.
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
class FlowScreenshots(private val theme: String) {
    @get:Rule val compose = createComposeRule()

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun themes() = listOf("dark", "light")

        private const val FRAME = "flow-frame"
    }

    private val dark get() = theme == "dark"

    private fun setContent(landscape: Boolean, phone: Boolean = false, content: @Composable () -> Unit) {
        compose.setContent {
            val defaults = remember { GameDefaults() }
            CompositionLocalProvider(LocalGameDefaults provides defaults) {
                RivalsTheme(darkTheme = dark) {
                    if (landscape) {
                        // As in Screenshots: the scoreboard at a landscape phone's size, without
                        // the emulator's portrait bars.
                        DeviceConfigurationOverride(DeviceConfigurationOverride.ForcedSize(DpSize(915.dp, 412.dp))) {
                            Box(Modifier.testTag(FRAME).consumeWindowInsets(WindowInsets.safeDrawing)) { content() }
                        }
                    } else if (phone) {
                        // A Pixel-sized portrait window, for a render that depends on the page
                        // outgrowing the screen; the test emulator's own screen is far taller.
                        DeviceConfigurationOverride(DeviceConfigurationOverride.ForcedSize(DpSize(412.dp, 915.dp))) {
                            Box(Modifier.testTag(FRAME)) { content() }
                        }
                    } else {
                        content()
                    }
                }
            }
        }
    }

    /**
     * Renders [content], runs [steps] (opening a menu, say), and shoots what's on the display:
     * the scoreboard's frame in landscape, the whole screen otherwise. A dialog over the
     * landscape board is shot on its own, since the board is drawn scaled into a portrait window.
     */
    private fun shoot(
        name: String,
        landscape: Boolean = false,
        dialog: Boolean = false,
        steps: () -> Unit = {},
        content: @Composable () -> Unit,
    ) {
        setContent(landscape, content = content)
        compose.waitForIdle()
        steps()
        compose.waitForIdle()
        if (!landscape) {
            // Let the popup's enter animation finish, then shoot every window (dialogs and menus too).
            compose.mainClock.advanceTimeBy(600)
            compose.waitForIdle()
            captureScreenRoboImage(File(screenshotDir, "$name-$theme.png"))
            return
        }
        if (dialog) {
            save(name, compose.onNode(isDialog()).captureToImage().asAndroidBitmap())
            return
        }
        // The board, with the open menu drawn over it. The test window is portrait, so the menu
        // drops below the board; place it as DropdownMenu would in a landscape window: under the
        // menu button if it fits, otherwise above it, kept inside the screen's width.
        val frame = compose.onNodeWithTag(FRAME).fetchSemanticsNode()
        val board = compose.onNodeWithTag(FRAME).captureToImage().asAndroidBitmap().copy(Bitmap.Config.ARGB_8888, true)
        val popups = compose.onAllNodes(isPopup())
        if (popups.fetchSemanticsNodes().isNotEmpty()) {
            val menu = popups[0].captureToImage().asAndroidBitmap()
            val anchor = compose.onNodeWithContentDescription("Game menu").fetchSemanticsNode()
            val a = anchor.positionOnScreen - frame.positionOnScreen
            val left = a.x.toInt()
            val right = left + anchor.size.width
            val top = a.y.toInt()
            val bottom = top + anchor.size.height
            val x = (if (left + menu.width <= board.width) left else right - menu.width).coerceAtLeast(0)
            val y = if (bottom + menu.height <= board.height) bottom else (top - menu.height).coerceAtLeast(0)
            Canvas(board).drawBitmap(menu, x.toFloat(), y.toFloat(), null)
        }
        save(name, board)
    }

    /** A notice or snackbar is on a timer; hold the clock so it's still up when the shot is taken. */
    private fun shootMessage(name: String, landscape: Boolean = false, content: @Composable () -> Unit) {
        compose.mainClock.autoAdvance = false
        setContent(landscape, content = content)
        compose.mainClock.advanceTimeBy(1_000)
        val node = if (landscape) compose.onNodeWithTag(FRAME) else compose.onRoot()
        save(name, node.captureToImage().asAndroidBitmap())
    }

    private fun save(name: String, bitmap: Bitmap) {
        File(screenshotDir, "$name-$theme.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun tap(text: String) = compose.onNodeWithText(text).performClick()
    private fun tapIcon(description: String) = compose.onNodeWithContentDescription(description).performClick()

    private val start = Instant.parse("2026-09-21T19:30:00Z")

    // ---- Session (the scoreboard) ----

    private val frame6 = FrameReceipt(6, "a", "Kevin", theirPhone = false, events = emptySet())

    private fun board(
        a: Int = 4,
        b: Int = 2,
        game: GameType? = GameType.NINE_BALL,
        receipt: FrameReceipt? = frame6,
        canUndo: Boolean = true,
        pending: Boolean = false,
        notice: Notice? = null,
        names: Pair<String, String> = "Kevin" to "Julian",
        roach: RoachBoard? = null,
    ) = SessionUiState(
        roach = roach,
        loading = false,
        me = PlayerSide("a", names.first, frames = a),
        rival = PlayerSide("b", names.second, frames = b),
        gameType = game,
        startedAt = Instant.now().minusSeconds(754),
        lastFrame = receipt?.copy(winnerName = if (receipt.winnerId == "a") names.first else names.second),
        canUndo = canUndo,
        pendingSync = pending,
        notice = notice,
    )

    @Composable private fun Board(state: SessionUiState) = SessionContent(state, SessionActions())

    private val empty = board(a = 0, b = 0, receipt = null, canUndo = false)

    @Test fun sessionRoachMode() = shoot("session-roach-mode", landscape = true) {
        Board(board(a = 3, b = 8, roach = RoachBoard("a", roaches = 4)))
    }
    @Test fun sessionRoachBanner() = shoot("session-roach-banner", landscape = true) {
        SessionContent(board(a = 2, b = 7, roach = RoachBoard("a", roaches = 1)), SessionActions(), showRoachBanner = true)
    }

    /** Roach mode waking, frame by frame on a held clock: the rack that does it, then the alarm. */
    @Test fun sessionRoachSequence() {
        if (!dark) return
        compose.mainClock.autoAdvance = false
        var state by mutableStateOf(board(a = 2, b = 6, receipt = FrameReceipt(8, "b", "Julian", false, emptySet())))
        setContent(landscape = true) { Board(state) }
        compose.mainClock.advanceTimeBy(500)
        state = board(a = 2, b = 7, receipt = FrameReceipt(9, "b", "Julian", false, emptySet()))
            .copy(roach = RoachBoard("a", roaches = 1), roachAlarm = 1)
        var at = 0L
        listOf(40L, 160, 330, 600, 1200, 2700, 2950, 3200, 3600).forEach { t ->
            compose.mainClock.advanceTimeBy(t - at)
            at = t
            save("roach-seq-${"%04d".format(t)}", compose.onNodeWithTag(FRAME).captureToImage().asAndroidBitmap())
        }
    }
    /** The tying rack: the stampede, frame by frame. */
    @Test fun sessionRoachScatterSequence() {
        if (!dark) return
        compose.mainClock.autoAdvance = false
        var state by mutableStateOf(board(a = 6, b = 7, roach = RoachBoard("a", roaches = 5)))
        setContent(landscape = true) { Board(state) }
        compose.mainClock.advanceTimeBy(500)
        state = board(a = 7, b = 7, receipt = FrameReceipt(14, "a", "Kevin", false, emptySet()))
            .copy(roachScatter = 2, notice = Notice(2, "Roach comeback · Kevin ties it 7 – 7", roach = true))
        var at = 0L
        listOf(40L, 150, 300, 500, 750, 1000, 1250, 1600).forEach { t ->
            compose.mainClock.advanceTimeBy(t - at)
            at = t
            save("roach-scatter-${"%04d".format(t)}", compose.onNodeWithTag(FRAME).captureToImage().asAndroidBitmap())
        }
    }
    @Test fun sessionRoachModeRival() = shoot("session-roach-mode-rival", landscape = true) {
        // Julian's phone: the roaches are coming for him.
        Board(board(a = 10, b = 7, names = "Julian" to "Kevin", receipt = null, roach = RoachBoard("b", roaches = 3)))
    }
    @Test fun sessionLoading() = shoot("session-loading", landscape = true) { Board(SessionUiState()) }
    @Test fun sessionBoard() = shoot("session-board", landscape = true) { Board(board()) }
    @Test fun sessionPending() = shoot("session-pending", landscape = true) { Board(board(pending = true)) }
    @Test fun sessionNoGame() = shoot("session-no-game", landscape = true) { Board(board(a = 17, b = 16, game = null)) }
    @Test fun sessionFirstFrame() = shoot("session-first-frame", landscape = true) { Board(empty) }
    @Test fun sessionQuickGame() = shoot("session-quick-game", landscape = true) { Board(board(names = "Kevin" to "Tom")) }
    @Test fun sessionMessage() = shootMessage("session-message", landscape = true) {
        Board(board(notice = Notice(1, "Couldn't save to the server: you're offline", warning = true)))
    }

    // The final panel, on both phones.
    private val fullTime = FullTime(
        venue = "The Crown",
        length = java.time.Duration.ofMinutes(182),
        winnerId = "a",
        headline = "Kevin wins the session 15\u00A0–\u00A011",
        summary = "26 racks. 2 break & runs, a golden break and a comeback.",
        allTime = 13 to 9,
    )
    @Test fun sessionFullTime() = shoot("session-full-time", landscape = true) {
        Board(board(a = 15, b = 11).copy(fullTime = fullTime))
    }
    @Test fun sessionFullTimeLevel() = shoot("session-full-time-level", landscape = true) {
        Board(
            board(a = 6, b = 6, names = "Kevin" to "Tom").copy(
                fullTime = fullTime.copy(
                    venue = null, length = java.time.Duration.ofMinutes(48), winnerId = null,
                    headline = "Session tied, 6 – 6", summary = "12 racks.", allTime = null,
                ),
            ),
        )
    }

    // The last frame's receipt, in each of its states.
    @Test fun sessionReceiptTheirPhone() = shoot("session-receipt-their-phone", landscape = true) {
        Board(board(a = 3, b = 3, receipt = FrameReceipt(6, "b", "Julian", theirPhone = true, events = emptySet())))
    }
    @Test fun sessionReceiptTagged() = shoot("session-receipt-tagged", landscape = true) {
        Board(board(receipt = frame6.copy(events = setOf(FrameEvent.BREAK_AND_RUN))))
    }
    @Test fun sessionDouble() = shoot("session-double", landscape = true) {
        Board(board(a = 1, b = 2, receipt = FrameReceipt(3, "b", "Julian", theirPhone = true, events = emptySet(), double = DoubleFrame(2, 3))))
    }
    @Test fun sessionUndone() = shootMessage("session-undone", landscape = true) {
        Board(board(a = 3, notice = Notice(1, "Kevin undid rack 6 · 4 – 2 → 3 – 2")))
    }
    @Test fun sessionTags() = shoot("session-tags", landscape = true, steps = { compose.onNodeWithTag("receipt").performClick() }) {
        Board(board(receipt = frame6.copy(events = setOf(FrameEvent.BREAK_AND_RUN))))
    }

    // The sheet behind ≡, and what it opens.
    @Test fun sessionSheet() = shoot("session-sheet", landscape = true, steps = { tapIcon("Game menu") }) { Board(board()) }
    @Test fun sessionSheetNoGame() = shoot("session-sheet-no-game", landscape = true, steps = { tapIcon("Game menu") }) {
        Board(board(a = 7, b = 6, game = null))
    }
    @Test fun sessionEndSessionTied() = shoot("session-end-session-tied", landscape = true, dialog = true, steps = {
        tapIcon("Game menu"); tap("End session")
    }) { Board(board(a = 6, b = 6)) }
    @Test fun sessionEndSession() = shoot("session-end-session", landscape = true, dialog = true, steps = {
        tapIcon("Game menu"); tap("End session")
    }) { Board(board()) }
    @Test fun sessionEndSessionEmpty() = shoot("session-end-session-empty", landscape = true, dialog = true, steps = {
        tapIcon("Game menu"); tap("End session")
    }) { Board(empty) }

    // ---- Home ----

    private val julian = RivalCard(
        "r1", "Julian", myWins = 12, rivalWins = 9,
        nights = listOf(true, true, false, true, true, false, false, true, true, false),
    )

    /** Ten rivals, most recently played first, for how Home holds up with a full phone. */
    private val tenRivals = listOf(
        julian, RivalCard("r2", "Lara", 4, 10), RivalCard("r3", "Rosa", 15, 11), RivalCard("r4", "Tom", 12, 12),
        RivalCard("r5", "Maya", 7, 5), RivalCard("r6", "Sam", 9, 2), RivalCard("r7", "Nina", 5, 9),
        RivalCard("r8", "Priya", 3, 8), RivalCard("r9", "Oli", 1, 4), RivalCard("r10", "Dev", 2, 0),
    )

    private fun home(
        rivals: List<RivalCard> = listOf(julian),
        invites: List<InviteCard> = emptyList(),
        guestGames: List<GuestGame> = emptyList(),
        signedIn: Boolean = true,
        pending: Boolean = false,
        loading: Boolean = false,
        message: String? = null,
    ) = HomeUiState(
        loading = loading, signedIn = signedIn, myName = if (signedIn) "Kevin" else "",
        rivals = rivals, invites = invites, guestGames = guestGames, pendingSync = pending, message = message,
    )

    private fun guest(i: Int, active: Boolean = false) =
        GuestGame("g$i", active, start.minusSeconds(86_400L * i), GuestSide("a", "Kevin", 2 + i % 2), GuestSide("b", "Tom", 1 + i % 3))

    @Composable private fun Home(state: HomeUiState) = HomeContent(state, HomeActions())

    @Test fun homeLoading() = shoot("home-loading") { Home(home(loading = true)) }
    @Test fun homeIdle() = shoot("home-idle") { Home(home(guestGames = listOf(guest(1)))) }
    @Test fun homeLive() = shoot("home-live") {
        Home(home(rivals = listOf(julian.copy(activeSessionId = "s1", tonight = 2 to 1)), pending = true))
    }
    @Test fun homeInvites() = shoot("home-invites") {
        Home(home(invites = listOf(InviteCard("r2", "Sam", incoming = true), InviteCard("r3", "Alex", incoming = false))))
    }
    @Test fun homeQuickGameRunning() = shoot("home-quick-game-running") { Home(home(guestGames = listOf(guest(0, active = true), guest(1)))) }
    @Test fun homeGuestGamesAll() = shoot("home-guest-games-all", steps = { tap("See all 5") }) {
        Home(home(guestGames = (1..5).map { guest(it) }))
    }
    @Test fun homeNoRivals() = shoot("home-no-rivals") { Home(home(rivals = emptyList())) }
    @Test fun homeSignedOut() = shoot("home-signed-out") { Home(home(rivals = emptyList(), signedIn = false, guestGames = listOf(guest(1), guest(2)))) }
    @Test fun homeSignedOutQuickGameRunning() = shoot("home-signed-out-quick-game-running") {
        Home(home(rivals = emptyList(), signedIn = false, guestGames = listOf(guest(0, active = true))))
    }
    @Test fun homeMessage() = shootMessage("home-message") { Home(home(message = "Couldn't start the session: you're offline")) }
    @Test fun homeMenu() = shoot("home-menu", steps = { tapIcon("More") }) { Home(home()) }
    @Test fun homeManyRivals() = shoot("home-many-rivals") {
        Home(home(rivals = tenRivals, guestGames = listOf(guest(0, active = true)) + (1..25).map { guest(it) }))
    }
    @Test fun homeRivalsAll() = shoot("home-rivals-all", steps = { tap("See all 10 rivals") }) {
        Home(home(rivals = tenRivals, guestGames = (1..25).map { guest(it) }))
    }
    @Test fun homeQuickGame() = shoot("home-quick-game", steps = { tap("Quick game") }) { Home(home()) }
    @Test fun homeSaveGame() = shoot("home-save-game", steps = { tap("Save") }) {
        Home(home(rivals = listOf(julian, RivalCard("r2", "Sam", 7, 9)), guestGames = listOf(guest(1))))
    }

    // ---- Rivalry ----

    private val stats = Stats(
        "a", "b", NightsRecord(12, 9, 1), Record(61, 55),
        mapOf(
            GameType.NINE_BALL to GameTypeStats(NightsRecord(9, 5), Record(44, 35)),
            GameType.TEN_BALL to GameTypeStats(NightsRecord(3, 4, 1), Record(17, 20)),
        ),
        Streak("b", 2),
        mapOf("a" to 5, "b" to 3),
        mapOf(FrameEvent.BREAK_AND_RUN to Count(3, 1), FrameEvent.GOLDEN_BREAK to Count(0, 1)),
    )

    private fun rivalry(
        loading: Boolean = false,
        accepted: Boolean = true,
        active: ActiveSessionSummary? = null,
        starting: Boolean = false,
        pending: Boolean = false,
        error: String? = null,
    ) = RivalryUiState(
        loading = loading, myName = "Kevin", rivalName = "Julian", accepted = accepted,
        myWins = if (accepted) 12 else 0, rivalWins = if (accepted) 9 else 0,
        activeSession = active, recentVenues = listOf("The Crown", "Rileys"),
        sessions = if (accepted) {
            listOf(
                SessionItem("s1", start, start.plusSeconds(10_800), "The Crown", 3, 2),
                SessionItem("s2", start.minusSeconds(7 * 86_400), start.minusSeconds(7 * 86_400 - 9_000), null, 1, 4),
            )
        } else {
            emptyList()
        },
        stats = stats.takeIf { accepted }, pendingSync = pending, starting = starting, error = error,
    )

    @Composable private fun Rivalry(state: RivalryUiState) = RivalryContent(state, { _, _ -> }, {}, {}, {}, {}, {})

    @Test fun rivalryLoading() = shoot("rivalry-loading") { Rivalry(rivalry(loading = true)) }
    @Test fun rivalryLive() = shoot("rivalry-live") { Rivalry(rivalry(active = ActiveSessionSummary("s9", 2, 1), pending = true)) }
    @Test fun rivalryNotAccepted() = shoot("rivalry-not-accepted") { Rivalry(rivalry(accepted = false)) }
    @Test fun rivalryStarting() = shoot("rivalry-starting") { Rivalry(rivalry(starting = true)) }
    @Test fun rivalryError() = shootMessage("rivalry-error") { Rivalry(rivalry(error = "Couldn't load the sessions: permission denied")) }
    @Test fun rivalryMenu() = shoot("rivalry-menu", steps = { tapIcon("More") }) { Rivalry(rivalry()) }
    @Test fun rivalryRemove() = shoot("rivalry-remove", steps = { tapIcon("More"); tap("Remove rival") }) { Rivalry(rivalry()) }
    @Test fun rivalryNewSession() = shoot("rivalry-new-session", steps = { tap("Start session") }) { Rivalry(rivalry()) }

    // ---- Session detail ----

    private fun detail(
        loading: Boolean = false,
        found: Boolean = true,
        played: Boolean = true,
        rivalName: String = "Julian",
        long: Boolean = false,
    ): SessionDetailUiState {
        val br = FrameEvent.BREAK_AND_RUN
        val winners = when {
            !played -> ""
            // A long session, so the page scrolls far enough to fold the score away.
            long -> "aabaabbbaaabbbabbbabbaabababbbab"
            else -> "aabaabbbab"
        }
        val frames = winners.mapIndexed { i, x -> Frame("f$i", i + 1, "$x", recordedBy = "a", events = if (i == 0) setOf(br) else emptySet()) }
        val wins = mapOf("a" to winners.count { it == 'a' }, "b" to winners.count { it == 'b' })
        return SessionDetailUiState(
            loading = loading,
            session = Session(
                "s", listOf("a", "b"), Status.ENDED, start, start.plusSeconds(10_800), "The Crown", "a",
                frameWins = wins, gameType = GameType.NINE_BALL, winnerId = ScoreRules.leader(wins),
            ),
            me = DetailPlayer("a", "Kevin", wins.getValue("a")).takeIf { found },
            rival = DetailPlayer("b", rivalName, wins.getValue("b")).takeIf { found },
            frames = frames,
        )
    }

    @Composable private fun Detail(state: SessionDetailUiState) = SessionDetailContent(state, onBack = {}, onDelete = {})

    @Test fun detailLoading() = shoot("detail-loading") { Detail(detail(loading = true)) }
    @Test fun detailNotFound() = shoot("detail-not-found") { Detail(detail(found = false)) }
    @Test fun detailNoRacks() = shoot("detail-no-racks") { Detail(detail(played = false)) }
    @Test fun detailQuickGame() = shoot("detail-quick-game") { Detail(detail(rivalName = "Tom")) }
    @Test fun detailQuickGameSave() = shoot("detail-quick-game-save") {
        SessionDetailContent(detail(rivalName = "Tom"), onBack = {}, onDelete = {}, onSave = {})
    }
    @Test fun detailScrolled() {
        setContent(landscape = false, phone = true) { Detail(detail(long = true)) }
        compose.onNodeWithTag(FRAME).performTouchInput { swipeUp(durationMillis = 400) }
        compose.waitForIdle()
        save("detail-scrolled", compose.onNodeWithTag(FRAME).captureToImage().asAndroidBitmap())
    }
    @Test fun detailMenu() = shoot("detail-menu", steps = { tapIcon("More") }) { Detail(detail()) }
    @Test fun detailDelete() = shoot("detail-delete", steps = { tapIcon("More"); tap("Delete session") }) { Detail(detail()) }

    // ---- Add a rival, invites, sign in ----

    @Composable private fun AddRival(state: AddRivalUiState) = AddRivalContent(state, {}, {}, {}, {}, {}, {})

    private val found = Player("b", "Julian Jones", "julian@example.com", null)

    @Test fun addRivalClosed() = shoot("add-rival-closed") { AddRival(AddRivalUiState()) }
    @Test fun addRivalFound() = shoot("add-rival-found") { AddRival(AddRivalUiState(searched = "julian@example.com", found = found)) }
    @Test fun addRivalNotFound() = shoot("add-rival-not-found") { AddRival(AddRivalUiState(searched = "julian@example.com")) }
    @Test fun addRivalInvited() = shoot("add-rival-invited") {
        AddRival(AddRivalUiState(searched = "julian@example.com", found = found, invited = true))
    }
    @Test fun addRivalLink() = shoot("add-rival-link", steps = { tap("Share a link") }) { AddRival(AddRivalUiState()) }
    @Test fun addRivalCode() = shoot("add-rival-code", steps = { tap("Enter a code") }) { AddRival(AddRivalUiState()) }
    @Test fun addRivalBusy() = shoot("add-rival-busy", steps = { tap("Share a link") }) { AddRival(AddRivalUiState(busy = true)) }

    @Composable private fun Invite(state: InviteUiState) = InviteContent(state, {}, {}, {}, {})

    private val invite = Invite("ABCD2345", "a", "Julian")

    @Test fun inviteSignedOut() = shoot("invite-signed-out") { Invite(InviteUiState(loading = false, invite = invite)) }
    @Test fun inviteSignedIn() = shoot("invite-signed-in") { Invite(InviteUiState(loading = false, invite = invite, signedIn = true)) }
    @Test fun inviteOwn() = shoot("invite-own") { Invite(InviteUiState(loading = false, invite = invite, signedIn = true, own = true)) }
    @Test fun inviteGone() = shoot("invite-gone") { Invite(InviteUiState(loading = false)) }
    @Test fun inviteLoading() = shoot("invite-loading") { Invite(InviteUiState()) }
    @Test fun inviteAccepting() = shoot("invite-accepting") { Invite(InviteUiState(loading = false, invite = invite, signedIn = true, accepting = true)) }
    @Test fun inviteError() = shoot("invite-error") { Invite(InviteUiState(loading = false, error = "Couldn't open the invite: you're offline")) }

    @Test fun signIn() = shoot("sign-in") { SignInContent(SignInUiState(), {}, {}, {}) }
    @Test fun signInBusy() = shoot("sign-in-busy") { SignInContent(SignInUiState(inProgress = true), {}, {}, {}) }
    @Test fun signInError() = shootMessage("sign-in-error") {
        SignInContent(SignInUiState(error = "Sign-in was cancelled"), {}, {}, {})
    }
}
