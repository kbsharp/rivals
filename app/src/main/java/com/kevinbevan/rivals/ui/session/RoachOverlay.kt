package com.kevinbevan.rivals.ui.session

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.LinearEasing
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
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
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
 * Roach mode on the board: the roach's whole half edged in hazard tape (the activation banner's
 * stripes, as a thin band at the screen's edge and the centre line), with roaches scuttling
 * along its inside edge, one more for every rack clawed back. Waking up ([dashKey] set), a big one dashes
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
    val hazard = Rivals.colors.hazard
    val ink = Rivals.colors.hazardInk
    val color = Rivals.colors.roach
    val shell = lerp(color, Color.Black, 0.3f)
    val dark = lerp(color, Color.Black, 0.65f)
    val measure = remember { PathMeasure() }

    Canvas(modifier.testTag("roach-mode")) {
        // The roach's whole half, taped off at its very edge. Still: only the roaches move.
        val half = if (roachOnLeft) Rect(0f, 0f, size.width / 2, size.height)
            else Rect(size.width / 2, 0f, size.width, size.height)
        val band = BorderBand.toPx()
        drawHazardBorder(half, band, hazard, ink, glow)

        // The roaches crawl along the tape's inside edge.
        val inside = half.deflate(band)
        val track = Path().apply { addRoundRect(RoundRect(inside, CornerRadius(band))) }
        measure.setPath(track, false)
        val lap = measure.length
        val length = 26.dp.toPx()
        val centre = half.center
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

/**
 * Hazard tape [band] wide round the inside of [area]: the banner's yellow, its 45° black stripes
 * and its black edge (on the inner side here), scaled down to a border.
 */
private fun DrawScope.drawHazardBorder(area: Rect, band: Float, hazard: Color, ink: Color, alpha: Float) {
    val ring = Path().apply {
        fillType = PathFillType.EvenOdd
        addRect(area)
        addRect(area.deflate(band))
    }
    clipPath(ring) {
        drawRect(hazard.copy(alpha = alpha), area.topLeft, area.size)
        drawHazardStripes(area, BorderStripe.toPx(), march = 0f, ink.copy(alpha = alpha))
    }
    val edge = 1.5.dp.toPx()
    drawRect(ink.copy(alpha = alpha), area.deflate(band).topLeft, area.deflate(band).size, style = Stroke(edge))
}

/** 45° stripes [stripe] wide (and as far apart) across [area], shifted by [march] (0..1 of a pair). */
private fun DrawScope.drawHazardStripes(area: Rect, stripe: Float, march: Float, ink: Color) {
    val period = stripe * 2
    val h = area.height
    var x = area.left - h - period + march * period
    while (x < area.right) {
        val p = Path().apply {
            moveTo(x, area.bottom)
            lineTo(x + h, area.top)
            lineTo(x + h + stripe, area.top)
            lineTo(x + stripe, area.bottom)
            close()
        }
        drawPath(p, ink)
        x += period
    }
}

/**
 * Roach mode waking up: two quick white flashes over the whole board (each with a buzz),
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
                flash.animateTo(0.22f, tween(60))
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
    // White, not yellow: yellow over the dark board reads as a muddy olive; yellow is the tape's.
    val light = Rivals.colors.fg

    BoxWithConstraints(modifier.testTag("roach-banner")) {
        Canvas(Modifier.fillMaxSize()) { if (flash.value > 0f) drawRect(light.copy(alpha = flash.value)) }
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

/** The banner's tape: 45° black stripes on yellow, marching by [march], edged in black. */
private fun DrawScope.drawHazardTape(hazard: Color, ink: Color, march: Float) {
    drawRect(hazard)
    clipRect { drawHazardStripes(Rect(Offset.Zero, size), BannerStripe.toPx(), march, ink) }
    val edge = 3.dp.toPx()
    drawRect(ink, Offset.Zero, Size(size.width, edge))
    drawRect(ink, Offset(0f, size.height - edge), Size(size.width, edge))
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
/** The tape: 20dp stripes on the 84dp banner; the border is the same tape at about half scale. */
private val BannerStripe = 20.dp
private val BorderBand = 8.dp
private val BorderStripe = 10.dp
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
