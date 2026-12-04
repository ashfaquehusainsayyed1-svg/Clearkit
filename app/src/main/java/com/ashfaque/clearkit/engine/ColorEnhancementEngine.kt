package com.ashfaque.clearkit.engine

import com.ashfaque.clearkit.model.AdaptiveAdjustmentParams
import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.Scalar
import org.opencv.imgproc.Imgproc
import java.util.Locale
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * Pure JVM-testable color enhancement mathematics:
 * - Adaptive gray-world white balance correction (detects shifts >= 0.045 instead of ignoring casts < 0.18)
 * - Luminance-preserving selective Vibrance (boosts faded pixels ~ (1 - sat)^1.25 while leaving vivid pixels natural)
 * - Continuous YCrCb skin-tone shield so warm human skin hues resist over-saturation & clipping
 * - Highlight soft-shoulder compression + midtone brilliance & S-curve contrast without blown whites
 */
object ColorMath {

    fun computeAutoWhiteBalanceGains(
        wbShiftR: Float,
        wbShiftB: Float,
        tempShift: Float = 0f
    ): Pair<Float, Float> {
        val devR = wbShiftR - 1f
        val devB = wbShiftB - 1f
        val hasCastR = abs(devR) > 0.045f
        val hasCastB = abs(devB) > 0.045f
        val tempBias = (tempShift / 100f).coerceIn(-0.12f, 0.12f)
        val gainR = (if (hasCastR) 1f + devR * 0.62f else 1f) + tempBias
        val gainB = (if (hasCastB) 1f + devB * 0.62f else 1f) - tempBias
        return gainR.coerceIn(0.86f, 1.16f) to gainB.coerceIn(0.86f, 1.16f)
    }

    /**
     * Returns 0.0 for vivid skin-locus pixels (strong protection) up to 1.0 for non-skin sky/foliage/garments.
     * Skin protection reduces extra chroma gain to 25% of full vibrance/saturation boost.
     */
    fun skinNonMaskWeight(rNorm: Float, gNorm: Float, bNorm: Float): Float {
        val y = 0.299f * rNorm + 0.587f * gNorm + 0.114f * bNorm
        val cr = (rNorm - y) * 0.713f + 0.5f
        val cb = (bNorm - y) * 0.564f + 0.5f
        // Smooth distance to natural human skin YCrCb locus (Cr ~ 0.52..0.68, Cb ~ 0.30..0.49)
        val crDist = when {
            cr < 0.525f -> (0.525f - cr) / 0.04f
            cr > 0.675f -> (cr - 0.675f) / 0.04f
            else -> 0f
        }
        val cbDist = when {
            cb < 0.300f -> (0.300f - cb) / 0.04f
            cb > 0.495f -> (cb - 0.495f) / 0.04f
            else -> 0f
        }
        val locusOutside = max(crDist, cbDist).coerceIn(0f, 1f)
        val brightnessOk = if (y in 0.12f..0.92f) 1f else 0.4f
        val inSkinStrength = (1f - locusOutside) * brightnessOk
        // Retain 28% of boost on skin, 100% outside skin
        return (1f - inSkinStrength * 0.72f).coerceIn(0.28f, 1f)
    }

