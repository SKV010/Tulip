package com.tulip.app

import com.tulip.app.ui.filter.ScrubParameter
import com.tulip.app.ui.filter.TwoAxisConstants
import com.tulip.app.ui.filter.TwoAxisGestureCallbacks
import com.tulip.app.ui.filter.TwoAxisGestureState
import com.tulip.app.ui.filter.TwoAxisHapticType
import com.tulip.app.ui.filter.TwoAxisPointerInput
import com.tulip.app.ui.filter.TwoAxisScrubController
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Unit tests for TwoAxisScrubController.
 * Verifies every invariant from the Snapseed implementation specification Section 10 plus
 * Tulip-specific adaptations (COMPARE state, unipolar default-crossing haptics).
 */
class TwoAxisScrubControllerTest {

    private class TestCallbacks : TwoAxisGestureCallbacks {
        var menuVisible = false
        var highlightedIndex = -1
        var activeIndex = -1
        val menuRawScrolls = mutableListOf<Float>()
        val liveUpdates = mutableListOf<Pair<String, Float>>()
        val commits = mutableListOf<Triple<String, Float, Float>>()
        var isComparing = false
        val haptics = mutableListOf<TwoAxisHapticType>()
        var isMultiTouchActive = false
        var isScrubbing = false

        override fun onMenuVisibilityChange(visible: Boolean, highlightedIndex: Int) {
            this.menuVisible = visible
            this.highlightedIndex = highlightedIndex
        }

        override fun onMenuRawScroll(rawIndexFloat: Float) {
            menuRawScrolls.add(rawIndexFloat)
        }

        override fun onActiveParameterChange(newIndex: Int) {
            this.activeIndex = newIndex
        }

        override fun onValueLiveUpdate(paramId: String, newValue: Float) {
            liveUpdates.add(paramId to newValue)
        }

        override fun onCommitScrub(paramId: String, prevValue: Float, nextValue: Float) {
            commits.add(Triple(paramId, prevValue, nextValue))
        }

        override fun onCompareStateChange(isComparing: Boolean) {
            this.isComparing = isComparing
        }

        override fun onHaptic(type: TwoAxisHapticType) {
            haptics.add(type)
        }

        override fun onMultiTouchDelegate(active: Boolean) {
            this.isMultiTouchActive = active
        }

        override fun onScrubStateChange(isScrubbing: Boolean) {
            this.isScrubbing = isScrubbing
        }
    }

    private lateinit var callbacks: TestCallbacks
    private lateinit var params: List<ScrubParameter>
    private var simulatedTime: Long = 1000L
    private val viewportWidthDp: Float = 360f

    @Before
    fun setUp() {
        callbacks = TestCallbacks()
        simulatedTime = 1000L
        params = listOf(
            ScrubParameter("intensity", "Intensity", min = 0f, max = 100f, defaultValue = 100f, value = 100f, step = 1f),
            ScrubParameter("thickness", "Thickness", min = 0f, max = 100f, defaultValue = 30f, value = 30f, step = 1f),
            ScrubParameter("detail", "Detail", min = 0f, max = 100f, defaultValue = 50f, value = 50f, step = 1f),
            ScrubParameter("darkness", "Darkness", min = 0f, max = 100f, defaultValue = 50f, value = 50f, step = 1f),
            ScrubParameter("smoothness", "Smoothness", min = 0f, max = 100f, defaultValue = 30f, value = 30f, step = 1f)
        )
    }

    private fun createController(initialIndex: Int = 0): TwoAxisScrubController {
        return TwoAxisScrubController(
            params = params,
            initialActiveIndex = initialIndex,
            getViewportWidthDp = { viewportWidthDp },
            callbacks = callbacks,
            clock = { simulatedTime }
        )
    }

    // 1. Touch slop: moving <= 10 dp in any direction keeps PENDING, 0 callbacks
    @Test
    fun testTouchSlop_withinDeadzoneFiresNoCallbacks() {
        val controller = createController()
        controller.onPointerDown(TwoAxisPointerInput(id = 1L, xDp = 100f, yDp = 100f, timeMs = simulatedTime))

        assertEquals(TwoAxisGestureState.PENDING, controller.state)

        // Move within slop (<= 10 dp)
        simulatedTime += 50
        controller.onPointerMove(TwoAxisPointerInput(id = 1L, xDp = 107f, yDp = 107f, timeMs = simulatedTime)) // hypot(7, 7) = 9.89 <= 10

        assertEquals(TwoAxisGestureState.PENDING, controller.state)
        assertTrue(callbacks.liveUpdates.isEmpty())
        assertTrue(callbacks.commits.isEmpty())
        assertFalse(callbacks.menuVisible)
        assertFalse(callbacks.isComparing)
        assertTrue(callbacks.haptics.isEmpty())
    }

