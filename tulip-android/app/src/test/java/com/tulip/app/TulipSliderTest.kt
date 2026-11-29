package com.tulip.app

import com.tulip.app.ui.components.TulipSliderMath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TulipSliderTest {

    @Test
    fun valueToFraction_and_fractionToValue_standardRanges() {
        assertEquals(0f, TulipSliderMath.valueToFraction(0f, 0f..1f), 0.0001f)
        assertEquals(0.5f, TulipSliderMath.valueToFraction(0.5f, 0f..1f), 0.0001f)
        assertEquals(1f, TulipSliderMath.valueToFraction(1f, 0f..1f), 0.0001f)

        assertEquals(0f, TulipSliderMath.valueToFraction(20f, 20f..100f), 0.0001f)
        assertEquals(0.5f, TulipSliderMath.valueToFraction(60f, 20f..100f), 0.0001f)
        assertEquals(1f, TulipSliderMath.valueToFraction(100f, 20f..100f), 0.0001f)

        assertEquals(60f, TulipSliderMath.fractionToValue(0.5f, 20f..100f), 0.0001f)
        assertEquals(20f, TulipSliderMath.fractionToValue(-0.5f, 20f..100f), 0.0001f)
        assertEquals(100f, TulipSliderMath.fractionToValue(1.5f, 20f..100f), 0.0001f)
    }

    @Test
    fun activeTrackBounds_standardVsBipolar() {
        // Standard: always starts at 0f
        val std = TulipSliderMath.activeTrackBounds(0.7f, 0f..1f, bipolar = false)
        assertEquals(0f, std.first, 0.0001f)
        assertEquals(0.7f, std.second, 0.0001f)

        // Bipolar (-1..+1): center is 0.5f
        val neg = TulipSliderMath.activeTrackBounds(0.25f, -1f..1f, bipolar = true)
        assertEquals(0.25f, neg.first, 0.0001f)
        assertEquals(0.5f, neg.second, 0.0001f)

        val zero = TulipSliderMath.activeTrackBounds(0.5f, -1f..1f, bipolar = true)
        assertEquals(0.5f, zero.first, 0.0001f)
        assertEquals(0.5f, zero.second, 0.0001f)

        val pos = TulipSliderMath.activeTrackBounds(0.85f, -1f..1f, bipolar = true)
        assertEquals(0.5f, pos.first, 0.0001f)
        assertEquals(0.85f, pos.second, 0.0001f)
    }

    @Test
    fun shouldTriggerSnapHaptic_detectsDefaultCrossingAndBounds() {
        assertTrue(TulipSliderMath.shouldTriggerSnapHaptic(-0.1f, 0.05f, 0f, -1f..1f))
        assertTrue(TulipSliderMath.shouldTriggerSnapHaptic(0.1f, -0.02f, 0f, -1f..1f))
        assertTrue(TulipSliderMath.shouldTriggerSnapHaptic(-0.9f, -1.0f, 0f, -1f..1f))
        assertTrue(TulipSliderMath.shouldTriggerSnapHaptic(0.9f, 1.0f, 0f, -1f..1f))
        assertFalse(TulipSliderMath.shouldTriggerSnapHaptic(0.2f, 0.35f, 0f, -1f..1f))
    }

    @Test
    fun doubleTapReset_clampsDefaultWithinRange() {
        val resetDefault = 0f.coerceIn(-1f, 1f)
        assertEquals(0.5f, TulipSliderMath.valueToFraction(resetDefault, -1f..1f), 0.0001f)
        val clampedDefault = 2.5f.coerceIn(0f, 1f)
        assertEquals(1.0f, clampedDefault, 0.0001f)
    }

    @Test
    fun relativeDrag_zeroDeltaNeverJumpsToTouchPosition() {
        val start = 0.25f
        val afterTouchDown = TulipSliderMath.applyRelativeDrag(
            currentValue = start,
            deltaXPx = 0f,
            trackWidthPx = 400f,
            dyDp = 0f,
            valueRange = 0f..1f
        )
        assertEquals(start, afterTouchDown, 0.0001f)

        val afterSmallDrag = TulipSliderMath.applyRelativeDrag(
            currentValue = start,
            deltaXPx = 40f, // +10% of 400px track
            trackWidthPx = 400f,
            dyDp = 10f,
            valueRange = 0f..1f
        )
        assertEquals(0.35f, afterSmallDrag, 0.0001f)
    }

    @Test
    fun precisionMultiplier_scalesByVerticalDistance() {
        assertEquals(1.0f, TulipSliderMath.precisionMultiplier(0f), 0.0001f)
        assertEquals(1.0f, TulipSliderMath.precisionMultiplier(48f), 0.0001f)
        assertEquals(0.5f, TulipSliderMath.precisionMultiplier(48.1f), 0.0001f)
        assertEquals(0.5f, TulipSliderMath.precisionMultiplier(110f), 0.0001f)
        assertEquals(0.2f, TulipSliderMath.precisionMultiplier(110.1f), 0.0001f)
        assertEquals(0.2f, TulipSliderMath.precisionMultiplier(220f), 0.0001f)

        val track = 200f
        val deltaX = 100f // +0.5 fraction at 1.0x
        val normal = TulipSliderMath.applyRelativeDrag(0f, deltaX, track, dyDp = 20f, 0f..1f)
        val fine = TulipSliderMath.applyRelativeDrag(0f, deltaX, track, dyDp = 80f, 0f..1f)
        val ultraFine = TulipSliderMath.applyRelativeDrag(0f, deltaX, track, dyDp = 150f, 0f..1f)

        assertEquals(0.5f, normal, 0.0001f)
        assertEquals(0.25f, fine, 0.0001f)
        assertEquals(0.10f, ultraFine, 0.0001f)
    }
}
