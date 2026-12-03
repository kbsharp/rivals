package com.kevinbevan.rivals.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.kevinbevan.rivals.model.FrameEvent
import com.kevinbevan.rivals.model.GameType
import com.kevinbevan.rivals.ui.session.DoubleFrame
import com.kevinbevan.rivals.ui.session.FrameReceipt
import com.kevinbevan.rivals.ui.session.FullTime
import com.kevinbevan.rivals.ui.session.Notice
import com.kevinbevan.rivals.ui.session.PlayerSide
import com.kevinbevan.rivals.ui.session.SessionActions
import com.kevinbevan.rivals.ui.session.SessionContent
import com.kevinbevan.rivals.ui.session.SessionUiState
import com.kevinbevan.rivals.ui.session.formatElapsed
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

// The scoreboard is landscape-only in the app, so it's tested on a phone turned sideways.
@Config(qualifiers = "+land")
@RunWith(AndroidJUnit4::class)
class SessionUiTest {
    @get:Rule val compose = createComposeRule()

    private fun state(a: Int = 3, b: Int = 1) = SessionUiState(
        loading = false,
        me = PlayerSide("a", "Kevin", frames = a),
        rival = PlayerSide("b", "Julian", frames = b),
        gameType = GameType.NINE_BALL,
        lastFrame = if (a + b > 0) FrameReceipt(a + b, "a", "Kevin", theirPhone = false, events = emptySet()) else null,
        canUndo = a + b > 0,
    )

    private fun show(state: SessionUiState, actions: SessionActions = SessionActions()) =
        compose.setContent { Fixture { SessionContent(state, actions) } }

    @Test
    fun tappingAPlayerRecordsTheFrameForThem() {
        val recorded = mutableListOf<String>()
        show(state(), SessionActions(onRecordFrame = { recorded += it }))
        compose.onNodeWithTag("score-b").performClick()
        compose.onNodeWithTag("score-a").performClick()
        assertEquals(listOf("b", "a"), recorded)
    }

    @Test
    fun theWatchingPhoneShowsTheBoardButDoesntScore() {
        val recorded = mutableListOf<String>()
        var tookOver = 0
        var undone = 0
        show(
            state().copy(scoring = false, scorerName = "Julian"),
            SessionActions(onRecordFrame = { recorded += it }, onTakeOver = { tookOver++ }, onUndo = { undone++ }),
        )
        compose.onNodeWithTag("scorer").assertTextEquals("JULIAN SCORING")
        compose.onNodeWithTag("score-a").performClick()
        compose.onNodeWithTag("score-b").performClick()
        assertEquals(emptyList<String>(), recorded)
        compose.onNodeWithTag("undo").assertDoesNotExist()
        compose.onNodeWithTag("receipt").performClick()
        compose.onNodeWithTag("tags").assertDoesNotExist()

        compose.onNodeWithContentDescription("Game menu").performClick()
        compose.onNodeWithText("Julian is scoring on their phone", substring = true).assertIsDisplayed()
        compose.onNodeWithText("10-BALL").assertDoesNotExist()
        compose.onNodeWithTag("take-over").performClick()
        assertEquals(1, tookOver)
        assertEquals(0, undone)
    }

    @Test
    fun theScoreAndGameAreShown() {
        show(state(a = 4, b = 2))
        compose.onNodeWithText("9-BALL").assertIsDisplayed()
        compose.onNodeWithText("4").assertIsDisplayed()
        compose.onNodeWithText("2").assertIsDisplayed()
        compose.onNodeWithText("MATCH", substring = true).assertDoesNotExist()
    }

    @Test
    fun theReceiptNamesTheLastFrameAndUndoesItInOneTap() {
        var undone = 0
        show(
            state(a = 3, b = 3).copy(lastFrame = FrameReceipt(6, "b", "Julian", theirPhone = true, events = emptySet())),
            SessionActions(onUndo = { undone++ }),
        )
        compose.onNodeWithText("RACK 6 · JULIAN · THEIR PHONE").assertIsDisplayed()
        compose.onNodeWithContentDescription("Undo rack 6").performClick()
        assertEquals(1, undone)
    }

    @Test
    fun aDoubleFrameIsCalledOut() {
        show(state(a = 1, b = 2).copy(lastFrame = FrameReceipt(3, "b", "Julian", true, emptySet(), DoubleFrame(2, 4))))
        compose.onNodeWithText("RACKS 2 & 3 · 4 S APART").assertIsDisplayed()
    }

    @Test
    fun aNoticeTakesTheReceiptsPlaceThenGoes() {
        compose.mainClock.autoAdvance = false
        val dismissed = mutableListOf<Notice>()
        val notice = Notice(1, "Julian undid rack 6 · 4 – 2 → 3 – 2")
        show(state().copy(notice = notice), SessionActions(onDismissNotice = { dismissed += it }))
        compose.mainClock.advanceTimeBy(500)
        compose.onNodeWithText("JULIAN UNDID RACK 6 · 4 – 2 → 3 – 2").assertIsDisplayed()
        compose.onNodeWithTag("receipt").assertDoesNotExist()
        compose.mainClock.advanceTimeBy(5_000)
        assertEquals(listOf(notice), dismissed)
    }

