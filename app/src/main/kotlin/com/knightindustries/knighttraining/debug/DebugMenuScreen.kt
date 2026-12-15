package com.knightindustries.knighttraining.debug

import com.knightindustries.knighttraining.core.store.pendingLichessActivityBatches
import com.knightindustries.knighttraining.core.store.removeSampleLichessActivity
import com.knightindustries.knighttraining.core.store.seedSampleLichessActivity
import android.app.Application
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LargeTopAppBar
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import com.knightindustries.knighttraining.AppContainer
import com.knightindustries.knighttraining.BuildConfig
import com.knightindustries.knighttraining.coach.WeeklyTipService
import com.knightindustries.knighttraining.core.coach.LichessPuzzleWeakness
import com.knightindustries.knighttraining.core.coach.WeeklyTipCoach
import com.knightindustries.knighttraining.core.model.ReviewState
import com.knightindustries.knighttraining.core.model.StretchGoalNudgePolicy
import com.knightindustries.knighttraining.core.model.TrainingReminderPolicy
import com.knightindustries.knighttraining.core.model.WeekCalendar
import com.knightindustries.knighttraining.core.model.WeeklyPlan
import com.knightindustries.knighttraining.core.store.WeeklyPlanCompleted
import com.knightindustries.knighttraining.core.store.debugCompleteGoals
import com.knightindustries.knighttraining.core.store.debugSeedPlan
import com.knightindustries.knighttraining.core.store.debugSeedRapidRatings
import com.knightindustries.knighttraining.core.store.debugSeedReviewWeek
import com.knightindustries.knighttraining.core.store.debugSeedReviewedWeeks
import com.knightindustries.knighttraining.core.store.debugSeedStudyLogs
import com.knightindustries.knighttraining.core.store.deleteActivities
import com.knightindustries.knighttraining.core.store.weeklySurface
import com.knightindustries.knighttraining.data.InstallIdentity
import com.knightindustries.knighttraining.feature.celebration.WeekCompleteDialog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.UUID
import kotlin.math.sqrt
import kotlin.time.DurationUnit

