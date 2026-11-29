package com.tulip.app.ui.filter

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.round

/**
 * State machine states for the 2-axis modal scrub controller.
 */
enum class TwoAxisGestureState {
    IDLE,
    PENDING,
    VERTICAL_MENU,
    HORIZONTAL_SCRUB,
    MULTI_TOUCH,
    COMPARE
}

/**
 * Haptic feedback types emitted by the gesture controller.
 */
enum class TwoAxisHapticType {
    MENU_OPEN,
    SELECTION_TICK,
    DEFAULT_CROSSING,
    BOUNDARY
}

/**
 * Data structure representing a pointer input event normalized to density-independent pixels (dp).
 */
data class TwoAxisPointerInput(
    val id: Long,
    val xDp: Float,
    val yDp: Float,
    val timeMs: Long
)

/**
 * Parameter definition used by the pure Kotlin controller.
 */
data class ScrubParameter(
    val id: String,
    val label: String,
    val min: Float,
    val max: Float,
    val defaultValue: Float,
    var value: Float,
    val step: Float = 1f
)

/**
 * Callbacks interface for communicating gesture events and value changes.
 */
interface TwoAxisGestureCallbacks {
    fun onMenuVisibilityChange(visible: Boolean, highlightedIndex: Int)
    fun onMenuRawScroll(rawIndexFloat: Float) {}
    fun onActiveParameterChange(newIndex: Int)
    fun onValueLiveUpdate(paramId: String, newValue: Float)
    fun onRawValueUpdate(paramId: String, rawValue: Float) {}
    fun onCommitScrub(paramId: String, prevValue: Float, nextValue: Float)
    fun onCompareStateChange(isComparing: Boolean)
    fun onHaptic(type: TwoAxisHapticType)
    fun onMultiTouchDelegate(active: Boolean)
    fun onScrubStateChange(isScrubbing: Boolean)
}

/**
 * Pure Kotlin implementation of the Snapseed-style 2-axis modal scrub controller.
 * Enforces strict axis lock, zero-jump entry, immediate reversal at bounds, floating-point
 * accumulation, multi-touch yielding with 80ms grace rollback, 300ms compare hold,
 * and atomic undo/commit.
 *
 * Contains zero Compose or Android framework imports.
 */
