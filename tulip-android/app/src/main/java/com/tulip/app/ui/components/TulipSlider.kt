package com.tulip.app.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitHorizontalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tulip.app.data.repository.TulipSettingsRepository
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Pure Kotlin math helpers for [TulipSlider], decoupled for JVM unit testing.
 */
object TulipSliderMath {

    fun valueToFraction(value: Float, valueRange: ClosedFloatingPointRange<Float>): Float {
        val span = valueRange.endInclusive - valueRange.start
        if (span <= 0f) return 0f
        return ((value - valueRange.start) / span).coerceIn(0f, 1f)
    }

    fun fractionToValue(fraction: Float, valueRange: ClosedFloatingPointRange<Float>): Float {
        val span = valueRange.endInclusive - valueRange.start
        if (span <= 0f) return valueRange.start
        return (valueRange.start + fraction.coerceIn(0f, 1f) * span)
            .coerceIn(valueRange.start, valueRange.endInclusive)
    }

    /**
     * Returns normalized `[startFraction, endFraction]` for the active track segment.
     * Standard sliders fill from `0f..fraction`; bipolar sliders fill from `0` center to `fraction`.
     */
    fun activeTrackBounds(
        fraction: Float,
        valueRange: ClosedFloatingPointRange<Float>,
        bipolar: Boolean
    ): Pair<Float, Float> {
        val f = fraction.coerceIn(0f, 1f)
        if (!bipolar) return 0f to f
        val center = valueToFraction(0f, valueRange)
        return min(center, f) to max(center, f)
    }

    fun shouldTriggerSnapHaptic(
        prevValue: Float,
        newValue: Float,
        defaultValue: Float,
        valueRange: ClosedFloatingPointRange<Float>
    ): Boolean {
        val span = valueRange.endInclusive - valueRange.start
        if (span <= 0f) return false
        val eps = span * 0.008f
        val crossedDefault = (prevValue < defaultValue && newValue >= defaultValue) ||
            (prevValue > defaultValue && newValue <= defaultValue) ||
            (abs(prevValue - defaultValue) > eps && abs(newValue - defaultValue) <= eps)
        val hitMin = prevValue > valueRange.start + eps && newValue <= valueRange.start + eps
        val hitMax = prevValue < valueRange.endInclusive - eps && newValue >= valueRange.endInclusive - eps
        return crossedDefault || hitMin || hitMax
    }

    /**
     * Vertical-distance precision multiplier:
     * - `dy <= 48.dp`: `1.0x` normal speed
     * - `48.dp < dy <= 110.dp`: `0.5x` precision speed
     * - `dy > 110.dp`: `0.2x` ultra-fine precision speed
     */
    fun precisionMultiplier(dyDp: Float): Float = when {
        dyDp <= 48f -> 1.0f
        dyDp <= 110f -> 0.5f
        else -> 0.2f
    }

    /**
     * Applies a relative horizontal drag delta to [currentValue] without snapping to the touch X.
     */
    fun applyRelativeDrag(
        currentValue: Float,
        deltaXPx: Float,
        trackWidthPx: Float,
        dyDp: Float,
        valueRange: ClosedFloatingPointRange<Float>
    ): Float {
        val span = valueRange.endInclusive - valueRange.start
        if (trackWidthPx <= 0f || span <= 0f) {
            return currentValue.coerceIn(valueRange.start, valueRange.endInclusive)
        }
        val currentFraction = valueToFraction(currentValue, valueRange)
        val deltaFraction = (deltaXPx / trackWidthPx) * precisionMultiplier(dyDp)
        val nextFraction = (currentFraction + deltaFraction).coerceIn(0f, 1f)
        return fractionToValue(nextFraction, valueRange)
    }
}

/**
 * Shared alpha animation for sibling UI isolation while dragging a [TulipSlider]:
 * fades out in 120ms when hidden, fades back in over 150ms on release.
 */
@Composable
fun rememberIsolationAlpha(visible: Boolean, label: String = "IsolationAlpha"): Float {
    val alpha by animateFloatAsState(
        targetValue = if (visible) 1f else 0f,
        animationSpec = tween(durationMillis = if (visible) 150 else 120),
        label = label
    )
    return alpha
}

