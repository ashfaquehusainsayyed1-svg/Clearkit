package com.ashfaque.clearkit.engine

import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLExt
import android.opengl.EGLSurface
import android.opengl.GLES31
import android.view.Surface
import org.opencv.core.Mat
import org.opencv.imgproc.Imgproc
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Offscreen OpenGL ES 3.1 Compute Shader processor (backed by Vulkan/Adreno/Mali GPU drivers
 * on Android 7+/10+) for hardware-accelerated contrast/unsharp detail/saturation enhancement.
 * Probed safely once; gracefully disables itself if running in a headless JVM environment.
 */
class GlesGpuImageProcessor {

    private var eglDisplay: EGLDisplay? = null
    private var eglConfig: EGLConfig? = null
    private var eglContext: EGLContext? = null
    private var eglSurface: EGLSurface? = null
    private var encoderEglSurface: EGLSurface? = null
    private var computeProgram: Int = 0
    private var blitProgram: Int = 0
    private var blitVaoId: Int = 0
    private var uBlitTexLoc: Int = -1
    private var texIn: Int = 0
    private var texOut: Int = 0
    private var texDnCnnRes: Int = 0
    private var allocatedTexW: Int = 0
    private var allocatedTexH: Int = 0
    private var uWidthLoc: Int = -1
    private var uHeightLoc: Int = -1
    private var uSharpnessLoc: Int = -1
    private var uEdgeStrengthLoc: Int = -1
    private var uContrastLoc: Int = -1
    private var uSaturationLoc: Int = -1
    private var uVibranceLoc: Int = -1
    private var uBrightnessLoc: Int = -1
    private var uWbRLoc: Int = -1
    private var uWbBLoc: Int = -1
    private var uHighlightCompressLoc: Int = -1
    private var uBlackLiftLoc: Int = -1
    private var uShadowsLiftLoc: Int = -1
    private var uWhitesGainLoc: Int = -1
    private var uBlacksCrushLoc: Int = -1
    private var uGammaLoc: Int = -1
    private var uBrillianceLoc: Int = -1
    private var uClarityLoc: Int = -1
    private var uDnCnnResLoc: Int = -1
    private var uApplyDnCnnLoc: Int = -1
    private var uDnCnnGrainBlendLoc: Int = -1

    @Volatile
    var lastBenchmarkMs: Long? = null
        private set

    @Volatile
    var isFastPostPassRecommended: Boolean = false
        private set

    private var initialized = false
    private val probeFailed = AtomicBoolean(false)
    private var rgbaScratchMat: Mat? = null
    private var inPixelBuf: ByteBuffer? = null
    private var outPixelBuf: ByteBuffer? = null
    private var inBufMatWrap: Mat? = null
    private var outBufMatWrap: Mat? = null
    private var bufWrapW: Int = 0
    private var bufWrapH: Int = 0
    private var fboIds = IntArray(1)

    val isAvailable: Boolean get() = initialized && !probeFailed.get()
    val hasAttachedEncoderSurface: Boolean get() = encoderEglSurface != null && encoderEglSurface != EGL14.EGL_NO_SURFACE

