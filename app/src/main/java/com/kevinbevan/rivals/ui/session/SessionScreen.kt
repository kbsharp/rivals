package com.kevinbevan.rivals.ui.session

import android.content.pm.ActivityInfo
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.systemGestures
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.kevinbevan.rivals.R
import com.kevinbevan.rivals.model.FrameEvent
import com.kevinbevan.rivals.model.GameType
import com.kevinbevan.rivals.ui.components.IconAction
import com.kevinbevan.rivals.ui.components.Label
import com.kevinbevan.rivals.ui.components.PrimaryButton
import com.kevinbevan.rivals.ui.components.SecondaryButton
import com.kevinbevan.rivals.ui.components.ToggleChip
import com.kevinbevan.rivals.ui.rememberGameDefaults
import com.kevinbevan.rivals.ui.theme.Rivals
import com.kevinbevan.rivals.ui.theme.RivalsTheme
import com.kevinbevan.rivals.ui.theme.Motion
import com.kevinbevan.rivals.ui.theme.Shapes
import com.kevinbevan.rivals.ui.theme.Space
import java.time.Duration
import java.time.Instant
import kotlinx.coroutines.delay

/**
 * The scoreboard. [onHome] is every way off it: the arrow, system back, a session deleted
 * because nothing was played, and *Done* on the final panel. [onSeeNight] opens the session's
 * detail from the final panel.
 */
@Composable
fun SessionScreen(
    onHome: () -> Unit,
    onSeeNight: () -> Unit = onHome,
    viewModel: SessionViewModel = viewModel(factory = SessionViewModel.Factory),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    LaunchedEffect(uiState.ended) {
        if (uiState.ended) onHome()
    }
    // Back means one thing on the board: Home, with the session still running.
    BackHandler(onBack = onHome)

    ScoreboardWindow()

    SessionContent(
        uiState = uiState,
        actions = SessionActions(
            onBack = onHome,
            onRecordFrame = viewModel::recordFrame,
            onToggleEvent = viewModel::toggleEvent,
            onUndo = viewModel::undo,
            onSetGame = viewModel::setGameType,
            onEndSession = viewModel::endSession,
            onTakeOver = viewModel::takeOverScoring,
            onDismissNotice = viewModel::dismissNotice,
            onSeeNight = onSeeNight,
        ),
    )
}

/**
 * While a game is on screen: landscape (either way up), the status bar hidden, and the screen
 * kept awake since the phone sits on the table between shots. The navigation bar stays, so one
 * swipe up still leaves the app and a swipe in from the side still goes back; hidden, the first
 * swipe only brought the bar in and the phone had to be fought to get out.
 * `MainActivity` handles orientation changes itself, so this doesn't recreate the activity.
 */
@Composable
private fun ScoreboardWindow() {
    val activity = LocalActivity.current ?: return
    val view = LocalView.current
    DisposableEffect(activity, view) {
        val orientation = activity.requestedOrientation
        activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        val bars = WindowCompat.getInsetsController(activity.window, view)
        bars.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        bars.hide(WindowInsetsCompat.Type.statusBars())
        view.keepScreenOn = true
        onDispose {
            view.keepScreenOn = false
            bars.show(WindowInsetsCompat.Type.statusBars())
            activity.requestedOrientation = orientation
        }
    }
}

class SessionActions(
    val onBack: () -> Unit = {},
    val onRecordFrame: (String) -> Unit = {},
    val onToggleEvent: (FrameEvent) -> Unit = {},
    val onUndo: () -> Unit = {},
    val onSetGame: (GameType?) -> Unit = {},
    val onEndSession: () -> Unit = {},
    val onTakeOver: () -> Unit = {},
    val onDismissNotice: (Notice) -> Unit = {},
    val onSeeNight: () -> Unit = {},
)

/** The height of the lines along the top and foot of the board. Nothing sits on the centre line. */
private val StatusLineHeight = 52.dp

