package com.kevinbevan.rivals.ui.session

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.kevinbevan.rivals.ui.theme.Rivals
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.max
import kotlin.math.sin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Roach mode on the board: a glow around the roach's half and roaches scuttling round the edge
 * of the screen, more of them for every rack clawed back. Waking up ([dashKey] set), a big one
 * dashes across the board; taking the lead, they scatter. Drawn only, never touched, so every
 * tap still lands on the half beneath.
 *
 * The brief's "nothing on the scoreboard moves except the score" is set aside for this, on
 * purpose: it's the one loud thing in the app.
 */
@Composable
internal fun RoachOverlay(roach: RoachBoard?, roachOnLeft: Boolean, dashKey: Long?, modifier: Modifier = Modifier) {
    val active = roach != null
    var wasActive by remember { mutableStateOf(active) }
    var count by remember { mutableIntStateOf(roach?.roaches ?: 0) }
    if (roach != null) count = roach.roaches
    val dash = remember { Animatable(1f) }
    val scatter = remember { Animatable(1f) }

    LaunchedEffect(dashKey) {
        if (dashKey == null) return@LaunchedEffect
        dash.snapTo(0f)
        dash.animateTo(1f, tween(DashMillis, easing = LinearEasing))
    }
    LaunchedEffect(active) {
        if (active == wasActive) return@LaunchedEffect
        wasActive = active
        if (!active) {
            scatter.snapTo(0f)
            scatter.animateTo(1f, tween(ScatterMillis, easing = FastOutLinearInEasing))
        }
    }

    val dashing = dash.value < 1f
    val scattering = !active && scatter.value < 1f
    if (!active && !scattering && !dashing) return
    RoachField(
        roaches = count,
        glow = if (active) 1f else 1f - scatter.value,
        scatter = if (scattering) scatter.value else 0f,
        dash = dash.value.takeIf { dashing },
        roachOnLeft = roachOnLeft,
        modifier = modifier,
    )
}

@Composable
private fun RoachField(
    roaches: Int,
    glow: Float,
    scatter: Float,
    dash: Float?,
    roachOnLeft: Boolean,
    modifier: Modifier,
) {
    val loop = rememberInfiniteTransition(label = "roaches")
    val t by loop.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(LapMillis, easing = LinearEasing)),
        label = "lap",
    )
    val pulse by loop.animateFloat(
        initialValue = 0.6f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1100, easing = LinearEasing), RepeatMode.Reverse),
        label = "pulse",
    )
    val color = Rivals.colors.roach
    val shell = lerp(color, Color.Black, 0.3f)
    val dark = lerp(color, Color.Black, 0.65f)
    val measure = remember { PathMeasure() }

    Canvas(modifier.testTag("roach-mode")) {
        // The glow: a bright edge round the roach's half, fading inward.
        val left = if (roachOnLeft) 0f else size.width / 2
        drawGlow(color, left, left + size.width / 2, glow * pulse, reach = 36.dp.toPx(), line = 2.dp.toPx())

        // The track: hugging the screen's edge.
        val edge = 10.dp.toPx()
        val track = Path().apply {
            addRoundRect(RoundRect(edge, edge, size.width - edge, size.height - edge, CornerRadius(28.dp.toPx())))
        }
        measure.setPath(track, false)
        val lap = measure.length
        val length = 30.dp.toPx()
        val centre = Offset(size.width / 2, size.height / 2)
        val flee = max(size.width, size.height) * 0.7f
        repeat(roaches) { i ->
            // Each one a little faster or slower than the next, so they bunch and spread.
            val speed = 1f + (i % 3) * 0.17f - (i % 2) * 0.09f
            val phase = ((t * speed + i / roaches.toFloat()) % 1f)
            val at = measure.getPosition(phase * lap)
            val tangent = measure.getTangent(phase * lap)
            val wiggle = sin((t * LegBeats + i * 0.37f) * 2 * PI).toFloat()
            if (scatter > 0f) {
                val away = (at - centre).let { it / max(it.getDistance(), 1f) }
                val pos = at + away * (flee * scatter)
                drawRoach(pos, degrees(away), length, wiggle, shell, dark, alpha = 1f - scatter)
            } else {
                // A small sideways wobble, like they can't quite run straight.
                val normal = Offset(-tangent.y, tangent.x)
                val wobble = sin((t * 40 + i) * 2 * PI).toFloat() * 3.dp.toPx()
                drawRoach(at + normal * wobble, degrees(tangent), length, wiggle, shell, dark)
            }
        }

        // Waking up: a big one dashes across, from the roach's side toward the rival's.
        if (dash != null) {
            val big = 72.dp.toPx()
            val x = -big + (size.width + 2 * big) * dash
            val y = size.height * 0.5f + sin(dash * 6 * PI).toFloat() * 10.dp.toPx()
            val pos = if (roachOnLeft) Offset(x, y) else Offset(size.width - x, y)
            val wiggle = sin(dash * 30 * PI).toFloat()
            drawRoach(pos, if (roachOnLeft) 0f else 180f, big, wiggle, shell, dark)
        }
    }
}

