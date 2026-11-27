package com.knightindustries.knighttraining.core.store

import androidx.room.useWriterConnection
import com.knightindustries.knighttraining.core.model.Activity
import com.knightindustries.knighttraining.core.model.ActivityType
import com.knightindustries.knighttraining.core.model.EloSnapshot
import com.knightindustries.knighttraining.core.model.PlanTemplate
import com.knightindustries.knighttraining.core.model.RatingType
import com.knightindustries.knighttraining.core.model.TargetType
import com.knightindustries.knighttraining.core.model.WeeklyGoal
import com.knightindustries.knighttraining.core.model.WeeklyPlan
import com.knightindustries.knighttraining.core.model.WeeklyReview
import com.knightindustries.knighttraining.core.persistence.Lookups
import java.time.Duration
import java.time.Instant
import java.time.LocalDate

/**
 * The debug menu's seeders (iOS `WeeklyReviewDebugSeeder`, `StudyLogDebugSeeder`,
 * `EloRatingDebugSeeder`): fake history to exercise the review, Plan This Week, the charts. Only
 * the debug menu calls these, and that only exists in debug builds.
 *
 * They never touch real data: each seeder only replaces rows it wrote itself, found by its own
 * plan name or activity note, and a week that already holds a real plan is left alone (or, where
 * the seeder needs that week, refused with [DebugSeedException]).
 */
object DebugSeed {
    /** iOS `WeeklyReviewDebugSeeder.templateName`. */
    const val REVIEW_PLAN_NAME = "Debug Seeded Plan"

    /** iOS `StudyLogDebugSeeder.templateName`: kept distinct so the two never clean up each other. */
    const val STUDY_LOG_PLAN_NAME = "Debug Seeded Study Log Plan"

    /** Tags every activity the study-log seeder writes, so a re-run removes only its own. */
    const val STUDY_LOG_NOTE = "Debug seeded (StudyLogDebugSeeder)"

    /** Five weeks, oldest first, ending with this one: hours logged against hours planned. */
    val weeklyHours = listOf(1.0, 2.5, 0.75, 3.0, 1.5)
    val weeklyPlannedHours = listOf(2.0, 2.0, 1.0, 2.5, 3.5)

    /** Four weeks of rapid rating, oldest first, ending with this week (iOS's, 2026-09-16). */
    val weeklyRapidRatings = listOf(1730, 1700, 1750, 1680)
}

class DebugSeedException(message: String) : Exception(message)

private fun type(code: String): ActivityType = Lookups.activityType(code) ?: throw DebugSeedException("The \"$code\" activity type isn't seeded yet.")

/** Wednesday 18:00 of [weekStart]'s week: safely inside it for any range check. */
private fun TrainingStore.midWeek(weekStart: LocalDate): Instant = calendar().startOf(weekStart) + Duration.ofDays(3) + Duration.ofHours(18)

/** Removes the plans of [templateName] (deleting a template takes its weekly plans with it). */
private suspend fun TrainingStore.deleteOwnTemplates(templateName: String) {
    allPlanTemplates().filter { it.name == templateName }.forEach { deletePlanTemplate(it.id) }
}

/**
 * Makes way for a seeded plan in [weekStart]: removes this seeder's own earlier plan there, and
 * returns false when a real plan holds the week.
 */
private suspend fun TrainingStore.clearOwnPlan(weekStart: LocalDate, templateName: String): Boolean {
    val existing = weeklyPlan(weekStart) ?: return true
    val template = allPlanTemplates().firstOrNull { it.id == existing.planTemplateId }
    if (template?.name != templateName) return false
    deletePlanTemplate(template.id)
    return true
}

private suspend fun TrainingStore.newPlan(weekStart: LocalDate, templateName: String): WeeklyPlan {
    val template = PlanTemplate(name = templateName)
    savePlanTemplate(template)
    return WeeklyPlan(planTemplateId = template.id, weekStart = weekStart).also { saveWeeklyPlan(it) }
}

/**
 * Last week's plan with notes on its sessions, for the weekly review (iOS `seedPlan`): puzzles
 * nearly done, blitz untouched, the course finished. Returns the plan to review.
 */
suspend fun TrainingStore.debugSeedReviewWeek(): WeeklyPlan = write {
    debugSeedPlan(calendar().weekStart(now()).minusWeeks(1))
}

