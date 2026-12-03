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
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.kevinbevan.rivals.ui.theme.Motion
import com.kevinbevan.rivals.ui.theme.Rivals
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.max
import kotlin.math.sin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Roach mode on the board: a thin glowing edge round the roach's half, with roaches scuttling
 * along it, one more for every rack clawed back. Waking up ([dashKey] set), a big one dashes
 * across the board; taking the lead, they scatter. Drawn only, never touched, so every tap still
 * lands on the half beneath.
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
        delay(DashDelayMillis)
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
        initialValue = 0.65f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1400, easing = LinearEasing), RepeatMode.Reverse),
        label = "pulse",
    )
    val color = Rivals.colors.roach
    val shell = lerp(color, Color.Black, 0.3f)
    val dark = lerp(color, Color.Black, 0.65f)
    val measure = remember { PathMeasure() }

    Canvas(modifier.testTag("roach-mode")) {
        // A frame round the roach's score, clear of the centre line and the top and foot lines:
        // a crisp line with a short glow inside it, and the roaches patrolling it.
        val m = FrameMargin.toPx()
        val frame = if (roachOnLeft) Rect(m, m, size.width / 2 - m, size.height - m)
            else Rect(size.width / 2 + m, m, size.width - m, size.height - m)
        val corner = FrameCorner.toPx()
        drawFrameGlow(color, frame, corner, glow * pulse)

        val track = Path().apply { addRoundRect(RoundRect(frame, CornerRadius(corner))) }
        measure.setPath(track, false)
        val lap = measure.length
        val length = 26.dp.toPx()
        val centre = frame.center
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
                drawRoach(at + away * (flee * scatter), degrees(away), length, wiggle, shell, dark, alpha = 1f - scatter)
            } else {
                // A small sideways wobble, like they can't quite run straight.
                val normal = Offset(-tangent.y, tangent.x)
                val wobble = sin((t * 40 + i) * 2 * PI).toFloat() * 2.dp.toPx()
                drawRoach(at + normal * wobble, degrees(tangent), length, wiggle, shell, dark)
            }
        }

        // Waking up: a big one dashes along the hazard tape, from the roach's side.
        if (dash != null) {
            val big = 64.dp.toPx()
            val x = -big + (size.width + 2 * big) * dash
            val y = size.height / 2 - BannerHeight.toPx() / 2 - 22.dp.toPx() + sin(dash * 6 * PI).toFloat() * 4.dp.toPx()
            val pos = if (roachOnLeft) Offset(x, y) else Offset(size.width - x, y)
            val wiggle = sin(dash * 30 * PI).toFloat()
            drawRoach(pos, if (roachOnLeft) 0f else 180f, big, wiggle, shell, dark)
        }
    }
}

/** A 2dp rounded line round [frame], with a short glow (about 10dp) either side of it. */
private fun DrawScope.drawFrameGlow(color: Color, frame: Rect, corner: Float, alpha: Float) {
    val step = 2.dp.toPx()
    for (i in GlowSteps downTo 1) {
        val spread = i * step
        val a = alpha * 0.16f * (1f - i / (GlowSteps + 1f))
        drawRoundRect(
            color.copy(alpha = a),
            Offset(frame.left - spread / 2, frame.top - spread / 2),
            Size(frame.width + spread, frame.height + spread),
            CornerRadius(corner + spread / 2),
            style = Stroke(spread * 2),
        )
    }
    drawRoundRect(color.copy(alpha = alpha), frame.topLeft, frame.size, CornerRadius(corner), style = Stroke(step))
}

/**
 * Roach mode waking up: two quick hazard-yellow flashes over the whole board (each with a buzz),
 * then a strip of black-and-yellow hazard tape slaps across the middle, tilted, its stripes
 * marching, with [title] and [detail] on a black plate. While [showing] it stays; then it wipes
 * away the way it came.
 */
