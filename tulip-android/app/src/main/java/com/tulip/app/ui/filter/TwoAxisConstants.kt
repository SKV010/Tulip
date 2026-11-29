package com.tulip.app.ui.filter

/**
 * Tunable constants for the Snapseed-style 2-axis gesture controller.
 * All spatial coordinates and thresholds are defined in density-independent pixels (dp).
 * All timing thresholds are defined in milliseconds (ms).
 */
object TwoAxisConstants {
    /** Deadzone radius (dp) before locking an axis. */
    const val TOUCH_SLOP_DP: Float = 10f

    /** Bias favoring horizontal drag (1.20 = ~50.2 deg cone from horizontal). */
    const val VERTICAL_AXIS_BIAS: Float = 1.20f

    /** Vertical travel (dp) per item row in the parameter list. */
    const val MENU_STEP_HEIGHT_DP: Float = 44f

    /** Anti-flicker margin (dp) past the midpoint boundary around vertical items. */
    const val MENU_HYSTERESIS_DP: Float = 5f

    /** When true (Snapseed direction), dragging down moves selection UP the list (decreases index) and dragging up moves DOWN (increases index). */
    const val VERTICAL_SELECTION_INVERTED: Boolean = true

    /** Spring damping ratio for smooth menu transitions. */
    const val MENU_SPRING_DAMPING_RATIO: Float = 0.88f

    /** Spring stiffness for smooth menu transitions. */
    const val MENU_SPRING_STIFFNESS: Float = 480f

    /** Micro-fade duration (ms) when active label/value appears inside the stationary center bar. */
    const val MENU_HIGHLIGHT_FADE_MS: Int = 75

    /** Menu entrance duration (ms) for alpha and subtle scale fade-in. */
    const val MENU_ENTER_DURATION_MS: Int = 110

    /** Smooth dissolve duration (ms) for menu rows and highlight pill on release. */
    const val MENU_CONTENT_EXIT_DURATION_MS: Int = 200

    /** Smooth dissolve duration (ms) for the dark backdrop scrim on release (prevents bright flash). */
    const val MENU_SCRIM_EXIT_DURATION_MS: Int = 260

    /** Fraction of viewport width mapping to the full parameter range (max - min). */
    const val SWEEP_WIDTH_RATIO: Float = 0.80f

    /** Speed below which minimum precision gain applies (dp/s). */
    const val VELOCITY_LOW_DP_S: Float = 120f

    /** Speed above which maximum sweep gain applies (dp/s). */
    const val VELOCITY_HIGH_DP_S: Float = 600f

    /** Precision multiplier for slow micro-adjustments. */
    const val GAIN_MIN: Float = 0.45f

    /** Baseline linear sensitivity. */
    const val GAIN_DEFAULT: Float = 1.00f

    /** Acceleration multiplier for rapid sweeps. */
    const val GAIN_MAX: Float = 1.30f

    /** Grace window (ms) to rollback accidental scrub if a 2nd finger lands right after the 1st. */
    const val MULTI_TOUCH_GRACE_MS: Long = 80L

    /** Hold duration (ms) within touch slop to trigger COMPARE mode. */
    const val COMPARE_HOLD_MS: Long = 300L

    /** Crossfade duration (ms) when handing off from scrub proxy to full-quality render on release. */
    const val RELEASE_CROSSFADE_MS: Long = 135L

    /** Target maximum long-edge dimension (px) for the scrub preview proxy. */
    const val PREVIEW_PROXY_MAX_DIM: Int = 1024

    /** Damping ratio for preview zoom bounce-back and double-tap spring animations. */
    const val PREVIEW_SPRING_DAMPING_RATIO: Float = 0.88f

    /** Stiffness for preview zoom bounce-back and double-tap spring animations. */
    const val PREVIEW_SPRING_STIFFNESS: Float = 420f

    /** Friction multiplier for post-release preview pan inertia decay. */
    const val PREVIEW_FLING_FRICTION: Float = 2.8f

    /** Minimum release pan velocity (px/s) needed to trigger inertia decay. */
    const val PREVIEW_MIN_FLING_VEL_PX_S: Float = 140f

    /** Maximum rubber-band edge overdrag fraction relative to min(stageW, stageH). */
    const val PREVIEW_OVERDRAG_RATIO: Float = 0.12f

    /** Maximum hold duration (ms) for a single tap to participate in double-tap zoom. */
    const val DOUBLE_TAP_MAX_HOLD_MS: Long = 220L

    /** Maximum gap (ms) between consecutive taps to trigger double-tap zoom. */
    const val DOUBLE_TAP_MAX_GAP_MS: Long = 280L

    /** Maximum spatial distance (dp) between taps to qualify as double-tap. */
    const val DOUBLE_TAP_SLOP_DP: Float = 40f
}