    @Synchronized
    fun ensureInitialized(logger: EngineDiagnosticsLogger? = null): Boolean {
        if (initialized) return true
        if (probeFailed.get()) return false

        return try {
            val display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
            if (display == null || display == EGL14.EGL_NO_DISPLAY) {
                probeFailed.set(true)
                return false
            }
            val version = IntArray(2)
            if (!EGL14.eglInitialize(display, version, 0, version, 1)) {
                probeFailed.set(true)
                return false
            }
            eglDisplay = display

            val configAttribsRecordable = intArrayOf(
                EGL14.EGL_RENDERABLE_TYPE, 0x0040, // EGL_OPENGL_ES3_BIT_KHR
                EGL14.EGL_SURFACE_TYPE, EGL14.EGL_WINDOW_BIT or EGL14.EGL_PBUFFER_BIT,
                EGL14.EGL_RED_SIZE, 8,
                EGL14.EGL_GREEN_SIZE, 8,
                EGL14.EGL_BLUE_SIZE, 8,
                EGL14.EGL_ALPHA_SIZE, 8,
                0x3142, 1, // EGL_RECORDABLE_ANDROID
                EGL14.EGL_NONE
            )
            val configAttribsFallback = intArrayOf(
                EGL14.EGL_RENDERABLE_TYPE, 0x0040, // EGL_OPENGL_ES3_BIT_KHR
                EGL14.EGL_SURFACE_TYPE, EGL14.EGL_WINDOW_BIT or EGL14.EGL_PBUFFER_BIT,
                EGL14.EGL_RED_SIZE, 8,
                EGL14.EGL_GREEN_SIZE, 8,
                EGL14.EGL_BLUE_SIZE, 8,
                EGL14.EGL_ALPHA_SIZE, 8,
                EGL14.EGL_NONE
            )
            val configs = arrayOfNulls<EGLConfig>(1)
            val numConfigs = IntArray(1)
            val chosenOk = EGL14.eglChooseConfig(display, configAttribsRecordable, 0, configs, 0, 1, numConfigs, 0) && numConfigs[0] > 0
            if (!chosenOk && (!EGL14.eglChooseConfig(display, configAttribsFallback, 0, configs, 0, 1, numConfigs, 0) || numConfigs[0] <= 0)) {
                release()
                probeFailed.set(true)
                return false
            }
            val config = configs[0] ?: run {
                release()
                probeFailed.set(true)
                return false
            }
            eglConfig = config

            val contextAttribs = intArrayOf(
                EGL14.EGL_CONTEXT_CLIENT_VERSION, 3,
                EGL14.EGL_NONE
            )
            val ctx = EGL14.eglCreateContext(display, config, EGL14.EGL_NO_CONTEXT, contextAttribs, 0)
            if (ctx == null || ctx == EGL14.EGL_NO_CONTEXT) {
                release()
                probeFailed.set(true)
                return false
            }
            eglContext = ctx

            val pbufferAttribs = intArrayOf(
                EGL14.EGL_WIDTH, 16,
                EGL14.EGL_HEIGHT, 16,
                EGL14.EGL_NONE
            )
            val surface = EGL14.eglCreatePbufferSurface(display, config, pbufferAttribs, 0)
            if (surface == null || surface == EGL14.EGL_NO_SURFACE) {
                release()
                probeFailed.set(true)
                return false
            }
            eglSurface = surface

            if (!EGL14.eglMakeCurrent(display, surface, surface, ctx)) {
                release()
                probeFailed.set(true)
                return false
            }

            val prog = createComputeProgram(COMPUTE_SHADER_SOURCE)
            if (prog == 0) {
                release()
                probeFailed.set(true)
                return false
            }
            computeProgram = prog
            uWidthLoc = GLES31.glGetUniformLocation(prog, "uWidth")
            uHeightLoc = GLES31.glGetUniformLocation(prog, "uHeight")
            uSharpnessLoc = GLES31.glGetUniformLocation(prog, "uSharpness")
            uEdgeStrengthLoc = GLES31.glGetUniformLocation(prog, "uEdgeStrength")
            uContrastLoc = GLES31.glGetUniformLocation(prog, "uContrast")
            uSaturationLoc = GLES31.glGetUniformLocation(prog, "uSaturation")
            uVibranceLoc = GLES31.glGetUniformLocation(prog, "uVibrance")
            uBrightnessLoc = GLES31.glGetUniformLocation(prog, "uBrightness")
            uWbRLoc = GLES31.glGetUniformLocation(prog, "uWbR")
            uWbBLoc = GLES31.glGetUniformLocation(prog, "uWbB")
            uHighlightCompressLoc = GLES31.glGetUniformLocation(prog, "uHighlightCompress")
            uBlackLiftLoc = GLES31.glGetUniformLocation(prog, "uBlackLift")
            uShadowsLiftLoc = GLES31.glGetUniformLocation(prog, "uShadowsLift")
            uWhitesGainLoc = GLES31.glGetUniformLocation(prog, "uWhitesGain")
            uBlacksCrushLoc = GLES31.glGetUniformLocation(prog, "uBlacksCrush")
            uGammaLoc = GLES31.glGetUniformLocation(prog, "uGamma")
            uBrillianceLoc = GLES31.glGetUniformLocation(prog, "uBrilliance")
            uClarityLoc = GLES31.glGetUniformLocation(prog, "uClarity")
            uDnCnnResLoc = GLES31.glGetUniformLocation(prog, "uDnCnnRes")
            uApplyDnCnnLoc = GLES31.glGetUniformLocation(prog, "uApplyDnCnn")
            uDnCnnGrainBlendLoc = GLES31.glGetUniformLocation(prog, "uDnCnnGrainBlend")

            blitProgram = createBlitProgram(BLIT_VERTEX_SHADER_SOURCE, BLIT_FRAGMENT_SHADER_SOURCE)
            if (blitProgram != 0) {
                uBlitTexLoc = GLES31.glGetUniformLocation(blitProgram, "uTexture")
                val vaos = IntArray(1)
                GLES31.glGenVertexArrays(1, vaos, 0)
                blitVaoId = vaos[0]
            }

            val textures = IntArray(3)
            GLES31.glGenTextures(3, textures, 0)
            texIn = textures[0]
            texOut = textures[1]
            texDnCnnRes = textures[2]
            GLES31.glBindTexture(GLES31.GL_TEXTURE_2D, texDnCnnRes)
            GLES31.glTexParameteri(GLES31.GL_TEXTURE_2D, GLES31.GL_TEXTURE_MIN_FILTER, GLES31.GL_NEAREST)
            GLES31.glTexParameteri(GLES31.GL_TEXTURE_2D, GLES31.GL_TEXTURE_MAG_FILTER, GLES31.GL_NEAREST)
            GLES31.glTexParameteri(GLES31.GL_TEXTURE_2D, GLES31.GL_TEXTURE_WRAP_S, GLES31.GL_CLAMP_TO_EDGE)
            GLES31.glTexParameteri(GLES31.GL_TEXTURE_2D, GLES31.GL_TEXTURE_WRAP_T, GLES31.GL_CLAMP_TO_EDGE)
            GLES31.glTexStorage2D(GLES31.GL_TEXTURE_2D, 1, GLES31.GL_R32F, 256, 256)
            GLES31.glGenFramebuffers(1, fboIds, 0)
            allocatedTexW = 0
            allocatedTexH = 0

            // Detach from init thread so processing thread can bind it smoothly
            EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
            initialized = true
            logger?.info("GLES 3.1 GPU Compute shader initialized successfully")
            true
        } catch (t: Throwable) {
            logger?.info("GLES 3.1 GPU compute unavailable (${t.message}); using native SIMD OpenCV")
            release()
            probeFailed.set(true)
            false
        }
    }

    @Synchronized
    fun attachEncoderSurface(surface: Surface): Boolean {
        detachEncoderSurface()
        if (!ensureInitialized()) return false
        val disp = eglDisplay ?: return false
        val cfg = eglConfig ?: return false
        if (blitProgram == 0 || blitVaoId == 0) return false
        return try {
            val winAttribs = intArrayOf(EGL14.EGL_NONE)
            val winSurf = EGL14.eglCreateWindowSurface(disp, cfg, surface, winAttribs, 0)
            if (winSurf == null || winSurf == EGL14.EGL_NO_SURFACE) {
                false
            } else {
                encoderEglSurface = winSurf
                true
            }
        } catch (_: Throwable) {
            encoderEglSurface = null
            false
        }
    }