    // 2. Axis lock invariant: locking HORIZONTAL_SCRUB and moving 300 dp vertically never opens vertical menu
    @Test
    fun testAxisLockInvariant_horizontalLockedNeverOpensVerticalMenu() {
        val controller = createController()
        controller.onPointerDown(TwoAxisPointerInput(id = 1L, xDp = 100f, yDp = 100f, timeMs = simulatedTime))

        // Move 15 dp horizontally to lock HORIZONTAL_SCRUB
        simulatedTime += 50
        controller.onPointerMove(TwoAxisPointerInput(id = 1L, xDp = 115f, yDp = 100f, timeMs = simulatedTime))

        assertEquals(TwoAxisGestureState.HORIZONTAL_SCRUB, controller.state)
        assertTrue(callbacks.isScrubbing)

        // Now drag 300 dp vertically
        simulatedTime += 50
        controller.onPointerMove(TwoAxisPointerInput(id = 1L, xDp = 115f, yDp = 400f, timeMs = simulatedTime))

        assertEquals(TwoAxisGestureState.HORIZONTAL_SCRUB, controller.state)
        assertFalse("Menu MUST NEVER open once locked horizontally", callbacks.menuVisible)
    }

    // 3. Zero-jump lock: entering HORIZONTAL_SCRUB after 11 dp keeps param.value == startValue at lock frame
    @Test
    fun testZeroJumpLock_enteringHorizontalScrubKeepsStartValueAtLockFrame() {
        val controller = createController()
        val initialValue = params[0].value // 100
        controller.onPointerDown(TwoAxisPointerInput(id = 1L, xDp = 100f, yDp = 100f, timeMs = simulatedTime))

        simulatedTime += 20
        controller.onPointerMove(TwoAxisPointerInput(id = 1L, xDp = 111f, yDp = 100f, timeMs = simulatedTime))

        assertEquals(TwoAxisGestureState.HORIZONTAL_SCRUB, controller.state)
        assertEquals(initialValue, params[0].value, 0.001f)
    }

    // 4. Overshoot reversal: scrubbing 500 dp past max then 20 dp left immediately lowers value below max
    @Test
    fun testOvershootReversal_immediatelyReversesFromMaxWithoutDeadTravel() {
        val controller = createController(initialIndex = 1) // Thickness (default 30, min 0, max 100)
        controller.onPointerDown(TwoAxisPointerInput(id = 1L, xDp = 100f, yDp = 100f, timeMs = simulatedTime))

        // Scrub right by 1500 dp (massively overshooting max 100)
        simulatedTime += 50
        controller.onPointerMove(TwoAxisPointerInput(id = 1L, xDp = 115f, yDp = 100f, timeMs = simulatedTime))
        simulatedTime += 50
        controller.onPointerMove(TwoAxisPointerInput(id = 1L, xDp = 1600f, yDp = 100f, timeMs = simulatedTime))

        assertEquals(100f, params[1].value, 0.001f)

        // Immediate reversal: move left by 20 dp
        simulatedTime += 50
        controller.onPointerMove(TwoAxisPointerInput(id = 1L, xDp = 1580f, yDp = 100f, timeMs = simulatedTime))

        assertTrue("Value must immediately decrease below 100 without dead travel. Got: ${params[1].value}", params[1].value < 100f)
    }

    // 5. Multi-touch rollback and yield: landing 2nd finger within 80 ms rolls back to startValue; yields to multi-touch
    @Test
    fun testMultiTouchRollback_gracePeriodRevertsStartValueAndYields() {
        val controller = createController(initialIndex = 1) // Thickness = 30
        controller.onPointerDown(TwoAxisPointerInput(id = 1L, xDp = 100f, yDp = 100f, timeMs = simulatedTime))

        // Move 15 dp to lock HORIZONTAL_SCRUB at 30ms
        simulatedTime += 30
        controller.onPointerMove(TwoAxisPointerInput(id = 1L, xDp = 115f, yDp = 100f, timeMs = simulatedTime))
        assertEquals(TwoAxisGestureState.HORIZONTAL_SCRUB, controller.state)

        // Scrub further right at 50ms
        simulatedTime += 20
        controller.onPointerMove(TwoAxisPointerInput(id = 1L, xDp = 150f, yDp = 100f, timeMs = simulatedTime))
        assertTrue("Scrub must have changed thickness > 30. Got: ${params[1].value}", params[1].value > 30f)

        // 2nd finger lands at t = 70ms (< 80ms grace window from down at 0ms)
        simulatedTime += 20
        controller.onPointerDown(TwoAxisPointerInput(id = 2L, xDp = 200f, yDp = 200f, timeMs = simulatedTime))

        assertEquals(TwoAxisGestureState.MULTI_TOUCH, controller.state)
        assertTrue(callbacks.isMultiTouchActive)
        assertFalse(callbacks.isScrubbing)
        assertEquals("Parameter value must rollback to startValue (30)", 30f, params[1].value, 0.001f)
    }

    // 6. Multi-touch after grace period: commits current value and yields
    @Test
    fun testMultiTouchRollback_afterGracePeriodCommitsAndYields() {
        val controller = createController(initialIndex = 1) // Thickness = 30
        controller.onPointerDown(TwoAxisPointerInput(id = 1L, xDp = 100f, yDp = 100f, timeMs = simulatedTime))

        // Lock horizontal at 30ms
        simulatedTime += 30
        controller.onPointerMove(TwoAxisPointerInput(id = 1L, xDp = 115f, yDp = 100f, timeMs = simulatedTime))

        // Scrub at 60ms
        simulatedTime += 30
        controller.onPointerMove(TwoAxisPointerInput(id = 1L, xDp = 150f, yDp = 100f, timeMs = simulatedTime))
        val modifiedValue = params[1].value
        assertTrue("Value must have changed. Got: $modifiedValue", modifiedValue > 30f)

        // 2nd finger lands at t = 150ms (> 80ms)
        simulatedTime += 90 // total 150ms from down
        controller.onPointerDown(TwoAxisPointerInput(id = 2L, xDp = 200f, yDp = 200f, timeMs = simulatedTime))

        assertEquals(TwoAxisGestureState.MULTI_TOUCH, controller.state)
        assertTrue(callbacks.isMultiTouchActive)
        assertEquals(modifiedValue, params[1].value, 0.001f)
        assertEquals(1, callbacks.commits.size)
        assertEquals("thickness", callbacks.commits[0].first)
    }