/**
 * Minimal, Lightroom-style precision slider:
 * - `2.dp` hairline track (fills from left, or from center `0` when [bipolar] = true)
 * - `18.dp` hollow circle thumb at rest; `20.dp` filled ring with `4.dp` center dot while dragging
 * - Relative horizontal drag (never jumps on touch-down) with vertical-distance fine precision scrubbing
 * - `48.dp` vertical touch target with `systemGestureExclusion()`
 * - Double-tap resets to [defaultValue]
 */
@Composable
fun TulipSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    valueRange: ClosedFloatingPointRange<Float> = 0f..1f,
    defaultValue: Float = valueRange.start,
    bipolar: Boolean = false,
    enabled: Boolean = true,
    onDragStateChanged: (Boolean) -> Unit = {}
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val settingsRepo = remember(context) { TulipSettingsRepository.getInstance(context) }
    val settings by settingsRepo.settings.collectAsState()

    var isDragging by remember { mutableStateOf(false) }
    var widthPx by remember { mutableFloatStateOf(0f) }
    var heightPx by remember { mutableFloatStateOf(0f) }

    val latestValue by rememberUpdatedState(value)
    val latestOnValueChange by rememberUpdatedState(onValueChange)
    val latestOnDragChanged by rememberUpdatedState(onDragStateChanged)
    val latestHapticsEnabled by rememberUpdatedState(settings.hapticFeedbackEnabled)

    val density = LocalDensity.current
    val thumbRadiusMaxPx = with(density) { 10.dp.toPx() }
    val thumbDiameter by animateDpAsState(
        targetValue = if (isDragging) 20.dp else 18.dp,
        animationSpec = tween(durationMillis = 120),
        label = "TulipSliderThumbSize"
    )
    val dragDotAlpha by animateFloatAsState(
        targetValue = if (isDragging) 1f else 0f,
        animationSpec = tween(durationMillis = 120),
        label = "TulipSliderDotAlpha"
    )

    val inactiveTrackColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.25f)
    val activeTrackColor = MaterialTheme.colorScheme.primary
    val surfaceColor = MaterialTheme.colorScheme.surface
    val thumbStrokeColor = MaterialTheme.colorScheme.primary

    fun emitValue(prev: Float, next: Float, checkSnap: Boolean) {
        if (checkSnap && latestHapticsEnabled &&
            TulipSliderMath.shouldTriggerSnapHaptic(prev, next, defaultValue, valueRange)
        ) {
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        }
        latestOnValueChange(next)
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(48.dp)
            .alpha(if (enabled) 1f else 0.4f)
            .systemGestureExclusion()
            .onSizeChanged {
                widthPx = it.width.toFloat()
                heightPx = it.height.toFloat()
            }
            .pointerInput(valueRange, defaultValue, enabled) {
                if (!enabled) return@pointerInput
                detectTapGestures(
                    onDoubleTap = {
                        val resetVal = defaultValue.coerceIn(valueRange.start, valueRange.endInclusive)
                        if (latestHapticsEnabled) {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        }
                        latestOnValueChange(resetVal)
                    }
                )
            }
            .pointerInput(valueRange, defaultValue, enabled) {
                if (!enabled) return@pointerInput
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    var initialSlopDeltaX = 0f
                    val dragStart = awaitHorizontalTouchSlopOrCancellation(down.id) { change, overSlop ->
                        change.consume()
                        initialSlopDeltaX = overSlop
                    } ?: return@awaitEachGesture

                    isDragging = true
                    latestOnDragChanged(true)
                    var workingValue = latestValue
                    val trackWidth = (widthPx - thumbRadiusMaxPx * 2f).coerceAtLeast(1f)
                    val trackCenterY = heightPx * 0.5f

                    try {
                        if (initialSlopDeltaX != 0f) {
                            val dyDp = abs(dragStart.position.y - trackCenterY) / density.density
                            val next = TulipSliderMath.applyRelativeDrag(
                                currentValue = workingValue,
                                deltaXPx = initialSlopDeltaX,
                                trackWidthPx = trackWidth,
                                dyDp = dyDp,
                                valueRange = valueRange
                            )
                            emitValue(workingValue, next, checkSnap = true)
                            workingValue = next
                        }

                        horizontalDrag(dragStart.id) { change ->
                            val deltaX = change.positionChange().x
                            change.consume()
                            if (deltaX != 0f) {
                                val dyDp = abs(change.position.y - trackCenterY) / density.density
                                val next = TulipSliderMath.applyRelativeDrag(
                                    currentValue = workingValue,
                                    deltaXPx = deltaX,
                                    trackWidthPx = trackWidth,
                                    dyDp = dyDp,
                                    valueRange = valueRange
                                )
                                emitValue(workingValue, next, checkSnap = true)
                                workingValue = next
                            }
                        }
                    } finally {
                        isDragging = false
                        latestOnDragChanged(false)
                    }
                }
            },
        contentAlignment = Alignment.Center
    ) {
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
        ) {
            val cy = size.height * 0.5f
            val leftX = thumbRadiusMaxPx
            val rightX = (size.width - thumbRadiusMaxPx).coerceAtLeast(leftX + 1f)
            val trackWidth = rightX - leftX
            val trackStrokePx = 2.dp.toPx()

            // Hairline inactive track
            drawLine(
                color = inactiveTrackColor,
                start = Offset(leftX, cy),
                end = Offset(rightX, cy),
                strokeWidth = trackStrokePx,
                cap = StrokeCap.Round
            )

            // Center 0 tick for bipolar sliders
            if (bipolar) {
                val centerFrac = TulipSliderMath.valueToFraction(0f, valueRange)
                val centerX = leftX + centerFrac * trackWidth
                drawLine(
                    color = inactiveTrackColor,
                    start = Offset(centerX, cy - 3.dp.toPx()),
                    end = Offset(centerX, cy + 3.dp.toPx()),
                    strokeWidth = 1.5.dp.toPx(),
                    cap = StrokeCap.Round
                )
            }

            // Active track segment
            val fraction = TulipSliderMath.valueToFraction(value, valueRange)
            val (startFrac, endFrac) = TulipSliderMath.activeTrackBounds(fraction, valueRange, bipolar)
            val activeStartX = leftX + startFrac * trackWidth
            val activeEndX = leftX + endFrac * trackWidth
            if (activeEndX > activeStartX) {
                drawLine(
                    color = activeTrackColor,
                    start = Offset(activeStartX, cy),
                    end = Offset(activeEndX, cy),
                    strokeWidth = trackStrokePx,
                    cap = StrokeCap.Round
                )
            }

            // Precision thumb
            val thumbX = leftX + fraction * trackWidth
            val thumbRadiusPx = (thumbDiameter / 2f).toPx()
            val strokePx = 2.dp.toPx()

            if (dragDotAlpha > 0.01f) {
                drawCircle(
                    color = thumbStrokeColor.copy(alpha = dragDotAlpha),
                    radius = thumbRadiusPx,
                    center = Offset(thumbX, cy)
                )
                drawCircle(
                    color = surfaceColor.copy(alpha = dragDotAlpha),
                    radius = 2.dp.toPx(), // 4.dp center dot
                    center = Offset(thumbX, cy)
                )
            }
            if (dragDotAlpha < 0.99f) {
                val restAlpha = 1f - dragDotAlpha
                drawCircle(
                    color = surfaceColor.copy(alpha = restAlpha),
                    radius = thumbRadiusPx,
                    center = Offset(thumbX, cy)
                )
                drawCircle(
                    color = thumbStrokeColor.copy(alpha = restAlpha),
                    radius = thumbRadiusPx - strokePx * 0.5f,
                    center = Offset(thumbX, cy),
                    style = Stroke(width = strokePx)
                )
            }
        }
    }
}

/**
 * Compact floating readout pill shown near the top of the canvas while actively dragging a [TulipSlider].
 */
@Composable
fun TulipFloatingValuePill(
    label: String,
    valueText: String,
    visible: Boolean,
    modifier: Modifier = Modifier
) {
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(tween(120)) + slideInVertically(tween(140)) { -it / 3 },
        exit = fadeOut(tween(150)) + slideOutVertically(tween(140)) { -it / 3 },
        modifier = modifier
    ) {
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(999.dp))
                .background(MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.88f))
                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(999.dp))
                .padding(horizontal = 14.dp, vertical = 6.dp)
        ) {
            Text(
                text = "$label: $valueText",
                color = MaterialTheme.colorScheme.onSurface,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold
            )
        }
    }
}
