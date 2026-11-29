package com.tulip.app

import com.tulip.app.util.BreakdownEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure JVM Unit tests for Breakdown mathematical specification.
 */
class BreakdownMathTest {

    @Test
    fun rec709Luminance_standardWeights() {
        // Pure White -> 1.0f
        assertEquals(1.0f, BreakdownEngine.computeRec709Luminance(255, 255, 255), 0.001f)
        // Pure Black -> 0.0f
        assertEquals(0.0f, BreakdownEngine.computeRec709Luminance(0, 0, 0), 0.001f)
        // Pure Red -> 0.2126f
        assertEquals(0.2126f, BreakdownEngine.computeRec709Luminance(255, 0, 0), 0.001f)
        // Pure Green -> 0.7152f
        assertEquals(0.7152f, BreakdownEngine.computeRec709Luminance(0, 255, 0), 0.001f)
        // Pure Blue -> 0.0722f
        assertEquals(0.0722f, BreakdownEngine.computeRec709Luminance(0, 0, 255), 0.001f)
    }

    @Test
    fun exposureScaling_rangeAndClamping() {
        // Neutral (0.0 EV) -> unchanged
        assertEquals(0.5f, BreakdownEngine.applyExposure(0.5f, 0.0f), 0.001f)

        // -1.0 EV -> halves luminance (0.5x)
        assertEquals(0.25f, BreakdownEngine.applyExposure(0.5f, -1.0f), 0.001f)

        // -2.0 EV -> quarters luminance (0.25x)
        assertEquals(0.125f, BreakdownEngine.applyExposure(0.5f, -2.0f), 0.001f)

        // +1.0 EV -> doubles luminance (2.0x)
        assertEquals(0.8f, BreakdownEngine.applyExposure(0.4f, 1.0f), 0.001f)

        // +2.0 EV -> quadruples luminance (4.0x), clamped to 1.0f
        assertEquals(1.0f, BreakdownEngine.applyExposure(0.4f, 2.0f), 0.001f)
        assertEquals(1.0f, BreakdownEngine.applyExposure(0.8f, 2.0f), 0.001f)

        // Beyond EV bounds [-2.0, 2.0] is clamped
        assertEquals(0.125f, BreakdownEngine.applyExposure(0.5f, -3.0f), 0.001f)
        assertEquals(1.0f, BreakdownEngine.applyExposure(0.4f, 3.0f), 0.001f)
    }

    @Test
    fun tonalBinFunction_boundsOverAllSteps() {
        // For any N in 2..10, q must be in 0..N
        for (steps in 2..10) {
            for (lumInt in 0..100) {
                val lum = lumInt / 100.0f
                val q = BreakdownEngine.quantizeTonalBin(lum, steps)
                assertTrue("q=$q must be >= 0 for steps=$steps", q >= 0)
                assertTrue("q=$q must be <= steps=$steps", q <= steps)
            }
        }
    }

    @Test
    fun tonalBinFunction_n4_exactThresholds() {
        // With N=4, there are 5 bins (N+1 = 5):
        // q = min(4, floor(Y * 5))
        // Y in [0.0, 0.20) -> q = 0 (deepest shadows)
        // Y in [0.20, 0.40) -> q = 1
        // Y in [0.40, 0.60) -> q = 2
        // Y in [0.60, 0.80) -> q = 3
        // Y in [0.80, 1.00] -> q = 4 (blank paper)
        val steps = 4
        assertEquals(0, BreakdownEngine.quantizeTonalBin(0.00f, steps))
        assertEquals(0, BreakdownEngine.quantizeTonalBin(0.19f, steps))
        assertEquals(1, BreakdownEngine.quantizeTonalBin(0.20f, steps))
        assertEquals(1, BreakdownEngine.quantizeTonalBin(0.39f, steps))
        assertEquals(2, BreakdownEngine.quantizeTonalBin(0.40f, steps))
        assertEquals(2, BreakdownEngine.quantizeTonalBin(0.59f, steps))
        assertEquals(3, BreakdownEngine.quantizeTonalBin(0.60f, steps))
        assertEquals(3, BreakdownEngine.quantizeTonalBin(0.79f, steps))
        assertEquals(4, BreakdownEngine.quantizeTonalBin(0.80f, steps))
        assertEquals(4, BreakdownEngine.quantizeTonalBin(1.00f, steps))
    }

