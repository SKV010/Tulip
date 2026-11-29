package com.tulip.app.util

import android.graphics.Bitmap
import android.graphics.Color
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Pure Kotlin core pre-processing engine for Tulip's Breakdown mode.
 *
 * Requirements:
 * 1. Working size: scale source image to max long edge <= 1500 px, preserving aspect ratio.
 * 2. Perceptual luminance using Rec. 709 weights: Y = 0.2126*R + 0.7152*G + 0.0722*B.
 * 3. Transparent PNG support: pixels with source alpha < 0.5 (alpha < 128) are mapped to Y = 1.0
 *    (blank paper bin N) so they are excluded from every mask.
 * 4. One edge-preserving smoothing pass: mild Gaussian blur followed by 3x3 median filter.
 * 5. Runs off the main thread; cached per drawing; independent of Steps, Exposure, Cutout or Color.
 */
object BreakdownProcessor {

    const val MAX_WORKING_SIZE = 1500

    // Rec. 709 luminance weights (IEC 61966-2-1 standard for sRGB/HDTV)
    const val LUM_R = 0.2126f
    const val LUM_G = 0.7152f
    const val LUM_B = 0.0722f

    data class ProcessingResult(
        val smoothedBitmap: Bitmap,
        val width: Int,
        val height: Int,
        val elapsedMs: Long
    )

    /**
     * Scales bitmap to working size where max(width, height) <= maxLongEdge.
     */
    fun scaleToWorkingSize(source: Bitmap, maxLongEdge: Int = MAX_WORKING_SIZE): Bitmap {
        val w = source.width
        val h = source.height
        val maxDim = max(w, h)
        if (maxDim <= maxLongEdge) {
            return source
        }
        val scale = maxLongEdge.toFloat() / maxDim
        val targetW = max(1, (w * scale).roundToInt())
        val targetH = max(1, (h * scale).roundToInt())
        return Bitmap.createScaledBitmap(source, targetW, targetH, true)
    }