    /**
     * Neutral-Weighted Auto White Balance: computes G/R and G/B gray-world ratios primarily
     * from low-saturation, mid-tone pixels (S <= 0.306, V in [45..235]/255) so scenes
     * dominated by vivid green foliage, blue sky, or sunset warmth do not skew white balance.
     */
    fun computeNeutralWeightedWbShifts(argbPixels: IntArray): Pair<Float, Float> {
        if (argbPixels.isEmpty()) return 1.0f to 1.0f
        var sumR = 0.0
        var sumG = 0.0
        var sumB = 0.0
        var count = 0

        for (px in argbPixels) {
            val r = (px ushr 16) and 0xFF
            val g = (px ushr 8) and 0xFF
            val b = px and 0xFF
            val maxC = max(r, max(g, b))
            val minC = min(r, min(g, b))
            val sat = if (maxC > 0) (maxC - minC).toFloat() / maxC.toFloat() else 0f
            if (maxC in 45..235 && sat <= 0.306f) {
                sumR += r
                sumG += g
                sumB += b
                count++
            }
        }
        val minRequired = max(1, (argbPixels.size * 0.05).roundToInt())
        if (count < minRequired) {
            sumR = 0.0; sumG = 0.0; sumB = 0.0; count = 0
            for (px in argbPixels) {
                val r = (px ushr 16) and 0xFF
                val g = (px ushr 8) and 0xFF
                val b = px and 0xFF
                val maxC = max(r, max(g, b))
                val minC = min(r, min(g, b))
                val sat = if (maxC > 0) (maxC - minC).toFloat() / maxC.toFloat() else 0f
                if (maxC in 40..240 && sat <= 0.45f) {
                    sumR += r
                    sumG += g
                    sumB += b
                    count++
                }
            }
        }
        if (count < minRequired) {
            sumR = 0.0; sumG = 0.0; sumB = 0.0; count = argbPixels.size
            for (px in argbPixels) {
                sumR += (px ushr 16) and 0xFF
                sumG += (px ushr 8) and 0xFF
                sumB += px and 0xFF
            }
        }
        val n = count.coerceAtLeast(1).toDouble()
        val meanR = (sumR / n).coerceAtLeast(1.0)
        val meanG = (sumG / n).coerceAtLeast(1.0)
        val meanB = (sumB / n).coerceAtLeast(1.0)
        val shiftR = (meanG / meanR).toFloat().coerceIn(0.6f, 1.5f)
        val shiftB = (meanG / meanB).toFloat().coerceIn(0.6f, 1.5f)
        return shiftR to shiftB
    }

    /**
     * Computes a percentile luminance floor (default 5th percentile) from a 256-bin histogram,
     * ignoring dark letterbox borders or isolated outlier black pixels.
     */
    fun computePercentileLumaFloor(grayBytes: ByteArray, percentile: Float = 0.05f): Float {
        if (grayBytes.isEmpty()) return 12f
        val hist = IntArray(256)
        for (b in grayBytes) {
            hist[b.toInt() and 0xFF]++
        }
        val target = (grayBytes.size * percentile.coerceIn(0.01f, 0.25f)).roundToInt().coerceAtLeast(1)
        var cumulative = 0
        for (bin in 0..255) {
            cumulative += hist[bin]
            if (cumulative >= target) {
                return bin.toFloat()
            }
        }
        return 0f
    }

    /**
     * Evaluates the clean-room Filmic Toe/Shoulder S-Curve normalized luminance transform [0..1] -> [0..1].
     * Smoothly transitions between identity and C1 Hermite smoothstep for contrast > 1.0 so
     * midtone contrast gains pop cleanly while shadows (toe) and highlights (shoulder) taper softly.
     */
    fun applyFilmicToneNormalized(lumNorm: Double, params: AdaptiveAdjustmentParams): Double {
        val blackLiftNorm = (params.dehazeBlackLift.toDouble() / 255.0).coerceIn(0.0, 0.04)
        var x = if (blackLiftNorm > 0.0005) {
            ((lumNorm - blackLiftNorm) / (1.0 - blackLiftNorm)).coerceIn(0.0, 1.0)
        } else {
            lumNorm.coerceIn(0.0, 1.0)
        }

        val invGamma = params.gamma.toDouble().coerceIn(0.80, 1.25)
        x = x.pow(invGamma)

        val blacksAmt = params.blacksCrush.toDouble().coerceIn(0.0, 0.15)
        if (blacksAmt > 0.001 && x < 0.25) {
            val w = ((0.25 - x) / 0.25).pow(1.6)
            x = (x - w * blacksAmt * 0.26).coerceAtLeast(0.0)
        }

        val shadowsAmt = params.shadowsLift.toDouble().coerceIn(0.0, 0.25)
        if (shadowsAmt > 0.001) {
            val d = (x - 0.28) / 0.141
            val w = exp(-0.5 * d * d) * (x / 0.14).coerceIn(0.0, 1.0)
            x += w * shadowsAmt * 0.24
        }

        val brillianceAmt = params.brillianceStrength.toDouble().coerceIn(0.0, 0.30)
        if (brillianceAmt > 0.001) {
            val midW = (4.0 * x * (1.0 - x)).coerceIn(0.0, 1.0)
            x += brillianceAmt * 0.12 * midW
        }

        val contrast = params.contrastGain.toDouble().coerceIn(0.80, 1.35)
        x = x.coerceIn(0.0, 1.0)
        if (contrast >= 1.0) {
            val sFactor = ((contrast - 1.0) * 2.5).coerceIn(0.0, 1.0)
            val sCurve = x * x * (3.0 - 2.0 * x)
            x = x * (1.0 - sFactor) + sCurve * sFactor
            if (contrast > 1.5) {
                x = (x - 0.5) * (contrast / 1.5) + 0.5
            }
        } else {
            x = (x - 0.5) * contrast + 0.5
        }

        x += params.brightnessShift.toDouble() / 255.0

        val whitesAmt = params.whitesGain.toDouble().coerceIn(0.0, 0.20)
        if (whitesAmt > 0.001) {
            val d = (x - 0.753) / 0.118
            val taper = ((1.0 - x) / 0.11).coerceIn(0.0, 1.0)
            x += exp(-0.5 * d * d) * taper * whitesAmt * 0.34
        }

        val hlCompress = params.exposureHighlightCompress.toDouble().coerceIn(0.0, 0.40)
        if (hlCompress > 0.005 && x > 0.76) {
            val excess = x - 0.76
            x = 0.76 + excess * (1.0 - hlCompress)
        }
        return x.coerceIn(0.0, 1.0)
    }

