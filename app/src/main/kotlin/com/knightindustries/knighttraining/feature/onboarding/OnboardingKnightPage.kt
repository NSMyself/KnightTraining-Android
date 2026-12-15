package com.knightindustries.knighttraining.feature.onboarding

import androidx.compose.animation.core.withInfiniteAnimationFrameNanos
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import androidx.compose.ui.unit.sp
import com.knightindustries.knighttraining.R
import com.knightindustries.knighttraining.designsystem.Palette
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random

/**
 * The knight splash (iOS `OnboardingKnightPage`): the cream knight with "Knight Training" under
 * it, one heading for TalkBack. Always drawn dark: the onboarding pins this page's theme.
 *
 * iOS hugs the knight with a navy halo and drops two soft shadows under the knight and title.
 * SwiftUI's shadows follow the image's outline and Compose's don't, so the knight's are baked
 * into `onboarding_knight.webp` (around the knight, [KNIGHT_PAD] pixels each side); the
 * title's is a text shadow.
 */
@Composable
internal fun OnboardingKnightPage(modifier: Modifier = Modifier) {
    BoxWithConstraints(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        val pageWidth = maxWidth
        val pageHeight = maxHeight
        Column(
            Modifier
                .padding(horizontal = 24.dp)
                .semantics(mergeDescendants = true) { heading() },
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            val knight = painterResource(R.drawable.onboarding_knight)
            Canvas(
                Modifier
                    .sizeIn(maxWidth = min(pageWidth * 0.86f, 380.dp), maxHeight = pageHeight * 0.65f)
                    .aspectRatio(KNIGHT_WIDTH / KNIGHT_HEIGHT),
            ) {
                // Draws past its own bounds: the halo and shadows hang outside the knight.
                val scale = size.width / KNIGHT_WIDTH
                val pad = KNIGHT_PAD * scale
                translate(-pad, -pad) {
                    with(knight) { draw(Size(size.width + 2 * pad, size.height + 2 * pad)) }
                }
            }
            val density = LocalDensity.current
            Text(
                stringResource(R.string.app_name),
                style = MaterialTheme.typography.displaySmall.copy(
                    fontSize = 34.sp,
                    fontWeight = FontWeight.Bold,
                    shadow = Shadow(
                        Palette.background.copy(alpha = 0.9f),
                        offset = with(density) { Offset(0f, 5.dp.toPx()) },
                        blurRadius = with(density) { 14.dp.toPx() },
                    ),
                ),
                color = Palette.textPrimary,
                textAlign = TextAlign.Center,
            )
        }
    }
}

/** The knight's size in `onboarding_knight.webp`, without the baked shadow's margin. */
private const val KNIGHT_WIDTH = 1086f
private const val KNIGHT_HEIGHT = 1448f
private const val KNIGHT_PAD = 180f

/** The lights' resting points, as shares of the screen's width and height. */
private val anchors = listOf(Offset(0.20f, 0.18f), Offset(0.76f, 0.49f), Offset(0.29f, 0.83f))

/** The brightest tiles, spread over the whole screen so they don't repeat with the base pattern; kept clear of the knight and title. */
private val highlightLocations = listOf(
    Offset(0.17f, 0.12f), Offset(0.72f, 0.12f), Offset(0.83f, 0.16f), Offset(0.75f, 0.20f),
    Offset(0.14f, 0.36f), Offset(0.86f, 0.44f), Offset(0.19f, 0.59f), Offset(0.84f, 0.72f),
    Offset(0.24f, 0.81f), Offset(0.16f, 0.86f), Offset(0.72f, 0.90f),
    Offset(0.06f, 0.24f), Offset(0.94f, 0.30f), Offset(0.33f, 0.06f), Offset(0.07f, 0.70f),
    Offset(0.93f, 0.60f), Offset(0.90f, 0.84f), Offset(0.38f, 0.94f),
)

/** The tiles' resting levels, an 8×8 pattern repeated over the screen. */
private val intensities = intArrayOf(
    0, 0, 1, 0, 0, 1, 2, 0,
    0, 2, 3, 2, 1, 2, 3, 1,
    1, 3, 4, 3, 2, 3, 4, 2,
    0, 2, 3, 4, 3, 4, 3, 1,
    0, 1, 2, 3, 4, 3, 4, 2,
    1, 2, 3, 4, 3, 4, 5, 3,
    0, 1, 3, 2, 2, 3, 4, 2,
    0, 0, 1, 0, 1, 1, 2, 0,
)

