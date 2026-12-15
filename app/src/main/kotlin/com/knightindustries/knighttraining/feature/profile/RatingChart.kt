package com.knightindustries.knighttraining.feature.profile

import android.provider.Settings
import android.text.format.DateFormat
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.EaseInOut
import androidx.compose.animation.core.EaseOut
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ShowChart
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.knightindustries.knighttraining.R
import com.knightindustries.knighttraining.core.model.ProgressChart
import com.knightindustries.knighttraining.designsystem.Palette
import com.knightindustries.knighttraining.ui.currentLocale
import com.knightindustries.knighttraining.ui.durationText
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import kotlin.math.roundToInt

/** One week of the Profile chart: time studied and planned, and the rating at the week's end. */
data class RatingChartPoint(val weekStart: LocalDate, val seconds: Int, val plannedSeconds: Int, val rating: Int?)

/*
 * Bands of the chart's height (iOS `EloHistoryChart`): bars rise to 90%, the rating line lives in
 * 80–92% whatever the bars do, so a week with little logged never leaves a dot floating far above
 * a bar that barely shows. Its shade runs down to 68%. One canvas; no second axis to fall out of step.
 */
private const val BAR_TOP = 0.9f
private const val RATING_BOTTOM = 0.8f
private const val RATING_TOP = 0.92f
private const val SHADE_FLOOR = 0.68f

/** One left-to-right wipe draws the whole plot, the headline numbers counting along (iOS 0fa1b2a). */
private const val REVEAL_MILLIS = 1_400
private const val REVEAL_DELAY_MILLIS = 0

/**
 * Effort and rating side by side (iOS `EloHistoryChart`, restyled after onboarding's chart on
 * 2026-12-15): the rating and this week's time as headline numbers, hours as thin bars, the rating
 * as a thick gold line over a fading shade with one dot on the latest value. Leading weeks with
 * nothing in them are trimmed. With ratings but no time ever logged or planned it's a plain rating
 * line instead (iOS `RatingOnlyChart`); with nothing at all, a note saying so.
 *
 * The reveal plays once (iOS 6a83254): not again on a later visit to Profile, nor when another
 * rating is picked. With animations removed everything shows complete.
 */
@Composable
fun RatingChart(points: List<RatingChartPoint>, modifier: Modifier = Modifier) {
    val hasEffort = points.any { it.seconds > 0 || it.plannedSeconds > 0 }
    val hasRatings = points.any { it.rating != null }
    when {
        hasEffort -> EffortAndRatingChart(points.dropWhile { it.seconds == 0 && it.plannedSeconds == 0 }, points.lastOrNull()?.seconds ?: 0, modifier)
        hasRatings -> RatingOnlyChart(points.filter { it.rating != null }, modifier)
        else -> NoData(modifier)
    }
}

@Composable
private fun NoData(modifier: Modifier) {
    Column(modifier.fillMaxWidth().padding(vertical = 24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Icon(Icons.AutoMirrored.Rounded.ShowChart, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f), modifier = Modifier.size(28.dp))
        Text(stringResource(R.string.chart_no_training), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(stringResource(R.string.chart_no_training_body), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f), textAlign = TextAlign.Center)
    }
}

/**
 * The reveal's progress (0…1) and the latest dot's ripple (0…1, after the wipe), played once per
 * [key]. The "played" flag is saveable, so it outlives a tab switch the way iOS's mounted tab does.
 */
private class ChartReveal(val wipe: Float, val ripple: Float)

@Composable
private fun rememberChartReveal(key: String): ChartReveal {
    val context = LocalContext.current
    var played by rememberSaveable(key) { mutableStateOf(false) }
    val wipe = remember(key) { Animatable(if (played) 1f else 0f) }
    val ripple = remember(key) { Animatable(if (played) 1f else 0f) }
    LaunchedEffect(key) {
        if (played) return@LaunchedEffect
        played = true
        if (Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f) {
            wipe.snapTo(1f)
            ripple.snapTo(1f)
            return@LaunchedEffect
        }
        wipe.animateTo(1f, tween(REVEAL_MILLIS, REVEAL_DELAY_MILLIS, EaseInOut))
        ripple.animateTo(1f, tween(600, easing = EaseOut))
    }
    return ChartReveal(wipe.value, ripple.value)
}