    @Test
    fun exactSpecification_n4_cutOutOff_cumulative() {
        val n = 4
        val cutOut = false

        // Step 1: bins 0, 1, 2, 3 (largest area; light to dark)
        assertTrue(BreakdownEngine.isPixelInStepMask(bin = 0, step = 1, steps = n, cutOut = cutOut))
        assertTrue(BreakdownEngine.isPixelInStepMask(bin = 1, step = 1, steps = n, cutOut = cutOut))
        assertTrue(BreakdownEngine.isPixelInStepMask(bin = 2, step = 1, steps = n, cutOut = cutOut))
        assertTrue(BreakdownEngine.isPixelInStepMask(bin = 3, step = 1, steps = n, cutOut = cutOut))
        assertFalse("Bin 4 (blank paper) must NOT be in Step 1", BreakdownEngine.isPixelInStepMask(bin = 4, step = 1, steps = n, cutOut = cutOut))

        // Step 2: bins 0, 1, 2
        assertTrue(BreakdownEngine.isPixelInStepMask(bin = 0, step = 2, steps = n, cutOut = cutOut))
        assertTrue(BreakdownEngine.isPixelInStepMask(bin = 1, step = 2, steps = n, cutOut = cutOut))
        assertTrue(BreakdownEngine.isPixelInStepMask(bin = 2, step = 2, steps = n, cutOut = cutOut))
        assertFalse(BreakdownEngine.isPixelInStepMask(bin = 3, step = 2, steps = n, cutOut = cutOut))
        assertFalse(BreakdownEngine.isPixelInStepMask(bin = 4, step = 2, steps = n, cutOut = cutOut))

        // Step 3: bins 0, 1
        assertTrue(BreakdownEngine.isPixelInStepMask(bin = 0, step = 3, steps = n, cutOut = cutOut))
        assertTrue(BreakdownEngine.isPixelInStepMask(bin = 1, step = 3, steps = n, cutOut = cutOut))
        assertFalse(BreakdownEngine.isPixelInStepMask(bin = 2, step = 3, steps = n, cutOut = cutOut))
        assertFalse(BreakdownEngine.isPixelInStepMask(bin = 3, step = 3, steps = n, cutOut = cutOut))
        assertFalse(BreakdownEngine.isPixelInStepMask(bin = 4, step = 3, steps = n, cutOut = cutOut))

        // Step 4: bin 0 only (deepest shadows)
        assertTrue(BreakdownEngine.isPixelInStepMask(bin = 0, step = 4, steps = n, cutOut = cutOut))
        assertFalse(BreakdownEngine.isPixelInStepMask(bin = 1, step = 4, steps = n, cutOut = cutOut))
        assertFalse(BreakdownEngine.isPixelInStepMask(bin = 2, step = 4, steps = n, cutOut = cutOut))
        assertFalse(BreakdownEngine.isPixelInStepMask(bin = 3, step = 4, steps = n, cutOut = cutOut))
        assertFalse(BreakdownEngine.isPixelInStepMask(bin = 4, step = 4, steps = n, cutOut = cutOut))
    }

