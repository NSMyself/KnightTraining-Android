package com.knightindustries.knighttraining.feature.onboarding

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.EaseInOut
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.MenuBook
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.School
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.fastForEachIndexed
import com.knightindustries.knighttraining.R
import com.knightindustries.knighttraining.core.model.ActivityType
import com.knightindustries.knighttraining.core.model.DailyTrainingIntensity
import com.knightindustries.knighttraining.core.model.ResourceKind
import com.knightindustries.knighttraining.core.model.TargetType
import com.knightindustries.knighttraining.core.model.WeeklyGoal
import com.knightindustries.knighttraining.designsystem.Palette
import com.knightindustries.knighttraining.feature.history.color
import com.knightindustries.knighttraining.feature.home.GoalRow
import com.knightindustries.knighttraining.ui.activityName
import com.knightindustries.knighttraining.ui.durationText
import com.knightindustries.knighttraining.ui.kindIcon
import com.knightindustries.knighttraining.ui.kindNameRes
import java.time.LocalDate
import java.time.format.TextStyle as DateTextStyle
import java.util.UUID
import kotlin.math.roundToInt

/*
 * The onboarding's illustrations (iOS `OnboardingExamples.swift` and the examples inside
 * `OnboardingScreen.swift`): pictures of the app made of live views with made-up data, hidden
 * from TalkBack by the card that holds them.
 */

/** Minutes trained per day, oldest first (iOS `OnboardingActivityExample.minutes`); the welcome collage shows the last 45. */
private val exampleMinutes = listOf(
    0, 0, 20, 0, 0, 35, 40, 0, 60,
    0, 25, 0, 0, 20, 0, 35, 50, 0,
    0, 0, 0, 30, 45, 70, 0, 30, 80,
    15, 0, 40, 0, 35, 0, 60, 75, 0,
    0, 35, 0, 45, 60, 90, 0, 0, 130,
    0, 0, 60, 0, 35, 0, 120, 55, 190,
    30, 55, 0, 70, 0, 40, 0, 90, 45,
)

/** iOS's `headline` and friends, in the system font (iOS draws them rounded). */
internal object OnboardingType {
    val headline @Composable get() = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold)
    val footnote @Composable get() = MaterialTheme.typography.bodySmall.copy(fontSize = 13.sp)
    val caption @Composable get() = MaterialTheme.typography.bodySmall
    val subheadline @Composable get() = MaterialTheme.typography.bodyMedium.copy(fontSize = 15.sp)
}

/**
 * The welcome page's collage: three tilted cards (this week's plan, time this week, the activity
 * grid) on a soft accent glow. Decorative, and drawn at the default text size whatever the
 * system's, like iOS pins it to `.large`; the page's own text still scales.
 */
@Composable
internal fun WelcomeIllustration(modifier: Modifier = Modifier) {
    val dark = Palette.current.isDark
    val density = LocalDensity.current
    CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale = 1f)) {
        BoxWithConstraints(modifier.fillMaxWidth().aspectRatio(1.06f).clearAndSetSemantics {}) {
            val glow = Palette.accent.copy(alpha = if (dark) 0.30f else 0.16f)
            Canvas(Modifier.fillMaxSize()) {
                drawRect(Brush.radialGradient(listOf(glow, Color.Transparent), center = center, radius = size.minDimension * 0.5f))
            }
            val width = maxWidth
            val shadow = if (dark) Palette.background.copy(alpha = 0.65f) else Palette.textPrimary.copy(alpha = 0.18f)
            // Each card: its width as a share of the collage's, its tilt, and its center.
            val cards = listOf(
                CollageCard(0.64f, -6f, 0.55f, 0.34f),
                CollageCard(0.45f, 7f, 0.23f, 0.74f),
                CollageCard(0.47f, -6f, 0.76f, 0.76f),
            )
            Layout(
                content = {
                    WelcomeCard(width * cards[0].width, cards[0].degrees, shadow) { PlanExample(compact = true) }
                    WelcomeCard(width * cards[1].width, cards[1].degrees, shadow) { WelcomeTimeExample() }
                    WelcomeCard(width * cards[2].width, cards[2].degrees, shadow) { WelcomeActivityExample() }
                },
                modifier = Modifier.fillMaxSize(),
            ) { measurables, constraints ->
                val placeables = measurables.map { it.measure(constraints.copy(minWidth = 0, minHeight = 0)) }
                layout(constraints.maxWidth, constraints.maxHeight) {
                    placeables.fastForEachIndexed { index, placeable ->
                        val card = cards[index]
                        placeable.place(
                            (constraints.maxWidth * card.x - placeable.width / 2f).roundToInt(),
                            (constraints.maxHeight * card.y - placeable.height / 2f).roundToInt(),
                        )
                    }
                }
            }
        }
    }
}

