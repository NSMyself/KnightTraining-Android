package com.knightindustries.knighttraining

import android.Manifest
import android.graphics.Bitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import com.knightindustries.knighttraining.core.store.deleteAllUserData
import com.knightindustries.knighttraining.feature.about.ThankYou
import kotlinx.coroutines.runBlocking
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import java.io.File

/** Profile › About: the version, Thank you, and the generated open-source licenses with their text. */
@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class AboutTest {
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
    }

    private fun text(id: Int) = context.getString(id)

    private fun screenshot(name: String) {
        compose.waitForIdle()
        val bitmap = compose.onRoot().captureToImage().asAndroidBitmap()
        val dir = File(context.getExternalFilesDir(null), "screenshots").apply { mkdirs() }
        File(dir, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun openAbout(row: Int) {
        compose.waitUntilAtLeastOneExists(hasText(text(R.string.tab_profile)), 10_000)
        compose.onNodeWithText(text(R.string.tab_profile)).performClick()
        compose.onNodeWithText("${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})").performScrollTo()
        screenshot("90_about_section")
        compose.onNodeWithText(text(row)).performScrollTo().performClick()
    }

    @Test
    fun thankYouListsEveryName() {
        openAbout(R.string.thank_you)
        compose.waitUntilAtLeastOneExists(hasText(text(R.string.thank_you_body)), 5_000)
        ThankYou.names.forEach { compose.onNodeWithText(it).performScrollTo() }
        screenshot("91_thank_you")
        compose.onNodeWithContentDescription(text(R.string.back)).performClick()
        compose.waitUntilAtLeastOneExists(hasText(text(R.string.open_source_licenses)), 5_000)
    }

    /** A second tap on Back while the screen animates out closes only that screen (it used to pop Profile, then Home, and crash). */
    @Test
    fun doubleTappingBackClosesOnlyThatScreen() {
        openAbout(R.string.thank_you)
        compose.waitUntilAtLeastOneExists(hasText(text(R.string.thank_you_body)), 5_000)
        compose.mainClock.autoAdvance = false
        compose.onNodeWithContentDescription(text(R.string.back)).performClick()
        compose.mainClock.advanceTimeByFrame()
        compose.onNodeWithContentDescription(text(R.string.back)).performClick()
        compose.mainClock.autoAdvance = true
        compose.waitUntilAtLeastOneExists(hasText(text(R.string.open_source_licenses)), 5_000)
    }

    @Test
    fun licensesShowEachLibrarysText() {
        openAbout(R.string.open_source_licenses)
        // Lazy: wait for the first rows, then scroll to one far down.
        compose.waitUntilAtLeastOneExists(hasText("Apache-2.0", substring = true), 10_000)
        screenshot("92_licenses")
        compose.onNode(hasScrollAction()).performScrollToNode(hasText("okhttp"))
        compose.onNodeWithText("okhttp").performClick()
        // The full Apache notice, verbatim.
        compose.waitUntilAtLeastOneExists(hasText("Apache License", substring = true), 5_000)
        compose.waitUntilAtLeastOneExists(hasText(text(R.string.view_source)), 5_000)
        screenshot("93_license_text")
    }
}
