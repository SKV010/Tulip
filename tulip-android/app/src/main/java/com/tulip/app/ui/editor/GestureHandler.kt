package com.tulip.app.ui.editor

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculateCentroidSize
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateRotation
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import kotlin.math.PI
import kotlin.math.abs

/**
 * Custom transform gesture detector that emits explicit onGestureStart and onGestureEnd callbacks.
 * Supports 1-finger drag (pan) and multi-finger pinch-to-zoom and twist-to-rotate.
 * Emits the gesture centroid relative to the center of the composable.
 */
suspend fun PointerInputScope.detectTransformGesturesWithLifecycle(
    panZoomLock: Boolean = false,
    onGestureStart: () -> Unit,
    onGesture: (pan: Offset, zoom: Float, rotation: Float, centroid: Offset) -> Unit,
    onGestureEnd: () -> Unit
) {
    awaitEachGesture {
        var rotation = 0f
        var zoom = 1f
        var pan = Offset.Zero
        var pastTouchSlop = false
        val touchSlop = viewConfiguration.touchSlop
        var isStarted = false

        awaitFirstDown(requireUnconsumed = false)

        do {
            val event = awaitPointerEvent()
            val canceled = event.changes.any { it.isConsumed }
            if (!canceled) {
                val zoomChange = event.calculateZoom()
                val rotationChange = event.calculateRotation()
                val panChange = event.calculatePan()
                val centroid = event.calculateCentroid(useCurrent = false)

                if (!pastTouchSlop) {
                    zoom *= zoomChange
                    rotation += rotationChange
                    pan += panChange

                    val centroidSize = event.calculateCentroidSize(useCurrent = false)
                    val zoomMotion = abs(1f - zoom) * centroidSize
                    val rotationMotion = abs(rotation * PI.toFloat() * centroidSize / 180f)
                    val panMotion = pan.getDistance()

                    if (zoomMotion > touchSlop ||
                        rotationMotion > touchSlop ||
                        panMotion > touchSlop
                    ) {
                        pastTouchSlop = true
                        if (!isStarted) {
                            isStarted = true
                            onGestureStart()
                        }
                    }
                }

                if (pastTouchSlop) {
                    val effectiveRotation = if (panZoomLock) 0f else rotationChange
                    if (effectiveRotation != 0f ||
                        zoomChange != 1f ||
                        panChange != Offset.Zero
                    ) {
                        val relativeCentroid = if (size.width > 0 && size.height > 0) {
                            centroid - Offset(size.width / 2f, size.height / 2f)
                        } else {
                            Offset.Zero
                        }
                        onGesture(panChange, zoomChange, effectiveRotation, relativeCentroid)
                    }
                    event.changes.forEach {
                        if (it.positionChanged()) {
                            it.consume()
                        }
                    }
                }
            }
        } while (!canceled && event.changes.any { it.pressed })

        if (isStarted) {
            onGestureEnd()
        }
    }
}

/**
 * Modifier extension to attach transform gestures with lifecycle callbacks.
 */
fun Modifier.editorTransformGestures(
    key: Any?,
    onGestureStart: () -> Unit,
    onGesture: (pan: Offset, zoom: Float, rotation: Float, centroid: Offset) -> Unit,
    onGestureEnd: () -> Unit
): Modifier = pointerInput(key) {
    detectTransformGesturesWithLifecycle(
        panZoomLock = false,
        onGestureStart = onGestureStart,
        onGesture = onGesture,
        onGestureEnd = onGestureEnd
    )
}
