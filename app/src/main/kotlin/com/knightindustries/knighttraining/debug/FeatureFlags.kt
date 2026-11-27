package com.knightindustries.knighttraining.debug

import android.content.Context
import androidx.core.content.edit
import com.knightindustries.knighttraining.BuildConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * iOS's `FeatureFlag`s that Android has a feature for, same names and defaults. Chess.com and the
 * book scanner aren't ported, so their flags aren't either.
 */
enum class FeatureFlag(val title: String, val summary: String, val defaultValue: Boolean) {
    SUGGEST_A_PLAN(
        "Suggest a plan",
        "Suggest a plan in the plan builder: sized to weekly hours from your history, focus, note and rating.",
        true, // On since 2026-10-28 on iOS; the flag stays as a kill switch.
    ),
    REVIEW_REQUESTS(
        "Review requests",
        "Ask for a Play Store review after completing a weekly plan, gated by streak milestones.",
        false, // Unproven in production: a kill switch until it is. Turn on together with iOS.
    ),
    WEEKLY_COACH_TIP(
        "Weekly Coach Tip",
        "On-device coach tip after a real weekly review (Gemini Nano). Debug builds only, whatever this says.",
        true,
    ),
    ;

    val storageKey: String get() = "featureFlag.${name.lowercase()}"
}

/**
 * Runtime feature gating (iOS `FeatureFlagService`), overridable from the debug menu and kept
 * across launches. Overrides only count where the debug menu exists ([BuildEnvironment]): a
 * release build always gets the defaults, even if a debug build once ran on the same phone.
 */
class FeatureFlags(context: Context) {
    private val preferences = context.getSharedPreferences("feature_flags", Context.MODE_PRIVATE)
    private val overrides = MutableStateFlow(read())

    /** Every override, for the debug menu to redraw from. */
    val changes: StateFlow<Map<FeatureFlag, Boolean>> = overrides.asStateFlow()

    fun isEnabled(flag: FeatureFlag): Boolean = (if (BuildEnvironment.allowsDebugMenu) overrides.value[flag] else null) ?: flag.defaultValue

    fun isOverridden(flag: FeatureFlag): Boolean = flag in overrides.value

    fun setEnabled(flag: FeatureFlag, enabled: Boolean) {
        preferences.edit { putBoolean(flag.storageKey, enabled) }
        overrides.value = overrides.value + (flag to enabled)
    }

    /** Back to [FeatureFlag.defaultValue]. */
    fun reset(flag: FeatureFlag) {
        preferences.edit { remove(flag.storageKey) }
        overrides.value = overrides.value - flag
    }

    private fun read(): Map<FeatureFlag, Boolean> =
        FeatureFlag.entries.filter { preferences.contains(it.storageKey) }.associateWith { preferences.getBoolean(it.storageKey, it.defaultValue) }
}

/**
 * Which kind of build this is (iOS `BuildEnvironment`). iOS opens its debug menu in DEBUG and
 * TestFlight; Android can't tell a Play testing track from production, so it's debug builds only,
 * the same line the coach already follows.
 */
object BuildEnvironment {
    val allowsDebugMenu: Boolean get() = BuildConfig.DEBUG

    /** Same line, named for real (if experimental) features rather than the menu. */
    val allowsExperimentalFeatures: Boolean get() = allowsDebugMenu

    val releaseStage: String get() = if (BuildConfig.DEBUG) "development" else "production"
}