/**
 * [WindowInsets.safeDrawing] with the wider of its left and right insets on both sides. In
 * landscape the camera cutout insets one side only, which pushes back in from the edge while
 * ≡ sits hard against the curved glass on the other; the lines along the top and foot mirror it.
 */
@Composable
private fun mirroredSafeDrawing(): WindowInsets {
    val safe = WindowInsets.safeDrawing
    val density = LocalDensity.current
    val side = maxOf(safe.getLeft(density, LayoutDirection.Ltr), safe.getRight(density, LayoutDirection.Ltr))
    return safe.union(WindowInsets(left = side, right = side))
}

/** How long a notice has the foot of the board: what an undo took back, or what went wrong. */
private const val NoticeMillis = 4_000L
private const val WarningMillis = 6_000L

/**
 * The scoreboard: charcoal field, each player owns half of it, and tapping their half records a
 * rack for them. Their name carries their colour; the score is always white.
 *
 * Every other action lives on the thing it acts on (brief, "Where actions live"): the last
 * rack's Undo sits by the clock and its tags on its receipt at the foot of the board, and the
 * sheet behind ≡ holds the game and the way out. Messages take the receipt's place, never a
 * snackbar over the board.
 */
@Composable
internal fun SessionContent(
    uiState: SessionUiState,
    actions: SessionActions,
    /** Renders only: the roach pop-up as it shows mid-alarm. */
    showRoachPopup: Boolean = false,
) {
    var confirmEnd by rememberSaveable { mutableStateOf(false) }
    var sheetOpen by rememberSaveable { mutableStateOf(false) }
    var tagsOpen by rememberSaveable { mutableStateOf(false) }
    val notice = uiState.notice
    LaunchedEffect(notice?.key) {
        if (notice != null) {
            delay(if (notice.warning) WarningMillis else NoticeMillis)
            actions.onDismissNotice(notice)
        }
    }
    val me = uiState.me
    val rival = uiState.rival
    val receipt = uiState.lastFrame
    // A new last rack (from either phone), or none, closes the tags that were open on the old one.
    LaunchedEffect(receipt?.number, receipt?.winnerId, notice != null) { if (receipt == null || notice != null) tagsOpen = false }
    val defaults = rememberGameDefaults()
    val setGame = { gameType: GameType? ->
        defaults.last = gameType
        actions.onSetGame(gameType)
    }

    // Roach mode waking: a flash and border round the whole board, then the board dims under a
    // pop-up that closes by itself. Once per alarm, on both phones; never when reopening the board.
    val alarm = uiState.roachAlarm
    var alarmSeen by rememberSaveable { mutableLongStateOf(alarm ?: 0L) }
    var alarmPlaying by remember { mutableStateOf<Long?>(null) }
    var roachPopup by remember { mutableStateOf(showRoachPopup) }
    LaunchedEffect(alarm) {
        if (alarm == null || alarm <= alarmSeen) return@LaunchedEffect
        alarmSeen = alarm
        alarmPlaying = alarm
        delay(RoachFlashMillis)
        roachPopup = true
        delay(RoachPopupMillis)
        roachPopup = false
        alarmPlaying = null
    }

    Box(Modifier.fillMaxSize().background(Rivals.colors.base)) {
        val fullTime = uiState.fullTime
        if (uiState.loading || me == null || rival == null) {
            Label("Opening the scoreboard…", Modifier.align(Alignment.Center))
        } else if (fullTime != null) {
            // Final: the score stays on the dimmed board, and the panel tells the session.
            Row(Modifier.fillMaxSize().alpha(0.3f)) {
                ScoreHalf(me, Rivals.colors.you, false, {}, Modifier.weight(1f))
                ScoreHalf(rival, Rivals.colors.rival, false, {}, Modifier.weight(1f))
            }
            FullTimePanel(
                fullTime = fullTime,
                youId = me.uid,
                onDone = actions.onBack,
                onSeeNight = actions.onSeeNight,
                modifier = Modifier.align(Alignment.Center).windowInsetsPadding(WindowInsets.safeDrawing),
            )
        } else {
            // The board dims behind the sheet so it's the only thing to read.
            val dim by animateFloatAsState(if (sheetOpen) 0.3f else 1f, Motion.tween(Motion.NORMAL), label = "boardDim")
            // Dimmed hard under the roach pop-up: only the roaches stay bright.
            val roachDim by animateFloatAsState(if (roachPopup) 0.12f else 1f, Motion.tween(Motion.SLOW), label = "roachDim")
            Row(Modifier.fillMaxSize().alpha(dim * roachDim)) {
                ScoreHalf(
                    side = me,
                    color = Rivals.colors.you,
                    enabled = uiState.scoring,
                    onClick = { actions.onRecordFrame(me.uid) },
                    modifier = Modifier.weight(1f).testTag("score-${me.uid}"),
                )
                ScoreHalf(
                    side = rival,
                    color = Rivals.colors.rival,
                    enabled = uiState.scoring,
                    onClick = { actions.onRecordFrame(rival.uid) },
                    modifier = Modifier.weight(1f).testTag("score-${rival.uid}"),
                )
            }
            // Over the halves but never in the way: it's drawn, not touched.
            RoachOverlay(
                roach = uiState.roach,
                roachOnLeft = uiState.roach?.roachId != rival.uid,
                dashKey = alarmPlaying,
                modifier = Modifier.fillMaxSize().alpha(dim),
            )
            alarmPlaying?.let { key ->
                androidx.compose.runtime.key(key) {
                    RoachFlash(holdMillis = RoachFlashMillis + RoachPopupMillis - 600, modifier = Modifier.fillMaxSize())
                }
            }
            TopBar(
                uiState = uiState,
                modifier = Modifier.align(Alignment.TopCenter).alpha(roachDim),
                onBack = actions.onBack,
                onUndo = actions.onUndo,
                onMenu = { sheetOpen = true },
            )
            FootLine(
                uiState = uiState,
                tagsOpen = tagsOpen,
                onReceipt = { tagsOpen = !tagsOpen && uiState.scoring },
                modifier = Modifier.align(Alignment.BottomCenter).alpha(roachDim),
            )
            val roach = uiState.roach
            if (roachPopup && roach != null) {
                // A tap anywhere closes it early, and never records a rack on the dimmed board.
                Backdrop("roach-backdrop") { roachPopup = false }
                RoachPopup(
                    roach = roach,
                    roachSide = if (roach.roachId == me.uid) me else rival,
                    other = if (roach.roachId == me.uid) rival else me,
                    modifier = Modifier.align(Alignment.Center),
                )
            }
            if (tagsOpen && receipt != null) {
                Backdrop("tags-backdrop") { tagsOpen = false }
                TagRow(
                    receipt = receipt,
                    youId = me.uid,
                    // One tag is the usual job, so choosing it closes the row.
                    onToggle = { actions.onToggleEvent(it); tagsOpen = false },
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom))
                        .padding(bottom = StatusLineHeight + Space.s4),
                )
            }
            if (sheetOpen) {
                Backdrop("sheet-backdrop") { sheetOpen = false }
                SessionSheet(
                    uiState = uiState,
                    me = me,
                    rival = rival,
                    onTakeOver = { sheetOpen = false; actions.onTakeOver() },
                    onSetGame = setGame,
                    onEndSession = { sheetOpen = false; confirmEnd = true },
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .windowInsetsPadding(mirroredSafeDrawing().only(WindowInsetsSides.Horizontal + WindowInsetsSides.Top))
                        .padding(start = Space.s48, end = Space.s48, top = StatusLineHeight + Space.s4),
                )
            }
        }
    }

    if (confirmEnd) {
        ConfirmDialog(
            title = "End this session?",
            text = when {
                me == null || rival == null -> ""
                me.frames + rival.frames == 0 ->
                    "Nothing's been played, so this session will be deleted rather than kept in History."
                me.frames == rival.frames ->
                    "Final score: ${me.name} ${me.frames} – ${rival.frames} ${rival.name}. It's tied, so it won't count for either of you."
                else -> {
                    val leader = if (me.frames > rival.frames) me else rival
                    "Final score: ${me.name} ${me.frames} – ${rival.frames} ${rival.name}. ${leader.name} wins the session."
                }
            },
            confirmLabel = "End session",
            onConfirm = { confirmEnd = false; actions.onEndSession() },
            onDismiss = { confirmEnd = false },
        )
    }
}

