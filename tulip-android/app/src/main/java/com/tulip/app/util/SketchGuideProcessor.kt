package com.tulip.app.util

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.util.Log
import com.tulip.app.BuildConfig
import com.tulip.app.data.model.FilterRegistry
import com.tulip.app.data.model.TraceColorMath
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Off-thread pre-processing engine for Tulip's Sketch Filter v2.
 *
 * Precomputes a 1024 px long-edge ARGB_8888 guide map (`A = 255` opaque):
 * - R: Edge-preserving cross-bilateral base luminance (Rec. 709, alpha-isolated).
 * - G: 0.5 + 0.5 * coherence * cos(2 * theta) (180-deg periodic Edge Tangent Flow).
 * - B: 0.5 + 0.5 * coherence * sin(2 * theta).
 * - A: 255 (strictly opaque to prevent premultiplied RGB quantization).
 */
object SketchGuideProcessor {

    const val MAX_GUIDE_SIZE = 1024
    const val THUMB_SIZE = 96

    // Rec. 709 luminance weights
    const val LUM_R = 0.2126f
    const val LUM_G = 0.7152f
    const val LUM_B = 0.0722f

    private const val TAG = "SketchGuideProcessor"

    // Fine Tukey biweight range cutoff preserves hair strands, eyebrows, eyelids, and lips while suppressing noise
    private const val BILATERAL_RANGE_LIMIT = 0.11f
    private const val INV_RANGE_LIMIT2 = 1.0f / (BILATERAL_RANGE_LIMIT * BILATERAL_RANGE_LIMIT)

    // 3-tap Gaussian spatial weights (sigma ~ 1.0)
    private const val W0 = 0.50f
    private const val W1 = 0.25f

    private const val PARALLEL_PIXEL_THRESHOLD = 32_768
    private const val WORKER_BANDS = 4

    private val workerPool by lazy {
        Executors.newFixedThreadPool(WORKER_BANDS) { runnable ->
            Thread(runnable, "TulipSketchGuide").apply { isDaemon = true }
        }
    }

    private val downscalePaint = Paint(Paint.FILTER_BITMAP_FLAG)

    data class GuideResult(
        val guideBitmap: Bitmap,
        val working1024Bitmap: Bitmap,
        val width: Int,
        val height: Int,
        val elapsedMs: Long
    )

