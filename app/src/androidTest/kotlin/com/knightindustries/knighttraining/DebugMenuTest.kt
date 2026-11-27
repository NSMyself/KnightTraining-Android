package com.knightindustries.knighttraining

import android.Manifest
import android.graphics.Bitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import com.knightindustries.knighttraining.core.store.NewBlock
import com.knightindustries.knighttraining.core.model.TargetType
import com.knightindustries.knighttraining.core.model.WeekCalendar
import com.knightindustries.knighttraining.core.store.DebugSeed
import com.knightindustries.knighttraining.core.store.allPlanTemplates
import com.knightindustries.knighttraining.core.store.createPlan
import com.knightindustries.knighttraining.core.store.deleteAllUserData
import com.knightindustries.knighttraining.core.store.weeklyPlan
import com.knightindustries.knighttraining.debug.FeatureFlag
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import java.io.File
import java.time.Instant

/** The debug menu: reached from Profile, a flag overridden and reset, a seeder, a confirmed action, and the review preview. */
@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class DebugMenuTest {
    private val compose = createAndroidComposeRule<MainActivity>()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(GrantPermissionRule.grant(Manifest.permission.POST_NOTIFICATIONS)).around(compose)

    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val container get() = AppContainer.from(context.applicationContext as KnightTrainingApplication)

    @Before
    fun startClean() = runBlocking {
        container.store.deleteAllUserData()
        container.preferences.completeOnboarding()
        container.sessions.clear()
        FeatureFlag.entries.forEach(container.featureFlags::reset)
    }

    @After
    fun resetFlags() = FeatureFlag.entries.forEach(container.featureFlags::reset)

    private fun screenshot(name: String) {
        compose.waitForIdle()
        val bitmap = compose.onRoot().captureToImage().asAndroidBitmap()
        val dir = File(context.getExternalFilesDir(null), "screenshots").apply { mkdirs() }
        File(dir, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun openMenu() {
        compose.waitUntilAtLeastOneExists(hasText(context.getString(R.string.tab_profile)), 10_000)
        compose.onNodeWithText(context.getString(R.string.tab_profile)).performClick()
        compose.onNodeWithText("Debug menu").performScrollTo().performClick()
        compose.waitUntilAtLeastOneExists(hasText("Feature flags"), 5_000)
    }

    private fun tap(label: String) {
        compose.onNode(hasScrollAction()).performScrollToNode(hasText(label))
        compose.onNodeWithText(label).performClick()
    }

    private fun dismiss(expecting: String) {
        compose.waitUntilAtLeastOneExists(hasText(expecting, substring = true), 10_000)
        compose.onNodeWithText("OK").performClick()
    }

    @Test
    fun aFlagIsOverriddenThenReset() {
        openMenu()
        screenshot("95_debug_menu")
        tap(FeatureFlag.SUGGEST_A_PLAN.title)
        compose.waitUntil(5_000) { !container.featureFlags.isEnabled(FeatureFlag.SUGGEST_A_PLAN) }
        tap("Reset to default")
        compose.waitUntil(5_000) { container.featureFlags.isEnabled(FeatureFlag.SUGGEST_A_PLAN) && !container.featureFlags.isOverridden(FeatureFlag.SUGGEST_A_PLAN) }
    }

    @Test
    fun seedersAndTheConfirmedCompleteAction() {
        runBlocking {
            container.store.createPlan("Week", listOf(NewBlock(null, container.store.activityType("puzzles")!!, TargetType.COUNT, 10)), "Untitled", { "Untitled ($it)" })
        }
        openMenu()
        tap("Seed 5 weeks of study logs")
        dismiss("Seeded 5 weeks")
        assertEquals(4, runBlocking { container.store.allPlanTemplates().count { it.name == DebugSeed.STUDY_LOG_PLAN_NAME } })

        tap("Complete this week's plan")
        compose.onNodeWithText("Go ahead").performClick()
        // The week completes, so the celebration may come up over the result; either way the goal is done.
        compose.waitUntil(10_000) {
            runBlocking { container.store.weeklyPlan(WeekCalendar.system().weekStart(Instant.now()))!!.weeklyGoals.all { it.isCompleted } }
        }
    }

    @Test
    fun previewingTheReviewOpensItOnASeededWeek() {
        openMenu()
        tap("Preview weekly review")
        compose.waitUntilAtLeastOneExists(hasText("Endgame practice is paying off.", substring = true), 10_000)
        screenshot("96_debug_review_preview")
        val lastWeek = WeekCalendar.system().weekStart(Instant.now()).minusWeeks(1)
        val plan = runBlocking { container.store.weeklyPlan(lastWeek) }
        assertTrue(plan != null)
        assertFalse(plan!!.weeklyGoals.isEmpty())
    }
}