/** "Roach mode activated", over the dimmed board for a couple of seconds. */
@Composable
private fun RoachPopup(roach: RoachBoard, roachSide: PlayerSide, other: PlayerSide, modifier: Modifier = Modifier) {
    val behind = other.frames - roachSide.frames
    Column(
        modifier = modifier
            .background(Rivals.colors.surface, Shapes.panel)
            .border(2.dp, Rivals.colors.roach, Shapes.panel)
            .padding(horizontal = Space.s32, vertical = Space.s24)
            .testTag("roach-popup"),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(Space.s8),
    ) {
        Text("Roach mode activated", style = Rivals.type.headline, color = Rivals.colors.roach)
        Text(
            "${roachSide.name} is $behind ${if (behind == 1) "rack" else "racks"} down. ${other.name}, it's coming.",
            style = Rivals.type.body,
            color = Rivals.colors.fg2,
        )
    }
}

/** A clear layer over the board: a tap on it closes what's open instead of recording a frame. */
@Composable
private fun Backdrop(tag: String, onClick: () -> Unit) {
    Box(
        Modifier
            .fillMaxSize()
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick,
            )
            .testTag(tag),
    )
}

/**
 * One player's half. The whole area is the tap target; inside it, their name in their colour
 * over the white score, sized to about half the height.
 */