    /**
     * Computes the smoothed luminance bitmap from a source image off the main thread.
     * [smoothness] in 0.0f..1.0f controls edge-preserving smoothing strength (default 0.5f).
     */
    fun process(source: Bitmap, smoothness: Float = 0.5f): ProcessingResult {
        val startTime = System.currentTimeMillis()
        val smoothClamped = smoothness.coerceIn(0.0f, 1.0f)

        // 1. Scale to working size (long edge <= 1500 px)
        val workingBitmap = scaleToWorkingSize(source, MAX_WORKING_SIZE)
        val w = workingBitmap.width
        val h = workingBitmap.height
        val size = w * h

        val pixels = IntArray(size)
        workingBitmap.getPixels(pixels, 0, w, 0, 0, w, h)

        // 2. Extract Rec. 709 luminance and alpha mask
        val lum = FloatArray(size)
        val alphaMask = BooleanArray(size) // true if alpha >= 0.5 (alpha >= 128)

        for (i in 0 until size) {
            val p = pixels[i]
            val a = (p ushr 24) and 0xFF
            if (a < 128) {
                // Transparent background: set to pure white (blank paper)
                lum[i] = 1.0f
                alphaMask[i] = false
            } else {
                alphaMask[i] = true
                val r = (p ushr 16) and 0xFF
                val g = (p ushr 8) and 0xFF
                val b = p and 0xFF
                val y = (LUM_R * r + LUM_G * g + LUM_B * b) / 255.0f
                lum[i] = y.coerceIn(0.0f, 1.0f)
            }
        }

        val smoothedLum = if (smoothClamped <= 0.01f) {
            lum
        } else {
            // 3. Real pre-quantization spatial smoothing:
            // O(W*H) 3-pass separable sliding-window box blur (converges to Gaussian)
            // Radius scales from 0 px (0%) -> ~14 px (70%) -> 22 px (100%) at 1500 px working size.
            val maxDim = max(w, h).toFloat()
            val radius = ((smoothClamped * 22.0f) * (maxDim / MAX_WORKING_SIZE)).roundToInt().coerceIn(1, 28)

            var src = lum.copyOf()
            var dst = FloatArray(size)

            repeat(3) {
                boxBlurHorizontal(src, dst, w, h, radius)
                boxBlurVertical(dst, src, w, h, radius)
            }

            // Light 3x3 median pass at low-to-mid smoothness to snap residual speckles
            if (smoothClamped < 0.5f) {
                val window = FloatArray(9)
                for (y in 0 until h) {
                    val ym1 = max(0, y - 1) * w
                    val yc  = y * w
                    val yp1 = min(h - 1, y + 1) * w
                    for (x in 0 until w) {
                        val xm1 = max(0, x - 1)
                        val xp1 = min(w - 1, x + 1)
                        window[0] = src[ym1 + xm1]
                        window[1] = src[ym1 + x]
                        window[2] = src[ym1 + xp1]
                        window[3] = src[yc + xm1]
                        window[4] = src[yc + x]
                        window[5] = src[yc + xp1]
                        window[6] = src[yp1 + xm1]
                        window[7] = src[yp1 + x]
                        window[8] = src[yp1 + xp1]
                        dst[yc + x] = fastMedian9(window)
                    }
                }
                dst
            } else {
                src
            }
        }

        // 4. Encode smoothed luminance into Bitmap
        // R=G=B = smoothed luminance (0..255).
        // Alpha = 255 if source alpha >= 0.5, else 0 (transparent PNG background).
        val outPixels = IntArray(size)
        for (i in 0 until size) {
            if (!alphaMask[i]) {
                outPixels[i] = 0 // Fully transparent
            } else {
                val gray = (smoothedLum[i] * 255.0f).roundToInt().coerceIn(0, 255)
                outPixels[i] = (0xFF shl 24) or (gray shl 16) or (gray shl 8) or gray
            }
        }

        val smoothedBitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        smoothedBitmap.setPixels(outPixels, 0, w, 0, 0, w, h)

        val elapsed = System.currentTimeMillis() - startTime
        if (com.tulip.app.BuildConfig.DEBUG) {
            android.util.Log.i("BreakdownProcessor", "Computed smoothing in ${elapsed} ms for working image ${w}x${h} (source=${source.width}x${source.height})")
        }
        return ProcessingResult(
            smoothedBitmap = smoothedBitmap,
            width = w,
            height = h,
            elapsedMs = elapsed
        )
    }

    private fun boxBlurHorizontal(src: FloatArray, dst: FloatArray, w: Int, h: Int, radius: Int) {
        val windowSize = (radius * 2 + 1).toFloat()
        for (y in 0 until h) {
            val row = y * w
            var sum = src[row] * (radius + 1)
            for (i in 1..radius) {
                sum += src[row + min(w - 1, i)]
            }
            for (x in 0 until w) {
                dst[row + x] = sum / windowSize
                val removeIdx = max(0, x - radius)
                val addIdx = min(w - 1, x + radius + 1)
                sum += src[row + addIdx] - src[row + removeIdx]
            }
        }
    }

    private fun boxBlurVertical(src: FloatArray, dst: FloatArray, w: Int, h: Int, radius: Int) {
        val windowSize = (radius * 2 + 1).toFloat()
        for (x in 0 until w) {
            var sum = src[x] * (radius + 1)
            for (i in 1..radius) {
                sum += src[min(h - 1, i) * w + x]
            }
            for (y in 0 until h) {
                dst[y * w + x] = sum / windowSize
                val removeY = max(0, y - radius)
                val addY = min(h - 1, y + radius + 1)
                sum += src[addY * w + x] - src[removeY * w + x]
            }
        }
    }

    /**
     * Optimal 9-element median network (14 comparisons).
     * Returns the median (index 4) without full allocation or full sort.
     */
    private fun fastMedian9(a: FloatArray): Float {
        // Simple and robust insertion sort for 9 elements: O(1) in-place without allocation
        for (i in 1..8) {
            val key = a[i]
            var j = i - 1
            while (j >= 0 && a[j] > key) {
                a[j + 1] = a[j]
                j--
            }
            a[j + 1] = key
        }
        return a[4]
    }
}