    @Test
    fun exactSpecification_n4_cutOutOn_exclusive() {
        val n = 4
        val cutOut = true

        // Step 1: bin 0 only (darkest shadows)
        assertTrue(BreakdownEngine.isPixelInStepMask(bin = 0, step = 1, steps = n, cutOut = cutOut))
        assertFalse(BreakdownEngine.isPixelInStepMask(bin = 1, step = 1, steps = n, cutOut = cutOut))
        assertFalse(BreakdownEngine.isPixelInStepMask(bin = 2, step = 1, steps = n, cutOut = cutOut))
        assertFalse(BreakdownEngine.isPixelInStepMask(bin = 3, step = 1, steps = n, cutOut = cutOut))
        assertFalse(BreakdownEngine.isPixelInStepMask(bin = 4, step = 1, steps = n, cutOut = cutOut))

        // Step 2: bin 1 only
        assertFalse(BreakdownEngine.isPixelInStepMask(bin = 0, step = 2, steps = n, cutOut = cutOut))
        assertTrue(BreakdownEngine.isPixelInStepMask(bin = 1, step = 2, steps = n, cutOut = cutOut))
        assertFalse(BreakdownEngine.isPixelInStepMask(bin = 2, step = 2, steps = n, cutOut = cutOut))
        assertFalse(BreakdownEngine.isPixelInStepMask(bin = 3, step = 2, steps = n, cutOut = cutOut))
        assertFalse(BreakdownEngine.isPixelInStepMask(bin = 4, step = 2, steps = n, cutOut = cutOut))

        // Step 3: bin 2 only
        assertFalse(BreakdownEngine.isPixelInStepMask(bin = 0, step = 3, steps = n, cutOut = cutOut))
        assertFalse(BreakdownEngine.isPixelInStepMask(bin = 1, step = 3, steps = n, cutOut = cutOut))
        assertTrue(BreakdownEngine.isPixelInStepMask(bin = 2, step = 3, steps = n, cutOut = cutOut))
        assertFalse(BreakdownEngine.isPixelInStepMask(bin = 3, step = 3, steps = n, cutOut = cutOut))
        assertFalse(BreakdownEngine.isPixelInStepMask(bin = 4, step = 3, steps = n, cutOut = cutOut))

        // Step 4: bin 3 only (lightest shaded band)
        assertFalse(BreakdownEngine.isPixelInStepMask(bin = 0, step = 4, steps = n, cutOut = cutOut))
        assertFalse(BreakdownEngine.isPixelInStepMask(bin = 1, step = 4, steps = n, cutOut = cutOut))
        assertFalse(BreakdownEngine.isPixelInStepMask(bin = 2, step = 4, steps = n, cutOut = cutOut))
        assertTrue(BreakdownEngine.isPixelInStepMask(bin = 3, step = 4, steps = n, cutOut = cutOut))
        assertFalse(BreakdownEngine.isPixelInStepMask(bin = 4, step = 4, steps = n, cutOut = cutOut))
    }

    @Test
    fun blankPaperBinN_neverInAnyMask() {
        // Test all N in 2..10, for both Cutout ON and OFF, for all steps 1..N
        for (n in 2..10) {
            for (step in 1..n) {
                assertFalse(
                    "Blank paper bin $n must NOT be in step $step (Cutout OFF)",
                    BreakdownEngine.isPixelInStepMask(bin = n, step = step, steps = n, cutOut = false)
                )
                assertFalse(
                    "Blank paper bin $n must NOT be in step $step (Cutout ON)",
                    BreakdownEngine.isPixelInStepMask(bin = n, step = step, steps = n, cutOut = true)
                )
            }
        }
    }

    @Test
    fun swatchGrayValues_n4_cutoutOffAndOn() {
        val n = 4

        // Cutout OFF: g_k = (N - k) / N -> Lightest at Step 1, darkest at Step N
        assertEquals(0.75f, BreakdownEngine.computeSwatchGray(step = 1, steps = n, cutOut = false), 0.001f)
        assertEquals(0.50f, BreakdownEngine.computeSwatchGray(step = 2, steps = n, cutOut = false), 0.001f)
        assertEquals(0.25f, BreakdownEngine.computeSwatchGray(step = 3, steps = n, cutOut = false), 0.001f)
        assertEquals(0.00f, BreakdownEngine.computeSwatchGray(step = 4, steps = n, cutOut = false), 0.001f)

        // Cutout ON: g_k = (k - 1) / N -> Darkest at Step 1, lightest at Step N
        assertEquals(0.00f, BreakdownEngine.computeSwatchGray(step = 1, steps = n, cutOut = true), 0.001f)
        assertEquals(0.25f, BreakdownEngine.computeSwatchGray(step = 2, steps = n, cutOut = true), 0.001f)
        assertEquals(0.50f, BreakdownEngine.computeSwatchGray(step = 3, steps = n, cutOut = true), 0.001f)
        assertEquals(0.75f, BreakdownEngine.computeSwatchGray(step = 4, steps = n, cutOut = true), 0.001f)
    }

    @Test
    fun combinedGrayscaleTone_proportionalToBin() {
        val n = 4
        // v = q / N
        assertEquals(0.00f, BreakdownEngine.computeCombinedGrayscale(bin = 0, steps = n), 0.001f)
        assertEquals(0.25f, BreakdownEngine.computeCombinedGrayscale(bin = 1, steps = n), 0.001f)
        assertEquals(0.50f, BreakdownEngine.computeCombinedGrayscale(bin = 2, steps = n), 0.001f)
        assertEquals(0.75f, BreakdownEngine.computeCombinedGrayscale(bin = 3, steps = n), 0.001f)
        assertEquals(1.00f, BreakdownEngine.computeCombinedGrayscale(bin = 4, steps = n), 0.001f)
    }
}