private class CollageCard(val width: Float, val degrees: Float, val x: Float, val y: Float)

@Composable
private fun WelcomeCard(width: Dp, degrees: Float, shadow: Color, content: @Composable () -> Unit) {
    val shape = RoundedCornerShape(20.dp)
    Box(
        Modifier
            .graphicsLayer { rotationZ = degrees }
            .width(width)
            .shadow(12.dp, shape, ambientColor = shadow, spotColor = shadow)
            .background(Brush.verticalGradient(listOf(Palette.surfaceRaised, Palette.surface)), shape)
            .border(1.dp, Palette.border, shape)
            .padding(12.dp),
    ) { content() }
}

@Composable
private fun WelcomeTimeExample() {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Icon(Icons.Rounded.Timer, contentDescription = null, tint = Palette.accentText, modifier = Modifier.size(22.dp))
        Text(stringResource(R.string.tile_weekly_total), style = OnboardingType.footnote, color = Palette.textSecondary)
        val style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold, color = Palette.textPrimary)
        BasicText(
            durationText(16_320),
            style = style,
            maxLines = 1,
            autoSize = TextAutoSize.StepBased(minFontSize = style.fontSize * 0.65f, maxFontSize = style.fontSize),
        )
    }
}

@Composable
private fun WelcomeActivityExample() {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.onboarding_your_activity), style = OnboardingType.subheadline, fontWeight = FontWeight.SemiBold, color = Palette.textPrimary)
        ActivityGridExample(exampleMinutes.takeLast(45), spacing = 2.dp)
    }
}

/** Nine days to a row, each cell the day's heatmap step (iOS `MonthlyActivityCell`). */
@Composable
private fun ActivityGridExample(minutes: List<Int>, spacing: Dp) {
    val palette = Palette.current
    val outline = Palette.textPrimary.copy(alpha = 0.1f)
    val rows = (minutes.size + 8) / 9
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val cell = (maxWidth - spacing * 8) / 9
        Canvas(Modifier.fillMaxWidth().height(cell * rows + spacing * (rows - 1))) {
            val side = cell.toPx()
            val gap = spacing.toPx()
            val radius = CornerRadius(side * 0.15f)
            minutes.forEachIndexed { index, value ->
                val topLeft = Offset((index % 9) * (side + gap), (index / 9) * (side + gap))
                drawRoundRect(DailyTrainingIntensity.ofMinutes(value).color(palette), topLeft, Size(side, side), radius)
                val inset = 0.25.dp.toPx()
                drawRoundRect(
                    outline, topLeft + Offset(inset, inset), Size(side - 2 * inset, side - 2 * inset), radius,
                    style = Stroke(0.5.dp.toPx()),
                )
            }
        }
    }
}

/**
 * This week's plan: puzzles at 40%, endgames at 65% with its book, openings done. [compact] is
 * the welcome collage's version, percentages only.
 */