    /**
     * Enhances a single linear-8bit RGB pixel with White Balance, Filmic Contrast S-curve,
     * 5th-percentile Dehazing, Highlight Roll-off, Brightness/Shadows lift, Selective Vibrance,
     * Saturation, and Skin Protection. Packed into ARGB int with original alpha preserved.
     */
    fun enhancePixelArgb(
        argb: Int,
        params: AdaptiveAdjustmentParams
    ): Int {
        val a = (argb ushr 24) and 0xFF
        val r0 = ((argb ushr 16) and 0xFF) / 255f
        val g0 = ((argb ushr 8) and 0xFF) / 255f
        val b0 = (argb and 0xFF) / 255f

        // 1. White balance correction
        var r = (r0 * params.wbGainR).coerceIn(0f, 1.25f)
        var g = (g0 * params.wbGainG).coerceIn(0f, 1.25f)
        var b = (b0 * params.wbGainB).coerceIn(0f, 1.25f)

        // 2. Luminance-domain Filmic S-curve + dehazing + shadow/highlight mastering
        val lumIn = (0.299f * r + 0.587f * g + 0.114f * b).coerceAtLeast(1e-4f)
        val lumOut = applyFilmicToneNormalized(lumIn.toDouble(), params).toFloat()
        val lumScale = lumOut / lumIn
        r *= lumScale
        g *= lumScale
        b *= lumScale

        // 3. Selective Vibrance + Skin-Protected Saturation
        val luma = 0.299f * r + 0.587f * g + 0.114f * b
        val maxC = max(r, max(g, b))
        val minC = min(r, min(g, b))
        val localSat = if (maxC > 1e-4f) ((maxC - minC) / maxC).coerceIn(0f, 1f) else 0f
        val skinFactor = if (params.skinToneProtection) skinNonMaskWeight(r, g, b) else 1f
        val vibranceTerm = params.vibranceGain * (1f - localSat).toDouble().pow(1.25).toFloat()
        val satTerm = (params.saturationGain - 1f) * (1f - 0.55f * localSat * localSat)
        val chromaGain = 1f + (vibranceTerm + satTerm) * skinFactor

        r = (luma + (r - luma) * chromaGain).coerceIn(0f, 1f)
        g = (luma + (g - luma) * chromaGain).coerceIn(0f, 1f)
        b = (luma + (b - luma) * chromaGain).coerceIn(0f, 1f)

        val rOut = (r * 255f).roundToInt().coerceIn(0, 255)
        val gOut = (g * 255f).roundToInt().coerceIn(0, 255)
        val bOut = (b * 255f).roundToInt().coerceIn(0, 255)
        return (a shl 24) or (rOut shl 16) or (gOut shl 8) or bOut
    }

