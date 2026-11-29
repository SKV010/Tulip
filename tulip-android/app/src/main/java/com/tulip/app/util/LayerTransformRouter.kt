package com.tulip.app.util

import androidx.compose.ui.geometry.Offset
import com.tulip.app.data.model.EditorTransforms
import com.tulip.app.data.model.GestureTarget
import com.tulip.app.data.model.MoveTarget
import com.tulip.app.data.model.Transform2D
import com.tulip.app.ui.components.BottomTab

/**
 * Pure Kotlin routing and mathematical engine for canvas transformations.
 * Handles layer dispatching, team composition, rotation locking, scale limits,
 * and dynamic scale-dependent panning bounds.
 */
object LayerTransformRouter {

    object ScaleLimits {
        const val MIN_TEAM_SCALE = 0.2f
        const val MAX_TEAM_SCALE = 40.0f

        const val MIN_IMAGE_SCALE = 0.1f
        const val MAX_IMAGE_SCALE = 80.0f

        const val MIN_CAMERA_SCALE = 0.4f
        const val MAX_CAMERA_SCALE = 20.0f

        const val MIN_GRID_SCALE = 0.4f
        const val MAX_GRID_SCALE = 40.0f

        const val MIN_FILTER_PREVIEW_SCALE = 1.0f
        const val MAX_FILTER_PREVIEW_SCALE = 8.0f
        const val MIN_FILTER_RUBBER_SCALE = 0.78f
        const val MAX_FILTER_RUBBER_SCALE = 10.0f
        const val DOUBLE_TAP_FILTER_PREVIEW_SCALE = 2.5f
    }

    object PanningBounds {
        const val DEFAULT_STAGE_WIDTH = 1080f
        const val DEFAULT_STAGE_HEIGHT = 2000f
        const val MIN_GRAB_MARGIN_PX = 48f
        const val MIN_VISIBLE_FRACTION = 0.25f

        /**
         * Calculates the maximum allowed offset from stage center for a layer of given [scale]
         * on a stage with dimension [stageDimension].
         *
         * Rule: The layer's edge may reach up to the stage edge minus a minimum grab margin.
         * Scaled half-extent: R = scale * (stageDimension / 2).
         * Stage half-extent: stageDimension / 2.
         * Grab margin: delta = min(48px, 25% of scaled dimension).
         * MaxOffset = R + (stageDimension / 2) - delta.
         *
         * At high zoom (e.g. 20x, 40x), this ensures that every point and edge of the layer can be
         * brought into view anywhere across the stage. At low zoom (e.g. 0.05x), this guarantees
         * that at least a minimum visible portion (min(48px, 25% of layer width)) remains on stage
         * so the layer can never be lost off screen.
         */
        fun calculateMaxOffset(
            scale: Float,
            stageDimension: Float
        ): Float {
            val safeDim = if (stageDimension > 0f) stageDimension else DEFAULT_STAGE_WIDTH
            val scaledHalf = scale * (safeDim / 2f)
            val stageHalf = safeDim / 2f
            val minVisible = minOf(MIN_GRAB_MARGIN_PX, MIN_VISIBLE_FRACTION * scale * safeDim)
            return maxOf(0f, scaledHalf + stageHalf - minVisible)
        }

        /**
         * Clamps an offset to remain within dynamic panning limits for [scale] and stage dimensions.
         */
        fun clampOffset(
            offset: Offset,
            scale: Float,
            stageWidth: Float = DEFAULT_STAGE_WIDTH,
            stageHeight: Float = DEFAULT_STAGE_HEIGHT
        ): Offset {
            val maxX = calculateMaxOffset(scale, stageWidth)
            val maxY = calculateMaxOffset(scale, stageHeight)
            return Offset(
                x = offset.x.coerceIn(-maxX, maxX),
                y = offset.y.coerceIn(-maxY, maxY)
            )
        }
    }

    /**
     * Resolves the target for touch gestures based on active bottom tab and move target.
     * Outside MOVE mode (activeBottomTab != BottomTab.MOVE), always routes to TEAM.
     * Inside MOVE mode (activeBottomTab == BottomTab.MOVE), routes to the chosen layer.
     */
    fun resolveGestureTarget(
        activeBottomTab: BottomTab?,
        activeMoveTarget: MoveTarget
    ): GestureTarget {
        return if (activeBottomTab == BottomTab.MOVE) {
            when (activeMoveTarget) {
                MoveTarget.IMAGE -> GestureTarget.IMAGE
                MoveTarget.CAMERA -> GestureTarget.CAMERA
                MoveTarget.GRID -> GestureTarget.GRID
            }
        } else {
            GestureTarget.TEAM
        }
    }