/** iOS `seedPlan(forWeekStart:)`: earlier runs' plans go first, so each run leaves one. */
suspend fun TrainingStore.debugSeedPlan(weekStart: LocalDate): WeeklyPlan = write {
    deleteOwnTemplates(DebugSeed.REVIEW_PLAN_NAME)
    if (weeklyPlan(weekStart) != null) throw DebugSeedException("A real plan already holds the week of $weekStart; nothing was seeded.")
    val puzzles = type(ActivityType.PUZZLES)
    val playing = type(ActivityType.PLAYING)
    val openings = type(ActivityType.OPENINGS)
    val plan = newPlan(weekStart, DebugSeed.REVIEW_PLAN_NAME)
    saveWeeklyGoal(WeeklyGoal(weeklyPlanId = plan.id, name = "Tactical Puzzles", activityType = puzzles, targetType = TargetType.COUNT, targetValue = 30, currentValue = 28))
    saveWeeklyGoal(WeeklyGoal(weeklyPlanId = plan.id, name = "Blitz Games", activityType = playing, targetType = TargetType.COUNT, targetValue = 21, currentValue = 0))
    saveWeeklyGoal(
        WeeklyGoal(weeklyPlanId = plan.id, name = "Strategy Course", activityType = openings, targetType = TargetType.COUNT, targetValue = 15, currentValue = 15, completedAt = now()),
    )
    val notes = listOf(
        Triple(puzzles, 1L, "Endgame practice is paying off."),
        Triple(
            puzzles, 2L,
            "Puzzle streaks felt really solid this week. I noticed I'm getting faster at spotting forks and pins in the opening moves, and my accuracy has improved a lot compared to last week.",
        ),
        Triple(
            playing, 3L,
            "Completely skipped the Blitz games. Every time I sat down to play I ended up doing puzzles instead because they feel safer. I think I'm avoiding games because I hate losing rating points even though I know it's part of the process.",
        ),
    )
    notes.forEach { (activityType, day, note) ->
        saveActivity(Activity(activityType = activityType, startedAt = calendar().startOf(weekStart.plusDays(day)), duration = 900, notes = note))
    }
    weeklyPlan(plan.id)!!
}

/**
 * Six finished weeks ending last week, the last one reviewed with words to carry over (iOS
 * `seedReviewedWeek`), for previewing Plan This Week.
 */
suspend fun TrainingStore.debugSeedReviewedWeeks(): WeeklyPlan = write {
    deleteOwnTemplates(DebugSeed.REVIEW_PLAN_NAME)
    val puzzles = type(ActivityType.PUZZLES)
    val openings = type(ActivityType.OPENINGS)
    val thisWeek = calendar().weekStart(now())
    var lastWeek: WeeklyPlan? = null
    for (offset in 6 downTo 1) {
        val weekStart = thisWeek.minusWeeks(offset.toLong())
        if (weeklyPlan(weekStart) != null) continue // a real plan: left alone
        val start = calendar().startOf(weekStart)
        val completedAt = start + Duration.ofDays(6)
        val plan = newPlan(weekStart, DebugSeed.REVIEW_PLAN_NAME)
        saveWeeklyGoal(
            WeeklyGoal(weeklyPlanId = plan.id, name = "Openings", activityType = openings, targetType = TargetType.DURATION, targetValue = 90 * 60, currentValue = 90 * 60, completedAt = completedAt),
        )
        saveWeeklyGoal(
            WeeklyGoal(weeklyPlanId = plan.id, name = "Tactical Puzzles", activityType = puzzles, targetType = TargetType.COUNT, targetValue = 30, currentValue = 30, completedAt = completedAt),
        )
        val openingsStart = start + Duration.ofDays(2) + Duration.ofHours(18)
        saveActivity(Activity(activityType = openings, startedAt = openingsStart, endedAt = openingsStart + Duration.ofMinutes(90), duration = 90 * 60))
        val puzzlesStart = start + Duration.ofDays(4) + Duration.ofHours(18)
        saveActivity(Activity(activityType = puzzles, startedAt = puzzlesStart, endedAt = puzzlesStart + Duration.ofMinutes(40), duration = 40 * 60, count = 30))
        if (offset == 1) lastWeek = plan
    }
    val plan = lastWeek ?: throw DebugSeedException("Last week already holds a real plan; nothing to review.")
    saveWeeklyReview(
        WeeklyReview(
            weeklyPlanId = plan.id,
            wentWell = "Puzzle streak stayed consistent all week.",
            heldBack = "Almost let Sunday slip without any openings study, but caught up right before the week ended.",
            wishIDone = "Trained openings earlier in the week instead of saving them for Sunday.",
            nextWeekIntent = WeeklyReview.NextWeekIntent.KEEP_SAME,
        ),
    )
    plan
}

