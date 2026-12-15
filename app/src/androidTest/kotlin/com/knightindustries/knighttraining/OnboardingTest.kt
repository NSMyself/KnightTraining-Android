package com.knightindustries.knighttraining

import android.Manifest
import android.graphics.Bitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import com.knightindustries.knighttraining.core.store.deleteAllUserData
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import java.io.File

/**
 * The onboarding (iOS `KnightTrainingUITests`' three onboarding tests), through the semantics
 * tree. Test tags are iOS's accessibility identifiers. Screenshots land beside CoreLoopTest's.
 */
@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class OnboardingTest {
    private val compose = createAndroidComposeRule<MainActivity>()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(GrantPermissionRule.grant(Manifest.permission.POST_NOTIFICATIONS)).around(compose)

    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val container get() = AppContainer.from(context.applicationContext as KnightTrainingApplication)

    private fun text(id: Int, vararg args: Any) = context.getString(id, *args)

    @Before
    fun startOnboarding() {
        runBlocking {
            container.store.deleteAllUserData()
            container.preferences.resetRemindersOffer()
            // Connect shows only without a stored Lichess login.
            container.lichessCredentials.clear()
            container.preferences.setOnboardingCompleted(false)
        }
        container.sessions.clear()
        compose.waitUntilAtLeastOneExists(hasTestTag("onboarding-knight-next"), 10_000)
    }

    @After
    fun finishOnboarding() {
        runBlocking { container.preferences.completeOnboarding() }
    }

    private fun screenshot(name: String) {
        compose.waitForIdle()
        val bitmap = compose.onRoot().captureToImage().asAndroidBitmap()
        val dir = File(context.getExternalFilesDir(null), "screenshots").apply { mkdirs() }
        File(dir, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun tapButton(label: String) = compose.onNode(hasText(label) and hasClickAction()).performClick()

    /** Every page in order, Lichess and the plan declined: Home, with no plan builder over it. */
    @Test
    fun exploreFirstOpensHome() {
        compose.onNode(hasText(text(R.string.app_name))).assertExists()
        screenshot("30_onboarding_knight")
        compose.onNodeWithTag("onboarding-knight-next").performClick()

        compose.waitUntilAtLeastOneExists(hasText(text(R.string.onboarding_welcome_title)), 5_000)
        compose.onNode(hasContentDescription(text(R.string.onboarding_page_of, 1, 5))).assertExists()
        screenshot("31_onboarding_welcome")
        tapButton(text(R.string.onboarding_get_started))

        compose.waitUntilAtLeastOneExists(hasTestTag("onboarding-plan-title"), 5_000)
        compose.onNode(hasTestTag("onboarding-plan-title") and hasText(text(R.string.onboarding_plan_title))).assertExists()
        // Skip is in the top end corner.
        val root = compose.onRoot().getBoundsInRoot()
        val skip = compose.onNodeWithTag("onboarding-skip-plan").getBoundsInRoot()
        assertTrue("Skip sits on the end half", (skip.left + skip.right) / 2 > root.width / 2)
        assertTrue("Skip sits in the top quarter", skip.bottom < root.top + root.height / 4)
        screenshot("32_onboarding_plan")
        tapButton(text(R.string.continue_action))

        // Connect, with "Not now" right under it rather than in a corner.
        compose.waitUntilAtLeastOneExists(hasText(text(R.string.onboarding_connect_lichess)) and hasClickAction(), 5_000)
        val connect = compose.onNode(hasText(text(R.string.onboarding_connect_lichess)) and hasClickAction()).getBoundsInRoot()
        val notNow = compose.onNodeWithTag("onboarding-skip-lichess").getBoundsInRoot()
        assertTrue("Not now sits under Connect", notNow.top >= connect.bottom)
        screenshot("33_onboarding_lichess")
        compose.onNodeWithTag("onboarding-skip-lichess").performClick()

        compose.waitUntilAtLeastOneExists(hasText(text(R.string.onboarding_resources_title)), 5_000)
        screenshot("34_onboarding_resources")
        tapButton(text(R.string.continue_action))

        compose.waitUntilAtLeastOneExists(hasText(text(R.string.onboarding_first_plan_title)), 5_000)
        compose.onNode(hasText(text(R.string.onboarding_create_plan)) and hasClickAction()).assertExists()
        screenshot("35_onboarding_first_plan")
        compose.onNodeWithTag("onboarding-skip-first-plan").performClick()

        compose.waitUntilAtLeastOneExists(hasText(text(R.string.no_plan_title)), 10_000)
        compose.waitUntilDoesNotExist(hasText(text(R.string.import_template)), 2_000)
        runBlocking { assertTrue(container.preferences.hasCompletedOnboarding.first()) }
    }

    /** Skip on the plan page lands on the resources page, past Lichess, still in onboarding. */
    @Test
    fun skipLandsOnResources() {
        compose.onNodeWithTag("onboarding-knight-next").performClick()
        compose.waitUntilAtLeastOneExists(hasText(text(R.string.onboarding_get_started)) and hasClickAction(), 5_000)
        tapButton(text(R.string.onboarding_get_started))
        compose.waitUntilAtLeastOneExists(hasTestTag("onboarding-skip-plan"), 5_000)
        compose.onNodeWithTag("onboarding-skip-plan").performClick()

        compose.waitUntilAtLeastOneExists(hasText(text(R.string.onboarding_resources_title)), 5_000)
        compose.onNode(hasText(text(R.string.continue_action)) and hasClickAction()).assertExists()
        compose.onNode(hasText(text(R.string.tab_home))).assertDoesNotExist()
    }

    /**
     * Swiping through every page, then "Create a Training Plan": Home opens with the plan builder
     * over it, and saving commits this week (iOS `testSpanishScreenshotTour`, in English; its
     * reminders-offer checks belong with the offer's own tests).
     */
    @Test
    fun swipeTourThenCreatePlanCommitsTheWeek() {
        val titles = listOf(
            R.string.onboarding_welcome_title,
            R.string.onboarding_plan_title,
            R.string.onboarding_lichess_title,
            R.string.onboarding_resources_title,
            R.string.onboarding_first_plan_title,
        )
        titles.forEach { title ->
            compose.onNodeWithTag("onboarding-pager").performTouchInput { swipeLeft() }
            compose.waitUntilAtLeastOneExists(hasText(text(title)) and hasTestTagStartingWith("onboarding-"), 5_000)
        }

        tapButton(text(R.string.onboarding_create_plan))
        compose.waitUntilAtLeastOneExists(hasText(text(R.string.import_template)), 10_000)
        compose.onNode(hasText(text(R.string.import_template))).performClick()
        compose.waitUntilAtLeastOneExists(hasText(text(R.string.preset_tactics_title)), 5_000)
        compose.onNode(hasText(text(R.string.preset_tactics_title))).performClick()
        tapButton(text(R.string.import_action))
        compose.waitUntilAtLeastOneExists(hasText(text(R.string.preset_item_puzzles_tactical)), 5_000)
        tapButton(text(R.string.save))

        // Back on Home, this week committed.
        compose.waitUntilAtLeastOneExists(hasText("0/60"), 10_000)
        runBlocking { assertTrue(container.preferences.hasCompletedOnboarding.first()) }
    }

    private fun hasTestTagStartingWith(prefix: String) = SemanticsMatcher("test tag starts with $prefix") { node ->
        node.config.getOrElseNullable(SemanticsProperties.TestTag) { null }?.startsWith(prefix) == true
    }
}