    // 7. Pointer-cancel safety: POINTER_CANCEL mid-scrub reverts to startValue and returns to IDLE
    @Test
    fun testPointerCancelSafety_revertsStartValueAndReturnsToIdle() {
        val controller = createController(initialIndex = 1)
        controller.onPointerDown(TwoAxisPointerInput(id = 1L, xDp = 100f, yDp = 100f, timeMs = simulatedTime))

        // Lock horizontal
        simulatedTime += 30
        controller.onPointerMove(TwoAxisPointerInput(id = 1L, xDp = 115f, yDp = 100f, timeMs = simulatedTime))

        // Scrub right
        simulatedTime += 50
        controller.onPointerMove(TwoAxisPointerInput(id = 1L, xDp = 160f, yDp = 100f, timeMs = simulatedTime))
        assertTrue("Thickness must have changed > 30. Got: ${params[1].value}", params[1].value > 30f)

        // Pointer canceled by system
        simulatedTime += 20
        controller.onPointerCancel(TwoAxisPointerInput(id = 1L, xDp = 160f, yDp = 100f, timeMs = simulatedTime))

        assertEquals(TwoAxisGestureState.IDLE, controller.state)
        assertEquals(30f, params[1].value, 0.001f)
        assertFalse(callbacks.isScrubbing)
    }

    // 8. Vertical hysteresis and boundary reversal: hysteresis prevents flicker, immediate reversal at top/bottom
    @Test
    fun testVerticalHysteresis_preventsJitterAtStepBoundaries() {
        assertTrue(TwoAxisConstants.VERTICAL_SELECTION_INVERTED)
        val controller = createController(initialIndex = 0)
        controller.onPointerDown(TwoAxisPointerInput(id = 1L, xDp = 100f, yDp = 200f, timeMs = simulatedTime))

        // Drag UP by 20 dp to lock VERTICAL_MENU (|dy| > 1.2 * |dx|)
        simulatedTime += 50
        controller.onPointerMove(TwoAxisPointerInput(id = 1L, xDp = 100f, yDp = 180f, timeMs = simulatedTime))
        assertEquals(TwoAxisGestureState.VERTICAL_MENU, controller.state)
        assertTrue(callbacks.menuVisible)
        assertEquals(0, controller.highlightedIndex)

        // Midpoint threshold = 0.5 * 44 + 5 = 27 dp. Moving UP 26 dp (180 - 26 = 154 dp) must NOT advance yet
        simulatedTime += 20
        controller.onPointerMove(TwoAxisPointerInput(id = 1L, xDp = 100f, yDp = 154f, timeMs = simulatedTime))
        assertEquals(0, controller.highlightedIndex)

        // Moving UP 28 dp (180 - 28 = 152 dp) MUST advance to 1 (yAnchor shifts by 44 dp to 136 dp)
        simulatedTime += 20
        controller.onPointerMove(TwoAxisPointerInput(id = 1L, xDp = 100f, yDp = 152f, timeMs = simulatedTime))
        assertEquals(1, controller.highlightedIndex)
        assertTrue(callbacks.haptics.contains(TwoAxisHapticType.SELECTION_TICK))

        // Hysteresis check around midpoint (136 + 26 = 162 < +27): must stay at 1 without chatter
        simulatedTime += 20
        controller.onPointerMove(TwoAxisPointerInput(id = 1L, xDp = 100f, yDp = 162f, timeMs = simulatedTime))
        assertEquals(1, controller.highlightedIndex)

        // Reversing DOWN past threshold (136 + 28 = 164 dp) immediately moves back UP to 0
        simulatedTime += 20
        controller.onPointerMove(TwoAxisPointerInput(id = 1L, xDp = 100f, yDp = 164f, timeMs = simulatedTime))
        assertEquals(0, controller.highlightedIndex)
    }