@Composable
private fun ScoreHalf(
    side: PlayerSide,
    color: Color,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val haptics = LocalHapticFeedback.current
    // One crisp haptic per score change, so it fires when the rival's phone records the frame
    // too. Not on the first composition: reopening the board mid-session shouldn't buzz.
    var lastFrames by remember(side.uid) { mutableStateOf(side.frames) }
    LaunchedEffect(side.uid, side.frames) {
        if (side.frames != lastFrames) {
            lastFrames = side.frames
            haptics.performHapticFeedback(HapticFeedbackType.Confirm)
        }
    }
    BoxWithConstraints(
        modifier = modifier
            .fillMaxHeight()
            // Padded before the tap target, not inside it: a finger on the top or foot line or
            // swiping up out of the app from the bottom edge mustn't record a frame.
            .windowInsetsPadding(
                WindowInsets.safeDrawing.union(WindowInsets.systemGestures)
                    .only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom),
            )
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top))
            .padding(vertical = StatusLineHeight)
            .clickable(
                enabled = enabled,
                role = Role.Button,
                onClickLabel = "Record a rack for ${side.name}",
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        // Sized from the space, not the font scale: it's a scoreboard, not body text.
        val numberHeight = maxHeight * ScoreShare
        val numberSize = with(LocalDensity.current) { numberHeight.toSp() }
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(
                side.name.uppercase(),
                style = Rivals.type.label.copy(fontSize = 20.sp),
                color = color,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = Space.s16),
            )
            RollingScore(side.frames, fontSize = numberSize, emSize = numberHeight)
        }
    }
}

/** The score's share of the half's height, and its weight: big, but not a slab. */
private const val ScoreShare = 0.52f
private val ScoreWeight = FontWeight.Bold

/**
 * How much of its font size a row of Montserrat digits actually fills: the cap height from the
 * font's own metrics (0.70), with a little slack. Everything above and below that in the line
 * box is empty, which is what would otherwise push the name away from the score.
 */
