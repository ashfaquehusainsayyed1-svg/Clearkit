package com.ashfaque.clearkit.service

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import androidx.core.content.ContextCompat
import com.ashfaque.clearkit.engine.DeviceCapabilityDetector
import com.ashfaque.clearkit.engine.EnhancementProfileRepository
import com.ashfaque.clearkit.engine.GallerySaver
import com.ashfaque.clearkit.engine.OnnxAiInferenceEngine
import com.ashfaque.clearkit.engine.OpenCvFrameProcessor
import com.ashfaque.clearkit.engine.ResolutionCalculator
import com.ashfaque.clearkit.engine.SmartAutoAdjustmentEngine
import com.ashfaque.clearkit.engine.VideoMediaPipeline
import com.ashfaque.clearkit.model.EngineHealthStatus
import com.ashfaque.clearkit.model.EnhancementMode
import com.ashfaque.clearkit.model.EnhancementResult
import com.ashfaque.clearkit.model.MainUiState
import com.ashfaque.clearkit.model.ProcessingProgress
import com.ashfaque.clearkit.model.ProcessingStage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Process-scoped coordinator preserving selected video, enhancement preset,
 * active pipeline execution, and live UI progress across Activity lifecycle events,
 * app minimization, screen lock, and notification resumes.
 */
