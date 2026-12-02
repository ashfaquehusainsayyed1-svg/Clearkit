package com.example.engine

import android.content.Context
import com.example.model.EnhancementMode
import com.example.model.EnhancementProfile
import com.example.model.EnhancementProfilesRoot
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
            description = "Natural AI: vibrant natural color, neural detail, smooth motion at HD (1024x576 / 576x1024)",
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
            brightnessPercent = 2.0f,
            contrastPercent = 8.0f,
            sharpnessPercent = 14f,
            denoisePercent = 32f,
            saturationPercent = 8f,
            brilliancePercent = 9f,
            clarityPercent = 10f,
            highlightsPercent = -6f,
            shadowsPercent = 4f,
            whitesPercent = 3f,
            blacksPercent = -3f,
            temperatureShift = 0f,
            hueShift = 0f,
            aiStrengthPercent = 58f,
            detailRecoveryPercent = 50f,
            noiseReductionPercent = 32f,
            deblurPercent = 40f,
            aiSharpeningPercent = 24f,
            artifactReductionPercent = 36f,
            dncnnStrengthPercent = 34f,
            faceEnhancePercent = 40f,
            gamma = 1.0f,
            whiteBalance = "Neutral",
            colorCorrection = "Natural",
            deblocking = "Low",
            dehazingPercent = 3f,
            edgeEnhancementPercent = 7f,
            flickerReduction = "Automatic",
            preferredCodec = "H264",
            targetBpp = 0.20f
        ),
        EnhancementMode.HD_PLUS to EnhancementProfile(
            id = "HD_PLUS",
            displayName = "HD+",
            description = "HD+ AI: Real-ESRGAN detail reconstruction, vivid color & flow smoothness at HD+ (1152x648 / 648x1152)",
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
            brightnessPercent = 2.5f,
            contrastPercent = 10.0f,
            sharpnessPercent = 18f,
            denoisePercent = 48f,
            saturationPercent = 10f,
            brilliancePercent = 12f,
            clarityPercent = 14f,
            highlightsPercent = -8f,
            shadowsPercent = 6f,
            whitesPercent = 4.5f,
            blacksPercent = -4f,
            temperatureShift = 0f,
            hueShift = 0f,
            aiStrengthPercent = 72f,
            detailRecoveryPercent = 64f,
            noiseReductionPercent = 48f,
            deblurPercent = 52f,
            aiSharpeningPercent = 28f,
            artifactReductionPercent = 52f,
            dncnnStrengthPercent = 48f,
            faceEnhancePercent = 60f,
            gamma = 1.0f,
            whiteBalance = "Neutral",
            colorCorrection = "Balanced",
            deblocking = "Medium",
            dehazingPercent = 5f,
            edgeEnhancementPercent = 10f,
            flickerReduction = "Automatic",
            preferredCodec = "H264",
            targetBpp = 0.22f
        ),
        EnhancementMode.FHD to EnhancementProfile(
            id = "FHD",
            displayName = "FHD",
            description = "FHD AI: neural texture reconstruction, balanced color & smooth motion at FHD (1440x810 / 810x1440)",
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
            brightnessPercent = 3.0f,
            contrastPercent = 11.5f,
            sharpnessPercent = 22f,
            denoisePercent = 62f,
            saturationPercent = 11f,
            brilliancePercent = 16f,
            clarityPercent = 18f,
            highlightsPercent = -12f,
            shadowsPercent = 7.5f,
            whitesPercent = 5.5f,
            blacksPercent = -5f,
            temperatureShift = 0f,
            hueShift = 0f,
            aiStrengthPercent = 82f,
            detailRecoveryPercent = 74f,
            noiseReductionPercent = 62f,
            deblurPercent = 62f,
            aiSharpeningPercent = 30f,
            artifactReductionPercent = 66f,
            dncnnStrengthPercent = 62f,
            faceEnhancePercent = 72f,
            gamma = 1.0f,
            whiteBalance = "Neutral",
            colorCorrection = "Balanced",
            deblocking = "Medium",
            dehazingPercent = 6f,
            edgeEnhancementPercent = 12f,
            flickerReduction = "Automatic",
            preferredCodec = "H264",
            targetBpp = 0.24f
        ),
        EnhancementMode.TWO_K to EnhancementProfile(
            id = "TWO_K",
            displayName = "2K",
            description = "2K AI: super-resolution at 2K (1920x1080 / 1080x1920) with full color, detail & motion enhancement",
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
            brightnessPercent = 3.0f,
            contrastPercent = 12.0f,
            sharpnessPercent = 24f,
            denoisePercent = 72f,
            saturationPercent = 12f,
            brilliancePercent = 18f,
            clarityPercent = 20f,
            highlightsPercent = -14f,
            shadowsPercent = 8.5f,
            whitesPercent = 6f,
            blacksPercent = -6f,
            temperatureShift = 0f,
            hueShift = 0f,
            aiStrengthPercent = 86f,
            detailRecoveryPercent = 78f,
            noiseReductionPercent = 72f,
            deblurPercent = 68f,
            aiSharpeningPercent = 32f,
            artifactReductionPercent = 76f,
            dncnnStrengthPercent = 72f,
            faceEnhancePercent = 82f,
            gamma = 1.0f,
            whiteBalance = "Neutral",
            colorCorrection = "Balanced",
            deblocking = "High",
            dehazingPercent = 7f,
            edgeEnhancementPercent = 14f,
            flickerReduction = "Automatic",
            preferredCodec = "H264",
            targetBpp = 0.25f
        )
    )
}
