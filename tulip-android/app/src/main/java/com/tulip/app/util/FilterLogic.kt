package com.tulip.app.util

import com.tulip.app.data.model.ActiveFilterState
import com.tulip.app.data.model.FilterControlDef
import com.tulip.app.data.model.FilterRegistry
import kotlin.math.round

/**
 * Pure domain logic for filter control values, gesture-to-value calculations,
 * compare-hold evaluation, and visit memory.
 */
object FilterLogic {

    /**
     * Clamps a value to [[min], [max]] and snaps it to the nearest [step].
     */
    fun clampAndSnap(value: Float, min: Float, max: Float, step: Float = 1f): Float {
        val clamped = value.coerceIn(min, max)
        if (step <= 0f) return clamped
        val stepsFromMin = round((clamped - min) / step)
        val snapped = min + stepsFromMin * step
        return snapped.coerceIn(min, max)
    }

    /**
     * Maps a horizontal drag pixel delta to a change in the control's value.
     * Specification: Dragging across 75% of preview width spans the full range [min, max].
     */
    fun computeHorizontalDragDelta(
        deltaPx: Float,
        previewWidthPx: Float,
        min: Float,
        max: Float
    ): Float {
        if (previewWidthPx <= 0f) return 0f
        val effectiveSpanPx = previewWidthPx * 0.75f
        val range = max - min
        return (deltaPx / effectiveSpanPx) * range
    }

    /**
     * Evaluates a vertical drag gesture to determine discrete control stepping.
     * Downward drag moves to next control (+1); upward drag moves to previous (-1).
     *
     * @param totalDeltaY Accumulated Y translation since gesture start or last step.
     * @param stepThresholdPx Threshold distance required to trigger a step (e.g. 120px).
     * @param currentIndex Current index in the control list.
     * @param maxIndex Maximum valid index (list size - 1).
     * @return Pair of (newIndex, consumedDeltaY).
     */
    fun computeVerticalStep(
        totalDeltaY: Float,
        stepThresholdPx: Float,
        currentIndex: Int,
        maxIndex: Int
    ): Pair<Int, Float> {
        if (stepThresholdPx <= 0f) return currentIndex to 0f
        val steps = (totalDeltaY / stepThresholdPx).toInt()
        if (steps == 0) return currentIndex to 0f

        val newIndex = (currentIndex + steps).coerceIn(0, maxIndex)
        val consumedPx = steps * stepThresholdPx
        return newIndex to consumedPx
    }

    /**
     * Touch gesture mode on the Filter screen preview.
     */
    enum class TouchMode {
        UNDECIDED,
        COMPARE_HOLD,
        ADJUSTMENT_DRAG
    }

    /**
     * Pure evaluator for deciding between a Compare Hold vs Adjustment Drag.
     *
     * Rules:
     * - Finger held still within [touchSlopPx] for >= [holdThresholdMs] (300ms) enters [TouchMode.COMPARE_HOLD].
     * - Movement beyond [touchSlopPx] before [holdThresholdMs] enters [TouchMode.ADJUSTMENT_DRAG].
     * - Once in COMPARE_HOLD, drags are ignored until finger release.
     */
    fun evaluateTouchMode(
        elapsedMs: Long,
        motionDistancePx: Float,
        touchSlopPx: Float,
        holdThresholdMs: Long = 300L,
        currentMode: TouchMode = TouchMode.UNDECIDED
    ): TouchMode {
        if (currentMode == TouchMode.COMPARE_HOLD) return TouchMode.COMPARE_HOLD
        if (currentMode == TouchMode.ADJUSTMENT_DRAG) return TouchMode.ADJUSTMENT_DRAG

        return if (motionDistancePx > touchSlopPx) {
            TouchMode.ADJUSTMENT_DRAG
        } else if (elapsedMs >= holdThresholdMs) {
            TouchMode.COMPARE_HOLD
        } else {
            TouchMode.UNDECIDED
        }
    }