private const val DigitHeight = 0.72f

/**
 * The one thing on the board that moves: the score rolls up when it goes up, down on an undo.
 *
 * The box is the height of the digits themselves rather than the font's taller line box, so
 * the name sits as close to the number as it does in the mock-ups.
 */
@Composable
private fun RollingScore(frames: Int, fontSize: TextUnit, emSize: Dp) {
    val style = Rivals.type.score.copy(fontSize = fontSize, lineHeight = fontSize, fontWeight = ScoreWeight)
    Box(
        modifier = Modifier.height(emSize * DigitHeight).clipToBounds(),
        contentAlignment = Alignment.Center,
    ) {
        AnimatedContent(
            targetState = frames,
            transitionSpec = {
                val up = targetState > initialState
                val enter = slideInVertically(Motion.tween()) { h -> if (up) h else -h } +
                    fadeIn(Motion.tween())
                val exit = slideOutVertically(Motion.tween()) { h -> if (up) -h else h } +
                    fadeOut(Motion.tween())
                enter togetherWith exit
            },
            label = "score",
            modifier = Modifier.wrapContentHeight(unbounded = true),
        ) { value ->
            Text("$value", style = style, color = Rivals.colors.fg, maxLines = 1)
        }
    }
}

/**
 * The line along the top, read from the rail: back and the game on the left, who's scoring
 * (on the watching phone) and ≡ on the right, and the session clock in the middle with Undo
 * beside it. The clock stays centred whether or not Undo is there, and Undo is kept away from back.
 */
@Composable
private fun TopBar(
    uiState: SessionUiState,
    onBack: () -> Unit,
    onUndo: () -> Unit,
    onMenu: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val undo = uiState.lastFrame?.takeIf { uiState.canUndo && uiState.scoring }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .windowInsetsPadding(mirroredSafeDrawing().only(WindowInsetsSides.Horizontal + WindowInsetsSides.Top))
            .height(StatusLineHeight)
            .padding(horizontal = Space.s4),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // The two sides share the width equally, so the clock sits on the centre of the screen.
        Row(
            modifier = Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Space.s12),
        ) {
            IconAction(R.drawable.ic_arrow_back, "Back to home", onBack)
            uiState.gameType?.let { game ->
                Text(
                    game.label.uppercase(),
                    style = Rivals.type.status,
                    color = Rivals.colors.fg2,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Row(
            modifier = Modifier.padding(horizontal = Space.s16),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Space.s8),
        ) {
            // An empty slot on the left the width of Undo keeps the clock centred.
            Spacer(Modifier.size(Space.touch))
            SessionClock(uiState.startedAt)
            if (undo != null) {
                UndoButton(undo.number, onUndo)
            } else {
                Spacer(Modifier.size(Space.touch))
            }
        }
        Row(
            modifier = Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Space.s16, Alignment.End),
        ) {
            // On the watching phone, who's scoring, in their colour.
            val scorer = uiState.scorerName?.takeIf { !uiState.scoring }
            if (scorer != null) {
                Label("$scorer scoring", color = Rivals.colors.rival, maxLines = 1, modifier = Modifier.testTag("scorer"))
            }
            IconAction(R.drawable.ic_menu, "Game menu", onMenu)
        }
    }
}

