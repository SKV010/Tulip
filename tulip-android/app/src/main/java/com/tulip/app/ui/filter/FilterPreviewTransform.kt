package com.tulip.app.ui.filter

import androidx.compose.ui.geometry.Offset
import com.tulip.app.util.LayerTransformRouter
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Viewport and base ContentScale.Fit dimensions (in pixels) for FilterScreen preview navigation.
 */
data class PreviewViewport(
    val stageWidth: Float = 0f,
    val stageHeight: Float = 0f,
    val baseWidth: Float = 0f,
    val baseHeight: Float = 0f
) {
    val isValid: Boolean
        get() = stageWidth > 0f && stageHeight > 0f && baseWidth > 0f && baseHeight > 0f

    val stageCenter: Offset
        get() = Offset(stageWidth * 0.5f, stageHeight * 0.5f)

    val maxOvershootPx: Float
        get() = min(stageWidth, stageHeight) * TwoAxisConstants.PREVIEW_OVERDRAG_RATIO
}

/**
 * Immutable transform snapshot for FilterScreen preview zoom & pan.
 */
data class PreviewTransformState(
    val scale: Float = LayerTransformRouter.ScaleLimits.MIN_FILTER_PREVIEW_SCALE,
    val offset: Offset = Offset.Zero
)

/**
 * Pure-Kotlin transform & bounds math engine for FilterScreen preview navigation.
 *
 * Implements:
 * - Focal-centroid pinch zooming with effectiveZoom compensation so pixels under the pinch
 *   centroid remain stationary even as scale approaches limits.
 * - Stage-contained panning bounds based on rendered image extent vs. stage size.
 * - Progressive rubber-band resistance for under-zoom (< 1.0x), over-zoom (> 8.0x), and
 *   over-pan past stage edges, with immediate 1:1 inward recovery.
 * - Anchored double-tap target computation.
 */
object FilterPreviewTransform {

    private const val RUBBER_RESISTANCE_FACTOR = 0.35f
    private const val SCALE_SNAP_EPSILON = 0.002f

    fun computeMaxOffset(scale: Float, viewport: PreviewViewport): Offset {
        if (!viewport.isValid || scale <= 0f) return Offset.Zero
        val maxX = max(0f, (viewport.baseWidth * scale - viewport.stageWidth) * 0.5f)
        val maxY = max(0f, (viewport.baseHeight * scale - viewport.stageHeight) * 0.5f)
        return Offset(maxX, maxY)
    }

    fun clampOffset(offset: Offset, scale: Float, viewport: PreviewViewport): Offset {
        val maxOff = computeMaxOffset(scale, viewport)
        return Offset(
            x = offset.x.coerceIn(-maxOff.x, maxOff.x),
            y = offset.y.coerceIn(-maxOff.y, maxOff.y)
        )
    }

    fun clampSettledState(
        state: PreviewTransformState,
        viewport: PreviewViewport
    ): PreviewTransformState {
        val minScale = LayerTransformRouter.ScaleLimits.MIN_FILTER_PREVIEW_SCALE
        val maxScale = LayerTransformRouter.ScaleLimits.MAX_FILTER_PREVIEW_SCALE
        val clampedRaw = state.scale.coerceIn(minScale, maxScale)
        val finalScale = if (abs(clampedRaw - minScale) < SCALE_SNAP_EPSILON) minScale else clampedRaw
        val finalOffset = if (finalScale <= minScale) {
            Offset.Zero
        } else {
            clampOffset(state.offset, finalScale, viewport)
        }
        return PreviewTransformState(scale = finalScale, offset = finalOffset)
    }

    fun applyGestureStep(
        current: PreviewTransformState,
        zoomChange: Float,
        panChange: Offset,
        centroidFromStageCenter: Offset,
        viewport: PreviewViewport
    ): PreviewTransformState {
        if (!viewport.isValid || zoomChange <= 0f || zoomChange.isNaN()) return current

        val oldScale = current.scale.coerceAtLeast(0.01f)
        val nextScale = computeRubberScale(oldScale, zoomChange)
        val effectiveZoom = nextScale / oldScale

        // Exact focal-centroid transform preserving point beneath prevCentroid
        val targetOffset = Offset(
            x = current.offset.x + panChange.x +
                (current.offset.x - centroidFromStageCenter.x) * (effectiveZoom - 1f),
            y = current.offset.y + panChange.y +
                (current.offset.y - centroidFromStageCenter.y) * (effectiveZoom - 1f)
        )

        val maxOff = computeMaxOffset(nextScale, viewport)
        val maxOvershoot = viewport.maxOvershootPx

        val nextOffsetX = applyAxisElasticDelta(
            current = current.offset.x,
            delta = targetOffset.x - current.offset.x,
            maxBound = maxOff.x,
            maxOvershoot = maxOvershoot
        )
        val nextOffsetY = applyAxisElasticDelta(
            current = current.offset.y,
            delta = targetOffset.y - current.offset.y,
            maxBound = maxOff.y,
            maxOvershoot = maxOvershoot
        )

        return PreviewTransformState(
            scale = nextScale,
            offset = Offset(nextOffsetX, nextOffsetY)
        )
    }