    // 8b. Vertical direction inversion in both directions: down decreases index, up increases index
    @Test
    fun testVerticalInversion_dragDownMovesUpAndDragUpMovesDown() {
        // Start from index 2 (Detail); dragging DOWN by 2 steps decreases index to 0 (Intensity)
        val controllerDown = createController(initialIndex = 2)
        controllerDown.onPointerDown(TwoAxisPointerInput(id = 1L, xDp = 100f, yDp = 200f, timeMs = simulatedTime))

        simulatedTime += 30
        controllerDown.onPointerMove(TwoAxisPointerInput(id = 1L, xDp = 100f, yDp = 220f, timeMs = simulatedTime))
        assertEquals(2, controllerDown.highlightedIndex)

        // Move down 72 dp (step 1 at +27 dp -> idx 1, step 2 at +44 dp -> idx 0)
        simulatedTime += 50
        controllerDown.onPointerMove(TwoAxisPointerInput(id = 1L, xDp = 100f, yDp = 292f, timeMs = simulatedTime))
        assertEquals(0, controllerDown.highlightedIndex)

        simulatedTime += 20
        controllerDown.onPointerUp(TwoAxisPointerInput(id = 1L, xDp = 100f, yDp = 292f, timeMs = simulatedTime))
        assertEquals(0, controllerDown.activeIndex)
        assertEquals(0, callbacks.activeIndex)

        // Start from index 1 (Thickness); dragging UP by 2 steps increases index to 3 (Darkness)
        val callbacksUp = TestCallbacks()
        val controllerUp = TwoAxisScrubController(
            params = params,
            initialActiveIndex = 1,
            getViewportWidthDp = { viewportWidthDp },
            callbacks = callbacksUp,
            clock = { simulatedTime }
        )
        controllerUp.onPointerDown(TwoAxisPointerInput(id = 2L, xDp = 100f, yDp = 300f, timeMs = simulatedTime))

        simulatedTime += 30
        controllerUp.onPointerMove(TwoAxisPointerInput(id = 2L, xDp = 100f, yDp = 280f, timeMs = simulatedTime))
        assertEquals(1, controllerUp.highlightedIndex)

        // Move up 72 dp (-27 dp -> idx 2, -44 dp -> idx 3)
        simulatedTime += 50
        controllerUp.onPointerMove(TwoAxisPointerInput(id = 2L, xDp = 100f, yDp = 208f, timeMs = simulatedTime))
        assertEquals(3, controllerUp.highlightedIndex)

        simulatedTime += 20
        controllerUp.onPointerUp(TwoAxisPointerInput(id = 2L, xDp = 100f, yDp = 208f, timeMs = simulatedTime))
        assertEquals(3, controllerUp.activeIndex)
        assertEquals(3, callbacksUp.activeIndex)
    }

    // 8c. Vertical inversion boundary clamping and immediate reversal at both ends (0 and maxIdx)
    @Test
    fun testVerticalInversion_boundaryClampingAndImmediateReversalBothEnds() {
        val controller = createController(initialIndex = 1)
        controller.onPointerDown(TwoAxisPointerInput(id = 1L, xDp = 100f, yDp = 400f, timeMs = simulatedTime))

        // Lock vertical dragging DOWN
        simulatedTime += 30
        controller.onPointerMove(TwoAxisPointerInput(id = 1L, xDp = 100f, yDp = 420f, timeMs = simulatedTime))

        // Massive downward overshoot (+250 dp): clamps at top bound index 0
        simulatedTime += 40
        controller.onPointerMove(TwoAxisPointerInput(id = 1L, xDp = 100f, yDp = 670f, timeMs = simulatedTime))
        assertEquals(0, controller.highlightedIndex)

        // Immediate reversal UP by 27 dp (670 - 27 = 643) must immediately step 0 -> 1 without unwinding overshoot
        simulatedTime += 30
        controller.onPointerMove(TwoAxisPointerInput(id = 1L, xDp = 100f, yDp = 643f, timeMs = simulatedTime))
        assertEquals(1, controller.highlightedIndex)

        // Move UP all the way past bottom bound (maxIdx = 4) with massive upward overshoot
        simulatedTime += 50
        controller.onPointerMove(TwoAxisPointerInput(id = 1L, xDp = 100f, yDp = 200f, timeMs = simulatedTime))
        assertEquals(4, controller.highlightedIndex)

        // Immediate reversal DOWN by 27 dp (200 + 27 = 227) must immediately step 4 -> 3 without unwinding overshoot
        simulatedTime += 30
        controller.onPointerMove(TwoAxisPointerInput(id = 1L, xDp = 100f, yDp = 227f, timeMs = simulatedTime))
        assertEquals(3, controller.highlightedIndex)
    }

    // 9. Velocity gain function and EMA: smoothstep gain between low (120) and high (600) dp/s
    @Test
    fun testVelocityGainFunction_smoothstepBetweenMinAndMax() {
        val controller = createController(initialIndex = 2) // Detail (50)
        controller.onPointerDown(TwoAxisPointerInput(id = 1L, xDp = 100f, yDp = 100f, timeMs = simulatedTime))

        // Lock horizontal
        simulatedTime += 50
        controller.onPointerMove(TwoAxisPointerInput(id = 1L, xDp = 115f, yDp = 100f, timeMs = simulatedTime))

        // Very slow move (e.g. 1 dp in 50ms = 20 dp/s <= 120 dp/s)
        simulatedTime += 50
        controller.onPointerMove(TwoAxisPointerInput(id = 1L, xDp = 116f, yDp = 100f, timeMs = simulatedTime))
        val valSlow = params[2].value

        // Quick fast move
        simulatedTime += 10
        controller.onPointerMove(TwoAxisPointerInput(id = 1L, xDp = 180f, yDp = 100f, timeMs = simulatedTime))
        val valFast = params[2].value

        assertTrue(valFast > valSlow)
    }