/**
 * Five weeks of puzzle sessions against a duration plan, ending this week (iOS
 * `StudyLogDebugSeeder`), so the history charts have planned and actual hours to draw. Returns
 * the number of weeks.
 */
suspend fun TrainingStore.debugSeedStudyLogs(): Int = write {
    val puzzles = type(ActivityType.PUZZLES)
    val thisWeek = calendar().weekStart(now())
    val count = DebugSeed.weeklyHours.size
    for (index in 0 until count) {
        val weekStart = thisWeek.minusWeeks((count - 1 - index).toLong())
        val at = midWeek(weekStart)
        val dayStart = calendar().startOf(calendar().localDate(at))
        activities(dayStart, dayStart + Duration.ofDays(1)).filter { it.notes == DebugSeed.STUDY_LOG_NOTE }.forEach { deleteActivity(it.id) }
        val seconds = (DebugSeed.weeklyHours[index] * 3600).toInt()
        saveActivity(Activity(activityType = puzzles, startedAt = at, endedAt = at.plusSeconds(seconds.toLong()), duration = seconds, notes = DebugSeed.STUDY_LOG_NOTE))
        if (clearOwnPlan(weekStart, DebugSeed.STUDY_LOG_PLAN_NAME)) {
            val plan = newPlan(weekStart, DebugSeed.STUDY_LOG_PLAN_NAME)
            saveWeeklyGoal(
                WeeklyGoal(
                    weeklyPlanId = plan.id, name = "Debug Planned Hours", activityType = puzzles,
                    targetType = TargetType.DURATION, targetValue = (DebugSeed.weeklyPlannedHours[index] * 3600).toInt(),
                ),
            )
        }
    }
    count
}

/** Four weeks of rapid rating for the connected Lichess account (iOS `EloRatingDebugSeeder`). */
suspend fun TrainingStore.debugSeedRapidRatings(): Int {
    val account = lichessAccount() ?: throw DebugSeedException("Connect a Lichess account first: there's nothing to attach rating history to.")
    val thisWeek = calendar().weekStart(now())
    val count = DebugSeed.weeklyRapidRatings.size
    saveEloSnapshots(
        DebugSeed.weeklyRapidRatings.mapIndexed { index, rating ->
            EloSnapshot(accountId = account.id, rating = rating, ratingType = RatingType.RAPID, capturedAt = midWeek(thisWeek.minusWeeks((count - 1 - index).toLong())))
        },
    )
    return count
}

/**
 * Fills every unfinished goal of [plan] to its target (the debug menu's "Complete this week's
 * plan"). No undo: goal progress has no per-session history to roll back. Returns how many it
 * filled.
 */
suspend fun TrainingStore.debugCompleteGoals(plan: WeeklyPlan): Int {
    var filled = 0
    for (goal in plan.weeklyGoals.filter { !it.isCompleted }) {
        val fresh = weeklyGoal(goal.id) ?: continue
        updateWeeklyGoalProgress(fresh, fresh.targetValue)
        filled++
    }
    return filled
}

/**
 * A consistent copy of the whole database in one file, for "Send diagnostics" (iOS
 * `backupForDiagnostics`). `VACUUM INTO` folds in the write-ahead log, so the copy is complete
 * even mid-session. Lichess tokens are never in the database to begin with (`LichessCredentials`).
 */
suspend fun TrainingStore.backupForDiagnostics(target: java.io.File) {
    target.delete()
    db.useWriterConnection { connection ->
        connection.usePrepared("VACUUM INTO ?") { statement ->
            statement.bindText(1, target.absolutePath)
            statement.step()
        }
    }
}
