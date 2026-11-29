package com.tulip.app.util

import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/**
 * Pure Kotlin mathematical functions for Breakdown Mode specification.
 * Zero Android dependencies so they can be unit-tested on JVM.
 */
object BreakdownEngine {

    // Rec. 709 luminance weights (IEC 61966-2-1 standard for sRGB/HDTV)
    const val LUM_R = 0.2126f
    const val LUM_G = 0.7152f
    const val LUM_B = 0.0722f

    /**
     * Computes perceptual luminance from standard RGB components in 0..255 using Rec. 709 weights.
     */
    fun computeRec709Luminance(r: Int, g: Int, b: Int): Float {
        val y = LUM_R * (r.coerceIn(0, 255) / 255.0f) +
                LUM_G * (g.coerceIn(0, 255) / 255.0f) +
                LUM_B * (b.coerceIn(0, 255) / 255.0f)
        return y.coerceIn(0.0f, 1.0f)
    }

    /**
     * Applies exposure EV scaling to a normalized luminance:
     * Y_exp = clamp(Y * 2^(exposureEv), 0.0, 1.0)
     */
    fun applyExposure(luminance: Float, exposureEv: Float): Float {
        val multiplier = 2.0f.pow(exposureEv.coerceIn(-2.0f, 2.0f))
        return (luminance * multiplier).coerceIn(0.0f, 1.0f)
    }

    /**
     * Quantizes normalized luminance into N+1 tonal bins (0..N).
     * q = min(N, floor(Y_exp * (N + 1)))
     * - q = 0: deepest shadows
     * - q = N: blank paper highlight (never drawn in any step mask)
     */
    fun quantizeTonalBin(luminance: Float, steps: Int): Int {
        val n = steps.coerceIn(2, 10)
        val q = floor(luminance.coerceIn(0.0f, 1.0f) * (n + 1)).toInt()
        return min(n, q)
    }

    /**
     * Determines whether a pixel in tonal bin q belongs to active step k (1..N).
     *
     * - Cutout OFF (Cumulative, Light to Dark):
     *   q <= N - k (bin N is blank paper and is NEVER included, since N - k <= N - 1 for k >= 1)
     * - Cutout ON (Exclusive, Dark to Light):
     *   q == k - 1 (bin N is blank paper and is NEVER included, since k - 1 <= N - 1 for k <= N)
     *
     * @param bin tonal bin q in 0..N
     * @param step 1-based step index k in 1..steps
     * @param steps total steps N
     * @param cutOut true for exclusive/separated mode, false for cumulative/overlapping mode
     */
    fun isPixelInStepMask(bin: Int, step: Int, steps: Int, cutOut: Boolean): Boolean {
        val n = steps.coerceIn(2, 10)
        val k = step.coerceIn(1, n)
        if (bin >= n) {
            // Bin N is blank paper and is never drawn
            return false
        }
        return if (cutOut) {
            bin == (k - 1)
        } else {
            bin <= (n - k)
        }
    }

    /**
     * Computes the gray swatch tone value in 0.0..1.0 for step chip k (1..N).
     * - Cutout OFF: g_k = (N - k) / N (Lightest at Step 1, darkest at Step N)
     * - Cutout ON:  g_k = (k - 1) / N (Darkest at Step 1, lightest at Step N)
     */
    fun computeSwatchGray(step: Int, steps: Int, cutOut: Boolean): Float {
        val n = steps.coerceIn(2, 10)
        val k = step.coerceIn(1, n)
        return if (cutOut) {
            (k - 1).toFloat() / n.toFloat()
        } else {
            (n - k).toFloat() / n.toFloat()
        }
    }

    /**
     * Computes the grayscale tone for Combined Breakdown preview:
     * v = q / N, clamped to 0.0..1.0
     */
    fun computeCombinedGrayscale(bin: Int, steps: Int): Float {
        val n = steps.coerceIn(2, 10)
        return (bin.coerceIn(0, n).toFloat() / n.toFloat()).coerceIn(0.0f, 1.0f)
    }
}
