package com.ashfaque.clearkit.engine

import android.content.Context
import com.ashfaque.clearkit.model.EnhancementMode
import com.ashfaque.clearkit.model.EnhancementProfile
import com.ashfaque.clearkit.model.EnhancementProfilesRoot
import kotlinx.serialization.json.Json

class EnhancementProfileRepository(private val context: Context) {

    private val json = Json { ignoreUnknownKeys = true }

    fun loadProfiles(): Map<EnhancementMode, EnhancementProfile> {
        val loaded = try {
            val raw = context.assets.open("processing/enhancement_profiles.json").bufferedReader().use { it.readText() }
            val root = json.decodeFromString<EnhancementProfilesRoot>(raw)
            buildMap {
                EnhancementMode.entries.forEach { mode ->
                    root.modes[mode.id]?.let { put(mode, it) }
                }
            }
        } catch (_: Throwable) {
            emptyMap()
        }

        return if (loaded.size == EnhancementMode.entries.size) {
            loaded
        } else {
            defaultProfiles()
        }
    }

    private fun defaultProfiles(): Map<EnhancementMode, EnhancementProfile> = mapOf(
        EnhancementMode.HD to EnhancementProfile(
            id = "HD",
            displayName = "HD",
            description = "Natural AI: crisp neural detail, rich natural color & preserved FPS at HD (1024x576 / 576x1024)",
            targetLongEdge = 1024,
            targetShortEdge = 576,
            preserveOriginalResolution = false,
            targetScaleFactor = 1.0f,
            maxOutputLongEdge = 1024,
            useAiSuperResolution = true,
            useMultiStageUpscaling = false,
            useTiledInference = true,
            aiTileSize = 192,
            targetTilesPerFrame = 1,
            temporalConsistency = true,
            brightnessPercent = 0.5f,
            contrastPercent = 13.0f,
            sharpnessPercent = 24f,
            denoisePercent = 32f,
            saturationPercent = 12f,
            brilliancePercent = 11f,
            clarityPercent = 18f,
            highlightsPercent = -4f,
            shadowsPercent = 2.5f,
            whitesPercent = 5f,
            blacksPercent = -6f,
            temperatureShift = 0f,
            hueShift = 0f,
            aiStrengthPercent = 58f,
            detailRecoveryPercent = 62f,
            noiseReductionPercent = 32f,
            deblurPercent = 50f,
            aiSharpeningPercent = 32f,
            artifactReductionPercent = 36f,
            dncnnStrengthPercent = 34f,
            gamma = 1.0f,
            whiteBalance = "Neutral",
            colorCorrection = "Natural",
            deblocking = "Low",
            dehazingPercent = 7f,
            edgeEnhancementPercent = 14f,
            flickerReduction = "Automatic",
            preferredCodec = "H264",
            targetBpp = 0.20f
        ),
        EnhancementMode.HD_PLUS to EnhancementProfile(
            id = "HD_PLUS",
            displayName = "HD+",
            description = "HD+ AI: Real-ESRGAN detail reconstruction, vivid natural color & preserved FPS at HD+ (1152x648 / 648x1152)",
            targetLongEdge = 1152,
            targetShortEdge = 648,
            preserveOriginalResolution = false,
            targetScaleFactor = 2.0f,
            maxOutputLongEdge = 1152,
            useAiSuperResolution = true,
            useMultiStageUpscaling = false,
            useTiledInference = true,
            aiTileSize = 192,
            targetTilesPerFrame = 2,
            temporalConsistency = true,
            brightnessPercent = 0.8f,
            contrastPercent = 16.0f,
            sharpnessPercent = 29f,
            denoisePercent = 48f,
            saturationPercent = 15f,
            brilliancePercent = 14f,
            clarityPercent = 23f,
            highlightsPercent = -5f,
            shadowsPercent = 3.5f,
            whitesPercent = 6.5f,
            blacksPercent = -7.5f,
            temperatureShift = 0f,
            hueShift = 0f,
            aiStrengthPercent = 72f,
            detailRecoveryPercent = 72f,
            noiseReductionPercent = 48f,
            deblurPercent = 60f,
            aiSharpeningPercent = 38f,
            artifactReductionPercent = 52f,
            dncnnStrengthPercent = 48f,
            gamma = 1.0f,
            whiteBalance = "Neutral",
            colorCorrection = "Balanced",
            deblocking = "Medium",
            dehazingPercent = 9f,
            edgeEnhancementPercent = 18f,
            flickerReduction = "Automatic",
            preferredCodec = "H264",
            targetBpp = 0.22f
        ),
        EnhancementMode.FHD to EnhancementProfile(
            id = "FHD",
            displayName = "FHD",
            description = "FHD AI: crisp neural texture recovery, vibrant natural color & preserved FPS at FHD (1440x810 / 810x1440)",
            targetLongEdge = 1440,
            targetShortEdge = 810,
            preserveOriginalResolution = false,
            targetScaleFactor = 3.0f,
            maxOutputLongEdge = 1440,
            useAiSuperResolution = true,
            useMultiStageUpscaling = true,
            useTiledInference = true,
            aiTileSize = 224,
            targetTilesPerFrame = 3,
            temporalConsistency = true,
            brightnessPercent = 1.0f,
            contrastPercent = 18.5f,
            sharpnessPercent = 34f,
            denoisePercent = 62f,
            saturationPercent = 17.5f,
            brilliancePercent = 17f,
            clarityPercent = 28f,
            highlightsPercent = -6f,
            shadowsPercent = 4.5f,
            whitesPercent = 8f,
            blacksPercent = -9f,
            temperatureShift = 0f,
            hueShift = 0f,
            aiStrengthPercent = 82f,
            detailRecoveryPercent = 82f,
            noiseReductionPercent = 62f,
            deblurPercent = 70f,
            aiSharpeningPercent = 44f,
            artifactReductionPercent = 66f,
            dncnnStrengthPercent = 62f,
            gamma = 1.0f,
            whiteBalance = "Neutral",
            colorCorrection = "Balanced",
            deblocking = "Medium",
            dehazingPercent = 11f,
            edgeEnhancementPercent = 22f,
            flickerReduction = "Automatic",
            preferredCodec = "H264",
            targetBpp = 0.24f
        ),
        EnhancementMode.TWO_K to EnhancementProfile(
            id = "TWO_K",
            displayName = "2K",
            description = "2K AI: super-resolution at 2K (1920x1080 / 1080x1920) with maximum clarity, detail & preserved FPS",
            targetLongEdge = 1920,
            targetShortEdge = 1080,
            preserveOriginalResolution = false,
            targetScaleFactor = 4.0f,
            maxOutputLongEdge = 1920,
            useAiSuperResolution = true,
            useMultiStageUpscaling = true,
            useTiledInference = true,
            aiTileSize = 256,
            targetTilesPerFrame = 4,
            temporalConsistency = true,
            brightnessPercent = 1.2f,
            contrastPercent = 21.0f,
            sharpnessPercent = 38f,
            denoisePercent = 72f,
            saturationPercent = 19.5f,
            brilliancePercent = 19f,
            clarityPercent = 32f,
            highlightsPercent = -7f,
            shadowsPercent = 5.5f,
            whitesPercent = 9.5f,
            blacksPercent = -10.5f,
            temperatureShift = 0f,
            hueShift = 0f,
            aiStrengthPercent = 86f,
            detailRecoveryPercent = 88f,
            noiseReductionPercent = 72f,
            deblurPercent = 76f,
            aiSharpeningPercent = 48f,
            artifactReductionPercent = 76f,
            dncnnStrengthPercent = 72f,
            gamma = 1.0f,
            whiteBalance = "Neutral",
            colorCorrection = "Balanced",
            deblocking = "High",
            dehazingPercent = 13f,
            edgeEnhancementPercent = 26f,
            flickerReduction = "Automatic",
            preferredCodec = "H264",
            targetBpp = 0.25f
        )
    )
}
