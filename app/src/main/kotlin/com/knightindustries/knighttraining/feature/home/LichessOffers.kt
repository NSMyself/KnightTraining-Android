package com.knightindustries.knighttraining.feature.home

import android.text.format.DateFormat
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.knightindustries.knighttraining.R
import com.knightindustries.knighttraining.core.model.LichessActivityBatch
import com.knightindustries.knighttraining.core.model.TimeControl
import com.knightindustries.knighttraining.core.model.WeekCalendar
import com.knightindustries.knighttraining.feature.plan.MinutesField
import com.knightindustries.knighttraining.ui.activityName
import com.knightindustries.knighttraining.ui.currentLocale
import com.knightindustries.knighttraining.ui.durationText
import java.time.Instant
import java.time.format.DateTimeFormatter

@Composable
private fun offerTitle(batch: LichessActivityBatch): String = when (batch.kind) {
    LichessActivityBatch.STREAK -> stringResource(R.string.lichess_streak_detected)
    LichessActivityBatch.STORM -> stringResource(R.string.lichess_storm_detected)
    LichessActivityBatch.PUZZLE -> stringResource(R.string.lichess_puzzles_detected)
    else -> when (batch.timeControlCategory) {
        TimeControl.Category.CLASSICAL -> pluralStringResource(R.plurals.lichess_classical_detected, batch.itemCount)
        TimeControl.Category.BLITZ -> pluralStringResource(R.plurals.lichess_blitz_detected, batch.itemCount)
        else -> pluralStringResource(R.plurals.lichess_rapid_detected, batch.itemCount)
    }
}

/** "4 games", "12 puzzles", "3 runs"; nothing for Streak, whose runs read like a puzzle count. */
@Composable
private fun itemCountText(batch: LichessActivityBatch): String? = when (batch.kind) {
    LichessActivityBatch.STREAK -> null
    LichessActivityBatch.STORM -> pluralStringResource(R.plurals.storm_runs, batch.itemCount, batch.itemCount)
    LichessActivityBatch.PUZZLE -> pluralStringResource(R.plurals.target_puzzles, batch.itemCount, batch.itemCount)
    else -> pluralStringResource(R.plurals.target_games, batch.itemCount, batch.itemCount)
}

/** "Today", "Yesterday", else "Tue 8 Dec": the local day the offer is dated by (iOS `dayLabel`). */
@Composable
private fun dayLabel(batch: LichessActivityBatch): String {
    val calendar = WeekCalendar.system()
    val day = calendar.localDate(batch.anchorDate)
    val today = calendar.localDate(Instant.now())
    val locale = currentLocale()
    return when (day) {
        today -> stringResource(R.string.today)
        today.minusDays(1) -> stringResource(R.string.yesterday)
        else -> remember(day, locale) { DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(locale, "EEEdMMM"), locale).format(day) }
    }
}

/** "Yesterday · 3+2 · 4 games": the day only when it isn't today, the time control for games. */
@Composable
private fun offerSubtitle(batch: LichessActivityBatch): String? {
    val isToday = WeekCalendar.system().let { it.localDate(batch.anchorDate) == it.localDate(Instant.now()) }
    val day = if (isToday) null else dayLabel(batch)
    val timeControl = if (batch.isGame) batch.timeControlLabel else null
    return listOfNotNull(day, timeControl, itemCountText(batch)).joinToString(" · ").ifEmpty { null }
}

/**
 * Home's one Lichess banner (iOS `LichessActivityBatchBanner`): one offer in detail, or "N Lichess
 * sessions detected" with Review for several. Its X declines everything it stands for.
 */