@Composable
private fun Headline(items: List<Triple<String, String, Color>>) {
    Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
        items.forEach { (label, value, color) ->
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(
                    value,
                    style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold, fontFeatureSettings = "tnum"),
                    color = color,
                    maxLines = 1,
                )
            }
        }
    }
}

/** The latest rating's dot, and once the wipe is done a ring that grows out of it and fades. */
private fun DrawScope.latestDot(color: Color, center: Offset, ripple: Float) {
    drawCircle(color, 4.dp.toPx(), center)
    if (ripple in 0.001f..0.999f) {
        drawCircle(color.copy(alpha = 0.7f * (1 - ripple)), 4.dp.toPx() * (1 + 2 * ripple), center, style = Stroke(1.5.dp.toPx()))
    }
}

/** The rating as a 3dp line over a shade fading from the line down to [floorY]. */
private fun DrawScope.ratingLine(color: Color, points: List<Offset>, floorY: Float) {
    if (points.size >= 2) {
        val line = Path().apply { moveTo(points[0].x, points[0].y); points.drop(1).forEach { lineTo(it.x, it.y) } }
        val shade = Path().apply {
            addPath(line)
            lineTo(points.last().x, floorY)
            lineTo(points.first().x, floorY)
            close()
        }
        val top = points.minOf { it.y }
        drawPath(shade, Brush.verticalGradient(listOf(color.copy(alpha = 0.16f), Color.Transparent), startY = top, endY = floorY))
        drawPath(line, color, style = Stroke(3.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

private val dashed = PathEffect.dashPathEffect(floatArrayOf(4f, 4f))

@Composable
private fun EffortAndRatingChart(points: List<RatingChartPoint>, thisWeekSeconds: Int, modifier: Modifier) {
    val palette = Palette.current
    val locale = currentLocale()
    val axis = remember(locale) { DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(locale, "MMMd"), locale) }
    val measurer = rememberTextMeasurer()
    val labelStyle = TextStyle(fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    // Actual hours only: Training History is where planned meets actual.
    val hoursMax = points.maxOf { it.seconds } / 3600f
    val rated = points.indices.filter { points[it].rating != null }
    val ratings = rated.map { points[it].rating!! }
    val low = ratings.minOrNull()
    val high = ratings.maxOrNull()
    val latest = ratings.lastOrNull()
    val labeled = ProgressChart.labeledWeeks(points.size)
    val reveal = rememberChartReveal("effort")
    val spoken = spokenSummary(points)

    fun ratingY(rating: Int): Float {
        if (low == null || high == null || high == low) return (RATING_BOTTOM + RATING_TOP) / 2
        return RATING_BOTTOM + (rating - low).toFloat() / (high - low) * (RATING_TOP - RATING_BOTTOM)
    }

    Column(modifier, verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Headline(
            listOfNotNull(
                latest?.let { Triple(stringResource(R.string.stat_rating), ProgressChart.countingRating(ratings.first(), it, reveal.wipe).toString(), palette.rating) },
                Triple(stringResource(R.string.tile_weekly_total), durationText((thisWeekSeconds * reveal.wipe).roundToInt()), palette.accentText),
            ),
        )
        Canvas(Modifier.fillMaxWidth().height(180.dp).semantics { contentDescription = spoken }) {
            val left = 32.dp.toPx()
            val right = size.width - if (latest != null) 36.dp.toPx() else 0f
            val bottom = size.height - 18.dp.toPx()
            val slot = (right - left) / points.size
            fun x(index: Int) = left + slot * index + slot / 2
            fun y(fraction: Float) = bottom * (1 - fraction)

            // Leading axis only: 0h and the tallest week, dashed in the border color.
            val ticks = if (hoursMax > 0) listOf(0f, BAR_TOP) else listOf(0f)
            ticks.forEach { tick ->
                drawLine(palette.border, Offset(left, y(tick)), Offset(right, y(tick)), 1.dp.toPx(), pathEffect = dashed)
                val label = measurer.measure(if (tick == 0f) "0h" else formatHours(hoursMax), labelStyle)
                drawText(label, topLeft = Offset(0f, y(tick) - label.size.height / 2f))
            }
            points.indices.filter { it in labeled }.forEach { index ->
                val label = measurer.measure(points[index].weekStart.format(axis), labelStyle)
                drawText(label, topLeft = Offset(x(index) - label.size.width / 2f, bottom + 4.dp.toPx()))
            }

            // The plot, wiped in from the left; the labels stay put.
            clipRect(right = left + (size.width - left) * reveal.wipe) {
                val barWidth = minOf(slot * 0.6f, 14.dp.toPx())
                points.forEachIndexed { index, point ->
                    val height = if (hoursMax > 0) bottom * (point.seconds / 3600f / hoursMax * BAR_TOP) else 0f
                    if (height > 0f) {
                        drawRoundRect(palette.accent.copy(alpha = 0.75f), Offset(x(index) - barWidth / 2, bottom - height), Size(barWidth, height), CornerRadius(3.dp.toPx()))
                    }
                }
                ratingLine(palette.rating, rated.map { Offset(x(it), y(ratingY(points[it].rating!!))) }, y(SHADE_FLOOR))
            }
            if (latest != null && reveal.wipe >= 1f) latestDot(palette.rating, Offset(x(rated.last()), y(ratingY(latest))), reveal.ripple)
            latest?.let { rating ->
                val label = measurer.measure(rating.toString(), labelStyle)
                drawText(label, topLeft = Offset(right + 6.dp.toPx(), y(ratingY(rating)) - label.size.height / 2f))
            }
        }
    }
}

/** A rating line over its own range, padded: no hours to share the chart with. */
@Composable
private fun RatingOnlyChart(points: List<RatingChartPoint>, modifier: Modifier) {
    val palette = Palette.current
    val locale = currentLocale()
    val axis = remember(locale) { DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(locale, "MMMd"), locale) }
    val measurer = rememberTextMeasurer()
    val labelStyle = TextStyle(fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    val ratings = points.map { it.rating!! }
    val pad = maxOf(20, (ratings.max() - ratings.min()) / 5)
    val low = ratings.min() - pad
    val high = ratings.max() + pad
    val labeled = ProgressChart.labeledWeeks(points.size)
    val reveal = rememberChartReveal("rating")
    val spoken = spokenSummary(points)

    Column(modifier, verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Headline(listOf(Triple(stringResource(R.string.stat_rating), ProgressChart.countingRating(ratings.first(), ratings.last(), reveal.wipe).toString(), palette.rating)))
        Canvas(Modifier.fillMaxWidth().height(180.dp).semantics { contentDescription = spoken }) {
            val left = 40.dp.toPx()
            val bottom = size.height - 18.dp.toPx()
            val slot = (size.width - left) / points.size
            fun x(index: Int) = left + slot * index + slot / 2
            fun y(rating: Int) = bottom - (rating - low).toFloat() / (high - low) * bottom
            // About three labelled ticks across the padded range.
            val step = ((high - low) / 3).coerceAtLeast(1)
            (0..3).map { low + it * step }.filter { it in low..high }.forEach { rating ->
                drawLine(palette.border, Offset(left, y(rating)), Offset(size.width, y(rating)), 1.dp.toPx(), pathEffect = dashed)
                val label = measurer.measure(rating.toString(), labelStyle)
                drawText(label, topLeft = Offset(0f, y(rating) - label.size.height / 2f))
            }
            points.indices.filter { it in labeled }.forEach { index ->
                val label = measurer.measure(points[index].weekStart.format(axis), labelStyle)
                drawText(label, topLeft = Offset(x(index) - label.size.width / 2f, bottom + 4.dp.toPx()))
            }
            clipRect(right = left + (size.width - left) * reveal.wipe) {
                ratingLine(palette.rating, points.indices.map { Offset(x(it), y(ratings[it])) }, bottom)
            }
            if (reveal.wipe >= 1f) latestDot(palette.rating, Offset(x(points.lastIndex), y(ratings.last())), reveal.ripple)
        }
    }
}

/** Every week for TalkBack: its date, time studied and rating. */
@Composable
private fun spokenSummary(points: List<RatingChartPoint>): String {
    val formatter = DateTimeFormatter.ofLocalizedDate(FormatStyle.SHORT).withLocale(currentLocale())
    val durations = points.map { durationText(it.seconds) }
    return points.mapIndexed { index, point ->
        listOfNotNull(point.weekStart.format(formatter), durations[index], point.rating?.toString()).joinToString(", ")
    }.joinToString("; ")
}

/** "3h", "1.5h": whole hours plain, else one decimal (iOS `formattedHours`). */
private fun formatHours(hours: Float): String =
    if (hours % 1f == 0f) "${hours.roundToInt()}h" else String.format(java.util.Locale.ROOT, "%.1fh", hours)