    @Synchronized
    fun detachEncoderSurface() {
        val disp = eglDisplay
        val winSurf = encoderEglSurface
        encoderEglSurface = null
        if (disp != null && disp != EGL14.EGL_NO_DISPLAY) {
            runCatching {
                EGL14.eglMakeCurrent(disp, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
                if (winSurf != null && winSurf != EGL14.EGL_NO_SURFACE) {
                    EGL14.eglDestroySurface(disp, winSurf)
                }
            }
        }
    }

    @Synchronized
    fun reRenderLastOutputToEncoderSurface(width: Int, height: Int, ptsNs: Long): Boolean {
        if (!initialized || probeFailed.get() || texOut == 0 || blitProgram == 0) return false
        val disp = eglDisplay ?: return false
        val ctx = eglContext ?: return false
        val winSurf = encoderEglSurface ?: return false
        if (winSurf == EGL14.EGL_NO_SURFACE) return false
        return try {
            if (!EGL14.eglMakeCurrent(disp, winSurf, winSurf, ctx)) return false
            drawTextureToCurrentWindowSurface(disp, winSurf, width, height, ptsNs)
        } catch (_: Throwable) {
            false
        } finally {
            runCatching {
                EGL14.eglMakeCurrent(disp, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
            }
        }
    }

    /**
     * Benchmarks GLES 3.1 compute dispatch latency on a 256x256 RGBA patch.
     * Caches [lastBenchmarkMs] and enables [isFastPostPassRecommended] when latency <= 24ms.
     */
    @Synchronized
    fun benchmarkMs(): Long? {
        if (!ensureInitialized()) {
            lastBenchmarkMs = null
            isFastPostPassRecommended = false
            return null
        }
        val testMat = Mat(256, 256, org.opencv.core.CvType.CV_8UC3)
        return try {
            testMat.setTo(org.opencv.core.Scalar(90.0, 120.0, 150.0))
            // Warmup
            if (!enhanceBgrInPlace(testMat, sharpness = 0.25f, contrast = 1.08f, saturation = 1.06f)) {
                lastBenchmarkMs = null
                isFastPostPassRecommended = false
                return null
            }
            val t0 = System.nanoTime()
            val ok = enhanceBgrInPlace(testMat, sharpness = 0.25f, contrast = 1.08f, saturation = 1.06f)
            if (!ok) {
                lastBenchmarkMs = null
                isFastPostPassRecommended = false
                null
            } else {
                val ms = ((System.nanoTime() - t0) / 1_000_000L).coerceAtLeast(1L)
                lastBenchmarkMs = ms
                isFastPostPassRecommended = ms <= 24L
                ms
            }
        } catch (_: Throwable) {
            lastBenchmarkMs = null
            isFastPostPassRecommended = false
            null
        } finally {
            testMat.release()
        }
    }

    @Synchronized
    fun enhanceBgrInPlace(
        bgr: Mat,
        sharpness: Float,
        contrast: Float,
        saturation: Float,
        vibrance: Float = 0.25f,
        brightnessShift: Float = 0f,
        wbR: Float = 1f,
        wbB: Float = 1f,
        highlightCompress: Float = 0.06f,
        edgeStrength: Float = 0f,
        dehazeBlackLift: Float = 0f,
        shadowsLift: Float = 0f,
        whitesGain: Float = 0f,
        blacksCrush: Float = 0f,
        gamma: Float = 1f,
        brilliance: Float = 0f,
        clarity: Float = 0f
    ): Boolean {
        if (!initialized || probeFailed.get()) return false
        val w = bgr.cols()
        val h = bgr.rows()
        if (w < 16 || h < 16) return false

        val rgba = rgbaScratchMat?.takeIf { it.cols() == w && it.rows() == h }
            ?: Mat(h, w, org.opencv.core.CvType.CV_8UC4).also {
                rgbaScratchMat?.release()
                rgbaScratchMat = it
            }
        Imgproc.cvtColor(bgr, rgba, Imgproc.COLOR_BGR2RGBA)
        val ok = enhanceRgbaInPlace(
            rgba = rgba,
            sharpness = sharpness,
            contrast = contrast,
            saturation = saturation,
            vibrance = vibrance,
            brightnessShift = brightnessShift,
            wbR = wbR,
            wbB = wbB,
            highlightCompress = highlightCompress,
            edgeStrength = edgeStrength,
            dehazeBlackLift = dehazeBlackLift,
            shadowsLift = shadowsLift,
            whitesGain = whitesGain,
            blacksCrush = blacksCrush,
            gamma = gamma,
            brilliance = brilliance,
            clarity = clarity
        )
        if (ok) {
            Imgproc.cvtColor(rgba, bgr, Imgproc.COLOR_RGBA2BGR)
        }
        return ok
    }

    /**
     * Zero-conversion GLES 3.1 compute shader enhancement directly on a CV_8UC4 RGBA Mat.
     * Reuses immutable glTexStorage2D textures and 18x18 shared tile cache across frames.
     */
    @Synchronized
    fun enhanceRgbaInPlace(
        rgba: Mat,
        sharpness: Float,
        contrast: Float,
        saturation: Float,
        vibrance: Float = 0.25f,
        brightnessShift: Float = 0f,
        wbR: Float = 1f,
        wbB: Float = 1f,
        highlightCompress: Float = 0.06f,
        edgeStrength: Float = 0f,
        dehazeBlackLift: Float = 0f,
        shadowsLift: Float = 0f,
        whitesGain: Float = 0f,
        blacksCrush: Float = 0f,
        gamma: Float = 1f,
        brilliance: Float = 0f,
        clarity: Float = 0f,
        dncnnResFloatBuf: FloatBuffer? = null,
        dncnnGrainBlend: Float = 0f,
        renderToEncoderSurface: Boolean = false,
        encoderPtsNs: Long = -1L
    ): Boolean {
        if (!initialized || probeFailed.get()) return false
        val w = rgba.cols()
        val h = rgba.rows()
        if (w < 16 || h < 16) return false
        val disp = eglDisplay ?: return false
        val ctx = eglContext ?: return false
        val pbufSurf = eglSurface ?: return false
        val winSurf = encoderEglSurface
        val useDirectSurface = renderToEncoderSurface &&
            winSurf != null &&
            winSurf != EGL14.EGL_NO_SURFACE &&
            blitProgram != 0 &&
            blitVaoId != 0

        return try {
            if (!EGL14.eglMakeCurrent(disp, pbufSurf, pbufSurf, ctx)) {
                return false
            }

            val neededBytes = w * h * 4
            val inBuf = inPixelBuf?.takeIf { it.capacity() >= neededBytes }
                ?: ByteBuffer.allocateDirect(neededBytes).order(ByteOrder.nativeOrder()).also {
                    inPixelBuf = it
                    inBufMatWrap?.release(); inBufMatWrap = null
                }
            val outBuf = if (!useDirectSurface) {
                outPixelBuf?.takeIf { it.capacity() >= neededBytes }
                    ?: ByteBuffer.allocateDirect(neededBytes).order(ByteOrder.nativeOrder()).also {
                        outPixelBuf = it
                        outBufMatWrap?.release(); outBufMatWrap = null
                    }
            } else {
                null
            }
            if (bufWrapW != w || bufWrapH != h || inBufMatWrap == null || (!useDirectSurface && outBufMatWrap == null)) {
                inBufMatWrap?.release()
                inBufMatWrap = Mat(h, w, org.opencv.core.CvType.CV_8UC4, inBuf)
                if (!useDirectSurface && outBuf != null) {
                    outBufMatWrap?.release()
                    outBufMatWrap = Mat(h, w, org.opencv.core.CvType.CV_8UC4, outBuf)
                }
                bufWrapW = w
                bufWrapH = h
            }

            // Direct native C++ Mat -> off-heap DirectByteBuffer copy (eliminates 33MB/frame JVM ByteArray bounce at 4K)
            rgba.copyTo(inBufMatWrap!!)
            inBuf.position(0)
            inBuf.limit(neededBytes)

            if (w != allocatedTexW || h != allocatedTexH) {
                if (texIn != 0 || texOut != 0) {
                    GLES31.glDeleteTextures(2, intArrayOf(texIn, texOut), 0)
                }
                val textures = IntArray(2)
                GLES31.glGenTextures(2, textures, 0)
                texIn = textures[0]
                texOut = textures[1]

                GLES31.glBindTexture(GLES31.GL_TEXTURE_2D, texIn)
                GLES31.glTexParameteri(GLES31.GL_TEXTURE_2D, GLES31.GL_TEXTURE_MIN_FILTER, GLES31.GL_NEAREST)
                GLES31.glTexParameteri(GLES31.GL_TEXTURE_2D, GLES31.GL_TEXTURE_MAG_FILTER, GLES31.GL_NEAREST)
                GLES31.glTexParameteri(GLES31.GL_TEXTURE_2D, GLES31.GL_TEXTURE_WRAP_S, GLES31.GL_CLAMP_TO_EDGE)
                GLES31.glTexParameteri(GLES31.GL_TEXTURE_2D, GLES31.GL_TEXTURE_WRAP_T, GLES31.GL_CLAMP_TO_EDGE)
                GLES31.glTexStorage2D(GLES31.GL_TEXTURE_2D, 1, GLES31.GL_RGBA8, w, h)

                GLES31.glBindTexture(GLES31.GL_TEXTURE_2D, texOut)
                GLES31.glTexParameteri(GLES31.GL_TEXTURE_2D, GLES31.GL_TEXTURE_MIN_FILTER, GLES31.GL_NEAREST)
                GLES31.glTexParameteri(GLES31.GL_TEXTURE_2D, GLES31.GL_TEXTURE_MAG_FILTER, GLES31.GL_NEAREST)
                GLES31.glTexParameteri(GLES31.GL_TEXTURE_2D, GLES31.GL_TEXTURE_WRAP_S, GLES31.GL_CLAMP_TO_EDGE)
                GLES31.glTexParameteri(GLES31.GL_TEXTURE_2D, GLES31.GL_TEXTURE_WRAP_T, GLES31.GL_CLAMP_TO_EDGE)
                GLES31.glTexStorage2D(GLES31.GL_TEXTURE_2D, 1, GLES31.GL_RGBA8, w, h)

                GLES31.glBindFramebuffer(GLES31.GL_FRAMEBUFFER, fboIds[0])
                GLES31.glFramebufferTexture2D(GLES31.GL_FRAMEBUFFER, GLES31.GL_COLOR_ATTACHMENT0, GLES31.GL_TEXTURE_2D, texOut, 0)
                GLES31.glBindFramebuffer(GLES31.GL_FRAMEBUFFER, 0)

                allocatedTexW = w
                allocatedTexH = h
            }

            GLES31.glActiveTexture(GLES31.GL_TEXTURE0)
            GLES31.glBindTexture(GLES31.GL_TEXTURE_2D, texIn)
            GLES31.glTexSubImage2D(
                GLES31.GL_TEXTURE_2D, 0, 0, 0, w, h,
                GLES31.GL_RGBA, GLES31.GL_UNSIGNED_BYTE, inBuf
            )

            val applyDnCnn = dncnnResFloatBuf != null && texDnCnnRes != 0
            if (applyDnCnn && dncnnResFloatBuf != null) {
                dncnnResFloatBuf.rewind()
                GLES31.glActiveTexture(GLES31.GL_TEXTURE2)
                GLES31.glBindTexture(GLES31.GL_TEXTURE_2D, texDnCnnRes)
                GLES31.glPixelStorei(GLES31.GL_UNPACK_ALIGNMENT, 4)
                GLES31.glTexSubImage2D(
                    GLES31.GL_TEXTURE_2D, 0, 0, 0, 256, 256,
                    GLES31.GL_RED, GLES31.GL_FLOAT, dncnnResFloatBuf
                )
            }

            GLES31.glUseProgram(computeProgram)
            GLES31.glUniform1i(uWidthLoc, w)
            GLES31.glUniform1i(uHeightLoc, h)
            GLES31.glUniform1f(uSharpnessLoc, sharpness.coerceIn(0f, 0.95f))
            if (uEdgeStrengthLoc >= 0) GLES31.glUniform1f(uEdgeStrengthLoc, edgeStrength.coerceIn(0f, 0.55f))
            GLES31.glUniform1f(uContrastLoc, contrast.coerceIn(0.85f, 1.35f))
            GLES31.glUniform1f(uSaturationLoc, saturation.coerceIn(0.85f, 1.35f))
            if (uVibranceLoc >= 0) GLES31.glUniform1f(uVibranceLoc, vibrance.coerceIn(0f, 0.75f))
            if (uBrightnessLoc >= 0) GLES31.glUniform1f(uBrightnessLoc, (brightnessShift / 255f).coerceIn(-0.08f, 0.08f))
            if (uWbRLoc >= 0) GLES31.glUniform1f(uWbRLoc, wbR.coerceIn(0.85f, 1.18f))
            if (uWbBLoc >= 0) GLES31.glUniform1f(uWbBLoc, wbB.coerceIn(0.85f, 1.18f))
            if (uHighlightCompressLoc >= 0) GLES31.glUniform1f(uHighlightCompressLoc, highlightCompress.coerceIn(0f, 0.36f))
            if (uBlackLiftLoc >= 0) GLES31.glUniform1f(uBlackLiftLoc, (dehazeBlackLift / 255f).coerceIn(0f, 0.04f))
            if (uShadowsLiftLoc >= 0) GLES31.glUniform1f(uShadowsLiftLoc, shadowsLift.coerceIn(0f, 0.25f))
            if (uWhitesGainLoc >= 0) GLES31.glUniform1f(uWhitesGainLoc, whitesGain.coerceIn(0f, 0.20f))
            if (uBlacksCrushLoc >= 0) GLES31.glUniform1f(uBlacksCrushLoc, blacksCrush.coerceIn(0f, 0.15f))
            if (uGammaLoc >= 0) GLES31.glUniform1f(uGammaLoc, gamma.coerceIn(0.80f, 1.25f))
            if (uBrillianceLoc >= 0) GLES31.glUniform1f(uBrillianceLoc, brilliance.coerceIn(0f, 0.30f))
            if (uClarityLoc >= 0) GLES31.glUniform1f(uClarityLoc, clarity.coerceIn(0f, 0.50f))
            if (uDnCnnResLoc >= 0) GLES31.glUniform1i(uDnCnnResLoc, 2)
            if (uApplyDnCnnLoc >= 0) GLES31.glUniform1i(uApplyDnCnnLoc, if (applyDnCnn) 1 else 0)
            if (uDnCnnGrainBlendLoc >= 0) GLES31.glUniform1f(uDnCnnGrainBlendLoc, dncnnGrainBlend.coerceIn(0f, 0.24f))

            GLES31.glBindImageTexture(0, texIn, 0, false, 0, GLES31.GL_READ_ONLY, GLES31.GL_RGBA8)
            GLES31.glBindImageTexture(1, texOut, 0, false, 0, GLES31.GL_WRITE_ONLY, GLES31.GL_RGBA8)

            val groupsX = (w + 15) / 16
            val groupsY = (h + 15) / 16
            GLES31.glDispatchCompute(groupsX, groupsY, 1)

            if (useDirectSurface && winSurf != null) {
                GLES31.glMemoryBarrier(GLES31.GL_TEXTURE_FETCH_BARRIER_BIT or GLES31.GL_SHADER_IMAGE_ACCESS_BARRIER_BIT)
                if (!EGL14.eglMakeCurrent(disp, winSurf, winSurf, ctx)) {
                    return false
                }
                drawTextureToCurrentWindowSurface(disp, winSurf, w, h, encoderPtsNs)
            } else {
                GLES31.glMemoryBarrier(GLES31.GL_FRAMEBUFFER_BARRIER_BIT or GLES31.GL_SHADER_IMAGE_ACCESS_BARRIER_BIT)
                GLES31.glBindFramebuffer(GLES31.GL_FRAMEBUFFER, fboIds[0])
                outBuf!!.position(0)
                outBuf.limit(neededBytes)
                GLES31.glReadPixels(0, 0, w, h, GLES31.GL_RGBA, GLES31.GL_UNSIGNED_BYTE, outBuf)
                GLES31.glBindFramebuffer(GLES31.GL_FRAMEBUFFER, 0)
                outBufMatWrap!!.copyTo(rgba)
                true
            }
        } catch (_: Throwable) {
            false
        } finally {
            runCatching {
                EGL14.eglMakeCurrent(disp, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
            }
        }
    }

    private fun drawTextureToCurrentWindowSurface(
        disp: EGLDisplay,
        winSurf: EGLSurface,
        w: Int,
        h: Int,
        ptsNs: Long
    ): Boolean {
        GLES31.glBindFramebuffer(GLES31.GL_FRAMEBUFFER, 0)
        GLES31.glViewport(0, 0, w, h)
        GLES31.glUseProgram(blitProgram)
        GLES31.glActiveTexture(GLES31.GL_TEXTURE0)
        GLES31.glBindTexture(GLES31.GL_TEXTURE_2D, texOut)
        if (uBlitTexLoc >= 0) GLES31.glUniform1i(uBlitTexLoc, 0)
        GLES31.glBindVertexArray(blitVaoId)
        GLES31.glDrawArrays(GLES31.GL_TRIANGLE_STRIP, 0, 4)
        GLES31.glBindVertexArray(0)
        if (ptsNs >= 0L) {
            EGLExt.eglPresentationTimeANDROID(disp, winSurf, ptsNs)
        }
        return EGL14.eglSwapBuffers(disp, winSurf)
    }

    private fun createBlitProgram(vertexSource: String, fragmentSource: String): Int {
        val vs = compileShader(GLES31.GL_VERTEX_SHADER, vertexSource)
        if (vs == 0) return 0
        val fs = compileShader(GLES31.GL_FRAGMENT_SHADER, fragmentSource)
        if (fs == 0) {
            GLES31.glDeleteShader(vs)
            return 0
        }
        val prog = GLES31.glCreateProgram()
        if (prog == 0) {
            GLES31.glDeleteShader(vs)
            GLES31.glDeleteShader(fs)
            return 0
        }
        GLES31.glAttachShader(prog, vs)
        GLES31.glAttachShader(prog, fs)
        GLES31.glLinkProgram(prog)
        GLES31.glDeleteShader(vs)
        GLES31.glDeleteShader(fs)
        val linked = IntArray(1)
        GLES31.glGetProgramiv(prog, GLES31.GL_LINK_STATUS, linked, 0)
        if (linked[0] == 0) {
            GLES31.glDeleteProgram(prog)
            return 0
        }
        return prog
    }

    private fun compileShader(type: Int, source: String): Int {
        val shader = GLES31.glCreateShader(type)
        if (shader == 0) return 0
        GLES31.glShaderSource(shader, source)
        GLES31.glCompileShader(shader)
        val compiled = IntArray(1)
        GLES31.glGetShaderiv(shader, GLES31.GL_COMPILE_STATUS, compiled, 0)
        if (compiled[0] == 0) {
            GLES31.glDeleteShader(shader)
            return 0
        }
        return shader
    }

    private fun createComputeProgram(source: String): Int {
        val shader = compileShader(GLES31.GL_COMPUTE_SHADER, source)
        if (shader == 0) return 0
        val program = GLES31.glCreateProgram()
        if (program == 0) {
            GLES31.glDeleteShader(shader)
            return 0
        }
        GLES31.glAttachShader(program, shader)
        GLES31.glLinkProgram(program)
        GLES31.glDeleteShader(shader)
        val linked = IntArray(1)
        GLES31.glGetProgramiv(program, GLES31.GL_LINK_STATUS, linked, 0)
        if (linked[0] == 0) {
            GLES31.glDeleteProgram(program)
            return 0
        }
        return program
    }

    @Synchronized
    fun release() {
        try {
            rgbaScratchMat?.release()
            rgbaScratchMat = null
            inBufMatWrap?.release(); inBufMatWrap = null
            outBufMatWrap?.release(); outBufMatWrap = null
            bufWrapW = 0
            bufWrapH = 0
            inPixelBuf = null
            outPixelBuf = null
            val disp = eglDisplay
            if (disp != null && disp != EGL14.EGL_NO_DISPLAY) {
                val ctx = eglContext
                val surf = eglSurface
                val winSurf = encoderEglSurface
                if (ctx != null && ctx != EGL14.EGL_NO_CONTEXT && surf != null && surf != EGL14.EGL_NO_SURFACE) {
                    EGL14.eglMakeCurrent(disp, surf, surf, ctx)
                    if (computeProgram != 0) GLES31.glDeleteProgram(computeProgram)
                    if (blitProgram != 0) GLES31.glDeleteProgram(blitProgram)
                    if (blitVaoId != 0) GLES31.glDeleteVertexArrays(1, intArrayOf(blitVaoId), 0)
                    if (texIn != 0 || texOut != 0 || texDnCnnRes != 0) {
                        GLES31.glDeleteTextures(3, intArrayOf(texIn, texOut, texDnCnnRes), 0)
                    }
                    if (fboIds[0] != 0) GLES31.glDeleteFramebuffers(1, fboIds, 0)
                }
                EGL14.eglMakeCurrent(disp, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
                if (winSurf != null && winSurf != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(disp, winSurf)
                if (surf != null && surf != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(disp, surf)
                if (ctx != null && ctx != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(disp, ctx)
                EGL14.eglTerminate(disp)
            }
        } catch (_: Throwable) {
        } finally {
            eglDisplay = null
            eglConfig = null
            eglContext = null
            eglSurface = null
            encoderEglSurface = null
            computeProgram = 0
            blitProgram = 0
            blitVaoId = 0
            uBlitTexLoc = -1
            texIn = 0
            texOut = 0
            texDnCnnRes = 0
            allocatedTexW = 0
            allocatedTexH = 0
            fboIds[0] = 0
            uClarityLoc = -1
            initialized = false
        }
    }

    companion object {
        private const val BLIT_VERTEX_SHADER_SOURCE = """
            #version 300 es
            out vec2 vTexCoord;
            void main() {
                vec2 positions[4] = vec2[4](
                    vec2(-1.0,  1.0),
                    vec2( 1.0,  1.0),
                    vec2(-1.0, -1.0),
                    vec2( 1.0, -1.0)
                );
                vec2 uvs[4] = vec2[4](
                    vec2(0.0, 0.0),
                    vec2(1.0, 0.0),
                    vec2(0.0, 1.0),
                    vec2(1.0, 1.0)
                );
                gl_Position = vec4(positions[gl_VertexID], 0.0, 1.0);
                vTexCoord = uvs[gl_VertexID];
            }
        """

        private const val BLIT_FRAGMENT_SHADER_SOURCE = """
            #version 300 es
            precision mediump float;
            in vec2 vTexCoord;
            uniform sampler2D uTexture;
            out vec4 fragColor;
            void main() {
                fragColor = texture(uTexture, vTexCoord);
            }
        """

        private const val COMPUTE_SHADER_SOURCE = """
            #version 310 es
            layout(local_size_x = 16, local_size_y = 16, local_size_z = 1) in;
            layout(rgba8, binding = 0) uniform readonly highp image2D uInput;
            layout(rgba8, binding = 1) uniform writeonly highp image2D uOutput;
            uniform highp sampler2D uDnCnnRes;
            uniform int uApplyDnCnn;
            uniform float uDnCnnGrainBlend;
            uniform int uWidth;
            uniform int uHeight;
            uniform float uSharpness;
            uniform float uEdgeStrength;
            uniform float uContrast;
            uniform float uSaturation;
            uniform float uVibrance;
            uniform float uBrightness;
            uniform float uWbR;
            uniform float uWbB;
            uniform float uHighlightCompress;
            uniform float uBlackLift;
            uniform float uShadowsLift;
            uniform float uWhitesGain;
            uniform float uBlacksCrush;
            uniform float uGamma;
            uniform float uBrilliance;
            uniform float uClarity;

            shared vec3 sTile[18][18];

            float lumaRec601(vec3 c) {
                return dot(c, vec3(0.299, 0.587, 0.114));
            }

            float sampleDnCnnResBilinear(ivec2 gCoord) {
                float u = ((float(gCoord.x) + 0.5) / float(max(uWidth, 1))) * 256.0 - 0.5;
                float v = ((float(gCoord.y) + 0.5) / float(max(uHeight, 1))) * 256.0 - 0.5;
                float fx = clamp(u, 0.0, 255.0);
                float fy = clamp(v, 0.0, 255.0);
                int x0 = int(floor(fx));
                int y0 = int(floor(fy));
                int x1 = min(x0 + 1, 255);
                int y1 = min(y0 + 1, 255);
                float wx = fx - float(x0);
                float wy = fy - float(y0);
                float r00 = texelFetch(uDnCnnRes, ivec2(x0, y0), 0).r;
                float r10 = texelFetch(uDnCnnRes, ivec2(x1, y0), 0).r;
                float r01 = texelFetch(uDnCnnRes, ivec2(x0, y1), 0).r;
                float r11 = texelFetch(uDnCnnRes, ivec2(x1, y1), 0).r;
                return mix(mix(r00, r10, wx), mix(r01, r11, wx), wy);
            }

            vec3 loadInputTexel(ivec2 gCoord) {
                vec3 c = imageLoad(uInput, gCoord).rgb;
                if (uApplyDnCnn != 0) {
                    float l = lumaRec601(c);
                    float res = sampleDnCnnResBilinear(gCoord);
                    float lNew = clamp(l + res, 0.0, 1.0);
                    c = (l > 0.0001) ? clamp(c * (lNew / l), 0.0, 1.0) : vec3(lNew);
                }
                return c;
            }

            void main() {
                ivec2 maxCoord = ivec2(max(uWidth - 1, 0), max(uHeight - 1, 0));
                ivec2 baseOrigin = ivec2(gl_WorkGroupID.xy) * 16 - ivec2(1, 1);
                uint tid = gl_LocalInvocationID.y * 16u + gl_LocalInvocationID.x;

                // Cooperative 18x18 shared tile load (324 texels across 256 threads, uniform barrier)
                int tx0 = int(tid % 18u);
                int ty0 = int(tid / 18u);
                ivec2 gCoord0 = clamp(baseOrigin + ivec2(tx0, ty0), ivec2(0), maxCoord);
                sTile[ty0][tx0] = loadInputTexel(gCoord0);

                if (tid < 68u) {
                    uint idx1 = tid + 256u;
                    int tx1 = int(idx1 % 18u);
                    int ty1 = int(idx1 / 18u);
                    ivec2 gCoord1 = clamp(baseOrigin + ivec2(tx1, ty1), ivec2(0), maxCoord);
                    sTile[ty1][tx1] = loadInputTexel(gCoord1);
                }

                memoryBarrierShared();
                barrier();

                ivec2 pos = ivec2(gl_GlobalInvocationID.xy);
                if (pos.x >= uWidth || pos.y >= uHeight) return;

                int sx = int(gl_LocalInvocationID.x) + 1;
                int sy = int(gl_LocalInvocationID.y) + 1;

                vec3 tl = sTile[sy - 1][sx - 1];
                vec3 tc = sTile[sy - 1][sx];
                vec3 tr = sTile[sy - 1][sx + 1];
                vec3 ml = sTile[sy][sx - 1];
                vec3 mc = sTile[sy][sx];
                vec3 mr = sTile[sy][sx + 1];
                vec3 bl = sTile[sy + 1][sx - 1];
                vec3 bc = sTile[sy + 1][sx];
                vec3 br = sTile[sy + 1][sx + 1];

                float lTL = lumaRec601(tl);
                float lT  = lumaRec601(tc);
                float lTR = lumaRec601(tr);
                float lL  = lumaRec601(ml);
                float lC  = lumaRec601(mc);
                float lR  = lumaRec601(mr);
                float lBL = lumaRec601(bl);
                float lB  = lumaRec601(bc);
                float lBR = lumaRec601(br);

                if (uApplyDnCnn != 0 && uDnCnnGrainBlend > 0.002) {
                    float blur3x3 = (4.0 * lC + 2.0 * (lT + lB + lL + lR) + (lTL + lTR + lBL + lBR)) * 0.0625;
                    if (abs(lC - blur3x3) <= (3.5 / 255.0)) {
                        float lDen = mix(lC, blur3x3, uDnCnnGrainBlend);
                        mc = (lC > 0.0001) ? clamp(mc * (lDen / lC), 0.0, 1.0) : vec3(lDen);
                        lC = lDen;
                    }
                }

                float lMinCross = min(lC, min(min(lT, lB), min(lL, lR)));
                float lMaxCross = max(lC, max(max(lT, lB), max(lL, lR)));
                float lMin8 = min(lMinCross, min(min(lTL, lTR), min(lBL, lBR)));
                float lMax8 = max(lMaxCross, max(max(lTL, lTR), max(lBL, lBR)));

                // 1. Clean-Room Luma-CAS (luminance contrast-adaptive sharpening)
                float distLow = max(lC - lMin8, 0.0);
                float distHigh = max(lMax8 - lC, 0.0);
                float headroom = min(distLow, distHigh);
                float contrastSpan = max(lMax8 - lMin8, 0.0001);
                float headroomNorm = clamp(sqrt(headroom / max(contrastSpan * 0.5, 0.02)), 0.0, 1.0);
                float casWeight = mix(0.45, 1.0, headroomNorm) * smoothstep(0.006, 0.045, contrastSpan);
                float lBlur4 = (lT + lB + lL + lR) * 0.25;
                float casDelta = (lC - lBlur4) * (uSharpness * 1.65 * casWeight);

                // 2. Clean-Room 8-Neighbor Sobel Band-Pass Edge Gating + Local Midtone Clarity
                float gx = (-lTL - 2.0 * lL - lBL) + (lTR + 2.0 * lR + lBR);
                float gy = (-lTL - 2.0 * lT - lTR) + (lBL + 2.0 * lB + lBR);
                float gradMag = length(vec2(gx, gy)) * 0.25;
                float edgeGate = smoothstep(0.035, 0.14, gradMag) * (1.0 - 0.55 * smoothstep(0.32, 0.72, gradMag));
                float lAvg8 = (lT + lB + lL + lR + lTL + lTR + lBL + lBR) * 0.125;
                float edgeDelta = (lC - lAvg8) * (uEdgeStrength * 1.65 * edgeGate);
                float clarityMid = clamp(4.0 * lC * (1.0 - lC), 0.15, 1.0);
                float clarityDelta = (lC - lAvg8) * (uClarity * 1.25 * clarityMid);

                float softMargin = contrastSpan * 0.04;
                float lSharp = clamp(lC + casDelta + edgeDelta + clarityDelta, max(lMin8 - softMargin, 0.0), min(lMax8 + softMargin, 1.0));
                vec3 res = (lC > 0.0001) ? clamp(mc * (lSharp / lC), 0.0, 1.0) : mc;

                // 3. Neutral-Weighted Auto White Balance
                res.r *= uWbR;
                res.b *= uWbB;
                res = clamp(res, 0.0, 1.25);

                // 4. 5th-Percentile Dehaze + Filmic Toe/Shoulder S-Curve Luminance Grading
                float lumIn = max(lumaRec601(res), 0.0001);
                float x = lumIn;
                if (uBlackLift > 0.0005) {
                    x = clamp((x - uBlackLift) / (1.0 - uBlackLift), 0.0, 1.0);
                }
                x = pow(max(x, 0.0001), clamp(uGamma, 0.80, 1.25));
                if (uBlacksCrush > 0.001 && x < 0.25) {
                    float wCrush = pow((0.25 - x) / 0.25, 1.6);
                    x = max(x - wCrush * uBlacksCrush * 0.26, 0.0);
                }
                if (uShadowsLift > 0.001) {
                    float dSh = (x - 0.28) / 0.141;
                    float wSh = exp(-0.5 * dSh * dSh) * clamp(x / 0.14, 0.0, 1.0);
                    x += wSh * uShadowsLift * 0.24;
                }
                if (uBrilliance > 0.001) {
                    float midW = clamp(4.0 * x * (1.0 - x), 0.0, 1.0);
                    x += uBrilliance * 0.12 * midW;
                }
                x = clamp(x, 0.0, 1.0);
                if (uContrast >= 1.0) {
                    float sFactor = clamp((uContrast - 1.0) * 2.5, 0.0, 1.0);
                    float sCurve = x * x * (3.0 - 2.0 * x);
                    x = mix(x, sCurve, sFactor);
                    if (uContrast > 1.5) {
                        x = (x - 0.5) * (uContrast / 1.5) + 0.5;
                    }
                } else {
                    x = (x - 0.5) * uContrast + 0.5;
                }
                x += uBrightness;
                if (uWhitesGain > 0.001) {
                    float dWh = (x - 0.753) / 0.118;
                    float taperWh = clamp((1.0 - x) / 0.11, 0.0, 1.0);
                    x += exp(-0.5 * dWh * dWh) * taperWh * uWhitesGain * 0.34;
                }
                if (x > 0.76 && uHighlightCompress > 0.001) {
                    x = 0.76 + (x - 0.76) * (1.0 - uHighlightCompress);
                }
                float lumOut = clamp(x, 0.0, 1.0);
                res = clamp(res * (lumOut / lumIn), 0.0, 1.0);

                // 5. Selective Vibrance + Feathered YCrCb Skin-Tone Shield
                float luma = lumaRec601(res);
                float maxC = max(res.r, max(res.g, res.b));
                float minC = min(res.r, min(res.g, res.b));
                float localSat = (maxC > 0.0001) ? clamp((maxC - minC) / maxC, 0.0, 1.0) : 0.0;

                float cr = (res.r - luma) * 0.713 + 0.5;
                float cb = (res.b - luma) * 0.564 + 0.5;
                float crDist = max(0.0, max(0.525 - cr, cr - 0.675)) / 0.04;
                float cbDist = max(0.0, max(0.300 - cb, cb - 0.495)) / 0.04;
                float outsideSkin = clamp(max(crDist, cbDist), 0.0, 1.0);
                float skinShield = mix(0.28, 1.0, outsideSkin);

                float vibTerm = uVibrance * pow(1.0 - localSat, 1.25);
                float satTerm = (uSaturation - 1.0) * (1.0 - 0.55 * localSat * localSat);
                float chromaGain = 1.0 + (vibTerm + satTerm) * skinShield;

                res = clamp(mix(vec3(luma), res, chromaGain), 0.0, 1.0);
                imageStore(uOutput, pos, vec4(res, 1.0));
            }
        """
    }
}
