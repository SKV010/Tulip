package com.tulip.app.data.model

/**
 * Immutable container holding the 2D affine transforms for the composite team
 * and each individual layer (reference image, camera preview, grid).
 */
data class EditorTransforms(
    val team: Transform2D = Transform2D(),
    val image: Transform2D = Transform2D(),
    val camera: Transform2D = Transform2D(),
    val grid: Transform2D = Transform2D()
) {
    fun getTransform(target: GestureTarget): Transform2D = when (target) {
        GestureTarget.TEAM -> team
        GestureTarget.IMAGE -> image
        GestureTarget.CAMERA -> camera
        GestureTarget.GRID -> grid
    }

    fun withTransform(target: GestureTarget, transform: Transform2D): EditorTransforms = when (target) {
        GestureTarget.TEAM -> copy(team = transform)
        GestureTarget.IMAGE -> copy(image = transform)
        GestureTarget.CAMERA -> copy(camera = transform)
        GestureTarget.GRID -> copy(grid = transform)
    }
}
