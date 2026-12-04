package com.example

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import com.example.ui.AppNavigationController
import com.example.ui.AppRoute
import org.junit.Assert.assertEquals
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
    fun `appNavigationController maintains stack order and deduplicates consecutive routes`() {
        val controller = AppNavigationController()
        assertEquals(listOf(AppRoute.Home), controller.backStack)
        assertFalse(controller.popBack())

        controller.navigateTo(AppRoute.HardwareSettings)
        controller.navigateTo(AppRoute.HardwareSettings)
        assertEquals(listOf(AppRoute.Home, AppRoute.HardwareSettings), controller.backStack)

        controller.navigateTo(AppRoute.Licenses)
        assertEquals(
            listOf(AppRoute.Home, AppRoute.HardwareSettings, AppRoute.Licenses),
            controller.backStack
        )

        assertTrue(controller.popBack())
        assertEquals(AppRoute.HardwareSettings, controller.currentRoute)

        assertTrue(controller.popBack())
        assertEquals(AppRoute.Home, controller.currentRoute)
        assertFalse(controller.popBack())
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
    fun `back restores Home to HardwareSettings to Licenses stack in exact reverse order`() {
        dismissSplashAndIdle()

        composeRule.onNodeWithTag("settings_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("hardware_diagnostics_dialog").assertIsDisplayed()
        listOf("Real-ESRGAN", "DnCNN", "ONNX", "OpenCV", "Vulkan", "OpenCL", "NNAPI", "GLES", "CPU", "GPU", "NPU").forEach { term ->
            composeRule.onNodeWithText(term, substring = true, ignoreCase = true).assertDoesNotExist()
        }

        composeRule.onNodeWithTag("dialog_about_licenses_button").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("licenses_screen").assertIsDisplayed()
        composeRule.onNodeWithTag("hardware_diagnostics_dialog").assertDoesNotExist()

        // Back from Licenses returns to HardwareSettings (Settings dialog)
        pressSystemBack()
        assertFalse(composeRule.activity.isFinishing)
        composeRule.onNodeWithTag("licenses_screen").assertDoesNotExist()
        composeRule.onNodeWithTag("hardware_diagnostics_dialog").assertIsDisplayed()

        // Back from HardwareSettings returns to Home
        pressSystemBack()
        assertFalse(composeRule.activity.isFinishing)
        composeRule.onNodeWithTag("hardware_diagnostics_dialog").assertDoesNotExist()
        composeRule.onNodeWithTag("select_video_button").assertIsDisplayed()

        // Back on Home opens exit confirmation
        pressSystemBack()
        composeRule.onNodeWithTag("exit_confirmation_dialog").assertIsDisplayed()
    }

    @Test
    fun `back inside LicensesAndAboutScreen returns from detail document viewer to source tab first`() {
        dismissSplashAndIdle()

        composeRule.onNodeWithTag("about_licenses_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("licenses_screen").assertIsDisplayed()

        // Ensure no internal model, library, or hardware names appear anywhere on About screen
        listOf("Real-ESRGAN", "DnCNN", "ONNX", "OpenCV", "MediaCodec", "TensorFlow", "Vulkan", "NNAPI").forEach { term ->
            composeRule.onNodeWithText(term, substring = true, ignoreCase = true).assertDoesNotExist()
        }

        // Drill from Overview tab (0) into Legal viewer (3)
        composeRule.onNodeWithTag("view_full_licenses_button").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("full_notice_viewer").assertIsDisplayed()

        // Back returns to Overview tab (0), keeping About screen open
        pressSystemBack()
        composeRule.onNodeWithTag("licenses_screen").assertIsDisplayed()
        composeRule.onNodeWithTag("full_notice_viewer").assertDoesNotExist()
        composeRule.onNodeWithTag("view_full_licenses_button").performScrollTo().assertIsDisplayed()

        // Switch to Features tab (1) and open Usage Guidelines detail
        composeRule.onNodeWithTag("license_tab_1").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("features_list")
            .performScrollToNode(hasTestTag("feature_guidelines_button"))
        composeRule.onNodeWithTag("feature_guidelines_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("full_notice_viewer").assertIsDisplayed()

        // Back returns to Features tab (1)
        pressSystemBack()
        composeRule.onNodeWithTag("licenses_screen").assertIsDisplayed()
        composeRule.onNodeWithTag("full_notice_viewer").assertDoesNotExist()
        composeRule.onNodeWithTag("features_list")
            .performScrollToNode(hasTestTag("feature_guidelines_button"))
        composeRule.onNodeWithTag("feature_guidelines_button").assertIsDisplayed()

        // Back from Features tab returns to Home
        pressSystemBack()
        assertFalse(composeRule.activity.isFinishing)
        composeRule.onNodeWithTag("licenses_screen").assertDoesNotExist()
        composeRule.onNodeWithTag("select_video_button").assertIsDisplayed()
    }

    @Test
    fun `selecting quality presets updates mode without triggering ads and settings shows privacy preferences`() {
        dismissSplashAndIdle()

        // Tapping HD or 2K preset must NEVER show an internet/ad dialog
        composeRule.onNodeWithTag("mode_button_hd").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("internet_required_dialog").assertDoesNotExist()
        composeRule.onNodeWithTag("rewarded_unlock_dialog").assertDoesNotExist()

        composeRule.onNodeWithTag("mode_button_two_k").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("internet_required_dialog").assertDoesNotExist()
        composeRule.onNodeWithTag("rewarded_unlock_dialog").assertDoesNotExist()

        // Settings dialog exposes Privacy & Ad Preferences
        composeRule.onNodeWithTag("settings_button").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("hardware_diagnostics_dialog").assertIsDisplayed()
        composeRule.onNodeWithTag("privacy_preferences_button").performScrollTo().assertIsDisplayed()

        pressSystemBack()
        assertFalse(composeRule.activity.isFinishing)
        composeRule.onNodeWithTag("hardware_diagnostics_dialog").assertDoesNotExist()
    }
}