@Composable
internal fun PlanExample(compact: Boolean = false) {
    Column(verticalArrangement = Arrangement.spacedBy(if (compact) 8.dp else 24.dp)) {
        Text(stringResource(R.string.onboarding_this_weeks_plan), style = OnboardingType.headline, color = Palette.textPrimary)
        GoalExample(ActivityType.PUZZLES, 0.4f) {
            Text(
                if (compact) stringResource(R.string.progress_percent, 40)
                else stringResource(R.string.onboarding_goal_amount, "20", pluralStringResource(R.plurals.target_puzzles, 50, 50)),
            )
        }
        // The book sits close under its goal's bar, so it reads as part of that goal.
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            GoalExample(ActivityType.ENDGAMES, 0.65f) {
                Text(
                    if (compact) stringResource(R.string.progress_percent, 65)
                    else stringResource(R.string.onboarding_goal_amount, "65", stringResource(R.string.duration_minutes, 100)),
                )
            }
            if (!compact) ResourceLabel(Icons.AutoMirrored.Rounded.MenuBook, SILMAN)
        }
        GoalExample(ActivityType.OPENINGS, 1f, Palette.success) {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                if (!compact) Text(stringResource(R.string.onboarding_goal_amount, "30", stringResource(R.string.duration_minutes, 30)))
                Icon(Icons.Rounded.Check, contentDescription = null, modifier = Modifier.size(14.dp))
            }
        }
    }
}

@Composable
private fun GoalExample(activityCode: String, progress: Float, color: Color = Palette.accent, trailing: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            val style = OnboardingType.footnote.copy(fontWeight = FontWeight.SemiBold)
            Text(activityName(activityCode), style = style, color = Palette.textPrimary, modifier = Modifier.weight(1f))
            CompositionLocalProvider(
                androidx.compose.material3.LocalContentColor provides if (progress >= 1f) Palette.success else Palette.textSecondary,
                androidx.compose.material3.LocalTextStyle provides style,
            ) { trailing() }
        }
        ExampleBar(progress, color)
    }
}

/** iOS's `ProgressBar` on a raised track, standing still: these are pictures, not live values. */
@Composable
private fun ExampleBar(progress: Float, color: Color) {
    Box(Modifier.fillMaxWidth().height(8.dp).clip(CircleShape).background(Palette.surfaceRaised)) {
        Box(Modifier.fillMaxWidth(progress).height(8.dp).clip(CircleShape).background(color))
    }
}

@Composable
private fun ResourceLabel(icon: androidx.compose.ui.graphics.vector.ImageVector, title: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, contentDescription = null, tint = Palette.textSecondary, modifier = Modifier.size(14.dp))
        Text(title, style = OnboardingType.caption, color = Palette.textSecondary, maxLines = 1)
    }
}

private const val SILMAN = "Silman’s Complete Endgame Course"

/** A small library: a book being studied, a course up next, a finished video (iOS `OnboardingLibraryExample`). */
@Composable
internal fun LibraryExample() {
    Column(verticalArrangement = Arrangement.spacedBy(18.dp)) {
        Text(stringResource(R.string.onboarding_your_library), style = OnboardingType.headline, color = Palette.textPrimary)
        LibraryRow(ResourceKind.BOOK, SILMAN, 0.65f, stringResource(R.string.onboarding_studying_now))
        LibraryRow(ResourceKind.COURSE, "ChessMood · In GM Avetik’s Mind", 0f, stringResource(R.string.onboarding_up_next))
        LibraryRow(ResourceKind.VIDEO, stringResource(R.string.onboarding_rook_endgames), 1f, tag = null)
    }
}

@Composable
private fun LibraryRow(kind: String, title: String, progress: Float, tag: String?) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(
            Modifier.size(40.dp).background(Palette.surfaceRaised, RoundedCornerShape(10.dp)),
            contentAlignment = Alignment.Center,
        ) { Icon(kindIcon(kind), contentDescription = null, tint = Palette.accentText, modifier = Modifier.size(22.dp)) }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(title, style = OnboardingType.subheadline, fontWeight = FontWeight.SemiBold, color = Palette.textPrimary, maxLines = 2)
            val meta = OnboardingType.caption.copy(fontWeight = FontWeight.Medium, color = Palette.textSecondary)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(kindNameRes(kind)), style = meta)
                if (tag != null) {
                    Text(
                        tag,
                        style = meta.copy(color = Palette.accentText),
                        maxLines = 1,
                        modifier = Modifier
                            .background(Palette.accent.copy(alpha = 0.18f), CircleShape)
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
                Box(Modifier.weight(1f))
                if (progress >= 1f) {
                    Icon(Icons.Rounded.Check, contentDescription = null, tint = Palette.success, modifier = Modifier.size(14.dp))
                } else {
                    Text(stringResource(R.string.progress_percent, (progress * 100).roundToInt()), style = meta)
                }
            }
            ExampleBar(progress, if (progress >= 1f) Palette.success else Palette.accent)
        }
    }
}

