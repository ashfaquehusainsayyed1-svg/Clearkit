package com.ashfaque.clearkit

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class BackNavigationTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    private fun dismissSplashAndIdle() {
        composeRule.waitForIdle()
        composeRule.mainClock.advanceTimeBy(1500L)
        composeRule.waitForIdle()
    }

    private fun pressSystemBack() {
        composeRule.runOnUiThread {
            composeRule.activity.onBackPressedDispatcher.onBackPressed()
        }
        composeRule.waitForIdle()
    }

    @Test
    fun `back on root home shows exit confirmation dialog and back dismisses dialog first`() {
        dismissSplashAndIdle()

        // First Back on root Home must show confirmation instead of exiting immediately
        pressSystemBack()
        assertFalse(composeRule.activity.isFinishing)
        composeRule.onNodeWithTag("exit_confirmation_dialog").assertIsDisplayed()

        // Pressing Back while dialog is open dismisses dialog instead of exiting
        pressSystemBack()
        assertFalse(composeRule.activity.isFinishing)
        composeRule.onNodeWithTag("exit_confirmation_dialog").assertDoesNotExist()
        composeRule.onNodeWithTag("select_video_button").assertIsDisplayed()

        // Confirming Exit finishes activity
        pressSystemBack()
        composeRule.onNodeWithTag("confirm_exit_button").performClick()
        composeRule.waitForIdle()
        assertTrue(composeRule.activity.isFinishing)
    }

    @Test
    fun `selecting quality presets updates mode without triggering ads and about or settings buttons are absent`() {
        dismissSplashAndIdle()

        // About and Settings buttons and screens must not exist
        composeRule.onNodeWithTag("about_licenses_button").assertDoesNotExist()
        composeRule.onNodeWithTag("settings_button").assertDoesNotExist()
        composeRule.onNodeWithTag("licenses_screen").assertDoesNotExist()
        composeRule.onNodeWithTag("hardware_diagnostics_dialog").assertDoesNotExist()

        // Tapping HD or 2K preset must NEVER show an internet/ad dialog
        composeRule.onNodeWithTag("mode_button_hd").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("internet_required_dialog").assertDoesNotExist()
        composeRule.onNodeWithTag("rewarded_unlock_dialog").assertDoesNotExist()

        composeRule.onNodeWithTag("mode_button_two_k").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("internet_required_dialog").assertDoesNotExist()
        composeRule.onNodeWithTag("rewarded_unlock_dialog").assertDoesNotExist()
    }
}
