package com.drrestore.app

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.LargeTest
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The shell is the only screen every user sees, so it gets its own on-device check: the wordmark, the
 * build tag it prints, both tabs, and both pages actually rendering after a tab switch.
 */
@RunWith(AndroidJUnit4::class)
@LargeTest
class ShellUiTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    @Test
    fun shellShowsWordmarkBuildTagAndBothPages() {
        composeRule.waitForIdle()
        composeRule.onNodeWithText("DR-RESTORE").assertIsDisplayed()
        composeRule.onNodeWithText("v" + BuildConfig.VERSION_NAME).assertIsDisplayed()

        // the app opens on the probe tab
        composeRule.onNodeWithText("What this phone allows").assertIsDisplayed()
        captureScreen(composeRule, "ui-probe")

        composeRule.onNodeWithText("Recover").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("All-files settings").assertIsDisplayed()
        composeRule.onNodeWithText("Run scan").assertIsDisplayed()
        captureScreen(composeRule, "ui-recover")

        composeRule.onNodeWithText("Probe").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("What this phone allows").assertIsDisplayed()
    }
}