/**
 * The debug menu (iOS `DebugMenuSheet`): feature flags, seeders, week-rollover and reminder
 * tools, the coach on demand, and "Send diagnostics". Debug builds only ([BuildEnvironment]), opened
 * by shaking the phone as on iOS, or from Profile.
 *
 * Developer-facing, so its text is English and lives here rather than in `strings.xml`, as iOS's
 * debug menu isn't translated either.
 *
 * Not ported: Bugsnag's test error and crash (no crash reporter on Android yet), iOS's one-off
 * catalog-link repair (a bug Android never had), and expiring Lichess's `study:read` scope (Android
 * keeps no granted scopes to expire).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DebugMenuScreen(onBack: () -> Unit, onOpenWeeklyReview: (UUID) -> Unit, onOpenPlanThisWeek: () -> Unit) {
    val context = LocalContext.current
    val container = AppContainer.from(context.applicationContext as Application)
    val scope = rememberCoroutineScope()
    val flags by container.featureFlags.changes.collectAsState()

    var busy by remember { mutableStateOf<String?>(null) }
    var message by remember { mutableStateOf<Pair<String, String>?>(null) }
    var confirm by remember { mutableStateOf<Triple<String, String, suspend () -> String>?>(null) }
    var celebrating by remember { mutableStateOf(false) }
    var rollover by remember { mutableStateOf<String?>(null) }
    var reminders by remember { mutableStateOf<String?>(null) }
    var note by rememberSaveable { mutableStateOf("") }

    /** Runs [work] with [label] as the busy row, then shows what it returned (or its error) under [title]. */
    fun run(label: String, title: String, work: suspend () -> String) {
        if (busy != null) return
        busy = label
        scope.launch {
            val text = try {
                work()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                failure.message ?: failure::class.simpleName.orEmpty()
            }
            busy = null
            message = title to text
        }
    }

    suspend fun readRollover() {
        val firstLaunch = container.preferences.firstLaunch()
        val calendar = WeekCalendar.system()
        val now = Instant.now()
        val plain = calendar.weekStart(now)
        val effective = WeeklyPlan.effectiveWeekStart(now, firstLaunch, calendar)
        rollover = "First launch: ${firstLaunch.local()}\nPlain week start: $plain\nEffective week start: $effective" +
            if (effective != plain) "\nExtended: the first week runs into this one." else ""
    }

    suspend fun readReminders() {
        val calendar = WeekCalendar.system()
        val now = Instant.now()
        val schedule = container.preferences.reminderSchedule.first()
        val surface = container.store.weeklySurface(now, container.preferences.firstLaunch(), calendar)
        val plan = surface.plan
        val decision = TrainingReminderPolicy.decide(plan != null, plan?.goalCount ?: 0, plan?.completedGoalCount ?: 0, surface.trainedToday, now, calendar)
        val next = schedule.upcomingOccurrences(now, 1, calendar).firstOrNull()
        reminders = listOf(
            "Reminders: " + if (schedule.isEnabled) "on" else "off",
            "Days: " + schedule.weekdays.sorted().joinToString { it.name.take(3) } + " at %02d:%02d".format(schedule.hour, schedule.minute),
            "Notifications allowed: " + NotificationManagerCompat.from(context).areNotificationsEnabled(),
            "Next behind-pace check: " + (next?.local() ?: "none"),
            "If it fired now: $decision",
            "Add-more nudge: " + StretchGoalNudgePolicy.decide(plan, now, calendar),
        ).joinToString("\n")
    }

    LaunchedEffect(Unit) {
        readRollover()
        readReminders()
    }

    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    Scaffold(
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = {
            LargeTopAppBar(
                title = { Text("Debug menu") },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back") } },
                scrollBehavior = scrollBehavior,
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
            )
        },
        containerColor = MaterialTheme.colorScheme.background,
    ) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding), contentPadding = PaddingValues(bottom = 32.dp)) {
            item {
                Text(
                    "Shake the phone anytime to reopen this.",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
            }
            section("This install")
            item {
                Row("Install ID", InstallIdentity.short(context) + " · tap to copy") {
                    val clipboard = context.getSystemService(ClipboardManager::class.java)
                    clipboard.setPrimaryClip(ClipData.newPlainText("Install ID", InstallIdentity.current(context)))
                }
            }
            item { Row("Build", "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}) · ${BuildEnvironment.releaseStage}") }

            section("Feature flags")
            FeatureFlag.entries.forEach { flag ->
                item(key = flag.name) {
                    val enabled = flags[flag] ?: flag.defaultValue
                    ListItem(
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                        headlineContent = { Text(flag.title) },
                        supportingContent = {
                            Text(flag.summary + if (flag in flags) "\nOverridden (default ${if (flag.defaultValue) "on" else "off"}). Long-press to reset." else "")
                        },
                        trailingContent = { Switch(checked = enabled, onCheckedChange = { container.featureFlags.setEnabled(flag, it) }) },
                        modifier = Modifier.clickable { container.featureFlags.setEnabled(flag, !enabled) },
                    )
                    if (flag in flags) TextButton(onClick = { container.featureFlags.reset(flag) }, modifier = Modifier.padding(start = 8.dp)) { Text("Reset to default") }
                }
            }

            section("Weekly review")
            item {
                Action("Seed last week's plan + notes", busy) {
                    run(it, "Weekly review") {
                        container.store.debugSeedReviewWeek()
                        container.preferences.debugClearLastReviewedWeek()
                        "Seeded. Force-stop the app and reopen it to be offered the review."
                    }
                }
            }
            item {
                Action("Preview weekly review", busy) { label ->
                    if (busy == null) {
                        busy = label
                        scope.launch {
                            val plan = runCatching { container.store.debugSeedReviewWeek() }
                            busy = null
                            plan.onSuccess { onOpenWeeklyReview(it.id) }.onFailure { message = "Weekly review" to (it.message ?: "Failed") }
                        }
                    }
                }
            }
            note("\"Seed\" commits a fake plan for last week (goals partly done, three sessions with notes) and forgets the last reviewed week, so launch offers the review. A real plan there is never replaced.")

            section("Week rollover")
            rollover?.let { item { Mono(it) } }
            item { Action("Refresh", busy) { scope.launch { readRollover() } } }
            item {
                Action("Simulate: installed near week end", busy) {
                    run(it, "Week rollover") {
                        val calendar = WeekCalendar.system()
                        val thisWeek = calendar.weekStart(Instant.now())
                        container.preferences.debugSetFirstLaunch(calendar.startOf(thisWeek.plusWeeks(1)) - Duration.ofHours(2))
                        container.store.debugSeedPlan(thisWeek)
                        readRollover()
                        "First launch set to 2 h before this week's rollover, and a plan seeded for this week. Reopen the app after the real rollover: Home should still show this week."
                    }
                }
            }
            item {
                Action("Simulate: extension has ended", busy) {
                    run(it, "Week rollover") {
                        val calendar = WeekCalendar.system()
                        val firstWeek = calendar.weekStart(Instant.now()).minusWeeks(2)
                        container.preferences.debugSetFirstLaunch(calendar.startOf(firstWeek.plusWeeks(1)) - Duration.ofHours(2))
                        container.store.debugSeedPlan(firstWeek)
                        container.preferences.debugClearLastReviewedWeek()
                        readRollover()
                        "First launch set to 2 weeks and 2 h ago (its extension has ended), with a plan for that week. Reopen the app to see the week end."
                    }
                }
            }
            item {
                Action("Reset first launch date", busy, destructive = true) {
                    run(it, "Week rollover") {
                        container.preferences.debugResetFirstLaunch()
                        readRollover()
                        "First launch reset to now, as on a new install."
                    }
                }
            }

            section("Plan This Week")
            item {
                Action("Preview Plan This Week", busy) { label ->
                    if (busy == null) {
                        busy = label
                        scope.launch {
                            val seeded = runCatching { container.store.debugSeedReviewedWeeks() }
                            busy = null
                            seeded.onSuccess { onOpenPlanThisWeek() }.onFailure { message = "Plan This Week" to (it.message ?: "Failed") }
                        }
                    }
                }
            }
            note("Seeds six finished weeks ending last week, the last one reviewed, then opens Plan This Week.")

            section("History and ratings")
            item { Action("Seed 5 weeks of study logs", busy) { run(it, "Study logs") { "Seeded ${container.store.debugSeedStudyLogs()} weeks of study logs." } } }
            item { Action("Seed 4 weeks of rapid rating", busy) { run(it, "Rating") { "Seeded ${container.store.debugSeedRapidRatings()} weeks of rapid rating history." } } }
            item {
                Action("Fetch puzzle dashboard (last 7 days)", busy) {
                    run(it, "Puzzle dashboard") {
                        val dashboard = container.lichessClient.fetchPuzzleDashboard(7)
                        val g = dashboard.global
                        val themes = dashboard.themes.values.sortedBy { theme -> theme.results.performance }
                        buildString {
                            appendLine("Global: nb=${g.nb}, performance=${g.performance}, avgRating=${g.puzzleRatingAvg}")
                            appendLine()
                            appendLine("Themes (${themes.size}, weakest first):")
                            if (themes.isEmpty()) appendLine("- none in the last 7 days")
                            themes.forEach { theme -> appendLine("- ${theme.theme}: nb=${theme.results.nb}, performance=${theme.results.performance}") }
                            appendLine()
                            append(
                                LichessPuzzleWeakness.mostNotable(dashboard)?.let { w -> "Computed weakness: ${w.themeName}, ${w.attempts} attempts, ${w.performanceDelta} vs. global" }
                                    ?: "Computed weakness: none qualifies (needs 4+ attempts and 100+ points below global)",
                            )
                        }
                    }
                }
            }
            note("Ratings and the dashboard need a connected Lichess account.")

            section("Lichess activity testing")
            item {
                Action("Add sample detected sessions", busy) {
                    run(it, "Lichess activity") {
                        val written = container.store.seedSampleLichessActivity()
                        "Wrote $written sample sessions. Same-day puzzles merge, so Home shows ${container.store.pendingLichessActivityBatches().size} offers."
                    }
                }
            }
            item {
                Action("Remove sample sessions", busy, destructive = true) {
                    run(it, "Lichess activity") { "Removed the samples and ${container.store.removeSampleLichessActivity()} sessions logged from them." }
                }
            }
            note("Writes two Puzzle Streak offers on different days, two puzzle sittings today that merge into one, and three rapid games yesterday. Remove also deletes any real same-day offer merged into a sample.")

            section("Review requests")
            item { Action("Show the week-complete celebration", busy) { celebrating = true } }
            item {
                Action("Reset review request state", busy, destructive = true) {
                    run(it, "Review requests") {
                        container.preferences.setReviewState(ReviewState())
                        "Cleared the last milestone, version and date asked. The next week completed at a milestone may ask again (with the flag on)."
                    }
                }
            }

            section("On-device coach")
            item {
                Action("Ask the coach for a weekly tip", busy) {
                    run(it, "Weekly coach") { describe(container.weeklyTipService.debugRun()) }
                }
            }
            note("Runs the coach now on last week's plan and review (or this week's) on Gemini Nano, and reports the run to Cerberus. Needs a phone with Nano.")

            section("Reminders")
            reminders?.let { item { Mono(it) } }
            item { Action("Refresh", busy) { scope.launch { readReminders() } } }
            item {
                Action("Send a test reminder", busy) {
                    DebugNotifications.sendTest(context)
                    message = "Reminders" to "Posted. Pull down the shade to see it (or allow notifications first)."
                }
            }
            item {
                Action("Delete today's activities", busy, destructive = true) {
                    confirm = Triple("Delete today's activities?", "Permanently removes every activity logged today. Weekly-goal progress is not rolled back.") {
                        val deleted = container.store.deleteActivities(LocalDate.now())
                        readReminders()
                        if (deleted == 0) "Nothing was logged today." else "Deleted $deleted ${if (deleted == 1) "activity" else "activities"} from today."
                    }
                }
            }
            item {
                Action("Complete this week's plan", busy, destructive = true) {
                    confirm = Triple(
                        "Complete this week's plan?",
                        "Fills every goal in this week's plan to its target. There's no undo: goal progress has no per-session history to roll back. The week-complete celebration will fire.",
                    ) {
                        val plan = container.store.weeklySurface(Instant.now(), container.preferences.firstLaunch(), WeekCalendar.system()).plan
                        val filled = plan?.let { container.store.debugCompleteGoals(it) }
                        readReminders()
                        when (filled) {
                            null -> "No plan is committed for this week, so there's nothing to complete."
                            0 -> "Every goal was already complete."
                            else -> "Completed $filled ${if (filled == 1) "goal" else "goals"}. Reminders should now stay silent for the rest of the week."
                        }
                    }
                }
            }

            section("Diagnostics")
            item {
                OutlinedTextField(
                    value = note, onValueChange = { note = it }, label = { Text("What happened? (optional)") },
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                )
            }
            item {
                Action("Send diagnostics", busy) {
                    run(it, "Diagnostics") {
                        val id = container.diagnostics.send(note)
                        note = ""
                        "Sent, thank you! (ref #$id)"
                    }
                }
            }
            note(
                "Sends a snapshot of your local training data (plans, resources, activity) and this app's recent log to the developer for debugging. " +
                    "Lichess tokens are never in the database, so they never leave the phone." +
                    if (!container.diagnostics.cerberus.isConfigured) "\n\nNo Cerberus key in this build: set cerberus.apiKey in local.properties." else "",
            )
        }
    }

    message?.let { (title, text) ->
        AlertDialog(
            onDismissRequest = { message = null },
            title = { Text(title) },
            text = { Column(Modifier.verticalScroll(rememberScrollState())) { SelectionContainer { Text(text) } } },
            confirmButton = { TextButton(onClick = { message = null }) { Text("OK") } },
        )
    }
    confirm?.let { (title, text, action) ->
        AlertDialog(
            onDismissRequest = { confirm = null },
            title = { Text(title) },
            text = { Text(text) },
            confirmButton = {
                TextButton(onClick = { confirm = null; run(title, title.removeSuffix("?"), action) }) {
                    Text("Go ahead", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text("Cancel") } },
        )
    }
    if (celebrating) WeekCompleteDialog(WeeklyPlanCompleted(LocalDate.now(), streakLength = 2, goalCount = 3)) { celebrating = false }
}

