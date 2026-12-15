package com.knightindustries.knighttraining.core.lichess

import com.knightindustries.knighttraining.core.model.LichessActivityBatch
import com.knightindustries.knighttraining.core.model.TargetType
import com.knightindustries.knighttraining.core.model.WeekCalendar
import com.knightindustries.knighttraining.core.store.StoreTest
import com.knightindustries.knighttraining.core.store.acceptLichessActivityBatch
import com.knightindustries.knighttraining.core.store.activities
import com.knightindustries.knighttraining.core.store.declineLichessActivityBatch
import com.knightindustries.knighttraining.core.store.ensureLichessAccount
import com.knightindustries.knighttraining.core.store.importLichessActivityAutomatically
import com.knightindustries.knighttraining.core.store.pendingLichessActivityBatches
import com.knightindustries.knighttraining.core.store.removeSampleLichessActivity
import com.knightindustries.knighttraining.core.store.saveLichessActivityBatch
import com.knightindustries.knighttraining.core.store.seedSampleLichessActivity
import com.knightindustries.knighttraining.core.store.test
import com.knightindustries.knighttraining.core.store.undoLichessImport
import com.knightindustries.knighttraining.core.store.weeklyPlan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.time.DayOfWeek
import java.time.Instant
import java.time.ZoneOffset
import java.util.UUID

/**
 * Ports of iOS `LichessActivityBatchTests` (merging, d042019) and `LichessBatchGoalMatchingTests`
 * (accept re-reads the stored batch, defaults, automatic import, the sync interval, the debug
 * seeder; 2bd92cc, 9a4ee02, 8f6f923). UTC, like the iOS fixtures.
 */
class LichessBatchMergeTest : StoreTest() {
    /** 2026-12-10 12:00 UTC, a Thursday. */
    private val noon = Instant.ofEpochSecond(1_796_904_000)

    @Before
    fun utc() {
        calendar = WeekCalendar(ZoneOffset.UTC, DayOfWeek.MONDAY)
        now = noon
    }

    private suspend fun account(): UUID = store.ensureLichessAccount("tester", null, null)

    private fun batch(
        accountId: UUID,
        kind: String = LichessActivityBatch.PUZZLE,
        category: String? = null,
        ids: List<String>,
        seconds: Int = 300,
        timeControlLabel: String? = null,
        at: Instant,
        bestScore: Int? = null,
    ) = LichessActivityBatch(
        accountId = accountId, kind = kind, category = category, externalIds = ids, itemCount = ids.size,
        totalDurationSeconds = seconds, timeControlLabel = timeControlLabel, firstItemAt = at,
        lastItemAt = at.plusSeconds(seconds.toLong()), bestScore = bestScore,
    )

    private suspend fun pending() = store.pendingLichessActivityBatches()

    // MARK: - Merging

    @Test
    fun sameDaySameKindBatchesMergeIntoOne() = test {
        val account = account()
        val first = batch(account, ids = listOf("p1", "p2"), seconds = 300, at = noon)
        store.saveLichessActivityBatch(first)
        store.saveLichessActivityBatch(batch(account, ids = listOf("p3"), seconds = 120, at = noon.plusSeconds(4 * 3600)))

        val merged = pending().single()
        assertEquals("The banner already showing keeps its identity", first.id, merged.id)
        assertEquals(listOf("p1", "p2", "p3"), merged.externalIds)
        assertEquals(3, merged.itemCount)
        assertEquals("Durations add up; the gap between sittings isn't counted", 420, merged.totalDurationSeconds)
        assertEquals(noon, merged.firstItemAt)
        assertEquals(noon.plusSeconds(4 * 3600 + 120), merged.lastItemAt)
    }

    @Test
    fun batchesOnDifferentDaysStaySeparate() = test {
        val account = account()
        store.saveLichessActivityBatch(batch(account, ids = listOf("p1"), at = noon))
        store.saveLichessActivityBatch(batch(account, ids = listOf("p2"), at = noon.plusSeconds(24 * 3600)))
        assertEquals(2, pending().size)
    }

