package com.tulip.app

import com.tulip.app.util.StrobeUtils
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StrobeTest {

    @Test
    fun speedSliderToPeriod_boundsAndDefaults() {
        // Slider 0f (left) -> 1.0s period
        val period0 = StrobeUtils.speedSliderToPeriodSeconds(0f)
        assertEquals(1.0f, period0, 0.001f)
        assertEquals(1000L, StrobeUtils.speedSliderToPeriodMs(0f))

        // Slider 100f (right) -> 5.0s period
        val period100 = StrobeUtils.speedSliderToPeriodSeconds(100f)
        assertEquals(5.0f, period100, 0.001f)
        assertEquals(5000L, StrobeUtils.speedSliderToPeriodMs(100f))

        // Slider 50f -> Midpoint (3.0s period)
        val period50 = StrobeUtils.speedSliderToPeriodSeconds(50f)
        assertEquals(3.0f, period50, 0.001f)
        assertEquals(3000L, StrobeUtils.speedSliderToPeriodMs(50f))

        // Slider 25f -> Default (2.0s period)
        val period25 = StrobeUtils.speedSliderToPeriodSeconds(25f)
        assertEquals(2.0f, period25, 0.001f)
        assertEquals(2000L, StrobeUtils.speedSliderToPeriodMs(25f))
    }

    @Test
    fun speedSliderToPeriod_isStrictlyMonotonic() {
        var previousPeriod = StrobeUtils.speedSliderToPeriodSeconds(0f)
        for (slider in 1..100) {
            val currentPeriod = StrobeUtils.speedSliderToPeriodSeconds(slider.toFloat())
            assertTrue(
                "Higher slider must produce longer period: slider=$slider, prev=$previousPeriod, cur=$currentPeriod",
                currentPeriod > previousPeriod
            )
            previousPeriod = currentPeriod
        }
    }

    @Test
    fun speedSliderToPeriod_clampsOutOfRangeInputs() {
        // Negative slider clamped to 0f -> 1.0s
        assertEquals(1.0f, StrobeUtils.speedSliderToPeriodSeconds(-50f), 0.001f)
        assertEquals(1000L, StrobeUtils.speedSliderToPeriodMs(-10f))

        // Slider > 100f clamped to 100f -> 5.0s
        assertEquals(5.0f, StrobeUtils.speedSliderToPeriodSeconds(150f), 0.001f)
        assertEquals(5000L, StrobeUtils.speedSliderToPeriodMs(9999f))
    }

    @Test
    fun calculateSinusoidalFactor_startsAtPeakAndReachesTrough() {
        val periodMs = 4000L

        // At t = 0 (when turned on), factor is exactly 1.0 (matches initial image opacity)
        assertEquals(1.0f, StrobeUtils.calculateSinusoidalFactor(0L, periodMs), 0.0001f)

        // At t = period / 4 (quarter cycle), factor is 0.5
        assertEquals(0.5f, StrobeUtils.calculateSinusoidalFactor(1000L, periodMs), 0.01f)

        // At t = period / 2 (half cycle), factor is exactly 0.0 (fully faded)
        assertEquals(0.0f, StrobeUtils.calculateSinusoidalFactor(2000L, periodMs), 0.0001f)

        // At t = 3 * period / 4 (three quarters cycle), factor is 0.5
        assertEquals(0.5f, StrobeUtils.calculateSinusoidalFactor(3000L, periodMs), 0.01f)

        // At t = period (full cycle complete), factor is back to 1.0
        assertEquals(1.0f, StrobeUtils.calculateSinusoidalFactor(4000L, periodMs), 0.0001f)

        // At t = period + 2000L (repeating cycle), factor is 0.0 again
        assertEquals(0.0f, StrobeUtils.calculateSinusoidalFactor(6000L, periodMs), 0.0001f)
    }

    @Test
    fun calculateSinusoidalFactor_alwaysBoundedBetweenZeroAndOne() {
        val periodMs = 2000L
        for (t in 0L..10000L step 33L) { // Sampling roughly every 30fps/60fps frame over multiple cycles
            val factor = StrobeUtils.calculateSinusoidalFactor(t, periodMs)
            assertTrue("Factor must be >= 0.0: got $factor at t=$t", factor >= 0.0f)
            assertTrue("Factor must be <= 1.0: got $factor at t=$t", factor <= 1.0f)
        }
    }

    @Test
    fun calculateEffectiveAlpha_neverExceedsImageOpacityAndTracksDynamically() {
        val baseOpacity = 0.75f

        // Peak factor (1.0) -> exactly baseOpacity
        val alphaPeak = StrobeUtils.calculateEffectiveAlpha(baseOpacity, 1.0f)
        assertEquals(0.75f, alphaPeak, 0.0001f)

        // Trough factor (0.0) -> exactly 0.0f
        val alphaTrough = StrobeUtils.calculateEffectiveAlpha(baseOpacity, 0.0f)
        assertEquals(0.0f, alphaTrough, 0.0001f)

        // Mid factor (0.5) -> 0.375f
        val alphaMid = StrobeUtils.calculateEffectiveAlpha(baseOpacity, 0.5f)
        assertEquals(0.375f, alphaMid, 0.0001f)

        // Dynamic slider tracking: user drops opacity to 0.4f while strobe is running
        val dynamicOpacity = 0.40f
        val dynamicPeak = StrobeUtils.calculateEffectiveAlpha(dynamicOpacity, 1.0f)
        assertEquals(0.40f, dynamicPeak, 0.0001f)

        // Clamp safety: out of range inputs never leak
        assertEquals(0.0f, StrobeUtils.calculateEffectiveAlpha(-0.5f, 1.0f), 0.0001f)
        assertEquals(1.0f, StrobeUtils.calculateEffectiveAlpha(1.5f, 1.5f), 0.0001f)
    }
}