private fun Instant.local(): String = DateTimeFormatter.ofPattern("EEE d MMM yyyy, HH:mm").format(atZone(ZoneId.systemDefault()))

private fun describe(run: WeeklyTipService.DebugRun): String = when (run) {
    is WeeklyTipService.DebugRun.Failed -> run.reason
    is WeeklyTipService.DebugRun.Ran -> buildString {
        val outcome = run.outcome
        if (outcome is WeeklyTipCoach.Outcome.Rejected) appendLine("Rejected by the reviewer, would not be shown: ${outcome.reason}\n")
        appendLine(outcome.suggestion.tip)
        appendLine()
        outcome.suggestion.activityTypeCode?.let { code -> appendLine("Target: " + (outcome.suggestion.suggestedTargetValue?.let { "$code → $it" } ?: code)) }
        WeeklyTipCoach.normalizedFocus(outcome.suggestion.focus)?.let { focus ->
            val offered = outcome is WeeklyTipCoach.Outcome.Approved && WeeklyTipCoach.acceptedFocus(outcome.suggestion, outcome.verdict) != null
            appendLine("Focus (${if (offered) "offered" else "dropped"}): $focus")
        }
        run.languageName?.let { appendLine("Language: $it") }
        val (coach, verify) = when (outcome) {
            is WeeklyTipCoach.Outcome.Approved -> outcome.coachDuration to outcome.verifyDuration
            is WeeklyTipCoach.Outcome.Rejected -> outcome.coachDuration to outcome.verifyDuration
        }
        val c = coach.toDouble(DurationUnit.SECONDS)
        val v = verify.toDouble(DurationUnit.SECONDS)
        appendLine("coach %.2fs + review %.2fs = %.2fs".format(c, v, c + v))
        append(run.report.fold({ "Sent to Cerberus (ref #$it)" }, { "Cerberus report failed: ${it.message}" }))
    }
}

