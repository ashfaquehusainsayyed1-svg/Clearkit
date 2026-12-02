package com.example.engine

import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLSurface
import android.opengl.GLES31
import org.opencv.core.Mat
import org.opencv.imgproc.Imgproc
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Offscreen OpenGL ES 3.1 Compute Shader processor (backed by Vulkan/Adreno/Mali GPU drivers
 * on Android 7+/10+) for hardware-accelerated contrast/unsharp detail/saturation enhancement.
 * Probed safely once; gracefully disables itself if running in a headless JVM environment.
 */
class GlesGpuImageProcessor {

    private var eglDisplay: EGLDisplay? = null
    private var eglContext: EGLContext? = null
    private var eglSurface: EGLSurface? = null
    private var computeProgram: Int = 0
    private var texIn: Int = 0
    private var texOut: Int = 0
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

            val configAttribs = intArrayOf(
                EGL14.EGL_RENDERABLE_TYPE, 0x0040, // EGL_OPENGL_ES3_BIT_KHR
                EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT,
                EGL14.EGL_RED_SIZE, 8,
                EGL14.EGL_GREEN_SIZE, 8,
                EGL14.EGL_BLUE_SIZE, 8,
                EGL14.EGL_ALPHA_SIZE, 8,
                EGL14.EGL_NONE
            )
            val configs = arrayOfNulls<EGLConfig>(1)
            val numConfigs = IntArray(1)
            if (!EGL14.eglChooseConfig(display, configAttribs, 0, configs, 0, 1, numConfigs, 0) || numConfigs[0] <= 0) {
                release()
                probeFailed.set(true)
                return false
            }
            val config = configs[0] ?: run {
                release()
                probeFailed.set(true)
                return false
            }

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