class TwoAxisScrubController(
    private val params: List<ScrubParameter>,
    initialActiveIndex: Int,
    private val getViewportWidthDp: () -> Float,
    private val callbacks: TwoAxisGestureCallbacks,
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val verticalSelectionInverted: Boolean = TwoAxisConstants.VERTICAL_SELECTION_INVERTED,
    private val sensitivityMultiplier: Float = 1.0f
) {
    var state: TwoAxisGestureState = TwoAxisGestureState.IDLE
        private set

    var activeIndex: Int = initialActiveIndex
        private set

    private val activePointers = mutableSetOf<Long>()
    private var primaryPointerId: Long? = null

    // Touch down tracking
    private var startX: Float = 0f
    private var startY: Float = 0f
    private var startTimeMs: Long = 0L

    // Horizontal scrub tracking
    private var prevX: Float = 0f
    private var prevTimeMs: Long = 0L
    private var smoothVelocityDpS: Float = 0f
    private var startValue: Float = 0f
    private var rawValue: Float = 0f
    private var lastEmittedValue: Float = 0f
    private var wasAtBoundary: Boolean = false
    private var lastSideOfDefault: Int = 0 // -1: below default, 0: at default, 1: above default

    // Vertical menu tracking
    private var startIndex: Int = 0
    var highlightedIndex: Int = 0
        private set
    var rawMenuPosition: Float = 0f
        private set
    private var yAnchor: Float = 0f

    val currentParameter: ScrubParameter?
        get() = params.getOrNull(activeIndex)

    fun onPointerDown(p: TwoAxisPointerInput) {
        activePointers.add(p.id)

        if (activePointers.size >= 2) {
            enterMultiTouch(p.timeMs)
            return
        }

        if (state == TwoAxisGestureState.IDLE) {
            primaryPointerId = p.id
            startX = p.xDp
            startY = p.yDp
            startTimeMs = p.timeMs
            state = TwoAxisGestureState.PENDING
        }
    }

    fun onPointerMove(p: TwoAxisPointerInput) {
        if (state == TwoAxisGestureState.MULTI_TOUCH || p.id != primaryPointerId) {
            return
        }

        if (state == TwoAxisGestureState.COMPARE) {
            // Movement during COMPARE is ignored
            return
        }

        if (state == TwoAxisGestureState.PENDING) {
            val dx = p.xDp - startX
            val dy = p.yDp - startY
            val dist = hypot(dx.toDouble(), dy.toDouble()).toFloat()

            // Check if staying within slop
            if (dist <= TwoAxisConstants.TOUCH_SLOP_DP) {
                if (p.timeMs - startTimeMs >= TwoAxisConstants.COMPARE_HOLD_MS) {
                    enterCompare()
                }
                return
            }

            // Moved beyond touch slop before compare trigger -> lock axis
            if (abs(dy) > TwoAxisConstants.VERTICAL_AXIS_BIAS * abs(dx)) {
                lockVertical(p)
            } else {
                lockHorizontal(p)
            }
            return
        }

        if (state == TwoAxisGestureState.VERTICAL_MENU) {
            handleVerticalMove(p.yDp)
        } else if (state == TwoAxisGestureState.HORIZONTAL_SCRUB) {
            handleHorizontalMove(p.xDp, p.timeMs)
        }
    }

    /**
     * Checks if the 300ms compare timer should fire while in PENDING state.
     * Can be invoked by a timer coroutine or on frame clock tick.
     */
    fun checkCompareTimer(currentTimeMs: Long = clock()) {
        if (state == TwoAxisGestureState.PENDING && (currentTimeMs - startTimeMs >= TwoAxisConstants.COMPARE_HOLD_MS)) {
            enterCompare()
        }
    }

    fun onPointerUp(p: TwoAxisPointerInput) {
        activePointers.remove(p.id)

        if (state == TwoAxisGestureState.MULTI_TOUCH) {
            if (activePointers.isEmpty()) {
                state = TwoAxisGestureState.IDLE
                callbacks.onMultiTouchDelegate(false)
            }
            return
        }

        if (p.id != primaryPointerId) return

        when (state) {
            TwoAxisGestureState.COMPARE -> {
                callbacks.onCompareStateChange(false)
                resetToIdle()
            }
            TwoAxisGestureState.VERTICAL_MENU -> {
                activeIndex = highlightedIndex
                callbacks.onActiveParameterChange(activeIndex)
                callbacks.onMenuVisibilityChange(false, activeIndex)
                resetToIdle()
            }
            TwoAxisGestureState.HORIZONTAL_SCRUB -> {
                val param = currentParameter
                if (param != null && param.value != startValue) {
                    callbacks.onCommitScrub(param.id, startValue, param.value)
                }
                callbacks.onScrubStateChange(false)
                resetToIdle()
            }
            TwoAxisGestureState.PENDING,
            TwoAxisGestureState.IDLE -> {
                resetToIdle()
            }
            TwoAxisGestureState.MULTI_TOUCH -> Unit
        }
    }

    fun onPointerCancel(p: TwoAxisPointerInput) {
        activePointers.remove(p.id)

        when (state) {
            TwoAxisGestureState.COMPARE -> {
                callbacks.onCompareStateChange(false)
            }
            TwoAxisGestureState.VERTICAL_MENU -> {
                rawMenuPosition = startIndex.toFloat()
                callbacks.onMenuRawScroll(rawMenuPosition)
                callbacks.onMenuVisibilityChange(false, startIndex)
            }
            TwoAxisGestureState.HORIZONTAL_SCRUB -> {
                val param = currentParameter
                if (param != null) {
                    param.value = startValue
                    callbacks.onRawValueUpdate(param.id, startValue)
                    callbacks.onValueLiveUpdate(param.id, startValue)
                }
                callbacks.onScrubStateChange(false)
            }
            TwoAxisGestureState.MULTI_TOUCH -> {
                if (activePointers.isEmpty()) {
                    callbacks.onMultiTouchDelegate(false)
                }
            }
            TwoAxisGestureState.PENDING,
            TwoAxisGestureState.IDLE -> Unit
        }

        if (activePointers.isEmpty()) {
            resetToIdle()
        }
    }

    private fun enterCompare() {
        state = TwoAxisGestureState.COMPARE
        callbacks.onCompareStateChange(true)
    }

    private fun lockVertical(p: TwoAxisPointerInput) {
        state = TwoAxisGestureState.VERTICAL_MENU
        startIndex = activeIndex
        highlightedIndex = activeIndex
        rawMenuPosition = activeIndex.toFloat()
        yAnchor = p.yDp
        callbacks.onMenuRawScroll(rawMenuPosition)
        callbacks.onMenuVisibilityChange(true, highlightedIndex)
        callbacks.onHaptic(TwoAxisHapticType.MENU_OPEN)
    }

    private fun lockHorizontal(p: TwoAxisPointerInput) {
        val param = currentParameter ?: return
        state = TwoAxisGestureState.HORIZONTAL_SCRUB
        prevX = p.xDp
        prevTimeMs = p.timeMs
        smoothVelocityDpS = 0f

        startValue = param.value
        rawValue = param.value
        lastEmittedValue = param.value
        wasAtBoundary = (param.value == param.min || param.value == param.max)

        lastSideOfDefault = when {
            param.value > param.defaultValue -> 1
            param.value < param.defaultValue -> -1
            else -> 0
        }

        callbacks.onScrubStateChange(true)
    }

    private fun handleVerticalMove(yDp: numberDp) {
        if (params.isEmpty()) return
        val maxIdx = params.size - 1
        val stepH = TwoAxisConstants.MENU_STEP_HEIGHT_DP
        val threshold = stepH * 0.5f + TwoAxisConstants.MENU_HYSTERESIS_DP
        val stepOnDown = if (verticalSelectionInverted) -1 else 1
        var changed = false

        // Finger moving down (yDp increasing)
        while (yDp - yAnchor >= threshold) {
            val nextIdx = highlightedIndex + stepOnDown
            if (nextIdx !in 0..maxIdx) break
            highlightedIndex = nextIdx
            yAnchor += stepH
            changed = true
        }

        // Finger moving up (yDp decreasing)
        while (yDp - yAnchor <= -threshold) {
            val nextIdx = highlightedIndex - stepOnDown
            if (nextIdx !in 0..maxIdx) break
            highlightedIndex = nextIdx
            yAnchor -= stepH
            changed = true
        }

        // Immediate reversal at vertical bounds (clamp anchor on overshoot past either end)
        val atDownBound = (highlightedIndex + stepOnDown) !in 0..maxIdx
        val atUpBound = (highlightedIndex - stepOnDown) !in 0..maxIdx
        if (atDownBound && yDp > yAnchor) {
            yAnchor = yDp
        } else if (atUpBound && yDp < yAnchor) {
            yAnchor = yDp
        }

        // Continuous sub-row position (algebraically continuous across stepH anchor shifts)
        val nextRaw = highlightedIndex + ((yDp - yAnchor) / stepH) * stepOnDown.toFloat()
        rawMenuPosition = clamp(nextRaw, 0f, maxIdx.toFloat())
        callbacks.onMenuRawScroll(rawMenuPosition)

        if (changed) {
            callbacks.onMenuVisibilityChange(true, highlightedIndex)
            callbacks.onHaptic(TwoAxisHapticType.SELECTION_TICK)
        }
    }

    private fun handleHorizontalMove(xDp: Float, timeMs: Long) {
        val param = currentParameter ?: return
        val dx = xDp - prevX
        val dtSec = max((timeMs - prevTimeMs) / 1000f, 0.004f)
        prevX = xDp
        prevTimeMs = timeMs

        if (dx == 0f) return

        // Smooth velocity EMA
        val instVel = abs(dx) / dtSec
        smoothVelocityDpS = 0.35f * instVel + 0.65f * smoothVelocityDpS
        val gain = computeVelocityGain(smoothVelocityDpS)

        val effectiveWidth = max(getViewportWidthDp() * TwoAxisConstants.SWEEP_WIDTH_RATIO, 100f)
        val unitsPerDp = (param.max - param.min) / effectiveWidth

        val deltaValue = dx * unitsPerDp * gain * sensitivityMultiplier
        val nextRaw = rawValue + deltaValue

        // Check crossing default value (deduped per crossing transition)
        checkDefaultCrossing(nextRaw, param.defaultValue)

        // Floating-point accumulator with immediate boundary reversal
        rawValue = clamp(nextRaw, param.min, param.max)
        callbacks.onRawValueUpdate(param.id, rawValue)

        val quantized = clamp(
            round(rawValue / param.step) * param.step,
            param.min,
            param.max
        )

        if (quantized != lastEmittedValue) {
            param.value = quantized
            lastEmittedValue = quantized
            callbacks.onValueLiveUpdate(param.id, quantized)

            val atBoundary = (quantized == param.min || quantized == param.max)
            if (atBoundary && !wasAtBoundary) {
                callbacks.onHaptic(TwoAxisHapticType.BOUNDARY)
            }
            wasAtBoundary = atBoundary
        }
    }

    private fun checkDefaultCrossing(nextRaw: Float, defaultValue: Float) {
        when (lastSideOfDefault) {
            -1 -> {
                if (nextRaw >= defaultValue) {
                    callbacks.onHaptic(TwoAxisHapticType.DEFAULT_CROSSING)
                    lastSideOfDefault = if (nextRaw > defaultValue) 1 else 0
                }
            }
            1 -> {
                if (nextRaw <= defaultValue) {
                    callbacks.onHaptic(TwoAxisHapticType.DEFAULT_CROSSING)
                    lastSideOfDefault = if (nextRaw < defaultValue) -1 else 0
                }
            }
            0 -> {
                // Initial departure from default does not trigger haptic
                if (nextRaw > defaultValue) {
                    lastSideOfDefault = 1
                } else if (nextRaw < defaultValue) {
                    lastSideOfDefault = -1
                }
            }
        }
    }

    private fun enterMultiTouch(timeMs: Long) {
        when (state) {
            TwoAxisGestureState.COMPARE -> {
                callbacks.onCompareStateChange(false)
            }
            TwoAxisGestureState.VERTICAL_MENU -> {
                rawMenuPosition = startIndex.toFloat()
                callbacks.onMenuRawScroll(rawMenuPosition)
                callbacks.onMenuVisibilityChange(false, startIndex)
            }
            TwoAxisGestureState.HORIZONTAL_SCRUB -> {
                val param = currentParameter
                if (param != null) {
                    if (timeMs - startTimeMs < TwoAxisConstants.MULTI_TOUCH_GRACE_MS) {
                        // Grace rollback within 80ms
                        param.value = startValue
                        callbacks.onRawValueUpdate(param.id, startValue)
                        callbacks.onValueLiveUpdate(param.id, startValue)
                    } else if (param.value != startValue) {
                        callbacks.onCommitScrub(param.id, startValue, param.value)
                    }
                }
                callbacks.onScrubStateChange(false)
            }
            TwoAxisGestureState.PENDING,
            TwoAxisGestureState.IDLE,
            TwoAxisGestureState.MULTI_TOUCH -> Unit
        }

        state = TwoAxisGestureState.MULTI_TOUCH
        primaryPointerId = null
        callbacks.onMultiTouchDelegate(true)
    }

    private fun resetToIdle() {
        state = TwoAxisGestureState.IDLE
        primaryPointerId = null
    }

    internal fun computeVelocityGain(velDpS: Float): Float {
        val low = TwoAxisConstants.VELOCITY_LOW_DP_S
        val high = TwoAxisConstants.VELOCITY_HIGH_DP_S
        val gMin = TwoAxisConstants.GAIN_MIN
        val gMax = TwoAxisConstants.GAIN_MAX

        if (velDpS <= low) return gMin
        if (velDpS >= high) return gMax

        val p = (velDpS - low) / (high - low)
        val smoothstep = 3f * p * p - 2f * p * p * p
        return gMin + smoothstep * (gMax - gMin)
    }

    private fun clamp(v: Float, minV: Float, maxV: Float): Float {
        return max(minV, min(v, maxV))
    }
}

// Typealias for Float in pure math
private typealias numberDp = Float
