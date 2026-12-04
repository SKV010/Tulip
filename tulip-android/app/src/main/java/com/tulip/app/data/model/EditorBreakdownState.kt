package com.tulip.app.data.model

import android.graphics.Bitmap

/**
 * Breakdown rendering mode rendered by the AGSL GPU shader:
 * 1. STEP: Active step mask drawn in chosen color over 100% transparency.
 * 2. COMBINED: Full grayscale posterized image (v = q / N) with source alpha.
 * 3. FULL_GRAYSCALE: Unposterized continuous monochrome luminance with source alpha.
 * 4. ORIGINAL_COLOR: Original reference photo color with source alpha.
 */
enum class BreakdownRenderMode {
    STEP,
    COMBINED,
    FULL_GRAYSCALE,
    ORIGINAL_COLOR
}

/**
 * State machine managing Breakdown configuration and active status in the Editor.
 *
 * @param isBreakdownActive true if Breakdown mode is active in the Editor overlay
 * @param config committed BreakdownConfig (cutOut, steps, exposure, colorIndex)
 * @param activeStep 1-based step index (1..config.steps)
 * @param renderMode current rendering mode (STEP, COMBINED, FULL_GRAYSCALE, ORIGINAL_COLOR)
 * @param smoothedBitmap cached smoothed luminance bitmap for the active drawing
 * @param isComputingSmoothing true while the first smoothing pass runs in background
 */
data class EditorBreakdownState(
    val isBreakdownActive: Boolean = false,
    val config: BreakdownConfig = BreakdownConfig.DEFAULT,
    val activeStep: Int = 1,
    val renderMode: BreakdownRenderMode = BreakdownRenderMode.STEP,
    val smoothedBitmap: Bitmap? = null,
    val isComputingSmoothing: Boolean = false
) {
    /**
     * Commits the staged breakdown configuration and activates Breakdown mode.
     * Per spec: returns to Editor with activeStep = 1, renderMode = STEP.
     */
    fun applyConfig(newConfig: BreakdownConfig): EditorBreakdownState {
        return copy(
            isBreakdownActive = true,
            config = newConfig,
            activeStep = 1.coerceIn(1, newConfig.steps),
            renderMode = BreakdownRenderMode.STEP
        )
    }

    /**
     * Selects an active slice step (1..steps). Switches view to STEP mode.
     */
    fun selectStep(step: Int): EditorBreakdownState {
        return copy(
            activeStep = step.coerceIn(1, config.steps),
            renderMode = BreakdownRenderMode.STEP
        )
    }

    /**
     * Steps backward by 1 (clamped to 1) and switches view to STEP mode.
     */
    fun stepPrevious(): EditorBreakdownState {
        return selectStep(activeStep - 1)
    }

    /**
     * Steps forward by 1 (clamped to config.steps) and switches view to STEP mode.
     */
    fun stepNext(): EditorBreakdownState {
        return selectStep(activeStep + 1)
    }

    /**
     * Selects one of the 3 finishing views (COMBINED, FULL_GRAYSCALE, ORIGINAL_COLOR).
     * Per spec: does NOT toggle off when tapped again. Tapping a step returns to STEP mode.
     */
    fun selectFinishing(mode: BreakdownRenderMode): EditorBreakdownState {
        return copy(renderMode = mode)
    }

    /**
     * Sets the Breakdown highlight color (index 0..4).
     */
    fun setColorIndex(index: Int): EditorBreakdownState {
        return copy(config = config.withColorIndex(index))
    }

    /**
     * Cycles to the next Breakdown highlight color (0..4).
     */
    fun cycleColor(): EditorBreakdownState {
        return copy(config = config.nextColor())
    }

    /**
     * Toggles breakdown active state on or off using current committed settings.
     */
    fun toggle(): EditorBreakdownState {
        return copy(
            isBreakdownActive = !isBreakdownActive,
            renderMode = BreakdownRenderMode.STEP
        )
    }

    /**
     * Toggles Cutout mode: flips swatch order and resets active step to 1.
     * Lowering steps below activeStep clamps active step.
     */
    fun withCutoutToggled(): EditorBreakdownState {
        val newConfig = config.withCutOut(!config.cutOut)
        return copy(
            config = newConfig,
            activeStep = 1,
            renderMode = BreakdownRenderMode.STEP
        )
    }

    /**
     * Clamps active step if steps count was reduced.
     */
    fun withClampedStep(): EditorBreakdownState {
        return copy(activeStep = activeStep.coerceIn(1, config.steps))
    }

    fun clampActiveStep(newSteps: Int): EditorBreakdownState {
        return copy(activeStep = activeStep.coerceIn(1, newSteps.coerceAtLeast(1)))
    }
}