@Composable
internal fun RoachBanner(showing: Boolean, title: String, detail: String, roachOnLeft: Boolean, modifier: Modifier = Modifier) {
    val haptics = LocalHapticFeedback.current
    val flash = remember { Animatable(0f) }
    val enter = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        launch {
            repeat(2) {
                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                flash.animateTo(0.3f, tween(60))
                flash.animateTo(0f, tween(160))
            }
        }
        delay(120)
        enter.animateTo(1f, tween(EnterMillis, easing = Motion.easing))
    }
    LaunchedEffect(showing) {
        if (!showing && enter.value > 0f) enter.animateTo(0f, tween(ExitMillis, easing = FastOutLinearInEasing))
    }
    val march by rememberInfiniteTransition(label = "tape").animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(MarchMillis, easing = LinearEasing)),
        label = "march",
    )
    val hazard = Rivals.colors.hazard
    val ink = Rivals.colors.hazardInk

    BoxWithConstraints(modifier.testTag("roach-banner")) {
        Canvas(Modifier.fillMaxSize()) { if (flash.value > 0f) drawRect(hazard.copy(alpha = flash.value)) }
        if (enter.value > 0f) {
            Box(
                Modifier
                    .align(Alignment.Center)
                    // Wider than the board, so the tilted ends run off both sides.
                    .wrapContentWidth(unbounded = true)
                    .width(maxWidth * 1.25f)
                    .height(BannerHeight)
                    .graphicsLayer {
                        rotationZ = -BannerTilt
                        scaleX = enter.value
                        transformOrigin = TransformOrigin(if (roachOnLeft) 0f else 1f, 0.5f)
                    }
                    .drawBehind { drawHazardTape(hazard, ink, march) },
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    Modifier
                        .background(ink, RoundedCornerShape(6.dp))
                        .padding(horizontal = 20.dp, vertical = 7.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(1.dp),
                ) {
                    Text(
                        title.uppercase(),
                        style = Rivals.type.headline.copy(fontSize = 22.sp, lineHeight = 26.sp, letterSpacing = 0.06.em),
                        color = hazard,
                        maxLines = 1,
                    )
                    Text(
                        detail.uppercase(),
                        style = Rivals.type.label.copy(letterSpacing = 0.12.em, fontWeight = FontWeight.SemiBold),
                        color = hazard.copy(alpha = 0.75f),
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

/** Diagonal black stripes on yellow, shifted by [march] (0..1 of a stripe pair), edged in black. */
private fun DrawScope.drawHazardTape(hazard: Color, ink: Color, march: Float) {
    drawRect(hazard)
    val stripe = 20.dp.toPx()
    val period = stripe * 2
    val h = size.height
    clipRect {
        var x = -h - period + march * period
        while (x < size.width + h) {
            val p = Path().apply {
                moveTo(x, h)
                lineTo(x + h, 0f)
                lineTo(x + h + stripe, 0f)
                lineTo(x + stripe, h)
                close()
            }
            drawPath(p, ink)
            x += period
        }
    }
    val edge = 3.dp.toPx()
    drawRect(ink, Offset.Zero, Size(size.width, edge))
    drawRect(ink, Offset(0f, h - edge), Size(size.width, edge))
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

private val BannerHeight = 84.dp
private val FrameMargin = 8.dp
private val FrameCorner = 20.dp
private const val GlowSteps = 5
private const val BannerTilt = 4f
private const val LapMillis = 16_000
/** Leg beats per lap: about seven a second. */
private const val LegBeats = 110
/** The dash starts as the tape lands. */
private const val DashDelayMillis = 300L
private const val DashMillis = 1_300
private const val ScatterMillis = 900
private const val EnterMillis = 260
private const val ExitMillis = 220
private const val MarchMillis = 900

/** How long the hazard tape stays before it wipes away by itself. */
internal const val RoachBannerMillis = 2_800L

/** The wipe out, before the banner is taken off the board. */
internal const val RoachBannerExitMillis = 300L