    /**
     * Scales [source] once to max(width, height) <= [maxLongEdge] in ARGB_8888.
     */
    fun scaleToWorking1024(source: Bitmap, maxLongEdge: Int = MAX_GUIDE_SIZE): Bitmap {
        val w = source.width
        val h = source.height
        val maxDim = max(w, h)
        if (maxDim <= maxLongEdge) {
            return if (source.config == Bitmap.Config.ARGB_8888 && !source.isMutable) {
                source
            } else {
                source.copy(Bitmap.Config.ARGB_8888, false)
            }
        }
        val scale = maxLongEdge.toFloat() / maxDim
        val targetW = max(1, (w * scale).roundToInt())
        val targetH = max(1, (h * scale).roundToInt())
        val dst = Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888)
        Canvas(dst).drawBitmap(
            source,
            Rect(0, 0, w, h),
            Rect(0, 0, targetW, targetH),
            downscalePaint
        )
        return dst
    }

    /**
     * Computes the opaque ARGB_8888 guide map and returns it alongside the shared 1024 px
     * working preview bitmap. Call off the main thread.
     */
    fun process(source: Bitmap, preScaled1024: Bitmap? = null): GuideResult {
        val t0 = System.currentTimeMillis()
        val working = preScaled1024 ?: scaleToWorking1024(source, MAX_GUIDE_SIZE)
        val tScale = System.currentTimeMillis()

        val w = working.width
        val h = working.height
        val size = w * h

        val pixels = IntArray(size)
        working.getPixels(pixels, 0, w, 0, 0, w, h)
        val tRead = System.currentTimeMillis()

        val guidePixels = computeGuidePixels(pixels, w, h)
        val tCompute = System.currentTimeMillis()

        val guideBitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        guideBitmap.setPixels(guidePixels, 0, w, 0, 0, w, h)
        val tEnd = System.currentTimeMillis()

        val elapsedMs = tEnd - t0
        if (BuildConfig.DEBUG) {
            Log.i(
                TAG,
                "Computed sketch guide in $elapsedMs ms for ${w}x${h} (source=${source.width}x${source.height}, " +
                    "scale=${tScale - t0}ms read=${tRead - tScale}ms math=${tCompute - tRead}ms write=${tEnd - tCompute}ms)"
            )
            DebugTelemetry.logInfo(
                "SKETCH_GUIDE",
                "elapsedMs=$elapsedMs size=${w}x${h} src=${source.width}x${source.height} mathMs=${tCompute - tRead}"
            )
        }

        return GuideResult(
            guideBitmap = guideBitmap,
            working1024Bitmap = working,
            width = w,
            height = h,
            elapsedMs = elapsedMs
        )
    }

    /**
     * Pure-Kotlin pixel kernel computing the Sketch v2 guide map.
     * Input [argbPixels] is straight ARGB_8888 (e.g. from `Bitmap.getPixels`).
     */
    fun computeGuidePixels(argbPixels: IntArray, width: Int, height: Int): IntArray {
        val size = width * height
        if (width <= 0 || height <= 0 || argbPixels.size < size) {
            return IntArray(0)
        }

        val lum = FloatArray(size)
        val opaque = BooleanArray(size)
        val workers = if (size >= PARALLEL_PIXEL_THRESHOLD && height >= WORKER_BANDS * 4 && width >= WORKER_BANDS * 4) {
            WORKER_BANDS
        } else {
            1
        }
        val hasTransparency = extractLuminanceAndOpacity(argbPixels, width, height, lum, opaque, workers)

        val baseLum = computeCrossBilateralBase(lum, opaque, hasTransparency, width, height, workers)
        return computeStructureTensorGuide(baseLum, width, height, workers)
    }

    /**
     * Renders a 96 px Sketch v2 preview thumbnail on CPU without drawing an AGSL shader onto a
     * software Canvas.
     */
    fun renderThumbnail96(source96: Bitmap): Bitmap {
        return renderSingleThumbnail96(source96) { pixels, w, h ->
            renderThumbnailPixels(pixels, w, h)
        }
    }

    /**
     * Renders a 96 px Trace v2 preview thumbnail (straight ARGB_8888 HSL ink lines on transparent alpha).
     */
    fun renderTraceThumbnail96(
        source96: Bitmap,
        hue: Float = TraceColorMath.DEFAULT_HUE,
        saturation: Float = TraceColorMath.DEFAULT_SATURATION,
        lightness: Float = TraceColorMath.DEFAULT_LIGHTNESS
    ): Bitmap {
        return renderSingleThumbnail96(source96) { pixels, w, h ->
            renderTraceThumbnailPixels(
                argbPixels = pixels,
                width = w,
                height = h,
                hue = hue,
                saturation = saturation,
                lightness = lightness
            )
        }
    }

    /**
     * Computes the 96 px bilateral + structure-tensor guide pass once and renders both
     * Sketch and Trace filter tray thumbnails from the shared precompute.
     */
    fun renderAllThumbnails96(source96: Bitmap): Map<String, Bitmap> {
        val w = source96.width
        val h = source96.height
        if (w <= 0 || h <= 0) {
            return mapOf(
                FilterRegistry.ID_SKETCH to source96,
                FilterRegistry.ID_TRACE to source96,
                FilterRegistry.ID_GRAYSCALE to source96,
                FilterRegistry.ID_VALUE to source96,
                FilterRegistry.ID_NOTAN to source96,
                FilterRegistry.ID_SQUINT to source96,
                FilterRegistry.ID_INVERT to source96,
                FilterRegistry.ID_HIGH_CONTRAST to source96,
                FilterRegistry.ID_STENCIL to source96,
                FilterRegistry.ID_POSTERISE to source96
            )
        }
        return try {
            val pixels = IntArray(w * h)
            source96.getPixels(pixels, 0, w, 0, 0, w, h)
            val precompute = prepareThumbnailPrecompute(pixels, w, h)
            val sketchPixels = renderSketchThumbnailFromPrecompute(pixels, precompute)
            val tracePixels = renderTraceThumbnailFromPrecompute(pixels, precompute)
            val grayPixels = renderGrayscaleThumbnailPixels(pixels)
            val valuePixels = renderValueThumbnailPixels(pixels)
            val notanPixels = renderNotanThumbnailPixels(pixels)
            val squintPixels = renderSquintThumbnailPixels(pixels, w, h)
            val invertPixels = renderInvertThumbnailPixels(pixels)
            val highContrastPixels = renderHighContrastThumbnailPixels(pixels)
            val stencilPixels = renderStencilThumbnailPixels(pixels)
            val posterisePixels = renderPosteriseThumbnailPixels(pixels)
            mapOf(
                FilterRegistry.ID_SKETCH to createBitmapFromPixels(sketchPixels, w, h),
                FilterRegistry.ID_TRACE to createBitmapFromPixels(tracePixels, w, h),
                FilterRegistry.ID_GRAYSCALE to createBitmapFromPixels(grayPixels, w, h),
                FilterRegistry.ID_VALUE to createBitmapFromPixels(valuePixels, w, h),
                FilterRegistry.ID_NOTAN to createBitmapFromPixels(notanPixels, w, h),
                FilterRegistry.ID_SQUINT to createBitmapFromPixels(squintPixels, w, h),
                FilterRegistry.ID_INVERT to createBitmapFromPixels(invertPixels, w, h),
                FilterRegistry.ID_HIGH_CONTRAST to createBitmapFromPixels(highContrastPixels, w, h),
                FilterRegistry.ID_STENCIL to createBitmapFromPixels(stencilPixels, w, h),
                FilterRegistry.ID_POSTERISE to createBitmapFromPixels(posterisePixels, w, h)
            )
        } catch (_: Throwable) {
            mapOf(
                FilterRegistry.ID_SKETCH to source96,
                FilterRegistry.ID_TRACE to source96,
                FilterRegistry.ID_GRAYSCALE to source96,
                FilterRegistry.ID_VALUE to source96,
                FilterRegistry.ID_NOTAN to source96,
                FilterRegistry.ID_SQUINT to source96,
                FilterRegistry.ID_INVERT to source96,
                FilterRegistry.ID_HIGH_CONTRAST to source96,
                FilterRegistry.ID_STENCIL to source96,
                FilterRegistry.ID_POSTERISE to source96
            )
        }
    }

    private fun renderGrayscaleThumbnailPixels(pixels: IntArray): IntArray {
        val out = IntArray(pixels.size)
        for (i in pixels.indices) {
            val c = pixels[i]
            val a = c and 0xFF000000.toInt()
            val r = (c ushr 16) and 0xFF
            val g = (c ushr 8) and 0xFF
            val b = c and 0xFF
            val luma = (0.2126f * r + 0.7152f * g + 0.0722f * b).roundToInt().coerceIn(0, 255)
            out[i] = a or (luma shl 16) or (luma shl 8) or luma
        }
        return out
    }

    private fun renderValueThumbnailPixels(pixels: IntArray): IntArray {
        val out = IntArray(pixels.size)
        for (i in pixels.indices) {
            val c = pixels[i]
            val a = c and 0xFF000000.toInt()
            val r = (c ushr 16) and 0xFF
            val g = (c ushr 8) and 0xFF
            val b = c and 0xFF
            val luma = (0.2126f * r + 0.7152f * g + 0.0722f * b) / 255f
            val q = (kotlin.math.floor(luma * 3.999f) / 3f * 255f).roundToInt().coerceIn(0, 255)
            out[i] = a or (q shl 16) or (q shl 8) or q
        }
        return out
    }

    private fun renderNotanThumbnailPixels(pixels: IntArray): IntArray {
        val out = IntArray(pixels.size)
        for (i in pixels.indices) {
            val c = pixels[i]
            val a = c and 0xFF000000.toInt()
            val r = (c ushr 16) and 0xFF
            val g = (c ushr 8) and 0xFF
            val b = c and 0xFF
            val luma = 0.2126f * r + 0.7152f * g + 0.0722f * b
            val v = if (luma >= 127.5f) 255 else 0
            out[i] = a or (v shl 16) or (v shl 8) or v
        }
        return out
    }

    private fun renderSquintThumbnailPixels(pixels: IntArray, w: Int, h: Int): IntArray {
        val out = IntArray(pixels.size)
        for (y in 0 until h) {
            for (x in 0 until w) {
                var rSum = 0
                var gSum = 0
                var bSum = 0
                var count = 0
                for (dy in -2..2) {
                    val ny = (y + dy).coerceIn(0, h - 1)
                    for (dx in -2..2) {
                        val nx = (x + dx).coerceIn(0, w - 1)
                        val c = pixels[ny * w + nx]
                        rSum += (c ushr 16) and 0xFF
                        gSum += (c ushr 8) and 0xFF
                        bSum += c and 0xFF
                        count++
                    }
                }
                val idx = y * w + x
                val a = pixels[idx] and 0xFF000000.toInt()
                val r = (rSum / count).coerceIn(0, 255)
                val g = (gSum / count).coerceIn(0, 255)
                val b = (bSum / count).coerceIn(0, 255)
                val gray = (0.2126f * r + 0.7152f * g + 0.0722f * b)
                val mr = (r * 0.7f + gray * 0.3f).roundToInt().coerceIn(0, 255)
                val mg = (g * 0.7f + gray * 0.3f).roundToInt().coerceIn(0, 255)
                val mb = (b * 0.7f + gray * 0.3f).roundToInt().coerceIn(0, 255)
                out[idx] = a or (mr shl 16) or (mg shl 8) or mb
            }
        }
        return out
    }

    private fun renderInvertThumbnailPixels(pixels: IntArray): IntArray {
        val out = IntArray(pixels.size)
        for (i in pixels.indices) {
            val c = pixels[i]
            val a = c and 0xFF000000.toInt()
            val r = 255 - ((c ushr 16) and 0xFF)
            val g = 255 - ((c ushr 8) and 0xFF)
            val b = 255 - (c and 0xFF)
            out[i] = a or (r shl 16) or (g shl 8) or b
        }
        return out
    }

    private fun sCurveChannel(v: Float, a: Float): Int {
        val d = v - 0.5f
        val s = 0.5f + d * (1.0f + 0.5f * a) / (1.0f + a * kotlin.math.abs(d))
        return (s.coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(0, 255)
    }

    private fun renderHighContrastThumbnailPixels(pixels: IntArray): IntArray {
        val out = IntArray(pixels.size)
        val aCoeff = 0.6f * 12.0f
        for (i in pixels.indices) {
            val c = pixels[i]
            val a = c and 0xFF000000.toInt()
            val r = sCurveChannel(((c ushr 16) and 0xFF) / 255f, aCoeff)
            val g = sCurveChannel(((c ushr 8) and 0xFF) / 255f, aCoeff)
            val b = sCurveChannel((c and 0xFF) / 255f, aCoeff)
            out[i] = a or (r shl 16) or (g shl 8) or b
        }
        return out
    }

    private fun renderStencilThumbnailPixels(pixels: IntArray): IntArray {
        val out = IntArray(pixels.size)
        for (i in pixels.indices) {
            val c = pixels[i]
            val a = c and 0xFF000000.toInt()
            val r = (c ushr 16) and 0xFF
            val g = (c ushr 8) and 0xFF
            val b = c and 0xFF
            val luma = 0.2126f * r + 0.7152f * g + 0.0722f * b
            val v = if (luma >= 127.5f) 255 else 0
            out[i] = a or (v shl 16) or (v shl 8) or v
        }
        return out
    }

    private fun renderPosteriseThumbnailPixels(pixels: IntArray): IntArray {
        val out = IntArray(pixels.size)
        val levels = 5f
        val denom = levels - 1f
        for (i in pixels.indices) {
            val c = pixels[i]
            val a = c and 0xFF000000.toInt()
            val r = (kotlin.math.floor(((c ushr 16) and 0xFF) / 255f * (levels - 0.001f)) / denom * 255f).roundToInt().coerceIn(0, 255)
            val g = (kotlin.math.floor(((c ushr 8) and 0xFF) / 255f * (levels - 0.001f)) / denom * 255f).roundToInt().coerceIn(0, 255)
            val b = (kotlin.math.floor((c and 0xFF) / 255f * (levels - 0.001f)) / denom * 255f).roundToInt().coerceIn(0, 255)
            out[i] = a or (r shl 16) or (g shl 8) or b
        }
        return out
    }

    private inline fun renderSingleThumbnail96(
        source96: Bitmap,
        pixelRenderer: (IntArray, Int, Int) -> IntArray
    ): Bitmap {
        return try {
            val w = source96.width
            val h = source96.height
            if (w <= 0 || h <= 0) return source96
            val pixels = IntArray(w * h)
            source96.getPixels(pixels, 0, w, 0, 0, w, h)
            createBitmapFromPixels(pixelRenderer(pixels, w, h), w, h)
        } catch (_: Throwable) {
            source96
        }
    }

    private fun createBitmapFromPixels(outPixels: IntArray, width: Int, height: Int): Bitmap {
        return Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply {
            setPixels(outPixels, 0, width, 0, 0, width, height)
        }
    }

    private class ThumbnailPrecompute(
        val width: Int,
        val height: Int,
        val lum: FloatArray,
        val opaque: BooleanArray,
        val baseLum: FloatArray,
        val guidePixels: IntArray
    )

    private class ContourEvalParams(
        width: Int,
        height: Int,
        thickness: Float,
        detail: Float,
        smoothness: Float,
        phiBase: Float,
        softGainScale: Float,
        val microCohMin: Float = 0.10f,
        val microCohMax: Float = 0.50f,
        microFloorBase: Float = 0.006f,
        microFloorSmooth: Float = 0.014f,
        softThreshMax: Float = 0.065f,
        softThreshMin: Float = 0.025f,
        val softCohMin: Float = 0.18f,
        val softCohMax: Float = 0.55f,
        val softMinPaper: Float = 0.28f
    ) {
        val longEdge: Float = max(width, height).toFloat()
        val guideUnit: Float = max(longEdge / 1024f, 0.28f)
        val thickNorm: Float = ((thickness - 1f) / 99f).coerceIn(0f, 1f)
        val detailNorm: Float = ((detail - 1f) / 99f).coerceIn(0f, 1f)
        val smoothNorm: Float = (smoothness / 100f).coerceIn(0f, 1f)

        val sigmaC: Float = (0.55f + (2.40f - 0.55f) * thickNorm) * guideUnit
        val sigmaS: Float = 1.65f * sigmaC
        val invTwoSigmaC2: Float = 1f / (2f * sigmaC * sigmaC).coerceAtLeast(1e-4f)
        val invTwoSigmaS2: Float = 1f / (2f * sigmaS * sigmaS).coerceAtLeast(1e-4f)
        val nStepLen: Float = sigmaS * 0.85f
        val baseTangLen: Float = (0.55f + (2.10f - 0.55f) * smoothNorm) * guideUnit

        val dogGain: Float = 1.15f + (2.90f - 1.15f) * detailNorm
        val invSmooth: Float = 1f - smoothNorm
        val microWeight: Float = invSmooth * invSmooth * (0.10f + (0.48f - 0.10f) * detailNorm)
        val microNoiseFloor: Float = microFloorBase + microFloorSmooth * smoothNorm
        val epsFlat: Float = -0.020f + (-0.006f - (-0.020f)) * detailNorm
        val epsCoherent: Float = -0.006f + (-0.0008f - (-0.006f)) * detailNorm
        val phi: Float = phiBase * (if (longEdge <= 128f) 0.72f else 1.0f)
        val softStepThresh: Float = softThreshMax + (softThreshMin - softThreshMax) * detailNorm
        val softStepGain: Float = (1.4f + (3.2f - 1.4f) * detailNorm) * softGainScale
        val mRad: Float = guideUnit * 1.1f
    }

    private class ContourPixelOut {
        var baseY: Float = 0f
        var gs: Float = 0f
        var edgePaper: Float = 1f
    }

    private fun prepareThumbnailPrecompute(
        argbPixels: IntArray,
        width: Int,
        height: Int
    ): ThumbnailPrecompute {
        val size = width * height
        val lum = FloatArray(size)
        val opaque = BooleanArray(size)
        val hasTransparency = extractLuminanceAndOpacity(argbPixels, width, height, lum, opaque, workers = 1)
        val baseLum = computeCrossBilateralBase(lum, opaque, hasTransparency, width, height, workers = 1)
        val guidePixels = computeStructureTensorGuide(baseLum, width, height, workers = 1)
        return ThumbnailPrecompute(width, height, lum, opaque, baseLum, guidePixels)
    }

    private fun evaluateContourAtPixel(
        precompute: ThumbnailPrecompute,
        params: ContourEvalParams,
        x: Int,
        y: Int,
        idx: Int,
        out: ContourPixelOut
    ) {
        val width = precompute.width
        val height = precompute.height
        val gp = precompute.guidePixels[idx]
        val baseY = ((gp ushr 16) and 0xFF) / 255f
        val dxDbl = (((gp ushr 8) and 0xFF) / 255f) * 2f - 1f
        val dyDbl = ((gp and 0xFF) / 255f) * 2f - 1f
        val coherence = sqrt(dxDbl * dxDbl + dyDbl * dyDbl).coerceIn(0f, 1f)

        val dirX: Float
        val dirY: Float
        if (coherence > 0.02f) {
            dirX = dxDbl / coherence
            dirY = dyDbl / coherence
        } else {
            dirX = 1f
            dirY = 0f
        }
        val tangX = sqrt(max(0.5f * (1f + dirX), 0f))
        val tangY = (if (dirY >= 0f) 1f else -1f) * sqrt(max(0.5f * (1f - dirX), 0f))
        val normX = -tangY
        val normY = tangX
        val tangStepLen = params.baseTangLen * (0.25f + 0.75f * coherence)

        var sumGc = 0f
        var wSumC = 0f
        var sumGs = 0f
        var wSumS = 0f
        var sumPos = 0f
        var wPos = 0f
        var sumNeg = 0f
        var wNeg = 0f
        for (j in -2..2) {
            val aj = abs(j)
            val wT = if (j == 0) 0.36f else if (aj == 1) 0.22f else 0.10f
            val jtX = j * tangStepLen * tangX
            val jtY = j * tangStepLen * tangY
            for (i in -2..2) {
                val nDist = i * params.nStepLen
                val d2 = nDist * nDist
                val wC = wT * exp(-d2 * params.invTwoSigmaC2)
                val wS = wT * exp(-d2 * params.invTwoSigmaS2)
                val sampleY = sampleBilinear(
                    precompute.baseLum,
                    width,
                    height,
                    x + jtX + nDist * normX,
                    y + jtY + nDist * normY
                )
                sumGc += wC * sampleY
                wSumC += wC
                sumGs += wS * sampleY
                wSumS += wS
                if (i > 0) {
                    sumPos += wS * sampleY
                    wPos += wS
                } else if (i < 0) {
                    sumNeg += wS * sampleY
                    wNeg += wS
                }
            }
        }

        val gc = sumGc / max(wSumC, 1e-5f)
        val gs = sumGs / max(wSumS, 1e-5f)
        val posMean = sumPos / max(wPos, 1e-5f)
        val negMean = sumNeg / max(wNeg, 1e-5f)
        val localMean = 0.5f * (posMean + negMean)
        val normalGrad = abs(posMean - negMean)
        val relDog = (gc - gs) / (0.28f + 0.72f * gs.coerceIn(0f, 1f))

        val centerLum = precompute.lum[idx]
        val nPos = sampleBilinear(
            precompute.lum,
            width,
            height,
            x + params.mRad * normX,
            y + params.mRad * normY,
            precompute.opaque,
            centerLum
        )
        val nNeg = sampleBilinear(
            precompute.lum,
            width,
            height,
            x - params.mRad * normX,
            y - params.mRad * normY,
            precompute.opaque,
            centerLum
        )
        val avgNeighborLum = 0.5f * (nPos + nNeg)
        val coherenceGate = smoothstep(params.microCohMin, params.microCohMax, coherence)
        val microEdge = max(0f, avgNeighborLum - centerLum - params.microNoiseFloor) * coherenceGate
        val eps = params.epsFlat + (params.epsCoherent - params.epsFlat) * coherence

        val dVal = relDog * params.dogGain - microEdge * params.microWeight
        val fdogEdgePaper = if (dVal >= eps) {
            1f
        } else {
            val e = (params.phi * (dVal - eps)).coerceIn(-12f, 0f)
            (2f / (1f + exp(-2f * e))).coerceIn(0f, 1f)
        }

        val isDarkSide = smoothstep(-0.004f, 0.012f, localMean - gc)
        val softStepRaw = normalGrad / (0.35f + 0.65f * localMean.coerceIn(0f, 1f))
        val softStep = max(0f, softStepRaw - params.softStepThresh) *
            smoothstep(params.softCohMin, params.softCohMax, coherence) * isDarkSide
        val softEdgePaper = (1.0f - softStep * params.softStepGain).coerceIn(params.softMinPaper, 1.0f)

        out.baseY = baseY
        out.gs = gs
        out.edgePaper = min(fdogEdgePaper, softEdgePaper)
    }

    /**
     * Pure-Kotlin Sketch v2 evaluator for small thumbnail bitmaps and JVM tests.
     * Matches the shader's zero-DC FDoG + decoupled shadow-capped graphite tone and alpha rules.
     */
    fun renderThumbnailPixels(
        argbPixels: IntArray,
        width: Int,
        height: Int,
        thickness: Float = 30f,
        detail: Float = 55f,
        darkness: Float = 60f,
        shading: Float = 35f,
        smoothness: Float = 30f
    ): IntArray {
        val size = width * height
        if (width <= 0 || height <= 0 || argbPixels.size < size) {
            return IntArray(0)
        }
        val precompute = prepareThumbnailPrecompute(argbPixels, width, height)
        return renderSketchThumbnailFromPrecompute(
            argbPixels = argbPixels,
            precompute = precompute,
            thickness = thickness,
            detail = detail,
            darkness = darkness,
            shading = shading,
            smoothness = smoothness
        )
    }

    private fun renderSketchThumbnailFromPrecompute(
        argbPixels: IntArray,
        precompute: ThumbnailPrecompute,
        thickness: Float = 30f,
        detail: Float = 55f,
        darkness: Float = 60f,
        shading: Float = 35f,
        smoothness: Float = 30f
    ): IntArray {
        val width = precompute.width
        val height = precompute.height
        val size = width * height
        val darkNorm = ((darkness - 1f) / 99f).coerceIn(0f, 1f)
        val shadeNorm = (shading / 100f).coerceIn(0f, 1f)
        val params = ContourEvalParams(
            width = width,
            height = height,
            thickness = thickness,
            detail = detail,
            smoothness = smoothness,
            phiBase = 7f + (29f - 7f) * darkNorm,
            softGainScale = 0.55f + (1.0f - 0.55f) * darkNorm
        )
        val shadowFloor = 0.56f + (0.36f - 0.56f) * darkNorm
        val inkR = 0.14f + (0.06f - 0.14f) * darkNorm
        val inkG = 0.14f + (0.06f - 0.14f) * darkNorm
        val inkB = 0.16f + (0.08f - 0.16f) * darkNorm

        val outPixels = IntArray(size)
        val invGuideUnit = 1f / params.guideUnit
        val contourOut = ContourPixelOut()
        for (y in 0 until height) {
            val rowOff = y * width
            val py = y.toFloat() * invGuideUnit
            for (x in 0 until width) {
                val idx = rowOff + x
                val p = argbPixels[idx]
                val a = (p ushr 24) and 0xFF
                if (a == 0) {
                    outPixels[idx] = 0
                    continue
                }

                evaluateContourAtPixel(precompute, params, x, y, idx, contourOut)
                val baseY = contourOut.baseY
                val gs = contourOut.gs
                val edgePaper = contourOut.edgePaper

                val rawShadow = 1f - smoothstep(0f, 0.30f, baseY)
                val shadowCurve = if (rawShadow > 0.0001f) rawShadow.pow(1.45f) else 0f

                val px = x.toFloat() * invGuideUnit
                val nFine = valueNoise(px * 0.42f, py * 0.42f)
                val nBroad = valueNoise(px * 0.11f + 17.3f, py * 0.11f + 9.1f)
                val graphiteTooth = 0.86f + (1.12f - 0.86f) * (0.65f * nFine + 0.35f * nBroad)

                val relReliefDelta = (gs - baseY) / max(gs, 0.06f)
                val clampedDelta = relReliefDelta.coerceIn(-0.55f, 0.65f)
                val strandRelief = (0.92f + 0.55f * clampedDelta).coerceIn(0.62f, 1.24f)
                val shadowDepth = (shadowCurve * strandRelief * graphiteTooth).coerceIn(0f, 1f)
                val shadingPaper = 1f - shadeNorm * shadowDepth * (1f - shadowFloor)
                val combined = edgePaper * shadingPaper

                val rOut = ((inkR + (1f - inkR) * combined) * 255f).roundToInt().coerceIn(0, 255)
                val gOut = ((inkG + (1f - inkG) * combined) * 255f).roundToInt().coerceIn(0, 255)
                val bOut = ((inkB + (1f - inkB) * combined) * 255f).roundToInt().coerceIn(0, 255)
                outPixels[idx] = (a shl 24) or (rOut shl 16) or (gOut shl 8) or bOut
            }
        }
        return outPixels
    }

    /**
     * Pure-Kotlin Trace v2 evaluator for small thumbnails and JVM tests.
     * Emits straight (non-premultiplied) ARGB_8888 HSL ink pixels aligned 1:1 with TRACE_SHADER_SRC.
     */
    fun renderTraceThumbnailPixels(
        argbPixels: IntArray,
        width: Int,
        height: Int,
        intensity: Float = 100f,
        hue: Float = TraceColorMath.DEFAULT_HUE,
        saturation: Float = TraceColorMath.DEFAULT_SATURATION,
        lightness: Float = TraceColorMath.DEFAULT_LIGHTNESS,
        thickness: Float = 30f,
        detail: Float = 55f,
        smoothness: Float = 30f
    ): IntArray {
        val size = width * height
        if (width <= 0 || height <= 0 || argbPixels.size < size) {
            return IntArray(0)
        }
        val precompute = prepareThumbnailPrecompute(argbPixels, width, height)
        return renderTraceThumbnailFromPrecompute(
            argbPixels = argbPixels,
            precompute = precompute,
            intensity = intensity,
            hue = hue,
            saturation = saturation,
            lightness = lightness,
            thickness = thickness,
            detail = detail,
            smoothness = smoothness
        )
    }

    private fun renderTraceThumbnailFromPrecompute(
        argbPixels: IntArray,
        precompute: ThumbnailPrecompute,
        intensity: Float = 100f,
        hue: Float = TraceColorMath.DEFAULT_HUE,
        saturation: Float = TraceColorMath.DEFAULT_SATURATION,
        lightness: Float = TraceColorMath.DEFAULT_LIGHTNESS,
        thickness: Float = 30f,
        detail: Float = 55f,
        smoothness: Float = 30f
    ): IntArray {
        val width = precompute.width
        val height = precompute.height
        val size = width * height
        val params = ContourEvalParams(
            width = width,
            height = height,
            thickness = thickness,
            detail = detail,
            smoothness = smoothness,
            phiBase = 28.0f,
            softGainScale = 0.90f,
            microCohMin = 0.18f,
            microCohMax = 0.58f,
            microFloorBase = 0.010f,
            microFloorSmooth = 0.016f,
            softThreshMax = 0.075f,
            softThreshMin = 0.032f,
            softCohMin = 0.28f,
            softCohMax = 0.65f,
            softMinPaper = 0.22f
        )
        val inkArgb = TraceColorMath.hslToArgb(hue, saturation, lightness)
        val inkRByte = (inkArgb ushr 16) and 0xFF
        val inkGByte = (inkArgb ushr 8) and 0xFF
        val inkBByte = inkArgb and 0xFF
        val inkR = inkRByte / 255f
        val inkG = inkGByte / 255f
        val inkB = inkBByte / 255f
        val uIntensity = (intensity / 100f).coerceIn(0f, 1f)

        val outPixels = IntArray(size)
        val contourOut = ContourPixelOut()
        for (y in 0 until height) {
            val rowOff = y * width
            for (x in 0 until width) {
                val idx = rowOff + x
                val p = argbPixels[idx]
                val a = (p ushr 24) and 0xFF
                if (a == 0) {
                    outPixels[idx] = 0
                    continue
                }

                evaluateContourAtPixel(precompute, params, x, y, idx, contourOut)
                val rawCoverage = (1f - contourOut.edgePaper).coerceIn(0f, 1f)
                val lineCoverage = smoothstep(0.08f, 0.78f, rawCoverage)
                val origAlpha = a / 255f
                val traceAlpha = (lineCoverage * origAlpha).coerceIn(0f, 1f)

                if (uIntensity >= 0.9999f) {
                    val outAlphaInt = (traceAlpha * 255f).roundToInt().coerceIn(0, 255)
                    outPixels[idx] = if (outAlphaInt == 0) {
                        0
                    } else {
                        (outAlphaInt shl 24) or (inkRByte shl 16) or (inkGByte shl 8) or inkBByte
                    }
                } else {
                    val origR = ((p ushr 16) and 0xFF) / 255f
                    val origG = ((p ushr 8) and 0xFF) / 255f
                    val origB = (p and 0xFF) / 255f
                    val invW = 1f - uIntensity
                    val outA = origAlpha * invW + traceAlpha * uIntensity
                    val outAlphaInt = (outA * 255f).roundToInt().coerceIn(0, 255)
                    if (outAlphaInt == 0 || outA < 0.001f) {
                        outPixels[idx] = 0
                    } else {
                        val premulR = origR * origAlpha * invW + inkR * traceAlpha * uIntensity
                        val premulG = origG * origAlpha * invW + inkG * traceAlpha * uIntensity
                        val premulB = origB * origAlpha * invW + inkB * traceAlpha * uIntensity
                        val rOut = ((premulR / outA) * 255f).roundToInt().coerceIn(0, 255)
                        val gOut = ((premulG / outA) * 255f).roundToInt().coerceIn(0, 255)
                        val bOut = ((premulB / outA) * 255f).roundToInt().coerceIn(0, 255)
                        outPixels[idx] = (outAlphaInt shl 24) or (rOut shl 16) or (gOut shl 8) or bOut
                    }
                }
            }
        }
        return outPixels
    }

    private fun fract(x: Float): Float = x - floor(x)

    private fun hash21(px: Float, py: Float): Float {
        var qx = fract(px * 0.1031f)
        var qy = fract(py * 0.1030f)
        val dotVal = qx * (qy + 33.33f) + qy * (qx + 33.33f)
        qx += dotVal
        qy += dotVal
        return fract((qx + qy) * qx)
    }

    private fun valueNoise(px: Float, py: Float): Float {
        val ix = floor(px)
        val iy = floor(py)
        val fx = px - ix
        val fy = py - iy
        val ux = fx * fx * (3f - 2f * fx)
        val uy = fy * fy * (3f - 2f * fy)
        val a = hash21(ix, iy)
        val b = hash21(ix + 1f, iy)
        val c = hash21(ix, iy + 1f)
        val d = hash21(ix + 1f, iy + 1f)
        val ab = a + (b - a) * ux
        val cd = c + (d - c) * ux
        return ab + (cd - ab) * uy
    }

    private fun smoothstep(edge0: Float, edge1: Float, x: Float): Float {
        val t = ((x - edge0) / (edge1 - edge0)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    private fun sampleBilinear(
        arr: FloatArray,
        width: Int,
        height: Int,
        fx: Float,
        fy: Float,
        opaque: BooleanArray? = null,
        fallback: Float = 1f
    ): Float {
        val cx = fx.coerceIn(0f, (width - 1).toFloat())
        val cy = fy.coerceIn(0f, (height - 1).toFloat())
        val x0 = cx.toInt()
        val y0 = cy.toInt()
        val x1 = min(width - 1, x0 + 1)
        val y1 = min(height - 1, y0 + 1)
        val tx = cx - x0
        val ty = cy - y0
        val r0 = y0 * width
        val r1 = y1 * width
        val a00 = if (opaque == null || opaque[r0 + x0]) arr[r0 + x0] else fallback
        val a10 = if (opaque == null || opaque[r0 + x1]) arr[r0 + x1] else fallback
        val a01 = if (opaque == null || opaque[r1 + x0]) arr[r1 + x0] else fallback
        val a11 = if (opaque == null || opaque[r1 + x1]) arr[r1 + x1] else fallback
        val v0 = a00 + (a10 - a00) * tx
        val v1 = a01 + (a11 - a01) * tx
        return v0 + (v1 - v0) * ty
    }

    private fun extractLuminanceAndOpacity(
        argbPixels: IntArray,
        width: Int,
        height: Int,
        outLum: FloatArray,
        outOpaque: BooleanArray,
        workers: Int
    ): Boolean {
        val scaleR = LUM_R / 255.0f
        val scaleG = LUM_G / 255.0f
        val scaleB = LUM_B / 255.0f

        if (workers <= 1) {
            var hasTransparency = false
            val size = width * height
            for (i in 0 until size) {
                val p = argbPixels[i]
                val a = (p ushr 24) and 0xFF
                if (a < 128) {
                    outOpaque[i] = false
                    outLum[i] = 1.0f
                    hasTransparency = true
                } else {
                    outOpaque[i] = true
                    val r = (p ushr 16) and 0xFF
                    val g = (p ushr 8) and 0xFF
                    val b = p and 0xFF
                    val y = scaleR * r + scaleG * g + scaleB * b
                    outLum[i] = if (y > 1f) 1f else y
                }
            }
            return hasTransparency
        }

        val bandTransparent = BooleanArray(workers)
        runBands(workers) { band ->
            val yStart = (band * height) / workers
            val yEnd = ((band + 1) * height) / workers
            var localTrans = false
            val startIdx = yStart * width
            val endIdx = yEnd * width
            for (i in startIdx until endIdx) {
                val p = argbPixels[i]
                val a = (p ushr 24) and 0xFF
                if (a < 128) {
                    outOpaque[i] = false
                    outLum[i] = 1.0f
                    localTrans = true
                } else {
                    outOpaque[i] = true
                    val r = (p ushr 16) and 0xFF
                    val g = (p ushr 8) and 0xFF
                    val b = p and 0xFF
                    val y = scaleR * r + scaleG * g + scaleB * b
                    outLum[i] = if (y > 1f) 1f else y
                }
            }
            bandTransparent[band] = localTrans
        }
        return bandTransparent.any { it }
    }

    /**
     * Unrolled separable 3-tap cross-bilateral filter with zero-division Tukey biweight range
     * kernel, parallel row bands, zero-branch fast path for opaque images, and alpha isolation.
     */
    private fun computeCrossBilateralBase(
        lum: FloatArray,
        opaque: BooleanArray,
        hasTransparency: Boolean,
        width: Int,
        height: Int,
        workers: Int
    ): FloatArray {
        val size = width * height
        val tempH = FloatArray(size)
        val baseLum = FloatArray(size)

        if (!hasTransparency && width >= 3 && height >= 3) {
            runRowBands(height, workers) { yStart, yEnd ->
                for (y in yStart until yEnd) {
                    val rowOff = y * width
                    // x = 0 border
                    run {
                        val yc = lum[rowOff]
                        val yp1 = lum[rowOff + 1]
                        val d = yp1 - yc
                        val t = 1f - d * d * INV_RANGE_LIMIT2
                        val wp1 = if (t > 0f) W1 * t * t else 0f
                        tempH[rowOff] = ((W0 + W1) * yc + wp1 * yp1) / (W0 + W1 + wp1)
                    }
                    // interior
                    for (x in 1 until width - 1) {
                        val idx = rowOff + x
                        val yc = lum[idx]
                        val ym1 = lum[idx - 1]; val dm1 = ym1 - yc
                        val tm1 = 1f - dm1 * dm1 * INV_RANGE_LIMIT2
                        val wm1 = if (tm1 > 0f) W1 * tm1 * tm1 else 0f
                        val yp1 = lum[idx + 1]; val dp1 = yp1 - yc
                        val tp1 = 1f - dp1 * dp1 * INV_RANGE_LIMIT2
                        val wp1 = if (tp1 > 0f) W1 * tp1 * tp1 else 0f
                        tempH[idx] = (W0 * yc + wm1 * ym1 + wp1 * yp1) / (W0 + wm1 + wp1)
                    }
                    // x = width - 1 border
                    run {
                        val last = rowOff + width - 1
                        val yc = lum[last]
                        val ym1 = lum[last - 1]
                        val d = ym1 - yc
                        val t = 1f - d * d * INV_RANGE_LIMIT2
                        val wm1 = if (t > 0f) W1 * t * t else 0f
                        tempH[last] = ((W0 + W1) * yc + wm1 * ym1) / (W0 + W1 + wm1)
                    }
                }
            }

            runRowBands(height, workers) { yStart, yEnd ->
                for (y in yStart until yEnd) {
                    val rowOff = y * width
                    if (y == 0) {
                        for (x in 0 until width) {
                            val yc = tempH[x]
                            val yp1 = tempH[width + x]
                            val d = yp1 - yc
                            val t = 1f - d * d * INV_RANGE_LIMIT2
                            val wp1 = if (t > 0f) W1 * t * t else 0f
                            baseLum[x] = ((W0 + W1) * yc + wp1 * yp1) / (W0 + W1 + wp1)
                        }
                    } else if (y == height - 1) {
                        val prevRow = (height - 2) * width
                        for (x in 0 until width) {
                            val idx = rowOff + x
                            val yc = tempH[idx]
                            val ym1 = tempH[prevRow + x]
                            val d = ym1 - yc
                            val t = 1f - d * d * INV_RANGE_LIMIT2
                            val wm1 = if (t > 0f) W1 * t * t else 0f
                            baseLum[idx] = ((W0 + W1) * yc + wm1 * ym1) / (W0 + W1 + wm1)
                        }
                    } else {
                        for (x in 0 until width) {
                            val idx = rowOff + x
                            val yc = tempH[idx]
                            val ym1 = tempH[idx - width]; val dm1 = ym1 - yc
                            val tm1 = 1f - dm1 * dm1 * INV_RANGE_LIMIT2
                            val wm1 = if (tm1 > 0f) W1 * tm1 * tm1 else 0f
                            val yp1 = tempH[idx + width]; val dp1 = yp1 - yc
                            val tp1 = 1f - dp1 * dp1 * INV_RANGE_LIMIT2
                            val wp1 = if (tp1 > 0f) W1 * tp1 * tp1 else 0f
                            baseLum[idx] = (W0 * yc + wm1 * ym1 + wp1 * yp1) / (W0 + wm1 + wp1)
                        }
                    }
                }
            }
            return baseLum
        }

        // Alpha-isolated fallback path for transparent PNGs or tiny images
        val weights = floatArrayOf(W1, W0, W1)
        runRowBands(height, workers) { yStart, yEnd ->
            for (y in yStart until yEnd) {
                val rowOff = y * width
                for (x in 0 until width) {
                    val idx = rowOff + x
                    if (!opaque[idx]) {
                        tempH[idx] = 1.0f
                        continue
                    }
                    val yc = lum[idx]
                    var sum = 0f
                    var wSum = 0f
                    for (dx in -1..1) {
                        val nx = (x + dx).coerceIn(0, width - 1)
                        val nIdx = rowOff + nx
                        if (opaque[nIdx]) {
                            val diff = lum[nIdx] - yc
                            val t = 1f - diff * diff * INV_RANGE_LIMIT2
                            val w = if (t > 0f) weights[dx + 1] * t * t else 0f
                            sum += w * lum[nIdx]
                            wSum += w
                        }
                    }
                    tempH[idx] = if (wSum > 0f) sum / wSum else yc
                }
            }
        }

        runRowBands(height, workers) { yStart, yEnd ->
            for (y in yStart until yEnd) {
                val rowOff = y * width
                for (x in 0 until width) {
                    val idx = rowOff + x
                    if (!opaque[idx]) {
                        baseLum[idx] = 1.0f
                        continue
                    }
                    val yc = tempH[idx]
                    var sum = 0f
                    var wSum = 0f
                    for (dy in -1..1) {
                        val ny = (y + dy).coerceIn(0, height - 1)
                        val nIdx = ny * width + x
                        if (opaque[nIdx]) {
                            val diff = tempH[nIdx] - yc
                            val t = 1f - diff * diff * INV_RANGE_LIMIT2
                            val w = if (t > 0f) weights[dy + 1] * t * t else 0f
                            sum += w * tempH[nIdx]
                            wSum += w
                        }
                    }
                    baseLum[idx] = if (wSum > 0f) (sum / wSum).coerceIn(0f, 1f) else yc
                }
            }
        }
        return baseLum
    }

    /**
     * Fuses 3x3 Sobel + horizontal 7-tap sliding box blur per row band (L1-resident row buffer,
     * zero full-image jxx/jxy/jyy allocation), then fuses vertical 7-tap sliding box blur +
     * eigenvalue double-angle packing across parallel column stripes.
     */
    private fun computeStructureTensorGuide(
        baseLum: FloatArray,
        width: Int,
        height: Int,
        workers: Int
    ): IntArray {
        val size = width * height
        val txx = FloatArray(size)
        val txy = FloatArray(size)
        val tyy = FloatArray(size)
        val inv7 = 1f / 7f

        // Pass 1: Fused Sobel + horizontal 7-tap sliding box in parallel row bands
        runRowBands(height, workers) { yStart, yEnd ->
            val rXX = FloatArray(width)
            val rXY = FloatArray(width)
            val rYY = FloatArray(width)

            for (y in yStart until yEnd) {
                val ym1 = max(0, y - 1) * width
                val yc = y * width
                val yp1 = min(height - 1, y + 1) * width

                if (width >= 3) {
                    sobelIntoRow(baseLum, ym1, yc, yp1, 0, 0, 1, rXX, rXY, rYY, 0)
                    var p00 = baseLum[ym1]
                    var p01 = baseLum[ym1 + 1]
                    var p10 = baseLum[yc]
                    var p11 = baseLum[yc + 1]
                    var p20 = baseLum[yp1]
                    var p21 = baseLum[yp1 + 1]
                    for (x in 1 until width - 1) {
                        val p02 = baseLum[ym1 + x + 1]
                        val p12 = baseLum[yc + x + 1]
                        val p22 = baseLum[yp1 + x + 1]
                        val gx = (p02 + 2f * p12 + p22 - p00 - 2f * p10 - p20) * 0.125f
                        val gy = (p20 + 2f * p21 + p22 - p00 - 2f * p01 - p02) * 0.125f
                        rXX[x] = gx * gx
                        rXY[x] = gx * gy
                        rYY[x] = gy * gy
                        p00 = p01; p01 = p02
                        p10 = p11; p11 = p12
                        p20 = p21; p21 = p22
                    }
                    sobelIntoRow(baseLum, ym1, yc, yp1, width - 2, width - 1, width - 1, rXX, rXY, rYY, width - 1)
                } else {
                    for (x in 0 until width) {
                        sobelIntoRow(baseLum, ym1, yc, yp1, max(0, x - 1), x, min(width - 1, x + 1), rXX, rXY, rYY, x)
                    }
                }

                if (width < 8) {
                    for (x in 0 until width) {
                        var sx = 0f; var sy = 0f; var sz = 0f
                        for (dx in -3..3) {
                            val nx = (x + dx).coerceIn(0, width - 1)
                            sx += rXX[nx]; sy += rXY[nx]; sz += rYY[nx]
                        }
                        val outIdx = yc + x
                        txx[outIdx] = sx * inv7; txy[outIdx] = sy * inv7; tyy[outIdx] = sz * inv7
                    }
                } else {
                    var sXX = 4f * rXX[0] + rXX[1] + rXX[2] + rXX[3]
                    var sXY = 4f * rXY[0] + rXY[1] + rXY[2] + rXY[3]
                    var sYY = 4f * rYY[0] + rYY[1] + rYY[2] + rYY[3]
                    txx[yc] = sXX * inv7; txy[yc] = sXY * inv7; tyy[yc] = sYY * inv7

                    for (x in 1..3) {
                        val addX = x + 3
                        sXX += rXX[addX] - rXX[0]
                        sXY += rXY[addX] - rXY[0]
                        sYY += rYY[addX] - rYY[0]
                        val outIdx = yc + x
                        txx[outIdx] = sXX * inv7; txy[outIdx] = sXY * inv7; tyy[outIdx] = sYY * inv7
                    }
                    for (x in 4 until width - 3) {
                        val addX = x + 3
                        val remX = x - 4
                        sXX += rXX[addX] - rXX[remX]
                        sXY += rXY[addX] - rXY[remX]
                        sYY += rYY[addX] - rYY[remX]
                        val outIdx = yc + x
                        txx[outIdx] = sXX * inv7; txy[outIdx] = sXY * inv7; tyy[outIdx] = sYY * inv7
                    }
                    val lastX = width - 1
                    for (x in width - 3 until width) {
                        val remX = x - 4
                        sXX += rXX[lastX] - rXX[remX]
                        sXY += rXY[lastX] - rXY[remX]
                        sYY += rYY[lastX] - rYY[remX]
                        val outIdx = yc + x
                        txx[outIdx] = sXX * inv7; txy[outIdx] = sXY * inv7; tyy[outIdx] = sYY * inv7
                    }
                }
            }
        }

        // Pass 2: Fused vertical 7-tap sliding box + eigenvalue packing in parallel column stripes
        val outPixels = IntArray(size)
        val invGradFloor2 = 1f / 0.000121f

        runColStripes(width, workers) { xStart, xEnd ->
            val stripeW = xEnd - xStart
            val colXX = FloatArray(stripeW)
            val colXY = FloatArray(stripeW)
            val colYY = FloatArray(stripeW)

            if (height < 8) {
                for (y in 0 until height) {
                    val outRow = y * width
                    for (x in xStart until xEnd) {
                        var sx = 0f; var sy = 0f; var sz = 0f
                        for (dy in -3..3) {
                            val ny = (y + dy).coerceIn(0, height - 1) * width + x
                            sx += txx[ny]; sy += txy[ny]; sz += tyy[ny]
                        }
                        val idx = outRow + x
                        outPixels[idx] = packGuidePixel(baseLum[idx], sx * inv7, sy * inv7, sz * inv7, invGradFloor2)
                    }
                }
                return@runColStripes
            }

            val r1 = width
            val r2 = width * 2
            val r3 = width * 3
            for (x in xStart until xEnd) {
                val c = x - xStart
                val sXX = 4f * txx[x] + txx[r1 + x] + txx[r2 + x] + txx[r3 + x]
                val sXY = 4f * txy[x] + txy[r1 + x] + txy[r2 + x] + txy[r3 + x]
                val sYY = 4f * tyy[x] + tyy[r1 + x] + tyy[r2 + x] + tyy[r3 + x]
                colXX[c] = sXX; colXY[c] = sXY; colYY[c] = sYY
                outPixels[x] = packGuidePixel(baseLum[x], sXX * inv7, sXY * inv7, sYY * inv7, invGradFloor2)
            }

            val lastRow = (height - 1) * width
            for (y in 1 until height) {
                val addRow = if (y + 3 < height) (y + 3) * width else lastRow
                val remRow = if (y >= 4) (y - 4) * width else 0
                stepTensorVerticalRow(
                    xStart = xStart,
                    xEnd = xEnd,
                    addRow = addRow,
                    remRow = remRow,
                    outRow = y * width,
                    txx = txx,
                    txy = txy,
                    tyy = tyy,
                    colXX = colXX,
                    colXY = colXY,
                    colYY = colYY,
                    baseLum = baseLum,
                    outPixels = outPixels,
                    inv7 = inv7,
                    invGradFloor2 = invGradFloor2
                )
            }
        }

        return outPixels
    }

    private fun stepTensorVerticalRow(
        xStart: Int,
        xEnd: Int,
        addRow: Int,
        remRow: Int,
        outRow: Int,
        txx: FloatArray,
        txy: FloatArray,
        tyy: FloatArray,
        colXX: FloatArray,
        colXY: FloatArray,
        colYY: FloatArray,
        baseLum: FloatArray,
        outPixels: IntArray,
        inv7: Float,
        invGradFloor2: Float
    ) {
        for (x in xStart until xEnd) {
            val c = x - xStart
            val sXX = colXX[c] + txx[addRow + x] - txx[remRow + x]
            val sXY = colXY[c] + txy[addRow + x] - txy[remRow + x]
            val sYY = colYY[c] + tyy[addRow + x] - tyy[remRow + x]
            colXX[c] = sXX
            colXY[c] = sXY
            colYY[c] = sYY
            val idx = outRow + x
            outPixels[idx] = packGuidePixel(baseLum[idx], sXX * inv7, sXY * inv7, sYY * inv7, invGradFloor2)
        }
    }

    private fun packGuidePixel(
        baseY: Float,
        xx: Float,
        xy: Float,
        yy: Float,
        invGradFloor2: Float
    ): Int {
        val diff = xx - yy
        val trace = xx + yy
        val delta = sqrt(max(diff * diff + 4.0f * xy * xy, 0f))
        val lambda1 = 0.5f * (trace + delta)

        val rawCoherence = if (trace > 1e-6f) delta / (trace + 1e-5f) else 0f
        val gGateRaw = lambda1 * invGradFloor2
        val gradGate = if (gGateRaw >= 1f) 1f else if (gGateRaw <= 0f) 0f else gGateRaw
        val cRaw = rawCoherence * gradGate
        val c = if (cRaw >= 1f) 1f else if (cRaw <= 0f) 0f else cRaw

        val cos2Theta: Float
        val sin2Theta: Float
        if (delta > 1e-6f) {
            val invDelta = 1.0f / delta
            val cx = -diff * invDelta
            val cy = -2.0f * xy * invDelta
            cos2Theta = if (cx > 1f) 1f else if (cx < -1f) -1f else cx
            sin2Theta = if (cy > 1f) 1f else if (cy < -1f) -1f else cy
        } else {
            cos2Theta = 1.0f
            sin2Theta = 0.0f
        }

        val rByte = if (baseY <= 0f) 0 else if (baseY >= 1f) 255 else (baseY * 255.0f + 0.5f).toInt()
        val gVal = 0.5f + 0.5f * c * cos2Theta
        val gByte = if (gVal <= 0f) 0 else if (gVal >= 1f) 255 else (gVal * 255.0f + 0.5f).toInt()
        val bVal = 0.5f + 0.5f * c * sin2Theta
        val bByte = if (bVal <= 0f) 0 else if (bVal >= 1f) 255 else (bVal * 255.0f + 0.5f).toInt()
        return (0xFF shl 24) or (rByte shl 16) or (gByte shl 8) or bByte
    }

    private fun sobelIntoRow(
        baseLum: FloatArray,
        ym1: Int,
        yc: Int,
        yp1: Int,
        xm1: Int,
        x: Int,
        xp1: Int,
        rXX: FloatArray,
        rXY: FloatArray,
        rYY: FloatArray,
        outX: Int
    ) {
        val p00 = baseLum[ym1 + xm1]
        val p01 = baseLum[ym1 + x]
        val p02 = baseLum[ym1 + xp1]
        val p10 = baseLum[yc + xm1]
        val p12 = baseLum[yc + xp1]
        val p20 = baseLum[yp1 + xm1]
        val p21 = baseLum[yp1 + x]
        val p22 = baseLum[yp1 + xp1]

        val gx = (p02 + 2f * p12 + p22 - p00 - 2f * p10 - p20) * 0.125f
        val gy = (p20 + 2f * p21 + p22 - p00 - 2f * p01 - p02) * 0.125f
        rXX[outX] = gx * gx
        rXY[outX] = gx * gy
        rYY[outX] = gy * gy
    }

    private inline fun runRowBands(height: Int, workers: Int, crossinline block: (yStart: Int, yEnd: Int) -> Unit) {
        if (workers <= 1) {
            block(0, height)
            return
        }
        runBands(workers) { band ->
            val yStart = (band * height) / workers
            val yEnd = ((band + 1) * height) / workers
            block(yStart, yEnd)
        }
    }

    private inline fun runColStripes(width: Int, workers: Int, crossinline block: (xStart: Int, xEnd: Int) -> Unit) {
        if (workers <= 1) {
            block(0, width)
            return
        }
        runBands(workers) { band ->
            val xStart = (band * width) / workers
            val xEnd = ((band + 1) * width) / workers
            block(xStart, xEnd)
        }
    }

    private inline fun runBands(workers: Int, crossinline task: (band: Int) -> Unit) {
        val latch = CountDownLatch(workers - 1)
        for (band in 1 until workers) {
            workerPool.execute {
                try {
                    task(band)
                } finally {
                    latch.countDown()
                }
            }
        }
        task(0)
        latch.await()
    }
}
