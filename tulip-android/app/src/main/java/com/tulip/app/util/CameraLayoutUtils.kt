package com.tulip.app.util

/**
 * Geometric bounds representing a rectangle fitted inside a container.
 */
data class FittedRect(
    val width: Float,
    val height: Float,
    val offsetX: Float,
    val offsetY: Float
) {
    val left: Float get() = offsetX
    val top: Float get() = offsetY
    val right: Float get() = offsetX + width
    val bottom: Float get() = offsetY + height
}

/**
 * Pure Kotlin utility for computing FIT_CENTER aspect ratio layouts for camera viewports.
 * Free of Android platform dependencies for deterministic JVM unit testing.
 */
object CameraLayoutUtils {
    /**
     * Standard portrait 3:4 aspect ratio (width / height = 0.75).
     */
    const val ASPECT_RATIO_PORTRAIT_3_4 = 3f / 4f

    /**
     * Calculates the fitted dimensions and centered offsets for a target aspect ratio
     * ([targetAspect], width / height) fitted inside a stage of dimensions ([stageWidth], [stageHeight]).
     *
     * In FIT_CENTER scaling:
     * - If the stage is taller than the target aspect ratio (common on modern tall smartphones),
     *   the content fills the full width and is centered vertically with letterboxing above and below.
     * - If the stage is wider than the target aspect ratio, the content fills the full height
     *   and is centered horizontally with pillarboxing on the sides.
     */
    fun calculateFitCenter(
        stageWidth: Float,
        stageHeight: Float,
        targetAspect: Float = ASPECT_RATIO_PORTRAIT_3_4
    ): FittedRect {
        if (stageWidth <= 0f || stageHeight <= 0f || targetAspect <= 0f) {
            return FittedRect(0f, 0f, 0f, 0f)
        }

        val stageAspect = stageWidth / stageHeight

        return if (stageAspect > targetAspect) {
            // Stage is wider than target aspect: fit to height, letterbox left & right
            val fittedHeight = stageHeight
            val fittedWidth = stageHeight * targetAspect
            val offsetX = (stageWidth - fittedWidth) / 2f
            FittedRect(
                width = fittedWidth,
                height = fittedHeight,
                offsetX = offsetX,
                offsetY = 0f
            )
        } else {
            // Stage is taller than target aspect: fit to width, letterbox top & bottom
            val fittedWidth = stageWidth
            val fittedHeight = stageWidth / targetAspect
            val offsetY = (stageHeight - fittedHeight) / 2f
            FittedRect(
                width = fittedWidth,
                height = fittedHeight,
                offsetX = 0f,
                offsetY = offsetY
            )
        }
    }
}
