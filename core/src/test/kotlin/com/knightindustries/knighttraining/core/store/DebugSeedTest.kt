package com.knightindustries.knighttraining.core.store

import com.knightindustries.knighttraining.core.model.ActivityType
import com.knightindustries.knighttraining.core.model.Activity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.time.Duration

/** The debug menu's seeders: what they write, that re-runs replace their own rows, and that real data survives. */
class DebugSeedTest : StoreTest() {
    private val thisWeek get() = calendar.weekStart(now)

    @Test
    fun reviewWeekSeedsLastWeekWithNotes() = test {
        val plan = store.debugSeedReviewWeek()
        assertEquals(thisWeek.minusWeeks(1), plan.weekStart)
        assertEquals(listOf(28, 0, 15), plan.weeklyGoals.map { it.currentValue })
        val notes = store.activitiesWithNotes(calendar.startOf(plan.weekStart), calendar.startOf(plan.nextWeekStart))
        assertEquals(3, notes.size)
    }

    @Test
    fun reRunningTheReviewSeedLeavesOnePlan() = test {
        store.debugSeedReviewWeek()
        store.debugSeedReviewWeek()
        assertEquals(1, store.allPlanTemplates().count { it.name == DebugSeed.REVIEW_PLAN_NAME })
        assertNotNull(store.weeklyPlan(thisWeek.minusWeeks(1)))
    }

    @Test
    fun aRealPlanLastWeekIsNeverReplaced() = test {
        val real = commitWeek(thisWeek.minusWeeks(1), ActivityType.PUZZLES to 10)
        try {
            store.debugSeedReviewWeek()
            fail("expected a refusal")
        } catch (expected: DebugSeedException) {
        }
        assertEquals(real.id, store.weeklyPlan(thisWeek.minusWeeks(1))!!.id)
    }

    @Test
    fun reviewedWeeksEndWithLastWeeksReview() = test {
        val plan = store.debugSeedReviewedWeeks()
        assertEquals(thisWeek.minusWeeks(1), plan.weekStart)
        assertNotNull(store.weeklyReview(plan.id))
        assertEquals(6, store.allPlanTemplates().count { it.name == DebugSeed.REVIEW_PLAN_NAME })
        assertNull(store.weeklyPlan(thisWeek))
    }

    @Test
    fun studyLogsReplaceOnlyTheirOwnRows() = test {
        // A real session on the same Wednesday this week's seeded one lands on.
        val wednesday = calendar.startOf(thisWeek) + Duration.ofDays(3) + Duration.ofHours(9)
        store.saveActivity(Activity(activityType = type(ActivityType.PUZZLES), startedAt = wednesday, duration = 600))
        val real = commitWeek(thisWeek, ActivityType.OPENINGS to 3)

        assertEquals(5, store.debugSeedStudyLogs())
        assertEquals(5, store.debugSeedStudyLogs())

        val all = store.activities(calendar.startOf(thisWeek.minusWeeks(4)), calendar.startOf(thisWeek.plusWeeks(1)))
        assertEquals(5, all.count { it.notes == DebugSeed.STUDY_LOG_NOTE })
        assertEquals(1, all.count { it.notes == null })
        // This week's real plan stays; the four weeks before get the seeder's.
        assertEquals(real.id, store.weeklyPlan(thisWeek)!!.id)
        assertEquals(4, store.allPlanTemplates().count { it.name == DebugSeed.STUDY_LOG_PLAN_NAME })
    }

    @Test
    fun ratingsNeedALichessAccount() = test {
        try {
            store.debugSeedRapidRatings()
            fail("expected a refusal")
        } catch (expected: DebugSeedException) {
        }
        store.ensureLichessAccount("tester", null, null)
        assertEquals(4, store.debugSeedRapidRatings())
        assertTrue(store.hasEloHistory(store.lichessAccount()!!.id))
    }

    @Test
    fun completingGoalsFillsEachToItsTarget() = test {
        val plan = commitWeek(thisWeek, ActivityType.PUZZLES to 10, ActivityType.PLAYING to 3)
        assertEquals(2, store.debugCompleteGoals(plan))
        assertTrue(store.weeklyPlan(plan.id)!!.weeklyGoals.all { it.isCompleted })
        assertEquals(0, store.debugCompleteGoals(store.weeklyPlan(plan.id)!!))
    }

    @Test
    fun theDiagnosticsBackupIsAWholeDatabase() = test {
        commitWeek(thisWeek, ActivityType.PUZZLES to 10)
        val file = java.io.File.createTempFile("backup", ".sqlite").apply { delete() }
        try {
            store.backupForDiagnostics(file)
            val copy = androidx.room.Room.databaseBuilder<com.knightindustries.knighttraining.core.persistence.AppDatabase>(file.absolutePath)
                .setDriver(androidx.sqlite.driver.bundled.BundledSQLiteDriver()).build()
            try {
                assertEquals(1, TrainingStore(copy).weeklyPlans().size)
            } finally {
                copy.close()
            }
        } finally {
            file.delete()
        }
    }
}