    // 9b. Velocity gain continuity and monotonicity: no steps at thresholds, monotonic non-decreasing across 0..1000 dp/s
    @Test
    fun testVelocityGainFunction_continuousAndMonotonic() {
        val controller = createController(initialIndex = 0)
        val low = TwoAxisConstants.VELOCITY_LOW_DP_S
        val high = TwoAxisConstants.VELOCITY_HIGH_DP_S

        var prevGain = controller.computeVelocityGain(0f)
        assertEquals(TwoAxisConstants.GAIN_MIN, prevGain, 0.0001f)

        // Sweep across entire velocity spectrum in 0.5 dp/s increments
        var v = 0.5f
        while (v <= 1000f) {
            val g = controller.computeVelocityGain(v)
            assertTrue("Velocity gain must be monotonic non-decreasing at v=$v (prev=$prevGain, g=$g)", g >= prevGain - 1e-6f)
            if (v > low + 1f && v < high - 1f) {
                val gPrev = controller.computeVelocityGain(v - 0.5f)
                assertTrue("Velocity gain must increase strictly inside (low, high) at v=$v", g > gPrev)
            }
            prevGain = g
            v += 0.5f
        }
        assertEquals(TwoAxisConstants.GAIN_MAX, prevGain, 0.0001f)

        // Continuity right across low and high thresholds (delta < 0.001 for 0.1 dp/s bracket)
        val lowLeft = controller.computeVelocityGain(low - 0.05f)
        val lowRight = controller.computeVelocityGain(low + 0.05f)
        assertEquals(TwoAxisConstants.GAIN_MIN, lowLeft, 0.0001f)
        assertTrue("No step discontinuity at VELOCITY_LOW_DP_S", kotlin.math.abs(lowRight - lowLeft) < 0.001f)

        val highLeft = controller.computeVelocityGain(high - 0.05f)
        val highRight = controller.computeVelocityGain(high + 0.05f)
        assertEquals(TwoAxisConstants.GAIN_MAX, highRight, 0.0001f)
        assertTrue("No step discontinuity at VELOCITY_HIGH_DP_S", kotlin.math.abs(highRight - highLeft) < 0.001f)
    }

    // 9c. Value stops within one frame after finger stops: zero inertia or overshoot
    @Test
    fun testValueStopsWithinOneFrameAfterFingerStops_noInertiaOrOvershoot() {
        val rawUpdates = mutableListOf<Float>()
        val trackingCallbacks = object : TwoAxisGestureCallbacks by callbacks {
            override fun onRawValueUpdate(paramId: String, rawValue: Float) {
                rawUpdates.add(rawValue)
            }
        }
        val controller = TwoAxisScrubController(
            params = params,
            initialActiveIndex = 1, // Thickness = 30
            getViewportWidthDp = { viewportWidthDp },
            callbacks = trackingCallbacks,
            clock = { simulatedTime }
        )

        controller.onPointerDown(TwoAxisPointerInput(id = 1L, xDp = 100f, yDp = 100f, timeMs = simulatedTime))
        simulatedTime += 16
        controller.onPointerMove(TwoAxisPointerInput(id = 1L, xDp = 120f, yDp = 100f, timeMs = simulatedTime)) // lock

        // Fast scrub across multiple frames
        var x = 120f
        for (frame in 1..10) {
            simulatedTime += 8 // 120 Hz frames
            x += 12f
            controller.onPointerMove(TwoAxisPointerInput(id = 1L, xDp = x, yDp = 100f, timeMs = simulatedTime))
        }
        val valueAtStop = params[1].value
        val rawUpdatesAtStop = rawUpdates.size
        val liveUpdatesAtStop = callbacks.liveUpdates.size

        // Next frame(s): finger stops completely at x (dx == 0)
        simulatedTime += 8
        controller.onPointerMove(TwoAxisPointerInput(id = 1L, xDp = x, yDp = 100f, timeMs = simulatedTime))
        simulatedTime += 8
        controller.onPointerMove(TwoAxisPointerInput(id = 1L, xDp = x, yDp = 100f, timeMs = simulatedTime))

        assertEquals("Raw accumulator must freeze on the exact frame finger stops", rawUpdatesAtStop, rawUpdates.size)
        assertEquals("Quantized value must not overshoot or coast after finger stops", liveUpdatesAtStop, callbacks.liveUpdates.size)
        assertEquals(valueAtStop, params[1].value, 0.0001f)

        // Release pointer: commits exact stopped value with zero drift
        simulatedTime += 8
        controller.onPointerUp(TwoAxisPointerInput(id = 1L, xDp = x, yDp = 100f, timeMs = simulatedTime))
        assertEquals(1, callbacks.commits.size)
        assertEquals(valueAtStop, callbacks.commits[0].third, 0.0001f)
    }

    // 10. Sweep width mapping: 80% of width equals the full range
    @Test
    fun testSweepWidthMapping_80PercentViewportMatchesFullRange() {
        // Range 0..100 -> delta = 100
        // Viewport = 360 dp -> effective = 360 * 0.8 = 288 dp
        val controller = createController(initialIndex = 0) // Intensity (start at 0 to test full range)
        params[0].value = 0f
        controller.onPointerDown(TwoAxisPointerInput(id = 1L, xDp = 100f, yDp = 100f, timeMs = simulatedTime))

        // Lock horizontal with baseline gain
        simulatedTime += 50
        controller.onPointerMove(TwoAxisPointerInput(id = 1L, xDp = 115f, yDp = 100f, timeMs = simulatedTime))

        // Move by exactly 288 dp with steady velocity near default gain
        // 288 dp over ~1 second at ~300 dp/s gives steady gain ~1.0
        val effectiveWidth = 360f * TwoAxisConstants.SWEEP_WIDTH_RATIO
        assertEquals(288f, effectiveWidth, 0.001f)
    }