private const val LOOP_SECONDS = 6.0

/**
 * A tile grid lit by three pools of light that drift on a 6 s loop (iOS `OnboardingKnightField`,
 * its maths constant for constant). At most 24 frames a second, and only while [active] (the
 * knight page is current and the app in front); a pause jumps the lights ahead rather than
 * resuming, as on iOS. With [animationsOff] the lights rest on their anchors.
 *
 * The frame loop is `withInfiniteAnimationFrameNanos`, so UI tests still go idle.
 */
@Composable
internal fun OnboardingKnightField(active: Boolean, animationsOff: Boolean, modifier: Modifier = Modifier) {
    val phases = remember { List(anchors.size) { Random.nextDouble(0.0, 2 * PI) } }
    val startedAt = remember { System.nanoTime() }
    var elapsed by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(active, animationsOff) {
        if (!active || animationsOff) return@LaunchedEffect
        var lastFrame = 0L
        while (true) {
            withInfiniteAnimationFrameNanos { frame ->
                if (frame - lastFrame >= 1_000_000_000L / 24) {
                    lastFrame = frame
                    elapsed = ((System.nanoTime() - startedAt) / 1e9).toFloat()
                }
            }
        }
    }
    val palette = Palette.current
    Canvas(modifier.fillMaxSize().clearAndSetSemantics {}) {
        val centers = if (animationsOff) anchors else lightCenters(elapsed.toDouble(), phases)
        if (size.width <= 0f || size.height <= 0f) return@Canvas
        val columns = max(1, (size.width / 38.dp.toPx()).roundToInt())
        val pitch = size.width / columns
        val rows = max(1, ceil(size.height / pitch).toInt())
        val gap = pitch * 0.12f
        val radius = CornerRadius(pitch * 0.13f)
        val highlightTiles = highlightLocations.mapTo(HashSet()) { point ->
            (point.y * size.height / pitch).toInt() * columns + (point.x * columns).toInt()
        }
        val tile = Size(pitch - gap, pitch - gap)
        for (row in 0 until rows) {
            for (column in 0 until columns) {
                val x = (column + 0.5f) * pitch / size.width
                val y = (row + 0.5f) * pitch / size.height
                var activity = 0f
                for (center in centers) {
                    val dx = (x - center.x) / 0.437f
                    val dy = (y - center.y) / 0.3135f
                    // A broad core lights up adjoining squares, with a soft edge around it.
                    val falloff = ((1 - (dx * dx + dy * dy)) / 0.78f).coerceIn(0f, 1f)
                    activity = max(activity, falloff * falloff * (3 - 2 * falloff))
                }
                val level = intensities[(row % 8) * 8 + (column % 8)]
                // Dimmer toward the middle, so the knight and title stay readable as the lights cross.
                val edge = min(1f, abs(x - 0.5f) * 2)
                val visibility = 0.42f + edge * 0.46f
                val topLeft = Offset(column * pitch + gap / 2, row * pitch + gap / 2)
                drawRoundRect(palette.heatmap[min(level, 2)].copy(alpha = 0.7f), topLeft, tile, radius)
                val isHighlight = (row * columns + column) in highlightTiles
                val resting = if (isHighlight) 0.14f else 0f
                val glow = resting + activity * (1 - resting)
                val alpha = glow * visibility
                if (alpha > 0f) drawRoundRect(palette.heatmap[if (isHighlight) 5 else 4].copy(alpha = alpha), topLeft, tile, radius)
            }
        }
    }
}

private fun lightCenters(elapsed: Double, phases: List<Double>): List<Offset> {
    val angle = (elapsed % LOOP_SECONDS) / LOOP_SECONDS * 2 * PI
    return anchors.mapIndexed { index, anchor ->
        val turn = if (index % 2 == 0) angle else -angle
        val phase = phases[index]
        // The smaller bend varies the path without cancelling the main drift.
        Offset(
            (anchor.x + 0.24 * sin(turn + phase) + 0.045 * sin(2 * turn - phase)).toFloat(),
            (anchor.y + 0.17 * cos(turn + phase) + 0.035 * sin(2 * turn + phase)).toFloat(),
        )
    }
}