    @Test
    fun differentKindsOrGameCategoriesNeverMerge() = test {
        val account = account()
        store.saveLichessActivityBatch(batch(account, ids = listOf("p1"), at = noon))
        store.saveLichessActivityBatch(batch(account, kind = LichessActivityBatch.STORM, ids = listOf("s1"), at = noon.plusSeconds(600)))
        store.saveLichessActivityBatch(batch(account, kind = LichessActivityBatch.GAME, category = "rapid", ids = listOf("g1"), at = noon.plusSeconds(1200)))
        store.saveLichessActivityBatch(batch(account, kind = LichessActivityBatch.GAME, category = "blitz", ids = listOf("g2"), at = noon.plusSeconds(1800)))
        assertEquals(4, pending().size)
    }

    @Test
    fun aNewBatchNeverMergesIntoAnAnsweredOne() = test {
        val account = account()
        val declined = batch(account, ids = listOf("p1"), at = noon)
        store.saveLichessActivityBatch(declined)
        store.declineLichessActivityBatch(declined.id)
        store.saveLichessActivityBatch(batch(account, ids = listOf("p2"), at = noon.plusSeconds(600)))
        assertEquals(listOf(listOf("p2")), pending().map { it.externalIds })
    }

    @Test
    fun streakBatchesMergeByTheSyncThatSawTheRuns() = test {
        val account = account()
        val monday = noon.minusSeconds(3 * 24 * 3600)
        store.saveLichessActivityBatch(
            LichessActivityBatch(
                accountId = account, kind = LichessActivityBatch.STREAK, externalIds = listOf("streak-1"), itemCount = 2,
                totalDurationSeconds = 0, firstItemAt = monday, lastItemAt = noon, bestScore = 12,
            ),
        )
        store.saveLichessActivityBatch(
            LichessActivityBatch(
                accountId = account, kind = LichessActivityBatch.STREAK, externalIds = listOf("streak-2"), itemCount = 1,
                totalDurationSeconds = 0, firstItemAt = noon, lastItemAt = noon.plusSeconds(1800), bestScore = 20,
            ),
        )
        val merged = pending().single()
        assertEquals(3, merged.itemCount)
        assertEquals(20, merged.bestScore)
        assertEquals(noon.plusSeconds(1800), merged.lastItemAt)
    }

    @Test
    fun aMergedGameBatchKeepsTheTimeControlOfMostGames() = test {
        val account = account()
        fun game(ids: List<String>, label: String, at: Instant) =
            batch(account, kind = LichessActivityBatch.GAME, category = "rapid", ids = ids, timeControlLabel = label, at = at)
        store.saveLichessActivityBatch(game(listOf("g1"), "15+10", noon))
        store.saveLichessActivityBatch(game(listOf("g2", "g3"), "10 min", noon.plusSeconds(3600)))
        assertEquals("10 min", pending().single().timeControlLabel)

        // The other way round, the next day.
        store.saveLichessActivityBatch(game(listOf("g4", "g5"), "10 min", noon.plusSeconds(24 * 3600)))
        store.saveLichessActivityBatch(game(listOf("g6"), "15+10", noon.plusSeconds(25 * 3600)))
        assertEquals(listOf("10 min", "10 min"), pending().map { it.timeControlLabel })
    }

    // MARK: - Accepting re-reads the stored batch

    @Test
    fun aBatchIsLoggedOnlyOnce() = test {
        val shown = batch(account(), ids = listOf("p1"), at = noon)
        store.saveLichessActivityBatch(shown)
        assertTrue(store.acceptLichessActivityBatch(shown, 300))
        assertFalse(store.acceptLichessActivityBatch(shown, 300))
        assertEquals(1, store.activities(Instant.EPOCH, noon.plusSeconds(86_400)).size)
    }

    @Test
    fun acceptingLogsWhatAMergeAddedWhileThePopupWasOpen() = test {
        commitWeek(calendar.weekStart(noon), "puzzles" to 50, targetType = TargetType.COUNT)
        val account = account()
        val shown = batch(account, ids = (1..6).map { "p$it" }, seconds = 300, at = noon)
        store.saveLichessActivityBatch(shown)
        store.saveLichessActivityBatch(batch(account, ids = (7..10).map { "p$it" }, seconds = 120, at = noon.plusSeconds(1800)))

        assertTrue(store.acceptLichessActivityBatch(shown, durationSeconds = 600))

        val goal = store.weeklyPlan(calendar.weekStart(noon))!!.weeklyGoals.single()
        assertEquals("Every puzzle in the stored batch counts", 10, goal.currentValue)
        assertEquals("The user's time plus what arrived since", 720, store.activities(Instant.EPOCH, noon.plusSeconds(86_400)).single().duration)
    }