/**
 * The week the user is about to build, drawn with Home's own goal rows (iOS
 * `OnboardingFirstWeekExample`, `UpcomingTaskView`). The openings goal is linked to a study.
 * Home's rows carry their own 16dp inset, so the card around this one pads less.
 */
@Composable
internal fun FirstWeekExample() {
    val planId = remember { UUID.randomUUID() }
    fun goal(code: String, type: TargetType, target: Int, current: Int) = WeeklyGoal(
        weeklyPlanId = planId,
        activityType = ActivityType(UUID.nameUUIDFromBytes(code.toByteArray()), code),
        targetType = type,
        targetValue = target,
        currentValue = current,
    )
    val puzzles = remember { goal(ActivityType.PUZZLES, TargetType.COUNT, 50, 20) }
    val openings = remember { goal(ActivityType.OPENINGS, TargetType.DURATION, 90 * 60, 45 * 60) }
    val endgames = remember { goal(ActivityType.ENDGAMES, TargetType.DURATION, 60 * 60, 0) }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            stringResource(R.string.onboarding_this_weeks_plan),
            style = OnboardingType.headline,
            color = Palette.textPrimary,
            modifier = Modifier.padding(horizontal = 16.dp),
        )
        GoalRow(puzzles, onOpen = {}, onStart = {}, onAddMore = {}, interactive = false)
        Column {
            GoalRow(openings, onOpen = {}, onStart = {}, onAddMore = {}, interactive = false)
            Box(Modifier.padding(horizontal = 16.dp)) { ResourceLabel(Icons.Rounded.School, "Evans Gambit") }
        }
        GoalRow(endgames, onOpen = {}, onStart = {}, onAddMore = {}, interactive = false)
    }
}

private val exampleRatings = listOf(1410, 1455, 1435, 1525, 1490, 1565, 1550, 1600, 1540, 1650)
private val exampleHours = listOf(2.5, 3.0, 2.0, 4.0, 3.5, 4.5, 3.0, 5.0, 4.0, 5.5)
private const val RATING_FLOOR = 1360f
private const val HOURS_BAND_BOTTOM = 1180f
private const val HOURS_BAND_TOP = 1320f
private const val RATING_TOP = 1680f
private const val RATING_COUNT_START = 1400f
private val monthStarts = listOf(0, 30, 61)
private val chartStart: LocalDate = LocalDate.of(2026, 9, 1)

/**
 * The rating as a gold line over an area, the hours of each week as bars in their own band
 * beneath it on the same scale (iOS `OnboardingRatingExample`, Profile's chart's arrangement).
 * Each time [isVisible] turns true it draws itself left to right over 1.4 s, after 0.3 s so the
 * page has slid in, while the rating counts up from 1400 and the hours from zero. With
 * animations off it's shown complete.
 */
@Composable
internal fun RatingExample(isVisible: Boolean, animationsOff: Boolean) {
    val reveal = remember { Animatable(0f) }
    LaunchedEffect(isVisible, animationsOff) {
        when {
            // Reset off screen so it draws again when the page comes back.
            !isVisible -> reveal.snapTo(0f)
            animationsOff -> reveal.snapTo(1f)
            else -> reveal.animateTo(1f, tween(durationMillis = 1_400, delayMillis = 300, easing = EaseInOut))
        }
    }
    val progress = reveal.value
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
            val rating = RATING_COUNT_START + (exampleRatings.last() - RATING_COUNT_START) * progress
            ChartStat(stringResource(R.string.onboarding_rapid_rating), rating.roundToInt().toString(), Palette.rating, Modifier.weight(1f, fill = false))
            val minutes = (exampleHours.last() * 60 * progress).roundToInt()
            ChartStat(stringResource(R.string.tile_weekly_total), durationText(minutes * 60), Palette.accentText, Modifier.weight(1f, fill = false))
        }
        RatingChart(progress)
    }
}

