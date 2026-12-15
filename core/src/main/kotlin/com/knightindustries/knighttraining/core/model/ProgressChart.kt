package com.knightindustries.knighttraining.core.model

import kotlin.math.abs
import kotlin.math.ceil

/** The Profile Progress chart's rules with numbers in them (iOS `ProfileChartStyle`, 2026-12-15). */
object ProgressChart {
    /** The rating headline always counts through at least this many points. */
    const val MINIMUM_RATING_COUNT = 100

    /** At most this many dates under the chart. */
    const val MAX_DATE_LABELS = 5

    /**
     * The rating shown at [reveal] (0…1) of the chart's reveal: from the first rating on the line
     * to the latest, or from 100 below the latest when they're closer than that, so the count is
     * always worth watching. Counts down when the rating fell.
     */
    fun countingRating(first: Int, latest: Int, reveal: Float): Int {
        val start = if (abs(latest - first) >= MINIMUM_RATING_COUNT) first else latest - MINIMUM_RATING_COUNT
        return Math.round(start + (latest - start) * reveal.coerceIn(0f, 1f))
    }

    /**
     * Which of [count] weeks get a date (iOS `labeledWeeks`): every `ceil(count / 5)`-th, counting
     * back from the latest, which is always labelled.
     */
    fun labeledWeeks(count: Int): Set<Int> {
        if (count <= 0) return emptySet()
        val step = maxOf(1, ceil(count / MAX_DATE_LABELS.toDouble()).toInt())
        return (count - 1 downTo 0 step step).toSet()
    }
}
