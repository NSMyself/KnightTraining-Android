package com.knightindustries.knighttraining.core.model

import org.junit.Assert.assertEquals
import org.junit.Test

/** Pins iOS's Profile chart rules (ceaa131, 0fa1b2a), which iOS leaves untested. */
class ProgressChartTest {
    @Test
    fun aSmallGainCountsThroughAHundredPoints() {
        assertEquals(1420, ProgressChart.countingRating(1500, 1520, 0f))
        assertEquals(1520, ProgressChart.countingRating(1500, 1520, 1f))
        assertEquals(1470, ProgressChart.countingRating(1500, 1520, 0.5f))
    }

    @Test
    fun aBigChangeCountsFromTheFirstRatingEvenDownwards() {
        assertEquals(1600, ProgressChart.countingRating(1600, 1450, 0f))
        assertEquals(1450, ProgressChart.countingRating(1600, 1450, 1f))
        assertEquals("Exactly 100 apart counts from the first", 1400, ProgressChart.countingRating(1400, 1500, 0f))
    }

    @Test
    fun aSingleRatingCountsUpAHundred() {
        assertEquals(1400, ProgressChart.countingRating(1500, 1500, 0f))
    }

    @Test
    fun atMostFiveDatesEndingOnTheLatestWeek() {
        assertEquals(setOf(0, 1, 2, 3), ProgressChart.labeledWeeks(4))
        assertEquals(setOf(0, 1, 2, 3, 4), ProgressChart.labeledWeeks(5))
        assertEquals(setOf(1, 3, 5, 7, 9), ProgressChart.labeledWeeks(10))
        assertEquals(setOf(0, 3, 6, 9, 12), ProgressChart.labeledWeeks(13))
        assertEquals(emptySet<Int>(), ProgressChart.labeledWeeks(0))
    }
}