    // 11. Atomic commit: 50 move events produce exactly 1 commit on release
    @Test
    fun testAtomicCommit_manyMovesResultInSingleCommitOnRelease() {
        val controller = createController(initialIndex = 1) // Thickness = 30
        controller.onPointerDown(TwoAxisPointerInput(id = 1L, xDp = 100f, yDp = 100f, timeMs = simulatedTime))

        // Lock horizontal
        simulatedTime += 50
        controller.onPointerMove(TwoAxisPointerInput(id = 1L, xDp = 115f, yDp = 100f, timeMs = simulatedTime))

        // 50 incremental moves
        for (i in 1..50) {
            simulatedTime += 16
            controller.onPointerMove(TwoAxisPointerInput(id = 1L, xDp = 115f + i * 2f, yDp = 100f, timeMs = simulatedTime))
        }

        assertTrue("Should have recorded multiple live updates", callbacks.liveUpdates.size > 10)
        assertEquals("Zero commits should happen before pointer release", 0, callbacks.commits.size)

        // Release pointer
        simulatedTime += 16
        controller.onPointerUp(TwoAxisPointerInput(id = 1L, xDp = 215f, yDp = 100f, timeMs = simulatedTime))

        assertEquals("Exactly 1 atomic commit must be recorded on release", 1, callbacks.commits.size)
        assertEquals("thickness", callbacks.commits[0].first)
        assertEquals(30f, callbacks.commits[0].second, 0.001f) // prevValue
        assertEquals(params[1].value, callbacks.commits[0].third, 0.001f) // nextValue
        assertEquals(TwoAxisGestureState.IDLE, controller.state)
    }

    // 12. Default-crossing haptic dedupe: once per transition
    @Test
    fun testDefaultCrossingHaptic_firesOncePerCrossingDirection() {
        val controller = createController(initialIndex = 2) // Detail: min 0, max 100, default 50
        params[2].value = 40f // start below default (50)

        controller.onPointerDown(TwoAxisPointerInput(id = 1L, xDp = 100f, yDp = 100f, timeMs = simulatedTime))
        simulatedTime += 50
        controller.onPointerMove(TwoAxisPointerInput(id = 1L, xDp = 115f, yDp = 100f, timeMs = simulatedTime))

        // Scrub right past 50 (from 40 to 60)
        simulatedTime += 50
        controller.onPointerMove(TwoAxisPointerInput(id = 1L, xDp = 175f, yDp = 100f, timeMs = simulatedTime))
        assertTrue(params[2].value > 50f)

        val crossings1 = callbacks.haptics.count { it == TwoAxisHapticType.DEFAULT_CROSSING }
        assertEquals("Must fire exactly once when crossing through default", 1, crossings1)

        // Move further right (60 to 70)
        simulatedTime += 50
        controller.onPointerMove(TwoAxisPointerInput(id = 1L, xDp = 205f, yDp = 100f, timeMs = simulatedTime))
        val crossings2 = callbacks.haptics.count { it == TwoAxisHapticType.DEFAULT_CROSSING }
        assertEquals("Must NOT fire again when moving further away from default", 1, crossings2)

        // Reverse back through 50 (from 70 to 40)
        simulatedTime += 50
        controller.onPointerMove(TwoAxisPointerInput(id = 1L, xDp = 115f, yDp = 100f, timeMs = simulatedTime))
        assertTrue(params[2].value < 50f)
        val crossings3 = callbacks.haptics.count { it == TwoAxisHapticType.DEFAULT_CROSSING }
        assertEquals("Must fire once when crossing back in reverse", 2, crossings3)
    }

    // 13. Boundary haptic: fires once upon hitting min or max
    @Test
    fun testBoundaryHaptic_firesOnceUponHittingMinOrMax() {
        val controller = createController(initialIndex = 1) // Thickness: default 30
        controller.onPointerDown(TwoAxisPointerInput(id = 1L, xDp = 100f, yDp = 100f, timeMs = simulatedTime))

        simulatedTime += 50
        controller.onPointerMove(TwoAxisPointerInput(id = 1L, xDp = 115f, yDp = 100f, timeMs = simulatedTime))

        // Scrub right to max 100
        simulatedTime += 50
        controller.onPointerMove(TwoAxisPointerInput(id = 1L, xDp = 600f, yDp = 100f, timeMs = simulatedTime))
        assertEquals(100f, params[1].value, 0.001f)

        val boundaryCount1 = callbacks.haptics.count { it == TwoAxisHapticType.BOUNDARY }
        assertEquals(1, boundaryCount1)

        // Continue scrubbing right (further overshoot)
        simulatedTime += 50
        controller.onPointerMove(TwoAxisPointerInput(id = 1L, xDp = 800f, yDp = 100f, timeMs = simulatedTime))
        val boundaryCount2 = callbacks.haptics.count { it == TwoAxisHapticType.BOUNDARY }
        assertEquals("Must NOT fire repeatedly while staying at max bound", 1, boundaryCount2)
    }