    /**
     * Applies a gesture (pan, zoom, rotation around centroid) to a specific target transform.
     * Enforces rotation locks (CAMERA and TEAM never rotate).
     * Clamps scale within target-specific limits.
     * Clamps offset dynamically based on scale and stage dimensions.
     */
    fun applyTransform(
        current: Transform2D,
        target: GestureTarget,
        pan: Offset,
        zoom: Float,
        rotation: Float,
        centroid: Offset = Offset.Zero,
        stageWidth: Float = PanningBounds.DEFAULT_STAGE_WIDTH,
        stageHeight: Float = PanningBounds.DEFAULT_STAGE_HEIGHT
    ): Transform2D {
        val (minScale, maxScale) = when (target) {
            GestureTarget.TEAM -> ScaleLimits.MIN_TEAM_SCALE to ScaleLimits.MAX_TEAM_SCALE
            GestureTarget.IMAGE -> ScaleLimits.MIN_IMAGE_SCALE to ScaleLimits.MAX_IMAGE_SCALE
            GestureTarget.CAMERA -> ScaleLimits.MIN_CAMERA_SCALE to ScaleLimits.MAX_CAMERA_SCALE
            GestureTarget.GRID -> ScaleLimits.MIN_GRID_SCALE to ScaleLimits.MAX_GRID_SCALE
        }

        val newScale = (current.scale * zoom).coerceIn(minScale, maxScale)
        val effectiveZoom = if (current.scale > 0f) newScale / current.scale else 1f

        // CAMERA layer never rotates. TEAM outside MOVE never rotates.
        val allowsRotation = target == GestureTarget.IMAGE || target == GestureTarget.GRID
        val newRotation = if (allowsRotation) {
            val raw = (current.rotationDegrees + rotation) % 360f
            if (raw < 0f) raw + 360f else raw
        } else {
            0f
        }

        // Anchor scale around centroid:
        // newOffset = current.offset + pan + (current.offset - centroid) * (effectiveZoom - 1f)
        val newOffset = current.offset + pan + (current.offset - centroid) * (effectiveZoom - 1f)
        val clampedOffset = PanningBounds.clampOffset(
            offset = newOffset,
            scale = newScale,
            stageWidth = stageWidth,
            stageHeight = stageHeight
        )

        return Transform2D(
            scale = newScale,
            rotationDegrees = newRotation,
            offset = clampedOffset
        )
    }

    /**
     * Routes incoming gesture to the appropriate layer and returns the target modified and updated transforms.
     * Enforces limits on the composed position when parent team and child layer interact.
     */
    fun routeGestureTransform(
        currentTransforms: EditorTransforms,
        activeBottomTab: BottomTab?,
        activeMoveTarget: MoveTarget,
        pan: Offset,
        zoom: Float,
        rotation: Float,
        centroid: Offset = Offset.Zero,
        stageWidth: Float = PanningBounds.DEFAULT_STAGE_WIDTH,
        stageHeight: Float = PanningBounds.DEFAULT_STAGE_HEIGHT
    ): Pair<GestureTarget, EditorTransforms> {
        val target = resolveGestureTarget(activeBottomTab, activeMoveTarget)
        val current = currentTransforms.getTransform(target)
        val updated = applyTransform(
            current = current,
            target = target,
            pan = pan,
            zoom = zoom,
            rotation = rotation,
            centroid = centroid,
            stageWidth = stageWidth,
            stageHeight = stageHeight
        )

        val updatedTransforms = currentTransforms.withTransform(target, updated)

        // Ensure composed position of child layers under team stays within bounds
        val finalTeam = updatedTransforms.team
        val finalImage = updatedTransforms.image
        val composedScale = finalTeam.scale * finalImage.scale
        val composedOffset = Offset(
            x = finalTeam.offset.x + finalTeam.scale * finalImage.offset.x,
            y = finalTeam.offset.y + finalTeam.scale * finalImage.offset.y
        )
        val clampedComposed = PanningBounds.clampOffset(composedOffset, composedScale, stageWidth, stageHeight)
        val delta = clampedComposed - composedOffset

        val constrainedTransforms = if (delta == Offset.Zero) {
            updatedTransforms
        } else if (target == GestureTarget.TEAM) {
            updatedTransforms.copy(
                team = finalTeam.copy(offset = finalTeam.offset + delta)
            )
        } else {
            val adjustedImageOffset = if (finalTeam.scale > 0f) {
                finalImage.offset + delta / finalTeam.scale
            } else {
                finalImage.offset
            }
            updatedTransforms.copy(
                image = finalImage.copy(offset = adjustedImageOffset)
            )
        }

        return target to constrainedTransforms
    }

    /**
     * Composes a parent (team) transform on top of a child (layer) transform.
     * final = parent applied on top of child.
     */
    fun composeTransforms(parent: Transform2D, child: Transform2D): Transform2D {
        val finalScale = parent.scale * child.scale
        val finalRotation = (parent.rotationDegrees + child.rotationDegrees) % 360f
        val finalOffset = Offset(
            x = parent.offset.x + parent.scale * child.offset.x,
            y = parent.offset.y + parent.scale * child.offset.y
        )
        return Transform2D(
            scale = finalScale,
            rotationDegrees = if (finalRotation < 0f) finalRotation + 360f else finalRotation,
            offset = finalOffset
        )
    }
}