    fun computeDoubleTapTarget(
        current: PreviewTransformState,
        tapPositionInStage: Offset,
        viewport: PreviewViewport
    ): PreviewTransformState {
        val minScale = LayerTransformRouter.ScaleLimits.MIN_FILTER_PREVIEW_SCALE
        if (!viewport.isValid) {
            return PreviewTransformState(minScale, Offset.Zero)
        }
        if (current.scale > minScale + 0.05f) {
            return PreviewTransformState(minScale, Offset.Zero)
        }

        val targetScale = LayerTransformRouter.ScaleLimits.DOUBLE_TAP_FILTER_PREVIEW_SCALE
        val tapFromCenter = tapPositionInStage - viewport.stageCenter
        val oldScale = current.scale.coerceAtLeast(0.5f)
        val effectiveZoom = targetScale / oldScale
        val rawOffset = current.offset + (current.offset - tapFromCenter) * (effectiveZoom - 1f)
        return PreviewTransformState(
            scale = targetScale,
            offset = clampOffset(rawOffset, targetScale, viewport)
        )
    }

    private fun computeRubberScale(oldScale: Float, zoomChange: Float): Float {
        val minSettled = LayerTransformRouter.ScaleLimits.MIN_FILTER_PREVIEW_SCALE
        val maxSettled = LayerTransformRouter.ScaleLimits.MAX_FILTER_PREVIEW_SCALE
        val minRubber = LayerTransformRouter.ScaleLimits.MIN_FILTER_RUBBER_SCALE
        val maxRubber = LayerTransformRouter.ScaleLimits.MAX_FILTER_RUBBER_SCALE

        val dampedRatio = when {
            oldScale < minSettled && zoomChange < 1f -> {
                val room = ((oldScale - minRubber) / (minSettled - minRubber)).coerceIn(0f, 1f)
                1f - (1f - zoomChange) * (RUBBER_RESISTANCE_FACTOR * room)
            }
            oldScale > maxSettled && zoomChange > 1f -> {
                val room = ((maxRubber - oldScale) / (maxRubber - maxSettled)).coerceIn(0f, 1f)
                1f + (zoomChange - 1f) * (RUBBER_RESISTANCE_FACTOR * room)
            }
            else -> zoomChange
        }

        var next = oldScale * dampedRatio
        // Attenuate overshoot if a single frame crossed settled min/max boundary
        if (oldScale >= minSettled && next < minSettled) {
            next = minSettled - (minSettled - next) * RUBBER_RESISTANCE_FACTOR
        } else if (oldScale <= maxSettled && next > maxSettled) {
            next = maxSettled + (next - maxSettled) * RUBBER_RESISTANCE_FACTOR
        }
        return next.coerceIn(minRubber, maxRubber)
    }

    private fun applyAxisElasticDelta(
        current: Float,
        delta: Float,
        maxBound: Float,
        maxOvershoot: Float
    ): Float {
        val rawNext = current + delta
        if (maxOvershoot <= 0f) {
            return rawNext.coerceIn(-maxBound, maxBound)
        }

        val soft = when {
            rawNext > maxBound -> {
                if (delta > 0f && current >= maxBound) {
                    val excess = (current - maxBound).coerceAtLeast(0f)
                    val resistance = RUBBER_RESISTANCE_FACTOR * (1f - (excess / maxOvershoot).coerceIn(0f, 1f))
                    current + delta * resistance
                } else if (delta > 0f) {
                    val insidePart = (maxBound - current).coerceAtLeast(0f)
                    val outsidePart = delta - insidePart
                    maxBound + outsidePart * RUBBER_RESISTANCE_FACTOR
                } else {
                    rawNext
                }
            }
            rawNext < -maxBound -> {
                if (delta < 0f && current <= -maxBound) {
                    val excess = (-maxBound - current).coerceAtLeast(0f)
                    val resistance = RUBBER_RESISTANCE_FACTOR * (1f - (excess / maxOvershoot).coerceIn(0f, 1f))
                    current + delta * resistance
                } else if (delta < 0f) {
                    val insidePart = (-maxBound - current).coerceAtMost(0f)
                    val outsidePart = delta - insidePart
                    -maxBound + outsidePart * RUBBER_RESISTANCE_FACTOR
                } else {
                    rawNext
                }
            }
            else -> rawNext
        }

        val hardLimit = maxBound + maxOvershoot
        return soft.coerceIn(-hardLimit, hardLimit)
    }
}
