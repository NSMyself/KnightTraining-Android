package com.knightindustries.knighttraining.core.model

import java.time.Instant
import java.time.ZoneId
import java.util.UUID

/**
 * Lichess games, puzzles, Storm or Streak runs detected close together, offered as one "we noticed
 * you…" banner. Persisted so the offer survives a relaunch and an answer is remembered: nothing is
 * ever offered twice. It only becomes training history once accepted, through `logSession`.
 *
 * One type for every kind (iOS docs/lichess.md, "One generalized pipeline"); detection stays per
 * kind because each kind's data is genuinely different.
 */
data class LichessActivityBatch(
    val id: UUID = UUID.randomUUID(),
    val accountId: UUID,
    val kind: String,
    /** Games only: a [TimeControl.Category] name in lower case (`rapid`, `classical`, `blitz`). */
    val category: String? = null,
    /** Lichess ids in order, and the dedup key for games and puzzles. Storm/Streak use a placeholder. */
    val externalIds: List<String>,
    val itemCount: Int,
    /**
     * Games: measured, the sum of each game's own span. Puzzles: the batch's bounding box, an
     * estimate. Storm: Lichess's own time delta. Streak: 0, the popup asks.
     */
    val totalDurationSeconds: Int,
    /** Games only: the most common exact time control, in [TimeControl.label] form. */
    val timeControlLabel: String? = null,
    val firstItemAt: Instant,
    val lastItemAt: Instant,
    /** Streak only: a best score one of the new runs set, which pre-fills the puzzle count. */
    val bestScore: Int? = null,
    val status: String = PENDING,
    val activityId: UUID? = null,
    val createdAt: Instant = Instant.now(),
) {
    val isGame: Boolean get() = kind == GAME
    val isStorm: Boolean get() = kind == STORM
    val isStreak: Boolean get() = kind == STREAK

    /** Storm and Streak are still puzzle-solving: credited as Puzzles, never Playing. */
    val activityTypeCode: String get() = if (kind == GAME) ActivityType.PLAYING else ActivityType.PUZZLES

    val timeControlCategory: TimeControl.Category?
        get() = category?.let { name -> TimeControl.Category.entries.firstOrNull { it.name.equals(name, ignoreCase = true) } }

    /**
     * When the logged activity starts. A Streak batch's window is just the gap between two syncs,
     * possibly days wide, so it's anchored at the sync that saw the runs and backdated by the
     * confirmed duration instead.
     */
    fun startedAt(durationSeconds: Int): Instant =
        if (isStreak) lastItemAt.minusSeconds(durationSeconds.toLong()) else firstItemAt

    val isPending: Boolean get() = status == PENDING

    /**
     * The moment the batch is dated by: a Streak batch's [firstItemAt] is only the previous sync,
     * possibly days earlier, so it's the sync that saw the runs, as its logged activity is.
     */
    val anchorDate: Instant get() = if (isStreak) lastItemAt else firstItemAt

    /**
     * Whether [other] is more of the same sitting's offer (iOS `canMerge`): both pending, same
     * account, kind and game category, anchored on the same local day in [zone]. Never across
     * days: one activity carries one date, and merging could move training into the wrong week.
     */
    fun canMerge(other: LichessActivityBatch, zone: ZoneId): Boolean =
        isPending && other.isPending &&
            accountId == other.accountId &&
            kind == other.kind &&
            category == other.category &&
            anchorDate.atZone(zone).toLocalDate() == other.anchorDate.atZone(zone).toLocalDate()

    /**
     * This batch with [other] folded in, keeping this one's identity and answer (iOS `merging`).
     * Durations add up rather than spanning both: each already leaves out its own idle time, and a
     * puzzle batch's bounding box would otherwise swallow the hours between two sittings.
     */
    fun merging(other: LichessActivityBatch): LichessActivityBatch {
        val majority = if (other.itemCount > itemCount) other else this
        return copy(
            externalIds = externalIds + other.externalIds.filter { it !in externalIds },
            itemCount = itemCount + other.itemCount,
            totalDurationSeconds = totalDurationSeconds + other.totalDurationSeconds,
            timeControlLabel = majority.timeControlLabel ?: timeControlLabel ?: other.timeControlLabel,
            firstItemAt = minOf(firstItemAt, other.firstItemAt),
            lastItemAt = maxOf(lastItemAt, other.lastItemAt),
            bestScore = listOfNotNull(bestScore, other.bestScore).maxOrNull(),
        )
    }

    /**
     * What "Add all" and automatic import log without asking (iOS `defaultDuration`): a Streak's
     * guess, since Lichess records no time for it, else the measured time, never under a minute.
     */
    val defaultDurationSeconds: Int get() = if (isStreak) DEFAULT_STREAK_MINUTES * 60 else maxOf(60, totalDurationSeconds)

    /** A Streak's puzzle count without asking: the best score the runs set. Other kinds count items. */
    val defaultPuzzleCount: Int? get() = if (isStreak) bestScore else null

    /** Automatic import takes every kind but Streak, which has neither a time nor a puzzle count. */
    val importsAutomatically: Boolean get() = !isStreak

    companion object {
        const val GAME = "game"
        const val PUZZLE = "puzzle"
        const val STORM = "storm"
        const val STREAK = "streak"

        const val PENDING = "pending"
        const val ACCEPTED = "accepted"
        const val DECLINED = "declined"

        /** How long a pause still reads as the same sitting, for games and puzzles alike. */
        const val BATCH_GAP_SECONDS = 60L * 60

        /** A Streak's starting guess: Lichess doesn't record how long the runs took. */
        const val DEFAULT_STREAK_MINUTES = 10

        /** Lichess is checked for new activity at most this often (iOS `minimumSyncInterval`). */
        const val MINIMUM_SYNC_INTERVAL_SECONDS = 5L * 60

        /**
         * Whether an activity sync may start (iOS `shouldSync`): the first time, once the interval
         * has passed, or when the clock moved backwards.
         */
        fun shouldSync(lastStartedAt: Instant?, now: Instant): Boolean {
            if (lastStartedAt == null) return true
            val elapsed = now.epochSecond - lastStartedAt.epochSecond
            return elapsed < 0 || elapsed >= MINIMUM_SYNC_INTERVAL_SECONDS
        }
    }
}