    @Test
    fun addAllUsesEachBatchsOwnTimeAndNeverUnderAMinute() = test {
        val account = account()
        assertEquals(900, batch(account, ids = listOf("p1"), seconds = 900, at = noon).defaultDurationSeconds)
        assertEquals(60, batch(account, ids = listOf("p1"), seconds = 0, at = noon).defaultDurationSeconds)
        val streak = batch(account, kind = LichessActivityBatch.STREAK, ids = listOf("s"), seconds = 0, at = noon, bestScore = 17)
        assertEquals(600, streak.defaultDurationSeconds)
        assertEquals(17, streak.defaultPuzzleCount)
        assertNull(batch(account, ids = listOf("p1"), at = noon).defaultPuzzleCount)
    }

    @Test
    fun puzzleStreakIsNeverImportedAutomatically() = test {
        val account = account()
        assertFalse(batch(account, kind = LichessActivityBatch.STREAK, ids = listOf("s"), at = noon).importsAutomatically)
        assertTrue(batch(account, kind = LichessActivityBatch.STORM, ids = listOf("s"), at = noon).importsAutomatically)
    }

    @Test
    fun syncRunsFirstTimeThenWaitsOutTheInterval() {
        assertTrue(LichessActivityBatch.shouldSync(null, noon))
        assertFalse(LichessActivityBatch.shouldSync(noon, noon.plusSeconds(30)))
        assertFalse(LichessActivityBatch.shouldSync(noon, noon.plusSeconds(299)))
        assertTrue(LichessActivityBatch.shouldSync(noon, noon.plusSeconds(300)))
        assertTrue("A clock moved backwards", LichessActivityBatch.shouldSync(noon, noon.minusSeconds(60)))
    }

    // MARK: - Automatic import (Android: the store does what iOS's view model does)

    @Test
    fun automaticImportLogsEverythingButStreakAndUndoTakesItBack() = test {
        commitWeek(calendar.weekStart(noon), "puzzles" to 50, targetType = TargetType.COUNT)
        val account = account()
        store.saveLichessActivityBatch(batch(account, ids = (1..5).map { "p$it" }, seconds = 0, at = noon.minusSeconds(3600)))
        store.saveLichessActivityBatch(batch(account, kind = LichessActivityBatch.STREAK, ids = listOf("s"), seconds = 0, at = noon, bestScore = 9))

        val logged = store.importLichessActivityAutomatically()

        assertEquals(1, logged.size)
        assertEquals(listOf(LichessActivityBatch.STREAK), pending().map { it.kind })
        val activity = store.activities(Instant.EPOCH, noon.plusSeconds(86_400)).single()
        assertEquals("Never under a minute", 60, activity.duration)
        assertEquals(5, store.weeklyPlan(calendar.weekStart(noon))!!.weeklyGoals.single().currentValue)

        store.undoLichessImport(logged)

        assertTrue(store.activities(Instant.EPOCH, noon.plusSeconds(86_400)).isEmpty())
        assertEquals(0, store.weeklyPlan(calendar.weekStart(noon))!!.weeklyGoals.single().currentValue)
        assertEquals("Undone sessions are never offered again", listOf(LichessActivityBatch.STREAK), pending().map { it.kind })
    }

    // MARK: - Debug seeder

    @Test
    fun sampleSessionsBecomeFourOffersAndRemoveCleansUpWhatTheyLogged() = test {
        account()
        assertEquals(5, store.seedSampleLichessActivity())
        val offers = pending()
        assertEquals(4, offers.size)
        val puzzles = offers.single { it.kind == LichessActivityBatch.PUZZLE }
        assertEquals(18, puzzles.itemCount)

        assertTrue(store.acceptLichessActivityBatch(puzzles, durationSeconds = 25 * 60))
        assertEquals(1, store.removeSampleLichessActivity())
        assertTrue(pending().isEmpty())
        assertTrue(store.activities(Instant.EPOCH, noon.plusSeconds(86_400)).isEmpty())
    }
}