/** A bright [line] at the edge of the band from [left] to [right], fading inward over [reach]. */
private fun DrawScope.drawGlow(color: Color, left: Float, right: Float, alpha: Float, reach: Float, line: Float) {
    val bottom = size.height
    val lit = color.copy(alpha = alpha * 0.5f)
    val clear = color.copy(alpha = 0f)
    drawRect(Brush.horizontalGradient(listOf(lit, clear), left, left + reach), Offset(left, 0f), Size(reach, bottom))
    drawRect(Brush.horizontalGradient(listOf(clear, lit), right - reach, right), Offset(right - reach, 0f), Size(reach, bottom))
    drawRect(Brush.verticalGradient(listOf(lit, clear), 0f, reach), Offset(left, 0f), Size(right - left, reach))
    drawRect(Brush.verticalGradient(listOf(clear, lit), bottom - reach, bottom), Offset(left, bottom - reach), Size(right - left, reach))
    drawRect(
        color.copy(alpha = (alpha * 0.9f).coerceAtMost(1f)),
        Offset(left + line / 2, line / 2),
        Size(right - left - line, bottom - line),
        style = Stroke(line),
    )
}

/**
 * Roach mode waking up: the whole board flashes roach-brown twice and a heavy border lights
 * round all of it, holding while the pop-up shows, then easing back to the roach's half. The
 * phone buzzes with each flash. Plays once, from the moment it's composed.
 */
@Composable
internal fun RoachFlash(holdMillis: Long, modifier: Modifier = Modifier) {
    val haptics = LocalHapticFeedback.current
    val flash = remember { Animatable(0f) }
    val border = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        launch {
            border.animateTo(1f, tween(120))
            delay(holdMillis)
            border.animateTo(0f, tween(BorderFadeMillis))
        }
        repeat(FlashCount) {
            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
            flash.animateTo(0.55f, tween(110))
            flash.animateTo(0f, tween(230))
        }
    }
    val color = Rivals.colors.roach
    Canvas(modifier.testTag("roach-flash")) {
        if (flash.value > 0f) drawRect(color.copy(alpha = flash.value))
        drawGlow(color, 0f, size.width, border.value * 1.6f, reach = 64.dp.toPx(), line = 5.dp.toPx())
    }
}

private fun degrees(direction: Offset): Float =
    (atan2(direction.y, direction.x) * 180 / PI).toFloat()

/**
 * A cockroach facing along +x before rotation, [length] nose to tail: a long oval body split by
 * its wings, a dark shield and head, six legs in a tripod gait swung by [wiggle] (-1..1), and
 * long antennae.
 */
private fun DrawScope.drawRoach(
    at: Offset,
    degrees: Float,
    length: Float,
    wiggle: Float,
    body: Color,
    dark: Color,
    alpha: Float = 1f,
) {
    val l = length
    val w = l * 0.42f
    val line = l * 0.05f
    val legColor = dark.copy(alpha = alpha)
    rotate(degrees, at) {
        translate(at.x, at.y) {
            listOf(0.16f, -0.02f, -0.2f).forEachIndexed { k, x ->
                for (side in listOf(-1f, 1f)) {
                    // Tripod: front and back legs on one side move with the middle on the other.
                    val swing = wiggle * l * 0.09f * (if ((k + if (side > 0) 1 else 0) % 2 == 0) 1f else -1f)
                    val splay = (k - 1) * l * 0.14f
                    val hip = Offset(x * l, side * w * 0.3f)
                    val knee = Offset(x * l + swing + splay, side * w * 0.9f)
                    val foot = Offset(x * l + swing * 1.5f + splay * 2.2f, side * w * 1.35f)
                    drawLine(legColor, hip, knee, line, StrokeCap.Round)
                    drawLine(legColor, knee, foot, line, StrokeCap.Round)
                }
            }
            drawOval(body.copy(alpha = alpha), topLeft = Offset(-0.5f * l, -w / 2), size = Size(0.8f * l, w))
            // A sheen down each wing, so the shell reads as glossy.
            for (side in listOf(-1f, 1f)) {
                drawLine(
                    lerp(body, Color.White, 0.35f).copy(alpha = 0.6f * alpha),
                    Offset(-0.38f * l, side * w * 0.2f),
                    Offset(0.05f * l, side * w * 0.24f),
                    line * 0.8f,
                    StrokeCap.Round,
                )
            }
            drawLine(legColor, Offset(-0.47f * l, 0f), Offset(0.12f * l, 0f), line * 0.7f)
            drawOval(legColor, topLeft = Offset(0.14f * l, -w * 0.36f), size = Size(0.24f * l, w * 0.72f))
            drawCircle(legColor, radius = w * 0.2f, center = Offset(0.42f * l, 0f))
            for (side in listOf(-1f, 1f)) {
                val feeler = Path().apply {
                    moveTo(0.5f * l, side * 0.04f * l)
                    quadraticTo(0.85f * l, side * (0.1f + wiggle * 0.03f) * l, 1.15f * l, side * 0.34f * l)
                }
                drawPath(feeler, legColor, style = Stroke(line * 0.6f, cap = StrokeCap.Round))
            }
        }
    }
}

private const val LapMillis = 18_000
/** Leg beats per lap: about seven a second. */
private const val LegBeats = 120
private const val DashMillis = 1_300
private const val ScatterMillis = 900
private const val FlashCount = 2
private const val BorderFadeMillis = 700

/** The flash, before the board dims for the pop-up. */
internal const val RoachFlashMillis = 700L

/** How long the pop-up stays before it closes by itself. */
internal const val RoachPopupMillis = 2_600L
