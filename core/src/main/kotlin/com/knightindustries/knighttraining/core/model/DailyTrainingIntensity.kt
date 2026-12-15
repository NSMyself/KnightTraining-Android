package com.knightindustries.knighttraining.core.model

/** How hard a day was, for the Daily Activity grid (iOS `DailyTrainingIntensity`). */
enum class DailyTrainingIntensity {
    LIGHT, MODERATE, INTENSE;

    companion object {
        /**
         * Any tracked time colors the day (every session counts, however short); up to an hour
         * light, up to three moderate, beyond that intense. Exact on seconds: 60:59 is light.
         */
        fun ofSeconds(totalSeconds: Int): DailyTrainingIntensity? = when {
            totalSeconds < 1 -> null
            totalSeconds < 61 * 60 -> LIGHT
            totalSeconds < 181 * 60 -> MODERATE
            else -> INTENSE
        }

        /** Whole minutes, for illustrations that have no seconds (iOS `calculate(totalMinutes:)`). */
        fun ofMinutes(totalMinutes: Int): DailyTrainingIntensity? = ofSeconds(totalMinutes * 60)
    }
}