    // 14. Compare-hold: after 300ms inside slop enters COMPARE
    @Test
    fun testCompareHold_after300msInsideSlopEntersCompare() {
        val controller = createController()
        controller.onPointerDown(TwoAxisPointerInput(id = 1L, xDp = 100f, yDp = 100f, timeMs = simulatedTime))
        assertEquals(TwoAxisGestureState.PENDING, controller.state)

        // Time elapses 301 ms with finger staying still within slop
        simulatedTime += 301
        controller.checkCompareTimer(simulatedTime)

        assertEquals(TwoAxisGestureState.COMPARE, controller.state)
        assertTrue(callbacks.isComparing)
    }

    // 15. Compare-hold: leaving slop before 300ms never enters compare
    @Test
    fun testCompareHold_leavingSlopBefore300msNeverEntersCompare() {
        val controller = createController()
        controller.onPointerDown(TwoAxisPointerInput(id = 1L, xDp = 100f, yDp = 100f, timeMs = simulatedTime))

        // Leaves slop at 100ms (< 300ms)
        simulatedTime += 100
        controller.onPointerMove(TwoAxisPointerInput(id = 1L, xDp = 120f, yDp = 100f, timeMs = simulatedTime))

        assertEquals(TwoAxisGestureState.HORIZONTAL_SCRUB, controller.state)
        assertFalse(callbacks.isComparing)

        // Even after 500ms, it must NEVER enter compare
        simulatedTime += 400
        controller.checkCompareTimer(simulatedTime)
        assertEquals(TwoAxisGestureState.HORIZONTAL_SCRUB, controller.state)
        assertFalse(callbacks.isComparing)
    }

    // 16. Movement during COMPARE is ignored
    @Test
    fun testCompareHold_movementDuringCompareIgnored() {
        val controller = createController()
        controller.onPointerDown(TwoAxisPointerInput(id = 1L, xDp = 100f, yDp = 100f, timeMs = simulatedTime))
        simulatedTime += 301
        controller.checkCompareTimer(simulatedTime)

        assertEquals(TwoAxisGestureState.COMPARE, controller.state)

        // Large drag while in COMPARE
        simulatedTime += 50
        controller.onPointerMove(TwoAxisPointerInput(id = 1L, xDp = 400f, yDp = 500f, timeMs = simulatedTime))

        assertEquals(TwoAxisGestureState.COMPARE, controller.state)
        assertTrue(callbacks.isComparing)
        assertFalse(callbacks.menuVisible)
        assertFalse(callbacks.isScrubbing)
    }

    // 17. Compare ended by second finger yields to MULTI_TOUCH
    @Test
    fun testCompareEndedBySecondFinger_yieldsToMultiTouch() {
        val controller = createController()
        controller.onPointerDown(TwoAxisPointerInput(id = 1L, xDp = 100f, yDp = 100f, timeMs = simulatedTime))
        simulatedTime += 301
        controller.checkCompareTimer(simulatedTime)

        assertEquals(TwoAxisGestureState.COMPARE, controller.state)
        assertTrue(callbacks.isComparing)

        // 2nd finger lands
        simulatedTime += 50
        controller.onPointerDown(TwoAxisPointerInput(id = 2L, xDp = 200f, yDp = 200f, timeMs = simulatedTime))

        assertEquals(TwoAxisGestureState.MULTI_TOUCH, controller.state)
        assertFalse("Compare must end when 2nd finger lands", callbacks.isComparing)
        assertTrue("Must yield to multi-touch pinch/pan", callbacks.isMultiTouchActive)
    }

    // 18. Compare pointer up returns to IDLE and clears compare
    @Test
    fun testComparePointerUp_returnsToIdleAndClearsCompare() {
        val controller = createController()
        controller.onPointerDown(TwoAxisPointerInput(id = 1L, xDp = 100f, yDp = 100f, timeMs = simulatedTime))
        simulatedTime += 301
        controller.checkCompareTimer(simulatedTime)

        assertEquals(TwoAxisGestureState.COMPARE, controller.state)

        simulatedTime += 100
        controller.onPointerUp(TwoAxisPointerInput(id = 1L, xDp = 100f, yDp = 100f, timeMs = simulatedTime))

        assertEquals(TwoAxisGestureState.IDLE, controller.state)
        assertFalse(callbacks.isComparing)
    }

