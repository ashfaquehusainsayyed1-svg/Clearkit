package com.ashfaque.clearkit

import android.graphics.BitmapFactory
import androidx.core.content.ContextCompat

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.test.core.app.ApplicationProvider
import com.ashfaque.clearkit.ads.AdGateDecision
import com.ashfaque.clearkit.ads.AdGatePolicy
import com.ashfaque.clearkit.ads.AdManager
import com.ashfaque.clearkit.ads.ExportAdDecision
import com.ashfaque.clearkit.engine.EnhancementProfileRepository
import com.ashfaque.clearkit.model.EnhancementMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

    @Test
    fun `app name and bundled offline AI assets and preset tile profiles are present`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        assertEquals("ClearKit", context.getString(R.string.app_name))
        assertTrue(ContextCompat.getDrawable(context, R.drawable.splash_background) != null)
        assertTrue(ContextCompat.getDrawable(context, R.drawable.ic_launcher_foreground) != null)
        val logoRes = context.resources.openRawResource(R.drawable.video_enhancer_logo).use {
            BitmapFactory.decodeStream(it)
        }
        assertTrue("Video Enhancer logo bitmap must decode cleanly", logoRes != null && logoRes.width > 0)

        val requiredAssets = listOf(
            "ai_models/realesrgan/realesr_general_x4v3.onnx",
            "ai_models/denoise/dncnn.onnx",
            "processing/enhancement_profiles.json",
            "configuration/device_profiles.json"
        )
        for (asset in requiredAssets) {
            val bytes = context.assets.open(asset).use { it.readBytes() }
            assertTrue("Asset $asset should be non-empty", bytes.isNotEmpty())
        }
        assertTrue(
            "YuNet face model must be completely removed",
            runCatching {
                context.assets.open("ai_models/face_enhancement/face_detection_yunet_2023mar.onnx").close()
            }.isFailure
        )

        // DnCNN was re-exported as a single self-contained FP32 ONNX model (~2.2 MB) with inline weights
        val dncnnBytes = context.assets.open("ai_models/denoise/dncnn.onnx").use { it.readBytes() }
        assertTrue("dncnn.onnx must contain inline FP32 weights (> 2 MB)", dncnnBytes.size > 2_000_000)
        val dncnnTailAndHeader = String(dncnnBytes, Charsets.ISO_8859_1)
        assertFalse("dncnn.onnx must not depend on external dncnn.data", dncnnTailAndHeader.contains("dncnn.data"))

        // Verify all four enhancement presets load with exact colour, AI, and tile config
        val profiles = EnhancementProfileRepository(context).loadProfiles()
        assertEquals(4, profiles.size)

        val c1 = profiles.getValue(EnhancementMode.HD)
        assertEquals("HD", c1.displayName)
        assertFalse(c1.preserveOriginalResolution)
        assertEquals(1024, c1.targetLongEdge)
        assertEquals(576, c1.targetShortEdge)
        assertEquals(1024, c1.maxOutputLongEdge)
        assertEquals(1.0f, c1.targetScaleFactor, 0.01f)
        assertTrue(c1.useTiledInference)
        assertEquals(192, c1.aiTileSize)
        assertEquals(1, c1.targetTilesPerFrame)
        assertEquals(58f, c1.aiStrengthPercent, 0.01f)
        assertEquals(34f, c1.dncnnStrengthPercent, 0.01f)

        val c2 = profiles.getValue(EnhancementMode.HD_PLUS)
        assertEquals("HD+", c2.displayName)
        assertFalse(c2.preserveOriginalResolution)
        assertEquals(1152, c2.targetLongEdge)
        assertEquals(648, c2.targetShortEdge)
        assertEquals(2.0f, c2.targetScaleFactor, 0.01f)
        assertEquals(1152, c2.maxOutputLongEdge)
        assertEquals(192, c2.aiTileSize)
        assertEquals(2, c2.targetTilesPerFrame)
        assertEquals(72f, c2.aiStrengthPercent, 0.01f)
        assertEquals(48f, c2.dncnnStrengthPercent, 0.01f)

        val c3 = profiles.getValue(EnhancementMode.FHD)
        assertEquals("FHD", c3.displayName)
        assertFalse(c3.preserveOriginalResolution)
        assertEquals(1440, c3.targetLongEdge)
        assertEquals(810, c3.targetShortEdge)
        assertEquals(3.0f, c3.targetScaleFactor, 0.01f)
        assertEquals(1440, c3.maxOutputLongEdge)
        assertEquals(224, c3.aiTileSize)
        assertEquals(3, c3.targetTilesPerFrame)
        assertEquals(82f, c3.aiStrengthPercent, 0.01f)
        assertEquals(62f, c3.dncnnStrengthPercent, 0.01f)

        val c4 = profiles.getValue(EnhancementMode.TWO_K)
        assertEquals("2K", c4.displayName)
        assertFalse(c4.preserveOriginalResolution)
        assertEquals(1920, c4.targetLongEdge)
        assertEquals(1080, c4.targetShortEdge)
        assertEquals(4.0f, c4.targetScaleFactor, 0.01f)
        assertEquals(1920, c4.maxOutputLongEdge)
        assertEquals(256, c4.aiTileSize)
        assertEquals(4, c4.targetTilesPerFrame)
        assertEquals(86f, c4.aiStrengthPercent, 0.01f)
        assertEquals(72f, c4.dncnnStrengthPercent, 0.01f)
        assertEquals(0f, c4.temperatureShift, 0.01f)
        assertEquals(0f, c4.hueShift, 0.01f)
    }

    @Test
    fun `admob manifest metadata permissions test unit ids and compliant ad policy rules are properly configured`() {
        val context = ApplicationProvider.getApplicationContext<Context>()

        assertEquals("ca-app-pub-3940256099942544/1033173712", AdManager.TEST_INTERSTITIAL_AD_UNIT_ID)
        assertEquals("ca-app-pub-3940256099942544/5224354917", AdManager.TEST_REWARDED_AD_UNIT_ID)

        // Verify INTERNET and ACCESS_NETWORK_STATE permissions are declared
        val packageInfo = context.packageManager.getPackageInfo(
            context.packageName,
            PackageManager.GET_PERMISSIONS
        )
        val permissions = packageInfo.requestedPermissions?.toList().orEmpty()
        assertTrue(permissions.contains(Manifest.permission.INTERNET))
        assertTrue(permissions.contains(Manifest.permission.ACCESS_NETWORK_STATE))
        assertFalse(permissions.contains("android.permission.ACCESS_ADSERVICES_ATTRIBUTION"))
        assertFalse(permissions.contains("android.permission.ACCESS_ADSERVICES_AD_ID"))
        assertFalse(permissions.contains("android.permission.ACCESS_ADSERVICES_TOPICS"))

        // Verify Google Test APPLICATION_ID meta-data in AndroidManifest
        val appInfo = context.packageManager.getApplicationInfo(
            context.packageName,
            PackageManager.GET_META_DATA
        )
        assertEquals(
            "ca-app-pub-3940256099942544~3347511713",
            appInfo.metaData?.getString("com.google.android.gms.ads.APPLICATION_ID")
        )

        // Verify transparent user-facing Rewarded opt-in & offline HD fallback strings
        assertEquals("Watch Ad & Enhance", context.getString(R.string.action_watch_ad_unlock))
        assertEquals("Use HD (Free)", context.getString(R.string.action_use_free_hd))
        assertTrue(context.assets.list("licenses").isNullOrEmpty())

        // HD is free and offline-capable; HD+, FHD, 2K require explicit rewarded opt-in
        assertFalse(EnhancementMode.HD.requiresRewardedUnlock)
        assertTrue(EnhancementMode.HD_PLUS.requiresRewardedUnlock)
        assertTrue(EnhancementMode.FHD.requiresRewardedUnlock)
        assertTrue(EnhancementMode.TWO_K.requiresRewardedUnlock)

        // Verify EnhancementStart policy: HD runs free/offline; unlocked session runs free; higher modes show opt-in
        assertEquals(
            AdGateDecision.PROCEED_FREE_OFFLINE_ALLOWED,
            AdGatePolicy.evaluateEnhancementStart(requiresRewardedUnlock = false, isSessionUnlocked = false)
        )
        assertEquals(
            AdGateDecision.PROCEED_FREE_OFFLINE_ALLOWED,
            AdGatePolicy.evaluateEnhancementStart(requiresRewardedUnlock = true, isSessionUnlocked = true)
        )
        assertEquals(
            AdGateDecision.SHOW_REWARDED_OPT_IN_DIALOG,
            AdGatePolicy.evaluateEnhancementStart(requiresRewardedUnlock = true, isSessionUnlocked = false)
        )

        // Verify Rewarded watch action policy checks internet, consent, and loaded ad state
        assertEquals(
            AdGateDecision.SHOW_INTERNET_DIALOG,
            AdGatePolicy.evaluateRewardedWatchAction(
                isInternetAvailable = false,
                canRequestAds = true,
                isRewardedAdReady = true
            )
        )
        assertEquals(
            AdGateDecision.SHOW_AD_LOADING_RETRY,
            AdGatePolicy.evaluateRewardedWatchAction(
                isInternetAvailable = true,
                canRequestAds = false,
                isRewardedAdReady = true
            )
        )
        assertEquals(
            AdGateDecision.SHOW_AD_LOADING_RETRY,
            AdGatePolicy.evaluateRewardedWatchAction(
                isInternetAvailable = true,
                canRequestAds = true,
                isRewardedAdReady = false
            )
        )
        assertEquals(
            AdGateDecision.SHOW_AD_THEN_EXECUTE,
            AdGatePolicy.evaluateRewardedWatchAction(
                isInternetAvailable = true,
                canRequestAds = true,
                isRewardedAdReady = true
            )
        )

        // Verify Export/Save never blocks offline, without consent, on NO_FILL, or within 180s cooldown
        val now = 1_000_000L
        assertEquals(
            ExportAdDecision.SAVE_IMMEDIATELY,
            AdGatePolicy.evaluateExportSave(
                isInternetAvailable = false,
                canRequestAds = true,
                isInterstitialReady = true,
                nowMs = now,
                lastFullScreenAdShownAtMs = 0L
            )
        )
        assertEquals(
            ExportAdDecision.SAVE_IMMEDIATELY,
            AdGatePolicy.evaluateExportSave(
                isInternetAvailable = true,
                canRequestAds = true,
                isInterstitialReady = false,
                nowMs = now,
                lastFullScreenAdShownAtMs = 0L
            )
        )
        assertEquals(
            ExportAdDecision.SAVE_IMMEDIATELY,
            AdGatePolicy.evaluateExportSave(
                isInternetAvailable = true,
                canRequestAds = true,
                isInterstitialReady = true,
                nowMs = now,
                lastFullScreenAdShownAtMs = now - 60_000L // within 180s cooldown
            )
        )
        assertEquals(
            ExportAdDecision.SHOW_INTERSTITIAL_THEN_SAVE,
            AdGatePolicy.evaluateExportSave(
                isInternetAvailable = true,
                canRequestAds = true,
                isInterstitialReady = true,
                nowMs = now,
                lastFullScreenAdShownAtMs = now - AdGatePolicy.INTERSTITIAL_COOLDOWN_MS
            )
        )

        // Verify 55-minute ad cache expiration & exponential retry backoff
        assertTrue(AdGatePolicy.isCachedAdFresh(loadedAtMs = now - 10_000L, nowMs = now))
        assertFalse(AdGatePolicy.isCachedAdFresh(loadedAtMs = now - AdGatePolicy.AD_CACHE_MAX_AGE_MS, nowMs = now))
        assertEquals(5_000L, AdGatePolicy.computeRetryDelayMs(0))
        assertEquals(15_000L, AdGatePolicy.computeRetryDelayMs(1))
        assertEquals(45_000L, AdGatePolicy.computeRetryDelayMs(2))
        assertEquals(120_000L, AdGatePolicy.computeRetryDelayMs(3))
    }
}