/** Takes the last frame back: one tap, unconfirmed, on both phones. */
@Composable
private fun UndoButton(frame: Int, onUndo: () -> Unit) {
    Box(
        modifier = Modifier
            .size(Space.touch)
            .clickable(role = Role.Button, onClickLabel = "Undo rack $frame", onClick = onUndo)
            .testTag("undo"),
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.size(40.dp).background(Rivals.colors.raised, CircleShape), contentAlignment = Alignment.Center) {
            Icon(
                painterResource(R.drawable.ic_undo),
                contentDescription = "Undo rack $frame",
                tint = Rivals.colors.fg,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

/**
 * The foot of the board holds one thing, centred: the last frame's receipt, or a notice in its
 * place. The unsynced cloud has a slot of its own beside it, kept whether it shows or not, so
 * nothing moves when it comes and goes.
 */
@Composable
private fun FootLine(
    uiState: SessionUiState,
    tagsOpen: Boolean,
    onReceipt: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val me = uiState.me ?: return
    val notice = uiState.notice
    val receipt = uiState.lastFrame?.takeIf { uiState.canUndo }
    val cloud by animateFloatAsState(if (uiState.pendingSync) 1f else 0f, Motion.tween(Motion.NORMAL), label = "cloud")
    Row(
        modifier = modifier
            .fillMaxWidth()
            .windowInsetsPadding(mirroredSafeDrawing().only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom))
            .height(StatusLineHeight)
            .padding(horizontal = Space.s48),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.s8, Alignment.CenterHorizontally),
    ) {
        // Matches the cloud's slot, so the receipt is centred on the screen.
        Spacer(Modifier.size(CloudSlot))
        when {
            notice != null -> NoticePill(notice, Modifier.weight(1f, fill = false))
            receipt != null -> Receipt(
                receipt = receipt,
                youId = me.uid,
                open = tagsOpen,
                enabled = uiState.scoring,
                onClick = onReceipt,
                modifier = Modifier.weight(1f, fill = false),
            )
        }
        Box(Modifier.size(CloudSlot).alpha(cloud), contentAlignment = Alignment.Center) {
            if (uiState.pendingSync) {
                Icon(
                    painterResource(R.drawable.ic_cloud_upload),
                    contentDescription = "Saved on this phone, waiting to sync",
                    tint = Rivals.colors.fg3,
                    modifier = Modifier.size(16.dp),
                )
            }
        }
    }
}

private val CloudSlot = 20.dp

/**
 * The last frame: "RACK 6 · KEVIN", the name in its winner's colour, "· THEIR PHONE" when the
 * other phone recorded it, and its tags. Amber when it looks like one frame recorded on both
 * phones. Tapping it opens the tags above it; Undo is up by the clock.
 */
@Composable
private fun Receipt(
    receipt: FrameReceipt,
    youId: String,
    open: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val double = receipt.double
    val text = buildAnnotatedString {
        fun add(part: String) = append(part.uppercase())
        if (double != null) {
            add("Racks ${double.first} & ${receipt.number}")
            add(" · ${double.secondsApart} s apart")
        } else {
            add("Rack ${receipt.number} · ")
            withStyle(SpanStyle(color = Rivals.colors.forPlayer(receipt.winnerId, youId), fontWeight = FontWeight.Bold)) {
                add(receipt.winnerName)
            }
            if (receipt.theirPhone) add(" · their phone")
            FrameEvent.entries.filter { it in receipt.events }.forEach { add(" · ${it.label}") }
        }
    }
    Box(
        modifier = modifier
            .heightIn(min = Space.touch)
            .clickable(enabled = enabled, role = Role.Button, onClickLabel = "Tag rack ${receipt.number}", onClick = onClick)
            .testTag("receipt"),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text,
            style = Rivals.type.label.copy(letterSpacing = 0.08.em),
            color = if (double != null) Rivals.colors.live else Rivals.colors.fg2,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .background(if (double != null) Rivals.colors.liveTint else Rivals.colors.raised, Shapes.pill)
                .let { if (open) it.border(2.dp, Rivals.colors.fg3, Shapes.pill) else it }
                .padding(horizontal = 14.dp, vertical = 9.dp),
        )
    }
}

/** A message in the receipt's place: white on `raised`, or amber when something went wrong. */
@Composable
private fun NoticePill(notice: Notice, modifier: Modifier = Modifier) {
    Text(
        notice.text.uppercase(),
        style = Rivals.type.label.copy(letterSpacing = 0.08.em),
        color = when {
            notice.warning -> Rivals.colors.live
            notice.roach -> Rivals.colors.roach
            else -> Rivals.colors.fg
        },
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier
            .background(
                when {
                    notice.warning -> Rivals.colors.liveTint
                    notice.roach -> Rivals.colors.roachTint
                    else -> Rivals.colors.raised
                },
                Shapes.pill,
            )
            .padding(horizontal = 14.dp, vertical = 9.dp)
            .testTag("notice"),
    )
}