/** One UTC day of Puzzle Streak activity from Lichess's activity feed. `start` inclusive, `end` exclusive. */
data class LichessStreakDay(val start: Instant, val end: Instant, val runs: Int, val score: Int) {
    fun contains(instant: Instant): Boolean = !instant.isBefore(start) && instant.isBefore(end)
}

/**
 * Which Puzzle Streak runs are new since the last sync. The saved state is the run count and best
 * score of the day that contained the last sync; Lichess's all-time totals missed runs (iOS
 * 2026-10-11).
 */
object LichessStreakDetection {
    data class Result(
        val newRuns: Int,
        /** A best one of the new runs set, when it can be pinned on them; `null` otherwise. */
        val bestScore: Int?,
        /** What to save as the new state, for the day containing `now` (0 with no runs yet). */
        val runsForCurrentDay: Int,
        val scoreForCurrentDay: Int,
    )

    fun detect(days: List<LichessStreakDay>, lastSyncAt: Instant, runsAccounted: Int, scoreAccounted: Int, now: Instant): Result {
        var newRuns = 0
        var bestScore: Int? = null
        for (day in days) {
            if (day.contains(lastSyncAt)) {
                // Same day as the last sync: only the growth since then is new; a drop counts as nothing.
                newRuns += maxOf(0, day.runs - runsAccounted)
                if (day.runs > runsAccounted && day.score > scoreAccounted) bestScore = maxOf(bestScore ?: 0, day.score)
            } else if (day.start.isAfter(lastSyncAt)) {
                newRuns += day.runs
                if (day.runs > 0) bestScore = maxOf(bestScore ?: 0, day.score)
            }
        }
        val currentDay = days.firstOrNull { it.contains(now) }
        return Result(newRuns, bestScore, currentDay?.runs ?: 0, currentDay?.score ?: 0)
    }
}