    /**
     * Blend color using filter intensity.
     *
     * @param originalRgb Array of [r, g, b] in 0..1
     * @param filteredRgb Array of [r, g, b] in 0..1
     * @param intensity Blend factor in 0.0f .. 1.0f (from 0..100%).
     * @return Blended array of [r, g, b].
     */
    fun blendWithIntensity(
        originalRgb: FloatArray,
        filteredRgb: FloatArray,
        intensity: Float
    ): FloatArray {
        val w = intensity.coerceIn(0f, 1f)
        return FloatArray(3) { i ->
            originalRgb[i] * (1f - w) + filteredRgb[i] * w
        }
    }

    /**
     * Rule for determining whether the Editor overlay should display the active filter.
     *
     * Rules:
     * - Breakdown is ALWAYS computed from the ORIGINAL image, never from a filtered image.
     * - While Breakdown is ON, the overlay displays Breakdown; the filter setting is preserved.
     * - When Breakdown is OFF, the overlay displays the filtered image if an active filter is set.
     */
    fun shouldDisplayFilter(
        isBreakdownActive: Boolean,
        activeFilter: ActiveFilterState?
    ): Boolean {
        return !isBreakdownActive && activeFilter != null
    }
}

/**
 * Per-visit memory manager for filter adjustments.
 *
 * Rules:
 * 1. Reopening the Filter screen shows which filter is active with its saved control values.
 * 2. Switching to another filter starts that filter at its defaults.
 * 3. Going back to a filter within the same visit restores the values had for it in this visit.
 * 4. Back discards everything changed in this visit (restores the initial state).
 * 5. Apply commits the active filter and its current values.
 */
class VisitFilterMemory(
    val initialActiveFilter: ActiveFilterState?
) {
    // Session memory of filterId -> Map<controlId, value>
    private val sessionMemory: MutableMap<String, MutableMap<String, Float>> = mutableMapOf()

    var currentFilterId: String? = initialActiveFilter?.filterId
        private set

    init {
        // Seed initial active filter's values into session memory
        initialActiveFilter?.let { filter ->
            sessionMemory[filter.filterId] = filter.values.toMutableMap()
        }
    }

    /**
     * Selects a filter tile ("original" or a registered filter ID).
     */
    fun selectFilter(filterId: String?) {
        currentFilterId = if (filterId == FilterRegistry.ID_ORIGINAL || filterId == null) {
            null
        } else {
            filterId
        }

        currentFilterId?.let { id ->
            if (!sessionMemory.containsKey(id)) {
                // First visit to this filter in this session: initialize to defaults
                val defaults = FilterRegistry.createDefaultState(id)
                sessionMemory[id] = defaults.values.toMutableMap()
            }
        }
    }

    /**
     * Gets the current control values for the currently selected filter.
     */
    fun getCurrentValues(): Map<String, Float> {
        val id = currentFilterId ?: return emptyMap()
        return sessionMemory[id]?.toMap() ?: emptyMap()
    }

    /**
     * Updates a single control value for the active filter.
     */
    fun updateControl(controlId: String, value: Float) {
        val id = currentFilterId ?: return
        val map = sessionMemory.getOrPut(id) { mutableMapOf() }
        map[controlId] = value
    }

    /**
     * Resets the active filter's controls to its default values.
     */
    fun resetCurrentFilterToDefaults() {
        val id = currentFilterId ?: return
        val defaults = FilterRegistry.createDefaultState(id)
        sessionMemory[id] = defaults.values.toMutableMap()
    }

    /**
     * Produces the [ActiveFilterState] to commit upon Apply.
     * Returns null if "Original" is selected.
     */
    fun getCommittedFilterState(): ActiveFilterState? {
        val id = currentFilterId ?: return null
        val values = sessionMemory[id]?.toMap() ?: emptyMap()
        return ActiveFilterState(id, values)
    }

    /**
     * Returns the state to restore upon Back (initial state when visit started).
     */
    fun getDiscardedFilterState(): ActiveFilterState? {
        return initialActiveFilter
    }
}
