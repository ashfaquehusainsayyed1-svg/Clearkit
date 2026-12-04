package com.ashfaque.clearkit

import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.ashfaque.clearkit.engine.ColorMath
import com.ashfaque.clearkit.engine.EnhancementProfileRepository
import com.ashfaque.clearkit.engine.MotionSmoothMath
import com.ashfaque.clearkit.engine.OpenCvFrameProcessor
import com.ashfaque.clearkit.engine.ResolutionCalculator
import com.ashfaque.clearkit.engine.SmartAutoAdjustmentEngine
import com.ashfaque.clearkit.model.DeviceCapabilities
import com.ashfaque.clearkit.model.EnhancementMode
import com.ashfaque.clearkit.model.ThermalState
import com.ashfaque.clearkit.model.VideoMetadata
import com.ashfaque.clearkit.model.VideoQualityAnalysis
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class FpsPreservationAndQualityTest {

    private fun testCapabilities() = DeviceCapabilities(
        tierName = "Flagship",
        totalRamMb = 8192L,
        availableRamMb = 4096L,
        cpuCores = 8,
        primaryAbi = "arm64-v8a",
        supportedAbis = listOf("arm64-v8a"),
        vulkanSupported = true,
        vulkanVersionLabel = "1.3",
        nnapiSupported = true,
        openGlEsMajor = 3,
        hardwareH264Supported = true,
        hardwareH265Supported = true,
        maxEncodeLongEdge = 3840,
        availableStorageMb = 12_000L,
        thermalState = ThermalState.NORMAL,
        temperatureCelsius = 32f,
        adaptiveTileSize = 256,
        tileOverlap = 24,
        batchSize = 2,
        inferenceThreads = 4,
        minRequiredFreeStorageMb = 500L,
        throttleDelayMsOnWarm = 25L,
        throttleDelayMsOnHot = 80L,
        processingCapacityScore = 90
    )

    private fun metadataForFps(fps: Double, w: Int = 1280, h: Int = 720): VideoMetadata {
        return VideoMetadata(
            uri = Uri.EMPTY,
            displayName = "clip_${fps}fps.mp4",
            width = w,
            height = h,
            rotationDegrees = 0,
            displayWidth = w,
            displayHeight = h,
            fps = fps,
            durationMs = 10_000L,
            estimatedFrameCount = (10.0 * fps).toInt(),
            bitrateBps = 4_000_000L,
            videoCodec = "h264",
            hasAudio = true,
            audioCodec = "aac",
            audioSampleRate = 48_000,
            audioChannels = 2,
            fileSizeBytes = 5_000_000L
        )
    }

    @Test
    fun `all four modes strictly preserve original FPS and disallow frame interpolation across frame rates`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val profiles = EnhancementProfileRepository(context).loadProfiles()
        val adjuster = SmartAutoAdjustmentEngine()
        val caps = testCapabilities()
        val sampleFpsRates = listOf(12.0, 15.0, 23.976, 24.0, 25.0, 29.97, 30.0, 50.0, 60.0, 120.0)

        val analysis = VideoQualityAnalysis(
            avgBrightness = 118f,
            darkAreaRatio = 0.08f,
            overexposedAreaRatio = 0.02f,
            contrastStdDev = 48f,
            dynamicRange = 165f,
            noiseLevel = 4.0f,
            blurVariance = 240f,
            saturationMean = 88f,
            whiteBalanceShiftR = 1.0f,
            whiteBalanceShiftB = 1.0f,
            compressionArtifactScore = 1.06f,
            edgeDensity = 0.18f,
            conditionTags = listOf("Balanced Source"),
            darkFloorLuma = 14f
        )

        for (mode in EnhancementMode.entries) {
            val profile = profiles.getValue(mode)
            val params = adjuster.computeAdaptiveAdjustments(profile, analysis)

            assertFalse(
                "Mode ${mode.label} must disable allowFrameInterpolation",
                params.allowFrameInterpolation
            )

            for (fps in sampleFpsRates) {
                assertFalse(
                    "Mode ${mode.label} must never interpolate cadence for $fps fps",
                    MotionSmoothMath.shouldInterpolateCadence(fps, allowInterpolation = true)
                )
                assertEquals(
                    "Mode ${mode.label} must preserve exact FPS=$fps (even if cadence flag passed)",
                    fps,
                    MotionSmoothMath.targetOutputFps(fps, cadenceInterpolated = true),
                    0.0001
                )
                assertEquals(
                    "Mode ${mode.label} must preserve exact FPS=$fps",
                    fps,
                    MotionSmoothMath.targetOutputFps(fps, cadenceInterpolated = false),
                    0.0001
                )

                val meta = metadataForFps(fps)
                val outDims = ResolutionCalculator.calculate(meta, mode, profile, caps)
                assertTrue(
                    "Positive bitrate must be calculated at ${fps}fps in ${mode.label}",
                    outDims.targetBitrateBps > 0
                )
            }
        }
    }

    @Test
    fun `all four modes deliver progressive sharpness, clarity, contrast, and clean dark anchor without milky washout`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val profiles = EnhancementProfileRepository(context).loadProfiles()
        val adjuster = SmartAutoAdjustmentEngine()

        val washedSoftAnalysis = VideoQualityAnalysis(
            avgBrightness = 122f,
            darkAreaRatio = 0.06f,
            overexposedAreaRatio = 0.02f,
            contrastStdDev = 36f,
            dynamicRange = 135f,
            noiseLevel = 3.8f,
            blurVariance = 110f,
            saturationMean = 68f,
            whiteBalanceShiftR = 1.0f,
            whiteBalanceShiftB = 1.0f,
            compressionArtifactScore = 1.08f,
            edgeDensity = 0.16f,
            conditionTags = listOf("Soft / Blurry", "Low Contrast", "Faded Colors"),
            darkFloorLuma = 18f
        )

        val paramsByMode = EnhancementMode.entries.map { mode ->
            mode to adjuster.computeAdaptiveAdjustments(profiles.getValue(mode), washedSoftAnalysis)
        }

        // Progressive sharpness, clarity, detail recovery, deblur, aiSharpening, and contrast across HD -> HD+ -> FHD -> 2K
        for (i in 1 until paramsByMode.size) {
            val (prevMode, prev) = paramsByMode[i - 1]
            val (currMode, curr) = paramsByMode[i]
            assertTrue(
                "Sharpness must ramp ${prevMode.label}->${currMode.label}",
                curr.sharpnessAmount > prev.sharpnessAmount
            )
            assertTrue(
                "Clarity must ramp ${prevMode.label}->${currMode.label}",
                curr.clarityStrength > prev.clarityStrength
            )
            assertTrue(
                "Contrast gain must ramp ${prevMode.label}->${currMode.label}",
                curr.contrastGain > prev.contrastGain
            )
            assertTrue(
                "Detail recovery must ramp ${prevMode.label}->${currMode.label}",
                curr.detailRecovery > prev.detailRecovery
            )
            assertTrue(
                "Deblur strength must ramp ${prevMode.label}->${currMode.label}",
                curr.deblurStrength > prev.deblurStrength
            )
        }

        for ((mode, params) in paramsByMode) {
            // Verify non-washed-out filmic LUT: shadows stay anchored cleanly while midtone punch & color hold
            val lut = OpenCvFrameProcessor.buildToneLutArray(params)
            val shadowDarkIn16 = lut[16].toInt() and 0xFF
            val shadowLow32 = lut[32].toInt() and 0xFF
            val midSlope = (lut[144].toInt() and 0xFF) - (lut[112].toInt() and 0xFF)
            assertTrue(
                "${mode.label}: deep shadows at luma 16 must NOT be lifted milky above 16 (was $shadowDarkIn16)",
                shadowDarkIn16 <= 16
            )
            assertTrue(
                "${mode.label}: shadow floor at luma 32 must stay rich & anchored <= 34 (was $shadowLow32)",
                shadowLow32 <= 34
            )
            assertTrue(
                "${mode.label}: filmic midtone slope must stay punchy (> 34, was $midSlope)",
                midSlope > 34
            )

            // On low-noise source (< 4.5f), DnCNN must be restrained so fine micro-textures aren't smeared
            val profile = profiles.getValue(mode)
            assertTrue(
                "${mode.label}: clean-source DnCNN (${params.dncnnStrength}) must be gentler than profile max (${profile.dncnnStrengthPercent / 100f})",
                params.dncnnStrength < profile.dncnnStrengthPercent / 100f
            )

            // Verify pure dark gray & pure white preservation in ColorMath
            val darkSample = (0xFF shl 24) or (20 shl 16) or (20 shl 8) or 20
            val darkOut = ColorMath.enhancePixelArgb(darkSample, params)
            val darkR = (darkOut ushr 16) and 0xFF
            assertTrue(
                "${mode.label}: dark neutral pixel 20 must remain dark <= 22 (was $darkR)",
                darkR <= 22
            )
        }
    }
}