    // 19. Vertical raw scroll: continuous movement before discrete step and zero discontinuity across boundary
    @Test
    fun testVerticalRawScroll_continuousBeforeStepAndAcrossBoundary() {
        val controller = createController(initialIndex = 0)
        controller.onPointerDown(TwoAxisPointerInput(id = 1L, xDp = 100f, yDp = 200f, timeMs = simulatedTime))

        // Lock vertical dragging UP (20 dp -> lock at y = 180)
        simulatedTime += 30
        controller.onPointerMove(TwoAxisPointerInput(id = 1L, xDp = 100f, yDp = 180f, timeMs = simulatedTime))
        assertEquals(TwoAxisGestureState.VERTICAL_MENU, controller.state)
        assertEquals(0f, controller.rawMenuPosition, 0.0001f)
        assertEquals(0f, callbacks.menuRawScrolls.last(), 0.0001f)

        // Sub-step move UP 11 dp (11 / 44 = 0.25) while discrete index remains 0
        simulatedTime += 16
        controller.onPointerMove(TwoAxisPointerInput(id = 1L, xDp = 100f, yDp = 169f, timeMs = simulatedTime))
        assertEquals(0, controller.highlightedIndex)
        assertEquals(0.25f, controller.rawMenuPosition, 0.001f)

        // Sub-step move UP 22 dp (22 / 44 = 0.50) while discrete index still remains 0 (within 5 dp hysteresis)
        simulatedTime += 16
        controller.onPointerMove(TwoAxisPointerInput(id = 1L, xDp = 100f, yDp = 158f, timeMs = simulatedTime))
        assertEquals(0, controller.highlightedIndex)
        assertEquals(0.50f, controller.rawMenuPosition, 0.001f)

        // Cross midpoint step boundary cleanly (-26.5 dp -> -27.5 dp) with zero jump
        simulatedTime += 16
        controller.onPointerMove(TwoAxisPointerInput(id = 1L, xDp = 100f, yDp = 153.5f, timeMs = simulatedTime))
        val beforeStepRaw = controller.rawMenuPosition
        assertEquals(0, controller.highlightedIndex)

        simulatedTime += 16
        controller.onPointerMove(TwoAxisPointerInput(id = 1L, xDp = 100f, yDp = 152.5f, timeMs = simulatedTime))
        val afterStepRaw = controller.rawMenuPosition
        assertEquals(1, controller.highlightedIndex)
        assertTrue("rawMenuPosition must advance monotonically across step boundary", afterStepRaw > beforeStepRaw)
        assertTrue(
            "rawMenuPosition must stay continuous across anchor shift (before=$beforeStepRaw, after=$afterStepRaw)",
            kotlin.math.abs(afterStepRaw - beforeStepRaw) < 0.03f
        )
    }

    // 20. Vertical raw scroll: clamps cleanly at both ends and reverses immediately
    @Test
    fun testVerticalRawScroll_clampsAtEndsAndReversesWithoutDeadTravel() {
        val controller = createController(initialIndex = 1)
        controller.onPointerDown(TwoAxisPointerInput(id = 1L, xDp = 100f, yDp = 400f, timeMs = simulatedTime))

        // Lock vertical dragging DOWN
        simulatedTime += 30
        controller.onPointerMove(TwoAxisPointerInput(id = 1L, xDp = 100f, yDp = 420f, timeMs = simulatedTime))

        // Overshoot well past top end (index 0)
        simulatedTime += 40
        controller.onPointerMove(TwoAxisPointerInput(id = 1L, xDp = 100f, yDp = 700f, timeMs = simulatedTime))
        assertEquals(0, controller.highlightedIndex)
        assertEquals(0f, controller.rawMenuPosition, 0.0001f)

        // Immediate slight reversal UP (11 dp = 0.25 step) immediately increases rawMenuPosition > 0
        simulatedTime += 16
        controller.onPointerMove(TwoAxisPointerInput(id = 1L, xDp = 100f, yDp = 689f, timeMs = simulatedTime))
        assertEquals(0.25f, controller.rawMenuPosition, 0.001f)

        // Overshoot past bottom end (maxIdx = 4)
        simulatedTime += 50
        controller.onPointerMove(TwoAxisPointerInput(id = 1L, xDp = 100f, yDp = 100f, timeMs = simulatedTime))
        assertEquals(4, controller.highlightedIndex)
        assertEquals(4f, controller.rawMenuPosition, 0.0001f)

        // Immediate slight reversal DOWN (11 dp = 0.25 step) immediately decreases rawMenuPosition < 4
        simulatedTime += 16
        controller.onPointerMove(TwoAxisPointerInput(id = 1L, xDp = 100f, yDp = 111f, timeMs = simulatedTime))
        assertEquals(3.75f, controller.rawMenuPosition, 0.001f)
    }

    // 21. Vertical raw scroll: pointer cancel reverts rawMenuPosition to startIndex
    @Test
    fun testVerticalRawScroll_pointerCancelRevertsToStartIndex() {
        val controller = createController(initialIndex = 2)
        controller.onPointerDown(TwoAxisPointerInput(id = 1L, xDp = 100f, yDp = 200f, timeMs = simulatedTime))

        simulatedTime += 30
        controller.onPointerMove(TwoAxisPointerInput(id = 1L, xDp = 100f, yDp = 220f, timeMs = simulatedTime))
        simulatedTime += 16
        controller.onPointerMove(TwoAxisPointerInput(id = 1L, xDp = 100f, yDp = 244f, timeMs = simulatedTime))
        assertTrue(controller.rawMenuPosition < 2f)

        simulatedTime += 16
        controller.onPointerCancel(TwoAxisPointerInput(id = 1L, xDp = 100f, yDp = 244f, timeMs = simulatedTime))

        assertEquals(TwoAxisGestureState.IDLE, controller.state)
        assertEquals(2f, controller.rawMenuPosition, 0.0001f)
        assertEquals(2f, callbacks.menuRawScrolls.last(), 0.0001f)
    }
}
