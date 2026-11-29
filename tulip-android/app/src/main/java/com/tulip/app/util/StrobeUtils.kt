package com.tulip.app.util

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToLong

/**
 * Pure Kotlin utility for smooth reference image strobe (breathing fade) animation.
 * Free of Android platform dependencies for deterministic JVM unit testing.
 *
 * Replaces old binary square-wave blinking with a continuous sinusoidal opacity modulation
 * between 0.0 and the user's current image opacity.
 */
object StrobeUtils {
    /**
     * Minimum breathing period in seconds (left/min, slider = 0f).
     */
    const val MIN_PERIOD_SECONDS = 1.0f

    /**
     * Maximum breathing period in seconds (right/max, slider = 100f).
     */
    const val MAX_PERIOD_SECONDS = 5.0f

    /**
     * Maps the speed slider [0f..100f] monotonically to the breathing period in seconds [1.0f..5.0f].
     * Left (0f) = 1.0 s, Right (100f) = 5.0 s.
     */
    fun speedSliderToPeriodSeconds(slider: Float): Float {
        val clamped = slider.coerceIn(0f, 100f)
        val period = MIN_PERIOD_SECONDS + (clamped / 100f) * (MAX_PERIOD_SECONDS - MIN_PERIOD_SECONDS)
        return period.coerceIn(MIN_PERIOD_SECONDS, MAX_PERIOD_SECONDS)
    }

    /**
     * Maps the speed slider [0f..100f] to breathing period in milliseconds.
     */
    fun speedSliderToPeriodMs(slider: Float): Long {
        return (speedSliderToPeriodSeconds(slider) * 1000f).roundToLong()
    }

    /**
     * Calculates the smooth sinusoidal wave factor in [0.0f..1.0f] for a given elapsed time [elapsedMs]
     * within a cycle of period [periodMs].
     *
     * Uses a raised-cosine curve:
     * factor(t) = 0.5 * (1 + cos(2 * PI * (t / period)))
     *
     * Properties:
     * - At t = 0 (and t = period): factor = 1.0 (Peak: matches user's current opacity upon turn-on).
     * - At t = period / 2: factor = 0.0 (Trough: smoothly fades to zero).
     * - First derivative is zero at both peak and trough, eliminating visual jerk/flash.
     */
    fun calculateSinusoidalFactor(elapsedMs: Long, periodMs: Long): Float {
        if (periodMs <= 0L) return 1.0f
        val safeElapsed = if (elapsedMs < 0L) 0L else elapsedMs
        val t = (safeElapsed % periodMs).toFloat() / periodMs.toFloat()
        val factor = 0.5f * (1.0f + cos(2.0 * PI * t.toDouble()).toFloat())
        return factor.coerceIn(0.0f, 1.0f)
    }

    /**
     * Computes the effective visual alpha for the reference image given the user's base [imageOpacity]
     * and the instantaneous strobe [waveFactor].
     *
     * Guarantees:
     * - Result is always within [0.0f, imageOpacity].
     * - Peak value strictly follows [imageOpacity] dynamically when the user moves the opacity slider.
     */
    fun calculateEffectiveAlpha(imageOpacity: Float, waveFactor: Float): Float {
        val safeOpacity = imageOpacity.coerceIn(0.0f, 1.0f)
        val safeFactor = waveFactor.coerceIn(0.0f, 1.0f)
        return (safeOpacity * safeFactor).coerceIn(0.0f, safeOpacity)
    }
}