    fun enhanceArgbFrameCopy(srcArgb: IntArray, params: AdaptiveAdjustmentParams): IntArray {
        return IntArray(srcArgb.size) { i -> enhancePixelArgb(srcArgb[i], params) }
    }

    /**
     * Builds a 256-entry centered-128 chroma LUT for YCrCb Cr/Cb channels that applies
     * selective Vibrance (strongest on low/mid chroma faded pixels) + saturation roll-off near gamut edges.
     */
    fun buildChromaVibranceLutArray(vibranceGain: Float, saturationGain: Float): ByteArray {
        val lut = ByteArray(256)
        val satDelta = (saturationGain - 1f).toDouble().coerceIn(-0.20, 0.45)
        val vibAmt = vibranceGain.toDouble().coerceIn(0.0, 0.85)
        for (i in 0..255) {
            val dev = i - 128.0
            val absNorm = (abs(dev) / 128.0).coerceIn(0.0, 1.0)
            // Faded colors (low absNorm) get full vibrance + saturation lift; near-clipped colors gently taper
            val selectiveBoost = vibAmt * (1.0 - absNorm).pow(1.25) + satDelta * (1.0 - 0.55 * absNorm * absNorm)
            val gain = (1.0 + selectiveBoost).coerceIn(0.75, 1.65)
            val out = (128.0 + dev * gain).roundToInt().coerceIn(0, 255)
            lut[i] = out.toByte()
        }
        return lut
    }
}

/**
 * Fast native OpenCV color mastering pass used whenever GLES 3.1 compute shader does not handle
 * the frame directly (e.g., neural SR frames without GLES post-pass, or headless/CPU devices).
 * Ensures White Balance, Tone/Brilliance LUT, Selective Vibrance, and Skin-Tone Protection
 * ALWAYS execute on every HD, HD+, FHD, and 2K mode with zero skipping.
 */
class ColorEnhancementEngine {

    private var ycrcbMat: Mat? = null
    private var chromaFullLutMat: Mat? = null
    private var chromaSkinLutMat: Mat? = null
    private var cachedChromaKey: String = ""
    private var skinMaskMat: Mat? = null
    private var nonSkinMaskMat: Mat? = null
    private var crBoostMat: Mat? = null
    private var crSkinMat: Mat? = null
    private var cbBoostMat: Mat? = null
    private var cbSkinMat: Mat? = null

    fun applyWhiteBalanceBgr(
        bgr: Mat,
        params: AdaptiveAdjustmentParams
    ) {
        if (bgr.empty()) return
        if (abs(params.wbGainR - 1f) < 0.008f && abs(params.wbGainB - 1f) < 0.008f) return
        val bgrCh = ArrayList<Mat>(3)
        try {
            Core.split(bgr, bgrCh)
            if (abs(params.wbGainB - 1f) >= 0.008f) {
                bgrCh[0].convertTo(bgrCh[0], CvType.CV_8UC1, params.wbGainB.toDouble(), 0.0)
            }
            if (abs(params.wbGainR - 1f) >= 0.008f) {
                bgrCh[2].convertTo(bgrCh[2], CvType.CV_8UC1, params.wbGainR.toDouble(), 0.0)
            }
            Core.merge(bgrCh, bgr)
        } finally {
            bgrCh.forEach { it.release() }
        }
    }

    fun applyChromaVibranceOnYCrCb(
        ycrcb: Mat,
        crChan: Mat,
        cbChan: Mat,
        params: AdaptiveAdjustmentParams
    ) {
        val needChromaBoost = params.vibranceGain > 0.015f || abs(params.saturationGain - 1f) > 0.01f
        if (!needChromaBoost) return

        ensureChromaLuts(params.vibranceGain, params.saturationGain)
        val fullLut = chromaFullLutMat!!
        val skinLut = chromaSkinLutMat!!

        if (!params.skinToneProtection) {
            Core.LUT(crChan, fullLut, crChan)
            Core.LUT(cbChan, fullLut, cbChan)
            return
        }

        val skinMask = skinMaskMat ?: Mat().also { skinMaskMat = it }
        val nonSkinMask = nonSkinMaskMat ?: Mat().also { nonSkinMaskMat = it }
        val crB = crBoostMat ?: Mat().also { crBoostMat = it }
        val crS = crSkinMat ?: Mat().also { crSkinMat = it }
        val cbB = cbBoostMat ?: Mat().also { cbBoostMat = it }
        val cbS = cbSkinMat ?: Mat().also { cbSkinMat = it }

        // YCrCb human skin tone locus: Y=[30..235], Cr=[133..173], Cb=[77..127]
        Core.inRange(ycrcb, Scalar(30.0, 133.0, 77.0), Scalar(235.0, 173.0, 127.0), skinMask)
        Core.bitwise_not(skinMask, nonSkinMask)

        Core.LUT(crChan, fullLut, crB)
        Core.LUT(crChan, skinLut, crS)
        Core.LUT(cbChan, fullLut, cbB)
        Core.LUT(cbChan, skinLut, cbS)

        crB.copyTo(crChan, nonSkinMask)
        crS.copyTo(crChan, skinMask)
        cbB.copyTo(cbChan, nonSkinMask)
        cbS.copyTo(cbChan, skinMask)
    }