@Composable
fun LichessOfferBanner(batches: List<LichessActivityBatch>, onTrack: () -> Unit, onDismiss: () -> Unit) {
    val single = batches.singleOrNull()
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
        ListItem(
            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
            leadingContent = { Icon(Icons.Rounded.Bolt, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
            headlineContent = {
                Text(if (single != null) offerTitle(single) else pluralStringResource(R.plurals.lichess_sessions_detected, batches.size, batches.size))
            },
            supportingContent = single?.let { batch -> offerSubtitle(batch)?.let { { Text(it) } } },
            trailingContent = {
                IconButton(onClick = onDismiss) { Icon(Icons.Rounded.Close, contentDescription = stringResource(R.string.dismiss)) }
            },
        )
        TextButton(onClick = onTrack, modifier = Modifier.padding(start = 8.dp, bottom = 8.dp)) {
            Text(stringResource(if (single != null) R.string.add_to_history else R.string.lichess_review))
            Icon(Icons.AutoMirrored.Rounded.ArrowForward, contentDescription = null, modifier = Modifier.padding(start = 4.dp).size(18.dp))
        }
    }
}

/**
 * "Add future sessions automatically", in both Lichess sheets (iOS `LichessAutomaticImportToggle`):
 * the same setting as Profile's switch, not a one-time offer.
 */
@Composable
fun LichessAutomaticImportSwitch(checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    ListItem(
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        headlineContent = { Text(stringResource(R.string.lichess_auto_future)) },
        supportingContent = { Text(stringResource(R.string.lichess_auto_future_body)) },
        trailingContent = { Switch(checked = checked, onCheckedChange = null) },
        modifier = Modifier.toggleable(value = checked, role = Role.Switch, onValueChange = onCheckedChange),
    )
}

/**
 * Every pending offer, when there are several (iOS `TrackLichessActivitiesSheet`): a row each that
 * opens it for a check of its time, a dismiss per row, and "Add all" with each one's own time.
 * Closes itself once nothing is left.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TrackLichessSessionsSheet(
    batches: List<LichessActivityBatch>,
    addsAutomatically: Boolean,
    onAddsAutomatically: (Boolean) -> Unit,
    onOpen: (LichessActivityBatch) -> Unit,
    onDecline: (LichessActivityBatch) -> Unit,
    onAddAll: () -> Unit,
    onDismiss: () -> Unit,
) {
    LaunchedEffect(batches.isEmpty()) { if (batches.isEmpty()) onDismiss() }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.navigationBarsPadding().verticalScroll(rememberScrollState())) {
            Column(Modifier.padding(horizontal = 24.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(stringResource(R.string.lichess_sessions_title), style = MaterialTheme.typography.titleLarge)
                Text(stringResource(R.string.lichess_sessions_subtitle), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Spacer(Modifier.height(8.dp))
            batches.forEachIndexed { index, batch ->
                if (index > 0) HorizontalDivider(Modifier.padding(horizontal = 16.dp))
                val duration = if (batch.isStreak) null else durationText(batch.defaultDurationSeconds)
                val detail = listOfNotNull(dayLabel(batch), batch.timeControlLabel?.takeIf { batch.isGame }, itemCountText(batch), duration).joinToString(" · ")
                ListItem(
                    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                    headlineContent = { Text(offerTitle(batch)) },
                    supportingContent = { Text(detail) },
                    leadingContent = { Icon(Icons.Rounded.Bolt, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
                    trailingContent = {
                        IconButton(onClick = { onDecline(batch) }) { Icon(Icons.Rounded.Close, contentDescription = stringResource(R.string.dismiss)) }
                    },
                    modifier = Modifier.clickable { onOpen(batch) },
                )
            }
            LichessAutomaticImportSwitch(addsAutomatically, onAddsAutomatically)
            Button(onClick = onAddAll, modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(bottom = 16.dp)) {
                Text(stringResource(R.string.lichess_add_all))
            }
        }
    }
}

/**
 * Confirms an offer before it's logged: the duration is reviewable (a real estimate for puzzles,
 * absent for Streak), and Streak may add how many puzzles it solved, pre-filled from a best score
 * the new runs set.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TrackLichessSheet(
    batch: LichessActivityBatch,
    addsAutomatically: Boolean,
    onAddsAutomatically: (Boolean) -> Unit,
    onDismiss: () -> Unit,
    onAdd: (durationSeconds: Int, puzzleCount: Int?) -> Unit,
) {
    // iOS rounds down: the offer never claims a minute that wasn't played.
    val initialMinutes = if (batch.isStreak) LichessActivityBatch.DEFAULT_STREAK_MINUTES else maxOf(1, batch.totalDurationSeconds / 60)
    var minutes by rememberSaveable { mutableStateOf(initialMinutes.toString()) }
    var puzzles by rememberSaveable { mutableStateOf(batch.bestScore?.toString().orEmpty()) }
    val minuteValue = minutes.toIntOrNull()?.takeIf { it > 0 }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            Modifier.padding(horizontal = 24.dp).navigationBarsPadding().verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(stringResource(R.string.track_title), style = MaterialTheme.typography.titleLarge)
            SummaryRow(stringResource(R.string.track_activity), activityName(batch.activityTypeCode))
            batch.timeControlLabel?.takeIf { batch.isGame }?.let { SummaryRow(stringResource(R.string.track_time_control), it) }
            if (!batch.isStreak) SummaryRow(stringResource(R.string.track_quantity), batch.itemCount.toString())
            MinutesField(minutes, label = stringResource(R.string.track_duration)) { minutes = it }
            if (batch.isStreak) {
                OutlinedTextField(
                    value = puzzles,
                    onValueChange = { value -> puzzles = value.filter(Char::isDigit).take(4) },
                    label = { Text(stringResource(R.string.track_puzzles_solved)) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            LichessAutomaticImportSwitch(addsAutomatically, onAddsAutomatically)
            Button(
                onClick = { onAdd(minuteValue!! * 60, puzzles.toIntOrNull()) },
                enabled = minuteValue != null,
                modifier = Modifier.fillMaxWidth().padding(bottom = 16.dp),
            ) {
                Text(stringResource(R.string.add_to_history))
            }
        }
    }
}

@Composable
private fun SummaryRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value)
    }
}