/** The last frame's tags, raised above its receipt. A chosen tag wears the winner's colour. */
@Composable
private fun TagRow(
    receipt: FrameReceipt,
    youId: String,
    onToggle: (FrameEvent) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .background(Rivals.colors.surface, Shapes.panel)
            .padding(Space.s12)
            .testTag("tags"),
        horizontalArrangement = Arrangement.spacedBy(Space.s8),
    ) {
        TagChips(receipt, youId, onToggle)
    }
}

@Composable
private fun TagChips(receipt: FrameReceipt, youId: String, onToggle: (FrameEvent) -> Unit) {
    FrameEvent.entries.forEach { event ->
        ToggleChip(
            text = event.label,
            selected = event in receipt.events,
            onClick = { onToggle(event) },
            color = Rivals.colors.forPlayer(receipt.winnerId, youId),
            tint = Rivals.colors.tintForPlayer(receipt.winnerId, youId),
        )
    }
}

/**
 * Behind ≡: the game, and the way out of the session. The game changes at once, on both phones;
 * End session is still confirmed. On the watching phone ([SessionUiState.scoring] false) the game
 * can't be changed from here; instead the sheet offers to take over scoring.
 */
@Composable
private fun SessionSheet(
    uiState: SessionUiState,
    me: PlayerSide,
    rival: PlayerSide,
    onTakeOver: () -> Unit,
    onSetGame: (GameType?) -> Unit,
    onEndSession: () -> Unit,
    modifier: Modifier = Modifier,
) {
    // Held here so quick taps build on each other, not on a snapshot in flight.
    var gameType by remember { mutableStateOf(uiState.gameType) }
    LaunchedEffect(uiState.gameType) { gameType = uiState.gameType }
    val minutes = uiState.startedAt?.let { Duration.between(it, Instant.now()).toMinutes().coerceAtLeast(0) }
    Column(
        modifier = modifier
            .widthIn(max = 800.dp)
            .fillMaxWidth()
            .background(Rivals.colors.surface, Shapes.panel)
            // Taps between its controls stay on it, rather than reaching the backdrop.
            .pointerInput(Unit) { detectTapGestures() }
            .padding(horizontal = 28.dp, vertical = Space.s24)
            .testTag("session-sheet"),
        verticalArrangement = Arrangement.spacedBy(Space.s12),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.s12)) {
            Text("Session", style = Rivals.type.headline, color = Rivals.colors.fg)
            Label(
                "${me.name} ${me.frames} – ${rival.frames} ${rival.name}" + (minutes?.let { " · $it min" } ?: ""),
                maxLines = 1,
            )
        }
        val scorerName = uiState.scorerName.takeIf { !uiState.scoring }
        if (scorerName != null) {
            Text(
                "$scorerName is scoring on their phone. Take over to record racks, undo, tag and change the game here.",
                style = Rivals.type.body,
                color = Rivals.colors.fg2,
            )
            Row(
                Modifier.padding(top = Space.s4),
                horizontalArrangement = Arrangement.spacedBy(Space.s12),
            ) {
                PrimaryButton("Take over scoring", onTakeOver, Modifier.width(240.dp).testTag("take-over"))
                // As tall as the primary beside it.
                SecondaryButton("End session", onEndSession, Modifier.width(180.dp).height(52.dp))
            }
            return@Column
        }
        GamePicker(
            gameType = gameType,
            onChange = { gameType = it; onSetGame(it) },
            action = {
                Spacer(Modifier.width(Space.s24))
                SecondaryButton("End session", onEndSession, Modifier.width(180.dp).height(Space.touch))
            },
        )
    }
}