@Composable
private fun ChartStat(label: String, value: String, color: Color, modifier: Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(label, style = OnboardingType.subheadline, color = Palette.textSecondary)
        val style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.Bold, color = color, fontFeatureSettings = "tnum")
        BasicText(value, style = style, maxLines = 1, autoSize = TextAutoSize.StepBased(minFontSize = style.fontSize * 0.7f, maxFontSize = style.fontSize))
    }
}

@Composable
private fun RatingChart(reveal: Float) {
    val measurer = rememberTextMeasurer()
    val locale = LocalConfiguration.current.locales[0]
    val labelStyle = OnboardingType.caption.copy(color = Palette.textSecondary)
    val months = remember(locale) { monthStarts.map { chartStart.plusDays(it.toLong()).month.getDisplayName(DateTextStyle.SHORT, locale) } }
    val bar = Palette.accent.copy(alpha = 0.75f)
    val gold = Palette.rating
    val grid = Palette.border
    Canvas(Modifier.fillMaxWidth().height(200.dp)) {
        val labels = months.map { measurer.measure(it, labelStyle) }
        val labelHeight = labels.maxOf { it.size.height } + 6.dp.toPx()
        val plotHeight = size.height - labelHeight
        val barWidth = 12.dp.toPx()
        // The first and last bars sit whole inside the plot, as Swift Charts pads them.
        val left = barWidth / 2
        val right = size.width - barWidth / 2
        val lastDay = (exampleRatings.size - 1) * 9f
        fun x(day: Float) = left + (right - left) * day / lastDay
        fun y(rating: Float) = plotHeight * (RATING_TOP - rating) / (RATING_TOP - HOURS_BAND_BOTTOM)

        val dash = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 4.dp.toPx()))
        listOf(1400f, 1500f, 1600f).forEach { value ->
            drawLine(grid, Offset(0f, y(value)), Offset(size.width, y(value)), strokeWidth = 1.dp.toPx(), pathEffect = dash)
        }
        months.indices.forEach { index ->
            val label = labels[index]
            val at = x(monthStarts[index].toFloat()).coerceAtMost(size.width - label.size.width)
            drawText(label, topLeft = Offset(at, plotHeight + 6.dp.toPx()))
        }

        // The plot wipes in from the leading edge; the labels and grid stay.
        clipRect(right = size.width * reveal) {
            val maxHours = exampleHours.max()
            exampleHours.forEachIndexed { index, hours ->
                val top = y(HOURS_BAND_BOTTOM + (hours / maxHours).toFloat() * (HOURS_BAND_TOP - HOURS_BAND_BOTTOM))
                drawRoundRect(
                    bar, Offset(x(index * 9f) - barWidth / 2, top), Size(barWidth, y(HOURS_BAND_BOTTOM) - top), CornerRadius(3.dp.toPx()),
                )
            }
            val line = Path()
            exampleRatings.forEachIndexed { index, rating ->
                if (index == 0) line.moveTo(x(0f), y(rating.toFloat())) else line.lineTo(x(index * 9f), y(rating.toFloat()))
            }
            val area = Path().apply {
                addPath(line)
                lineTo(x(lastDay), y(RATING_FLOOR))
                lineTo(x(0f), y(RATING_FLOOR))
                close()
            }
            val top = y(exampleRatings.max().toFloat())
            drawPath(area, Brush.verticalGradient(listOf(gold.copy(alpha = 0.16f), Color.Transparent), startY = top, endY = y(RATING_FLOOR)))
            drawPath(line, gold, style = Stroke(3.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
    }
}