private fun LazyListScope.section(title: String) {
    item(key = "section-$title") {
        Text(
            title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 24.dp, bottom = 4.dp).semantics { heading() },
        )
    }
}

private fun LazyListScope.note(text: String) {
    item {
        Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
    }
}

@Composable
private fun Row(title: String, value: String, onClick: (() -> Unit)? = null) {
    ListItem(
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        headlineContent = { Text(title) },
        supportingContent = { Text(value) },
        modifier = if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier,
    )
}

@Composable
private fun Action(label: String, busy: String?, destructive: Boolean = false, onClick: (String) -> Unit) {
    ListItem(
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        headlineContent = { Text(label, color = if (destructive) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary) },
        trailingContent = if (busy == label) ({ CircularProgressIndicator(Modifier.padding(4.dp)) }) else null,
        modifier = Modifier.clickable(enabled = busy == null) { onClick(label) },
    )
}

@Composable
private fun Mono(text: String) {
    SelectionContainer {
        Text(text, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
    }
}

/**
 * Shake to open the debug menu (iOS `ShakeDetector`), mounted at the app root in debug builds
 * only. A shake is acceleration past 2.7 g, twice within half a second, at most once a second.
 */
@Composable
fun ShakeToOpen(onShake: () -> Unit) {
    if (!BuildEnvironment.allowsDebugMenu) return
    val context = LocalContext.current
    val latest by rememberUpdatedState(onShake)
    DisposableEffect(Unit) {
        val sensors = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
        val accelerometer = sensors.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        var lastPeak = 0L
        var lastShake = 0L
        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                val (x, y, z) = event.values
                val g = sqrt(x * x + y * y + z * z) / SensorManager.GRAVITY_EARTH
                if (g < 2.7f) return
                val now = System.currentTimeMillis()
                if (now - lastPeak in 1..500 && now - lastShake > 1_000) {
                    lastShake = now
                    latest()
                }
                lastPeak = now
            }

            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
        }
        accelerometer?.let { sensors.registerListener(listener, it, SensorManager.SENSOR_DELAY_UI) }
        onDispose { sensors.unregisterListener(listener) }
    }
}