    @Test
    fun tappingTheReceiptTagsTheLastFrame() {
        val toggled = mutableListOf<FrameEvent>()
        show(
            state().copy(lastFrame = FrameReceipt(4, "a", "Kevin", false, setOf(FrameEvent.GOLDEN_BREAK))),
            SessionActions(onToggleEvent = { toggled += it }),
        )
        compose.onNodeWithText("RACK 4 · KEVIN · GOLDEN BREAK").performClick()
        compose.onNodeWithText("GOLDEN BREAK").assertIsSelected()
        compose.onNodeWithText("BREAK & RUN").performClick()
        assertEquals(listOf(FrameEvent.BREAK_AND_RUN), toggled)
        // Choosing a tag closes the row.
        compose.onNodeWithTag("tags").assertDoesNotExist()
        // A tap off the tags closes them too, rather than recording a frame.
        compose.onNodeWithTag("receipt").performClick()
        compose.onNodeWithTag("tags").assertIsDisplayed()
        compose.onNodeWithTag("tags-backdrop").performClick()
        compose.onNodeWithTag("tags").assertDoesNotExist()
    }

    @Test
    fun withNothingPlayedThereIsNothingToTagOrUndo() {
        show(state(a = 0, b = 0))
        compose.onNodeWithTag("receipt").assertDoesNotExist()
        compose.onNodeWithTag("undo").assertDoesNotExist()
    }

    @Test
    fun theClockShowsTimeSinceTheSessionStarted() {
        assertEquals("0:00", formatElapsed(-5))
        assertEquals("4:07", formatElapsed(247))
        assertEquals("1:02:03", formatElapsed(3723))
    }

    @Test
    fun theSheetChangesTheGameMidSession() {
        val changed = mutableListOf<GameType?>()
        show(state(a = 4, b = 2), SessionActions(onSetGame = { changed += it }))
        compose.onNodeWithContentDescription("Game menu").performClick()
        compose.onNodeWithTag("session-sheet").assertIsDisplayed()
        compose.onNodeWithText("10-BALL").performClick()
        compose.onNodeWithText("10-BALL").assertIsSelected()
        // Tapping the chosen game again clears it.
        compose.onNodeWithText("10-BALL").performClick()
        assertEquals(listOf(GameType.TEN_BALL, null), changed)
        // A tap on the dimmed board closes the sheet.
        compose.onNodeWithTag("sheet-backdrop").performTouchInput { click(centerLeft + Offset(10f, 0f)) }
        compose.onNodeWithTag("session-sheet").assertDoesNotExist()
    }

    @Test
    fun endingASessionSaysWhoWinsIt() {
        var ended = false
        show(state(a = 5, b = 3), SessionActions(onEndSession = { ended = true }))
        compose.onNodeWithContentDescription("Game menu").performClick()
        compose.onNodeWithText("End session").performClick()
        compose.onNodeWithText("Final score: Kevin 5 – 3 Julian. Kevin wins the session.").assertIsDisplayed()
        compose.onNodeWithText("End session").performClick()
        assertTrue(ended)
    }

    @Test
    fun endingATiedSessionWarnsItWontCount() {
        show(state(a = 2, b = 2))
        compose.onNodeWithContentDescription("Game menu").performClick()
        compose.onNodeWithText("End session").performClick()
        compose.onNodeWithText("won't count", substring = true).assertIsDisplayed()
    }

    @Test
    fun endingASessionWithNothingPlayedSaysItWillBeDeleted() {
        var ended = false
        show(state(a = 0, b = 0), SessionActions(onEndSession = { ended = true }))
        compose.onNodeWithContentDescription("Game menu").performClick()
        compose.onNodeWithText("End session").performClick()
        compose.onNodeWithText("will be deleted", substring = true).assertIsDisplayed()
        compose.onNodeWithText("End session").performClick()
        assertTrue(ended)
    }

    @Test
    fun theFinalPanelTellsTheSessionAndLeavesForHomeOrItsDetail() {
        var done = 0
        var seeNight = 0
        show(
            state(a = 7, b = 4).copy(
                fullTime = FullTime(
                    venue = "The Crown", length = java.time.Duration.ofMinutes(182), winnerId = "a",
                    headline = "Kevin wins the session 7 – 4", summary = "11 racks.",
                    allTime = 13 to 9,
                ),
            ),
            SessionActions(onBack = { done++ }, onSeeNight = { seeNight++ }),
        )
        compose.onNodeWithText("FINAL · THE CROWN · 3 H 02 M").assertIsDisplayed()
        compose.onNodeWithText("Kevin wins the session 7 – 4").assertIsDisplayed()
        compose.onNodeWithText("13 – 9").assertIsDisplayed()
        // The board behind it no longer takes racks.
        compose.onNodeWithTag("score-a").assertDoesNotExist()
        compose.onNodeWithText("See the session").performClick()
        compose.onNodeWithText("Done").performClick()
        assertEquals(1 to 1, done to seeNight)
    }
}