            val textures = IntArray(2)
            GLES31.glGenTextures(2, textures, 0)
            texIn = textures[0]
            texOut = textures[1]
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
        brilliance: Float = 0f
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
            brilliance = brilliance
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
        brilliance: Float = 0f
    ): Boolean {
        if (!initialized || probeFailed.get()) return false
        val w = rgba.cols()
        val h = rgba.rows()
        if (w < 16 || h < 16) return false

        return try {
            if (!EGL14.eglMakeCurrent(eglDisplay, eglSurface, eglSurface, eglContext)) {
                return false
            }

            val neededBytes = w * h * 4
            val inBuf = inPixelBuf?.takeIf { it.capacity() >= neededBytes }
                ?: ByteBuffer.allocateDirect(neededBytes).order(ByteOrder.nativeOrder()).also {
                    inPixelBuf = it
                    inBufMatWrap?.release(); inBufMatWrap = null
                }
            val outBuf = outPixelBuf?.takeIf { it.capacity() >= neededBytes }
                ?: ByteBuffer.allocateDirect(neededBytes).order(ByteOrder.nativeOrder()).also {
                    outPixelBuf = it
                    outBufMatWrap?.release(); outBufMatWrap = null
                }
            if (bufWrapW != w || bufWrapH != h || inBufMatWrap == null || outBufMatWrap == null) {
                inBufMatWrap?.release()
                outBufMatWrap?.release()
                inBufMatWrap = Mat(h, w, org.opencv.core.CvType.CV_8UC4, inBuf)
                outBufMatWrap = Mat(h, w, org.opencv.core.CvType.CV_8UC4, outBuf)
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
                GLES31.glTexStorage2D(GLES31.GL_TEXTURE_2D, 1, GLES31.GL_RGBA8, w, h)

                GLES31.glBindTexture(GLES31.GL_TEXTURE_2D, texOut)
                GLES31.glTexParameteri(GLES31.GL_TEXTURE_2D, GLES31.GL_TEXTURE_MIN_FILTER, GLES31.GL_NEAREST)
                GLES31.glTexParameteri(GLES31.GL_TEXTURE_2D, GLES31.GL_TEXTURE_MAG_FILTER, GLES31.GL_NEAREST)
                GLES31.glTexStorage2D(GLES31.GL_TEXTURE_2D, 1, GLES31.GL_RGBA8, w, h)

                GLES31.glBindFramebuffer(GLES31.GL_FRAMEBUFFER, fboIds[0])
                GLES31.glFramebufferTexture2D(GLES31.GL_FRAMEBUFFER, GLES31.GL_COLOR_ATTACHMENT0, GLES31.GL_TEXTURE_2D, texOut, 0)
                GLES31.glBindFramebuffer(GLES31.GL_FRAMEBUFFER, 0)

                allocatedTexW = w
                allocatedTexH = h
            }

            GLES31.glBindTexture(GLES31.GL_TEXTURE_2D, texIn)
            GLES31.glTexSubImage2D(
                GLES31.GL_TEXTURE_2D, 0, 0, 0, w, h,
                GLES31.GL_RGBA, GLES31.GL_UNSIGNED_BYTE, inBuf
            )

            GLES31.glUseProgram(computeProgram)
            GLES31.glUniform1i(uWidthLoc, w)
            GLES31.glUniform1i(uHeightLoc, h)
            GLES31.glUniform1f(uSharpnessLoc, sharpness.coerceIn(0f, 0.90f))
            if (uEdgeStrengthLoc >= 0) GLES31.glUniform1f(uEdgeStrengthLoc, edgeStrength.coerceIn(0f, 0.45f))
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

            GLES31.glBindImageTexture(0, texIn, 0, false, 0, GLES31.GL_READ_ONLY, GLES31.GL_RGBA8)
            GLES31.glBindImageTexture(1, texOut, 0, false, 0, GLES31.GL_WRITE_ONLY, GLES31.GL_RGBA8)

            val groupsX = (w + 15) / 16
            val groupsY = (h + 15) / 16
            GLES31.glDispatchCompute(groupsX, groupsY, 1)
            GLES31.glMemoryBarrier(GLES31.GL_FRAMEBUFFER_BARRIER_BIT or GLES31.GL_SHADER_IMAGE_ACCESS_BARRIER_BIT)

            GLES31.glBindFramebuffer(GLES31.GL_FRAMEBUFFER, fboIds[0])
            outBuf.position(0)
            outBuf.limit(neededBytes)
            GLES31.glReadPixels(0, 0, w, h, GLES31.GL_RGBA, GLES31.GL_UNSIGNED_BYTE, outBuf)
            GLES31.glBindFramebuffer(GLES31.GL_FRAMEBUFFER, 0)

            outBufMatWrap!!.copyTo(rgba)

            EGL14.eglMakeCurrent(eglDisplay, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
            true
        } catch (_: Throwable) {
            try {
                EGL14.eglMakeCurrent(eglDisplay, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
            } catch (_: Throwable) {
            }
            false
        }
    }

    private fun createComputeProgram(source: String): Int {
        val shader = GLES31.glCreateShader(GLES31.GL_COMPUTE_SHADER)
        if (shader == 0) return 0
        GLES31.glShaderSource(shader, source)
        GLES31.glCompileShader(shader)
        val compiled = IntArray(1)
        GLES31.glGetShaderiv(shader, GLES31.GL_COMPILE_STATUS, compiled, 0)
        if (compiled[0] == 0) {
            GLES31.glDeleteShader(shader)
            return 0
        }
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
                if (ctx != null && ctx != EGL14.EGL_NO_CONTEXT && surf != null && surf != EGL14.EGL_NO_SURFACE) {
                    EGL14.eglMakeCurrent(disp, surf, surf, ctx)
                    if (computeProgram != 0) GLES31.glDeleteProgram(computeProgram)
                    if (texIn != 0 || texOut != 0) GLES31.glDeleteTextures(2, intArrayOf(texIn, texOut), 0)
                    if (fboIds[0] != 0) GLES31.glDeleteFramebuffers(1, fboIds, 0)
                }
                EGL14.eglMakeCurrent(disp, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
                if (surf != null && surf != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(disp, surf)
                if (ctx != null && ctx != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(disp, ctx)
                EGL14.eglTerminate(disp)
            }
        } catch (_: Throwable) {
        } finally {
            eglDisplay = null
            eglContext = null
            eglSurface = null
            computeProgram = 0
            texIn = 0
            texOut = 0
            allocatedTexW = 0
            allocatedTexH = 0
            fboIds[0] = 0
            initialized = false
        }
    }

    companion object {
        private const val COMPUTE_SHADER_SOURCE = """
            #version 310 es
            layout(local_size_x = 16, local_size_y = 16, local_size_z = 1) in;
            layout(rgba8, binding = 0) uniform readonly highp image2D uInput;
            layout(rgba8, binding = 1) uniform writeonly highp image2D uOutput;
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

            shared vec3 sTile[18][18];

            float lumaRec601(vec3 c) {
                return dot(c, vec3(0.299, 0.587, 0.114));
            }

            void main() {
                ivec2 maxCoord = ivec2(max(uWidth - 1, 0), max(uHeight - 1, 0));
                ivec2 baseOrigin = ivec2(gl_WorkGroupID.xy) * 16 - ivec2(1, 1);
                uint tid = gl_LocalInvocationID.y * 16u + gl_LocalInvocationID.x;

                // Cooperative 18x18 shared tile load (324 texels across 256 threads, uniform barrier)
                int tx0 = int(tid % 18u);
                int ty0 = int(tid / 18u);
                ivec2 gCoord0 = clamp(baseOrigin + ivec2(tx0, ty0), ivec2(0), maxCoord);
                sTile[ty0][tx0] = imageLoad(uInput, gCoord0).rgb;

                if (tid < 68u) {
                    uint idx1 = tid + 256u;
                    int tx1 = int(idx1 % 18u);
                    int ty1 = int(idx1 / 18u);
                    ivec2 gCoord1 = clamp(baseOrigin + ivec2(tx1, ty1), ivec2(0), maxCoord);
                    sTile[ty1][tx1] = imageLoad(uInput, gCoord1).rgb;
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

                float lMinCross = min(lC, min(min(lT, lB), min(lL, lR)));
                float lMaxCross = max(lC, max(max(lT, lB), max(lL, lR)));
                float lMin8 = min(lMinCross, min(min(lTL, lTR), min(lBL, lBR)));
                float lMax8 = max(lMaxCross, max(max(lTL, lTR), max(lBL, lBR)));

                // 1. Clean-Room Luma-CAS (luminance contrast-adaptive sharpening)
                float distLow = max(lC - lMin8, 0.0);
                float distHigh = max(lMax8 - lC, 0.0);
                float headroom = min(distLow, distHigh);
                float contrastSpan = max(lMax8 - lMin8, 0.0001);
                float casWeight = clamp(sqrt(headroom / max(lMax8, 0.05)), 0.0, 1.0) * smoothstep(0.015, 0.08, contrastSpan);
                float lBlur4 = (lT + lB + lL + lR) * 0.25;
                float casDelta = (lC - lBlur4) * (uSharpness * 1.35 * casWeight);

                // 2. Clean-Room 8-Neighbor Sobel Band-Pass Edge Gating
                float gx = (-lTL - 2.0 * lL - lBL) + (lTR + 2.0 * lR + lBR);
                float gy = (-lTL - 2.0 * lT - lTR) + (lBL + 2.0 * lB + lBR);
                float gradMag = length(vec2(gx, gy)) * 0.25;
                float edgeGate = smoothstep(0.035, 0.14, gradMag) * (1.0 - 0.55 * smoothstep(0.32, 0.72, gradMag));
                float lAvg8 = (lT + lB + lL + lR + lTL + lTR + lBL + lBR) * 0.125;
                float edgeDelta = (lC - lAvg8) * (uEdgeStrength * 1.45 * edgeGate);

                float lSharp = clamp(lC + casDelta + edgeDelta, lMin8, lMax8);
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
                    x = max(x - wCrush * uBlacksCrush * 0.11, 0.0);
                }
                if (uShadowsLift > 0.001) {
                    float dSh = (x - 0.25) / 0.141;
                    float wSh = exp(-0.5 * dSh * dSh) * clamp(x / 0.094, 0.0, 1.0);
                    x += wSh * uShadowsLift * 0.372;
                }
                if (uBrilliance > 0.001) {
                    float midW = clamp(4.0 * x * (1.0 - x), 0.0, 1.0);
                    x += uBrilliance * 0.12 * midW;
                }
                x = clamp(x, 0.0, 1.0);
                if (uContrast >= 1.0) {
                    float sFactor = clamp((uContrast - 1.0) * 2.0, 0.0, 1.0);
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
                    x += exp(-0.5 * dWh * dWh) * taperWh * uWhitesGain * 0.294;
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