/** Time since the session started, ticking each second. Nothing until the start time is known. */
@Composable
private fun SessionClock(startedAt: Instant?) {
    if (startedAt == null) return
    val now by produceState(Instant.now(), startedAt) {
        while (true) {
            value = Instant.now()
            delay(1_000 - System.currentTimeMillis() % 1_000)
        }
    }
    Text(
        formatElapsed(Duration.between(startedAt, now).seconds),
        style = Rivals.type.number.copy(fontSize = 16.sp),
        color = Rivals.colors.fg,
        modifier = Modifier.testTag("session-clock"),
    )
}

/** `m:ss`, or `h:mm:ss` from an hour on. Negative (clock skew) reads as zero. */
internal fun formatElapsed(seconds: Long): String {
    val s = seconds.coerceAtLeast(0)
    val h = s / 3600
    val m = s % 3600 / 60
    val sec = s % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, sec) else "%d:%02d".format(m, sec)
}

/**
 * The session is over, on both phones: where and how long, who took it, what happened, and what
 * it does to the all-time score. *Done* goes Home; *See the session* opens its detail.
 */
@Composable
private fun FullTimePanel(
    fullTime: FullTime,
    youId: String,
    onDone: () -> Unit,
    onSeeNight: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val header = listOfNotNull("Final", fullTime.venue, fullTime.length?.let(::formatLength)).joinToString(" · ")
    Row(
        modifier = modifier
            .widthIn(max = 720.dp)
            .padding(horizontal = Space.s24)
            .background(Rivals.colors.surface, Shapes.panel)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 28.dp, vertical = Space.s24)
            .testTag("full-time"),
        horizontalArrangement = Arrangement.spacedBy(Space.s24),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Space.s8)) {
            Label(
                header,
                color = when (fullTime.winnerId) {
                    null -> Rivals.colors.fg3
                    else -> Rivals.colors.forPlayer(fullTime.winnerId, youId)
                },
            )
            Text(
                fullTime.headline,
                style = Rivals.type.headline.copy(fontSize = 28.sp, lineHeight = 34.sp),
                color = Rivals.colors.fg,
            )
            if (fullTime.summary.isNotEmpty()) {
                Text(fullTime.summary, style = Rivals.type.body, color = Rivals.colors.fg2)
            }
            fullTime.allTime?.let { (mine, theirs) ->
                Row(
                    Modifier.padding(top = Space.s12),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Space.s16),
                ) {
                    Label("All time")
                    Text(
                        "$mine – $theirs",
                        style = Rivals.type.number.copy(fontSize = 26.sp, lineHeight = 30.sp, fontWeight = FontWeight.Bold),
                        color = Rivals.colors.fg,
                    )
                }
            }
        }
        Column(Modifier.width(180.dp), verticalArrangement = Arrangement.spacedBy(Space.s8)) {
            PrimaryButton("Done", onDone)
            SecondaryButton("See the session", onSeeNight, Modifier.fillMaxWidth())
        }
    }
}

/** "3 h 02 m", or "42 min" under the hour. */
internal fun formatLength(length: Duration): String {
    val minutes = length.toMinutes().coerceAtLeast(0)
    return if (minutes >= 60) "%d h %02d m".format(minutes / 60, minutes % 60) else "$minutes min"
}

@Preview(widthDp = 915, heightDp = 412)
@Composable
private fun SessionContentPreview() {
    RivalsTheme {
        SessionContent(
            SessionUiState(
                loading = false,
                me = PlayerSide("a", "Kevin", frames = 4),
                rival = PlayerSide("b", "Julian", frames = 2),
                gameType = GameType.NINE_BALL,
                lastFrame = FrameReceipt(6, "a", "Kevin", theirPhone = false, events = setOf(FrameEvent.BREAK_AND_RUN)),
                canUndo = true,
                pendingSync = true,
            ),
            SessionActions(),
        )
    }
}