class EnhancementSessionCoordinator private constructor(
    private val appContext: Context
) {
    private val exceptionHandler = CoroutineExceptionHandler { _, throwable ->
        Log.e(TAG, "Uncaught exception in session coordinator coroutine", throwable)
    }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO + exceptionHandler)
    private val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    val capabilityDetector = DeviceCapabilityDetector(appContext)
    val profileRepository = EnhancementProfileRepository(appContext)
    val onnxEngine = OnnxAiInferenceEngine(appContext)
    val frameProcessor = OpenCvFrameProcessor(appContext, onnxEngine)
    val smartAdjuster = SmartAutoAdjustmentEngine()
    val pipeline = VideoMediaPipeline(
        context = appContext,
        capabilityDetector = capabilityDetector,
        onnxEngine = onnxEngine,
        frameProcessor = frameProcessor,
        smartAdjuster = smartAdjuster
    )

    private val _uiState = MutableStateFlow(MainUiState())
    val uiState: StateFlow<MainUiState> = _uiState.asStateFlow()

    private val jobRunningLock = AtomicBoolean(false)
    private val enginesInitialized = AtomicBoolean(false)

    val isJobLockedRunning: Boolean get() = jobRunningLock.get()

    init {
        restorePersistedModeAndNotice()
        ensureEnginesInitializedAsync()
    }

    fun ensureEnginesInitializedAsync() {
        if (!enginesInitialized.compareAndSet(false, true)) return
        scope.launch {
            try {
                val profiles = runCatching { profileRepository.loadProfiles() }
                    .getOrDefault(emptyMap())
                val caps = runCatching { capabilityDetector.detect() }.getOrNull()

                _uiState.update {
                    it.copy(
                        deviceCapabilities = caps ?: it.deviceCapabilities,
                        profiles = profiles.ifEmpty { it.profiles }
                    )
                }

                if (caps != null) {
                    val health = try {
                        pipeline.initializeAndCheckHealth(caps)
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (t: Throwable) {
                        Log.e(TAG, "Pipeline health init failed safely", t)
                        EngineHealthStatus(
                            openCvReady = frameProcessor.isOpenCvReady,
                            mediaCodecReady = false,
                            onnxRuntimeReady = false,
                            realEsrganModelReady = onnxEngine.isRealEsrganReady,
                            dncnnModelReady = onnxEngine.isDncnnReady,
                            activeExecutionProvider = onnxEngine.providerLabel,
                            hardwareProfile = onnxEngine.adaptiveProfile,
                            diagnosticMessage = t.message ?: "Engine startup warning"
                        )
                    }
                    _uiState.update {
                        it.copy(
                            deviceCapabilities = caps,
                            profiles = profiles.ifEmpty { it.profiles },
                            engineHealth = health
                        )
                    }
                }
                restorePersistedVideoIfUnset()
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                Log.e(TAG, "Cold-start async initialization error caught safely", t)
            }
        }
    }

    private fun restorePersistedModeAndNotice() {
        try {
            val savedModeId = prefs.getString(KEY_SELECTED_MODE, null)
            val restoredMode = resolveMigratedMode(savedModeId)
            val interruptedNotice = prefs.getString(KEY_INTERRUPTED_NOTICE, null)
            _uiState.update {
                it.copy(
                    selectedMode = restoredMode,
                    errorMessage = interruptedNotice
                )
            }
        } catch (t: Throwable) {
            Log.w(TAG, "Failed restoring persisted mode cleanly", t)
        }
    }

    private suspend fun restorePersistedVideoIfUnset() {
        try {
            if (_uiState.value.selectedVideo != null || _uiState.value.isProcessing) return
            val savedUriStr = prefs.getString(KEY_SELECTED_VIDEO_URI, null) ?: return
            val uri = runCatching { Uri.parse(savedUriStr) }.getOrNull() ?: return
            val result = pipeline.importAndProbeVideo(uri)
            result.onSuccess { metadata ->
                val caps = _uiState.value.deviceCapabilities ?: capabilityDetector.detect()
                val profiles = _uiState.value.profiles.ifEmpty { profileRepository.loadProfiles() }
                val dimsMap = EnhancementMode.entries.associateWith { mode ->
                    ResolutionCalculator.calculate(metadata, mode, resolveProfile(profiles, mode), caps)
                }
                _uiState.update { state ->
                    if (state.selectedVideo != null) state else state.copy(
                        selectedVideo = metadata,
                        computedOutputDimensions = dimsMap
                    )
                }
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            Log.w(TAG, "Could not restore previous video URI cleanly", t)
        }
    }

    fun selectVideo(uri: Uri) {
        if (_uiState.value.isProcessing || jobRunningLock.get()) return
        scope.launch {
            try {
                _uiState.update {
                    it.copy(
                        errorMessage = null,
                        saveSuccessMessage = null,
                        enhancementResult = null,
                        progress = ProcessingProgress(stage = ProcessingStage.IMPORTING, statusDetail = "Preparing selected video...")
                    )
                }
                clearInterruptedNotice()
                val caps = capabilityDetector.detect()
                val result = pipeline.importAndProbeVideo(uri)
                result.fold(
                    onSuccess = { metadata ->
                        prefs.edit().putString(KEY_SELECTED_VIDEO_URI, uri.toString()).apply()
                        val profiles = _uiState.value.profiles.ifEmpty { profileRepository.loadProfiles() }
                        val dimsMap = EnhancementMode.entries.associateWith { mode ->
                            ResolutionCalculator.calculate(metadata, mode, resolveProfile(profiles, mode), caps)
                        }
                        _uiState.update {
                            it.copy(
                                deviceCapabilities = caps,
                                profiles = profiles,
                                selectedVideo = metadata,
                                unlockedModesForCurrentVideo = emptySet(),
                                computedOutputDimensions = dimsMap,
                                progress = ProcessingProgress(stage = ProcessingStage.IDLE),
                                errorMessage = null
                            )
                        }
                    },
                    onFailure = { err ->
                        Log.w(TAG, "selectVideo failure", err)
                        _uiState.update {
                            it.copy(
                                progress = ProcessingProgress(stage = ProcessingStage.ERROR),
                                errorMessage = sanitizeUserError(err, "Unable to open selected video.")
                            )
                        }
                    }
                )
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                Log.e(TAG, "selectVideo failed safely", t)
                _uiState.update {
                    it.copy(
                        progress = ProcessingProgress(stage = ProcessingStage.ERROR),
                        errorMessage = sanitizeUserError(t, "Unable to open selected video.")
                    )
                }
            }
        }
    }

    fun selectMode(mode: EnhancementMode) {
        if (_uiState.value.isProcessing || jobRunningLock.get()) return
        prefs.edit().putString(KEY_SELECTED_MODE, mode.id).apply()
        _uiState.update { it.copy(selectedMode = mode, errorMessage = null) }
    }

    fun markModeUnlockedByReward(mode: EnhancementMode) {
        _uiState.update { state ->
            state.copy(
                unlockedModesForCurrentVideo = state.unlockedModesForCurrentVideo + mode,
                errorMessage = null
            )
        }
    }

    /**
     * Launches the foreground service safely. Prevents duplicate concurrent jobs.
     */
    fun startEnhancementViaForegroundService(context: Context = appContext): Boolean {
        val current = _uiState.value
        if (current.selectedVideo == null) {
            _uiState.update { it.copy(errorMessage = "Please select a video first.") }
            return false
        }
        if (current.isProcessing || jobRunningLock.get()) {
            return false
        }

        clearInterruptedNotice()
        val intent = Intent(context, VideoEnhancementForegroundService::class.java).apply {
            action = VideoEnhancementForegroundService.ACTION_START_ENHANCEMENT
        }
        ContextCompat.startForegroundService(context, intent)
        return true
    }

    fun requestCancelEnhancement(context: Context = appContext) {
        pipeline.cancel()
        val intent = Intent(context, VideoEnhancementForegroundService::class.java).apply {
            action = VideoEnhancementForegroundService.ACTION_CANCEL_ENHANCEMENT
        }
        try {
            context.startService(intent)
        } catch (_: Throwable) {
            // If service isn't currently running, still ensure state reflects cancellation cleanly
            if (!jobRunningLock.get()) {
                _uiState.update {
                    it.copy(
                        isProcessing = false,
                        progress = ProcessingProgress(stage = ProcessingStage.CANCELLED, statusDetail = "Cancelled by user")
                    )
                }
            }
        }
    }

    fun tryAcquireJobLock(): Boolean = jobRunningLock.compareAndSet(false, true)

    fun releaseJobLock() {
        jobRunningLock.set(false)
    }

    /**
     * Executed by [VideoEnhancementForegroundService] in background-protected foreground execution.
     */
    suspend fun executeCurrentJob(
        onProgressUpdate: (ProcessingProgress) -> Unit
    ): Result<EnhancementResult> {
        val current = _uiState.value
        val metadata = current.selectedVideo
            ?: return Result.failure(IllegalStateException("No video selected."))

        val mode = current.selectedMode
        val profiles = current.profiles.ifEmpty { profileRepository.loadProfiles() }
        val profile = resolveProfile(profiles, mode)
        val caps = capabilityDetector.detect()

        val initialProgress = ProcessingProgress(
            stage = ProcessingStage.IMPORTING,
            overallProgress = 0.02f,
            statusDetail = "Preparing ${mode.title} enhancement...",
            thermalState = caps.thermalState
        )
        persistRunningSnapshot(mode, initialProgress)

        _uiState.update {
            it.copy(
                deviceCapabilities = caps,
                profiles = profiles,
                isProcessing = true,
                enhancementResult = null,
                saveSuccessMessage = null,
                errorMessage = null,
                progress = initialProgress
            )
        }
        onProgressUpdate(initialProgress)

        return try {
            val res = pipeline.processVideo(
                metadata = metadata,
                mode = mode,
                profile = profile,
                capabilities = caps,
                onProgress = { progress ->
                    _uiState.update { state -> state.copy(progress = progress) }
                    persistRunningSnapshot(mode, progress)
                    onProgressUpdate(progress)
                }
            )
            res.fold(
                onSuccess = { enhancementResult ->
                    clearRunningSnapshot()
                    _uiState.update {
                        it.copy(
                            isProcessing = false,
                            enhancementResult = enhancementResult,
                            errorMessage = null
                        )
                    }
                    Result.success(enhancementResult)
                },
                onFailure = { err ->
                    clearRunningSnapshot()
                    val isCancelled = err is CancellationException || err is InterruptedException
                    if (!isCancelled) Log.e(TAG, "Video enhancement failed", err)
                    val msg = if (isCancelled) {
                        "Enhancement cancelled."
                    } else {
                        sanitizeUserError(err, "Unable to enhance this video. Please try again.")
                    }
                    val stage = if (isCancelled) ProcessingStage.CANCELLED else ProcessingStage.ERROR
                    _uiState.update {
                        it.copy(
                            isProcessing = false,
                            progress = ProcessingProgress(stage = stage, statusDetail = msg),
                            errorMessage = if (stage == ProcessingStage.ERROR) msg else null
                        )
                    }
                    Result.failure(err)
                }
            )
        } catch (cancelled: CancellationException) {
            clearRunningSnapshot()
            _uiState.update {
                it.copy(
                    isProcessing = false,
                    progress = ProcessingProgress(stage = ProcessingStage.CANCELLED, statusDetail = "Enhancement cancelled.")
                )
            }
            Result.failure(cancelled)
        } catch (t: Throwable) {
            clearRunningSnapshot()
            Log.e(TAG, "Unexpected video processing error", t)
            val safeMsg = sanitizeUserError(t, "Unable to enhance this video. Please try again.")
            _uiState.update {
                it.copy(
                    isProcessing = false,
                    progress = ProcessingProgress(stage = ProcessingStage.ERROR, statusDetail = safeMsg),
                    errorMessage = safeMsg
                )
            }
            Result.failure(t)
        }
    }

    fun markServiceTimeoutInterruption(reason: String) {
        pipeline.cancel()
        prefs.edit()
            .putBoolean(KEY_WAS_ACTIVE, false)
            .putString(KEY_INTERRUPTED_NOTICE, reason)
            .apply()
        _uiState.update {
            it.copy(
                isProcessing = false,
                progress = ProcessingProgress(stage = ProcessingStage.ERROR, statusDetail = reason),
                errorMessage = reason
            )
        }
    }

    fun saveToGallery() {
        val result = _uiState.value.enhancementResult ?: return
        if (_uiState.value.isSavingToGallery) return

        scope.launch {
            try {
                _uiState.update { it.copy(isSavingToGallery = true, errorMessage = null, saveSuccessMessage = null) }
                val name = "${result.originalMetadata.displayName.substringBeforeLast('.')}_${result.mode.label}"
                val saveRes = GallerySaver.saveToMoviesGallery(appContext, result.outputFile, name)
                saveRes.fold(
                    onSuccess = { savedUri ->
                        _uiState.update {
                            it.copy(
                                isSavingToGallery = false,
                                enhancementResult = result.copy(savedGalleryUri = savedUri),
                                saveSuccessMessage = "Saved to Movies/ClearKit (${result.outputDimensions.label})"
                            )
                        }
                    },
                    onFailure = { err ->
                        Log.w(TAG, "saveToGallery failure", err)
                        _uiState.update {
                            it.copy(
                                isSavingToGallery = false,
                                errorMessage = sanitizeUserError(err, "Failed to save video to gallery.")
                            )
                        }
                    }
                )
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                Log.e(TAG, "saveToGallery error", t)
                _uiState.update {
                    it.copy(
                        isSavingToGallery = false,
                        errorMessage = sanitizeUserError(t, "Failed to save video to gallery.")
                    )
                }
            }
        }
    }

    fun saveToDocumentUri(destUri: Uri) {
        val result = _uiState.value.enhancementResult ?: return
        scope.launch {
            try {
                _uiState.update { it.copy(isSavingToGallery = true, errorMessage = null, saveSuccessMessage = null) }
                val copyRes = GallerySaver.copyToUri(appContext, result.outputFile, destUri)
                copyRes.fold(
                    onSuccess = {
                        _uiState.update {
                            it.copy(
                                isSavingToGallery = false,
                                enhancementResult = result.copy(savedGalleryUri = destUri),
                                saveSuccessMessage = "Enhanced video exported successfully."
                            )
                        }
                    },
                    onFailure = { err ->
                        Log.w(TAG, "saveToDocumentUri failure", err)
                        _uiState.update {
                            it.copy(
                                isSavingToGallery = false,
                                errorMessage = sanitizeUserError(err, "Failed to export video.")
                            )
                        }
                    }
                )
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                Log.e(TAG, "saveToDocumentUri error", t)
                _uiState.update {
                    it.copy(
                        isSavingToGallery = false,
                        errorMessage = sanitizeUserError(t, "Failed to export video.")
                    )
                }
            }
        }
    }

    fun clearError() {
        clearInterruptedNotice()
        _uiState.update { it.copy(errorMessage = null) }
    }

    fun rebenchmarkHardware() {
        if (_uiState.value.isProcessing || jobRunningLock.get() || _uiState.value.isBenchmarkingHardware) return
        scope.launch {
            _uiState.update { it.copy(isBenchmarkingHardware = true, errorMessage = null) }
            try {
                val caps = capabilityDetector.detect()
                val health = pipeline.initializeAndCheckHealth(caps, forceRebenchmark = true)
                _uiState.update {
                    it.copy(
                        deviceCapabilities = caps,
                        engineHealth = health,
                        isBenchmarkingHardware = false
                    )
                }
            } catch (ce: CancellationException) {
                _uiState.update { it.copy(isBenchmarkingHardware = false) }
                throw ce
            } catch (t: Throwable) {
                Log.e(TAG, "Hardware benchmark failed safely", t)
                _uiState.update {
                    it.copy(
                        isBenchmarkingHardware = false,
                        errorMessage = sanitizeUserError(t, "Performance optimization failed.")
                    )
                }
            }
        }
    }

    fun onTrimMemory() {
        if (!jobRunningLock.get()) {
            runCatching { onnxEngine.releaseWorkBuffers() }
            runCatching { frameProcessor.resetTemporalState() }
        }
    }

    private fun persistRunningSnapshot(mode: EnhancementMode, progress: ProcessingProgress) {
        prefs.edit()
            .putBoolean(KEY_WAS_ACTIVE, true)
            .putString(KEY_SELECTED_MODE, mode.id)
            .putFloat(KEY_LAST_PROGRESS, progress.overallProgress)
            .putString(KEY_LAST_STAGE, progress.stage.title)
            .apply()
    }

    private fun clearRunningSnapshot() {
        prefs.edit()
            .putBoolean(KEY_WAS_ACTIVE, false)
            .remove(KEY_LAST_PROGRESS)
            .remove(KEY_LAST_STAGE)
            .apply()
    }

    private fun clearInterruptedNotice() {
        prefs.edit().remove(KEY_INTERRUPTED_NOTICE).apply()
    }

    private fun resolveProfile(
        profiles: Map<EnhancementMode, com.ashfaque.clearkit.model.EnhancementProfile>,
        mode: EnhancementMode
    ): com.ashfaque.clearkit.model.EnhancementProfile {
        return profiles[mode] ?: profileRepository.loadProfiles().getValue(mode)
    }

    companion object {
        private const val TAG = "ClearKitCoordinator"
        private const val PREFS_NAME = "luminasr_session_state"
        private const val KEY_SELECTED_VIDEO_URI = "selected_video_uri"
        private const val KEY_SELECTED_MODE = "selected_mode"
        private const val KEY_WAS_ACTIVE = "was_active"
        private const val KEY_LAST_PROGRESS = "last_progress"
        private const val KEY_LAST_STAGE = "last_stage"
        private const val KEY_INTERRUPTED_NOTICE = "interrupted_notice"

        private val TECHNICAL_TERMS_REGEX = Regex(
            pattern = "real-esrgan|realesr|dncnn|kair|tensorflow|onnx|opencv|mediacodec|media3|exoplayer|xnnpack|gles|opengl|vulkan|opencl|nnapi|egl|simd|npu|cpu|gpu|tile|nv12|i420|h\\.264|hevc|codec|muxer|extractor|surface|bitmap|outofmemory",
            option = RegexOption.IGNORE_CASE
        )

        internal fun sanitizeUserError(error: Throwable?, fallback: String): String {
            val raw = error?.message?.trim().orEmpty()
            if (raw.isBlank() || TECHNICAL_TERMS_REGEX.containsMatchIn(raw)) {
                return fallback
            }
            return raw
        }

        internal fun resolveMigratedMode(savedModeId: String?): EnhancementMode {
            val migratedId = when (savedModeId) {
                "CLARITY_1X" -> EnhancementMode.HD.id
                "CLARITY_2X" -> EnhancementMode.HD_PLUS.id
                "CLARITY_3X", "QHD_2K" -> EnhancementMode.FHD.id
                "CLARITY_4X", "UHD_4K" -> EnhancementMode.TWO_K.id
                else -> savedModeId
            }
            return EnhancementMode.entries.firstOrNull { it.id == migratedId } ?: EnhancementMode.HD_PLUS
        }

        @Volatile
        private var INSTANCE: EnhancementSessionCoordinator? = null

        fun getInstance(context: Context): EnhancementSessionCoordinator {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: EnhancementSessionCoordinator(context.applicationContext).also {
                    INSTANCE = it
                }
            }
        }
    }
}
