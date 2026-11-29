package com.tulip.app

import com.tulip.app.data.model.BREAKDOWN_COLORS
import com.tulip.app.data.model.BreakdownConfig
import com.tulip.app.data.model.BreakdownRenderMode
import com.tulip.app.data.model.EditorBreakdownState
import com.tulip.app.ui.breakdown.BreakdownViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BreakdownStateTest {

    @Test
    fun initialBreakdownState_isInactiveWithDefaults() {
        val state = EditorBreakdownState()
        assertFalse(state.isBreakdownActive)
        assertEquals(4, state.config.steps)
        assertEquals(0.0f, state.config.exposure, 0.001f)
        assertTrue(state.config.cutOut)
        assertEquals(0, state.config.colorIndex)
        assertEquals(1, state.activeStep)
        assertEquals(BreakdownRenderMode.STEP, state.renderMode)
    }

    @Test
    fun stageBreakdown_updatesStagedOnly() {
        val editorState = EditorBreakdownState()
        val viewModel = BreakdownViewModel()
        viewModel.initialize(editorState.config)

        viewModel.setCutOut(false)
        viewModel.incrementSteps() // 4 -> 5
        viewModel.setExposure(0.4f)

        val staged = viewModel.getStagedConfig()
        assertFalse(staged.cutOut)
        assertEquals(5, staged.steps)
        assertEquals(0.4f, staged.exposure, 0.001f)

        // Editor state remains untouched
        assertFalse(editorState.isBreakdownActive)
        assertEquals(4, editorState.config.steps)
        assertTrue(editorState.config.cutOut)
    }

    @Test
    fun discardStaged_restoresCommittedBreakdown() {
        val editorState = EditorBreakdownState()
        val viewModel = BreakdownViewModel()
        viewModel.initialize(editorState.config)

        // User makes changes in Breakdown screen
        viewModel.setCutOut(false)
        viewModel.incrementSteps()
        viewModel.setExposure(-1.25f)

        // Editor still has original defaults
        assertFalse(editorState.isBreakdownActive)
        assertEquals(4, editorState.config.steps)
        assertEquals(0.0f, editorState.config.exposure, 0.001f)
        assertTrue(editorState.config.cutOut)
    }

    @Test
    fun applyCommitsAndTurnsOnBreakdown() {
        var editorState = EditorBreakdownState()
        val viewModel = BreakdownViewModel()
        viewModel.initialize(editorState.config)

        viewModel.setCutOut(true)
        viewModel.incrementSteps() // 4 -> 5
        viewModel.setExposure(0.75f)

        // User hits Apply -> commits staged and turns breakdown ON
        editorState = editorState.applyConfig(viewModel.getStagedConfig())

        assertTrue(editorState.isBreakdownActive)
        assertTrue(editorState.config.cutOut)
        assertEquals(5, editorState.config.steps)
        assertEquals(0.75f, editorState.config.exposure, 0.001f)
        assertEquals(1, editorState.activeStep)
        assertEquals(BreakdownRenderMode.STEP, editorState.renderMode)
    }

    @Test
    fun toggleBreakdown_flipsActiveStatus() {
        var state = EditorBreakdownState(isBreakdownActive = false)
        state = state.toggle()
        assertTrue(state.isBreakdownActive)

        state = state.toggle()
        assertFalse(state.isBreakdownActive)
    }

    @Test
    fun stepsClamp_cutOutOn_between2And10() {
        val config = BreakdownConfig(cutOut = true, steps = 4)
        assertEquals(2, config.withSteps(1).steps)
        assertEquals(2, config.withSteps(2).steps)
        assertEquals(10, config.withSteps(10).steps)
        assertEquals(10, config.withSteps(11).steps)
        assertEquals(10, config.withSteps(100).steps)
        assertEquals(2, config.withSteps(-5).steps)

        // Test ViewModel stepper clamping
        val viewModel = BreakdownViewModel()
        viewModel.initialize(BreakdownConfig(cutOut = true, steps = 2))
        viewModel.decrementSteps() // shouldn't go below 2
        assertEquals(2, viewModel.getStagedConfig().steps)

        viewModel.initialize(BreakdownConfig(cutOut = true, steps = 10))
        viewModel.incrementSteps() // shouldn't go above 10
        assertEquals(10, viewModel.getStagedConfig().steps)
    }

    @Test
    fun stepsClamp_cutOutOff_between1And9() {
        val config = BreakdownConfig(cutOut = false, steps = 4)
        assertEquals(1, config.withSteps(0).steps)
        assertEquals(1, config.withSteps(1).steps)
        assertEquals(9, config.withSteps(9).steps)
        assertEquals(9, config.withSteps(10).steps)
        assertEquals(9, config.withSteps(100).steps)

        // Test ViewModel stepper clamping
        val viewModel = BreakdownViewModel()
        viewModel.initialize(BreakdownConfig(cutOut = false, steps = 9))
        viewModel.incrementSteps() // shouldn't go above 9
        assertEquals(9, viewModel.getStagedConfig().steps)

        // Toggling Cut-Out OFF when at 10 clamps down to 9
        viewModel.initialize(BreakdownConfig(cutOut = true, steps = 10))
        viewModel.setCutOut(false)
        assertEquals(9, viewModel.getStagedConfig().steps)
    }

    @Test
    fun exposureClamps_betweenMinus1AndPlus1() {
        val config = BreakdownConfig()
        assertEquals(-1.0f, config.withExposure(-3.0f).exposure, 0.001f)
        assertEquals(-1.0f, config.withExposure(-1.0f).exposure, 0.001f)
        assertEquals(1.0f, config.withExposure(1.0f).exposure, 0.001f)
        assertEquals(1.0f, config.withExposure(3.5f).exposure, 0.001f)
        assertEquals(0.0f, config.withExposure(0.0f).exposure, 0.001f)
    }

    @Test
    fun breakdownColor_5AppleColors_indexingAndCycling() {
        assertEquals(5, BREAKDOWN_COLORS.size)
        var state = EditorBreakdownState(config = BreakdownConfig(colorIndex = 0))
        assertEquals(0, state.config.colorIndex) // Red

        // Direct selection
        state = state.setColorIndex(1)
        assertEquals(1, state.config.colorIndex) // Blue
        state = state.setColorIndex(2)
        assertEquals(2, state.config.colorIndex) // Green
        state = state.setColorIndex(3)
        assertEquals(3, state.config.colorIndex) // Orange
        state = state.setColorIndex(4)
        assertEquals(4, state.config.colorIndex) // Purple

        // Next color
        val nextConfig = state.config.nextColor()
        assertEquals(0, nextConfig.colorIndex) // Wraps back to Red
    }

    @Test
    fun stepSelection_clampsToValidRange() {
        var state = EditorBreakdownState(config = BreakdownConfig(steps = 4), activeStep = 1)
        assertEquals(1, state.activeStep)

        state = state.selectStep(3)
        assertEquals(3, state.activeStep)
        assertEquals(BreakdownRenderMode.STEP, state.renderMode)

        state = state.selectStep(5) // exceeds 4 -> clamped to 4
        assertEquals(4, state.activeStep)

        state = state.selectStep(0) // sub-1 -> clamped to 1
        assertEquals(1, state.activeStep)
    }

    @Test
    fun finishingViews_noToggleOffOnReTap() {
        var state = EditorBreakdownState(config = BreakdownConfig(steps = 4), activeStep = 2)
        assertEquals(BreakdownRenderMode.STEP, state.renderMode)

        // Select COMBINED
        state = state.selectFinishing(BreakdownRenderMode.COMBINED)
        assertEquals(BreakdownRenderMode.COMBINED, state.renderMode)

        // Selecting same mode again keeps it (does NOT toggle off per F7b spec)
        state = state.selectFinishing(BreakdownRenderMode.COMBINED)
        assertEquals(BreakdownRenderMode.COMBINED, state.renderMode)

        // Select FULL_GRAYSCALE then ORIGINAL_COLOR
        state = state.selectFinishing(BreakdownRenderMode.FULL_GRAYSCALE)
        assertEquals(BreakdownRenderMode.FULL_GRAYSCALE, state.renderMode)

        state = state.selectFinishing(BreakdownRenderMode.ORIGINAL_COLOR)
        assertEquals(BreakdownRenderMode.ORIGINAL_COLOR, state.renderMode)

        // Selecting a step switches back to STEP mode
        state = state.selectStep(1)
        assertEquals(BreakdownRenderMode.STEP, state.renderMode)
        assertEquals(1, state.activeStep)
    }

    @Test
    fun cutoutToggle_resetsActiveStepTo1() {
        var state = EditorBreakdownState(config = BreakdownConfig(cutOut = true, steps = 6), activeStep = 4)
        assertEquals(4, state.activeStep)

        state = state.withCutoutToggled()
        assertFalse(state.config.cutOut)
        assertEquals(1, state.activeStep)
        assertEquals(BreakdownRenderMode.STEP, state.renderMode)
    }

    @Test
    fun stepClamping_whenStepsDecreased() {
        val state = EditorBreakdownState(config = BreakdownConfig(steps = 4), activeStep = 4)
        val clampedState = state.clampActiveStep(newSteps = 2)
        assertEquals(2, clampedState.activeStep)
    }

    @Test
    fun serialization_roundTrip() {
        val original = BreakdownConfig(
            cutOut = false,
            steps = 7,
            exposure = 0.75f,
            colorIndex = 2
        )
        val json = original.toJsonString()
        val restored = BreakdownConfig.fromJsonString(json)

        assertFalse(restored.cutOut)
        assertEquals(7, restored.steps)
        assertEquals(0.75f, restored.exposure, 0.001f)
        assertEquals(2, restored.colorIndex)
    }

    @Test
    fun serialization_nullAndCorruptedJsonFallback() {
        val fallbackNull = BreakdownConfig.fromJsonString(null)
        assertEquals(BreakdownConfig.DEFAULT, fallbackNull)

        val fallbackEmpty = BreakdownConfig.fromJsonString("")
        assertEquals(BreakdownConfig.DEFAULT, fallbackEmpty)

        val fallbackGarbage = BreakdownConfig.fromJsonString("{not-a-valid-json")
        assertEquals(BreakdownConfig.DEFAULT, fallbackGarbage)
    }

    @Test
    fun stepPreviousAndNext_progressAndClampCleanly() {
        var state = EditorBreakdownState(config = BreakdownConfig(steps = 4), activeStep = 1)
        state = state.stepPrevious() // stays at 1
        assertEquals(1, state.activeStep)
        assertEquals(BreakdownRenderMode.STEP, state.renderMode)

        state = state.stepNext() // 1 -> 2
        assertEquals(2, state.activeStep)

        state = state.selectFinishing(BreakdownRenderMode.COMBINED).stepNext() // switches back to STEP at 3
        assertEquals(3, state.activeStep)
        assertEquals(BreakdownRenderMode.STEP, state.renderMode)

        state = state.stepNext().stepNext() // 3 -> 4 -> clamped at 4
        assertEquals(4, state.activeStep)

        state = state.stepPrevious() // 4 -> 3
        assertEquals(3, state.activeStep)
    }

    @Test
    fun smoothnessClamps_between0And1_andSerializesCleanly() {
        val config = BreakdownConfig()
        assertEquals(0.5f, config.smoothness, 0.001f)
        assertEquals(0.0f, config.withSmoothness(-0.5f).smoothness, 0.001f)
        assertEquals(1.0f, config.withSmoothness(2.5f).smoothness, 0.001f)
        assertEquals(0.82f, config.withSmoothness(0.82f).smoothness, 0.001f)

        val restored = BreakdownConfig.fromJsonString(config.withSmoothness(0.82f).toJsonString())
        assertEquals(0.82f, restored.smoothness, 0.001f)

        val viewModel = BreakdownViewModel()
        viewModel.initialize(BreakdownConfig())
        viewModel.setSmoothness(0.95f)
        assertEquals(0.95f, viewModel.getStagedConfig().smoothness, 0.001f)
    }
}