    fun applyFastColorEnhancementBgr(
        bgr: Mat,
        params: AdaptiveAdjustmentParams,
        applyToneLut: Boolean = true
    ) {
        if (bgr.empty()) return

        // 1. Auto White Balance
        applyWhiteBalanceBgr(bgr, params)

        // 2. YCrCb Luma Tone LUT + Selective Skin-Protected Vibrance LUT
        val needChromaBoost = params.vibranceGain > 0.015f || abs(params.saturationGain - 1f) > 0.01f
        if (!applyToneLut && !needChromaBoost) return

        val ycrcb = ycrcbMat ?: Mat().also { ycrcbMat = it }
        val ch = ArrayList<Mat>(3)
        try {
            Imgproc.cvtColor(bgr, ycrcb, Imgproc.COLOR_BGR2YCrCb)
            Core.split(ycrcb, ch) // 0=Y, 1=Cr, 2=Cb

            if (applyToneLut) {
                val toneLutData = OpenCvFrameProcessor.buildToneLutArray(params)
                val toneLut = Mat(1, 256, CvType.CV_8UC1)
                try {
                    toneLut.put(0, 0, toneLutData)
                    Core.LUT(ch[0], toneLut, ch[0])
                } finally {
                    toneLut.release()
                }
            }

            if (needChromaBoost) {
                applyChromaVibranceOnYCrCb(ycrcb, ch[1], ch[2], params)
            }

            Core.merge(ch, ycrcb)
            Imgproc.cvtColor(ycrcb, bgr, Imgproc.COLOR_YCrCb2BGR)
        } finally {
            ch.forEach { it.release() }
        }
    }

    private fun ensureChromaLuts(vibranceGain: Float, satGain: Float) {
        val key = String.format(Locale.US, "%.3f|%.3f", vibranceGain, satGain)
        if (chromaFullLutMat != null && chromaSkinLutMat != null && cachedChromaKey == key) return

        val fullLut = chromaFullLutMat ?: Mat(1, 256, CvType.CV_8UC1).also { chromaFullLutMat = it }
        val skinLut = chromaSkinLutMat ?: Mat(1, 256, CvType.CV_8UC1).also { chromaSkinLutMat = it }

        fullLut.put(0, 0, ColorMath.buildChromaVibranceLutArray(vibranceGain, satGain))
        // Skin-shielded LUT receives 28% of boost so natural complexion never turns orange or flushed
        val skinSat = 1f + (satGain - 1f) * 0.28f
        val skinVib = vibranceGain * 0.28f
        skinLut.put(0, 0, ColorMath.buildChromaVibranceLutArray(skinVib, skinSat))
        cachedChromaKey = key
    }

    fun release() {
        ycrcbMat?.release(); ycrcbMat = null
        chromaFullLutMat?.release(); chromaFullLutMat = null
        chromaSkinLutMat?.release(); chromaSkinLutMat = null
        cachedChromaKey = ""
        skinMaskMat?.release(); skinMaskMat = null
        nonSkinMaskMat?.release(); nonSkinMaskMat = null
        crBoostMat?.release(); crBoostMat = null
        crSkinMat?.release(); crSkinMat = null
        cbBoostMat?.release(); cbBoostMat = null
        cbSkinMat?.release(); cbSkinMat = null
    }
}
