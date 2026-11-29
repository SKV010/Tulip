package com.tulip.app.ui.components

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput

/**
 * Shared motion tokens for cohesive 120 Hz micro-interactions across Tulip.
 */
object TulipMotion {
    val FastTween = tween<Float>(durationMillis = 160, easing = FastOutSlowInEasing)
    val SnappySpring = spring<Float>(dampingRatio = 0.78f, stiffness = 520f)
}

/**
 * Tactile press-scale modifier using GPU-friendly [graphicsLayer].
 * Scales down smoothly on press and springs back on release without interfering with click/scroll gestures.
 */
fun Modifier.tulipPressScale(
    pressedScale: Float = 0.94f,
    enabled: Boolean = true
): Modifier = composed {
    var isPressed by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(
        targetValue = if (isPressed && enabled) pressedScale else 1f,
        animationSpec = if (isPressed) tween(durationMillis = 90) else TulipMotion.SnappySpring,
        label = "TulipPressScale"
    )

    this
        .graphicsLayer {
            scaleX = scale
            scaleY = scale
        }
        .pointerInput(enabled) {
            if (!enabled) {
                isPressed = false
                return@pointerInput
            }
            awaitEachGesture {
                awaitFirstDown(requireUnconsumed = false)
                isPressed = true
                try {
                    do {
                        val event = awaitPointerEvent()
                    } while (event.changes.any { it.pressed })
                } finally {
                    isPressed = false
                }
            }
        }
}
