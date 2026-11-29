package com.tulip.app.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * Visual focus ring displayed briefly at a tapped screen point or stage center during single-shot autofocus.
 * Animates from a slightly larger scale (1.35x) down to 1.0x while smoothly fading out over 800ms.
 */
@Composable
fun FocusRing(
    position: Offset,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    ringSizeDp: Int = 64
) {
    val scale = remember { Animatable(1.35f) }
    val alpha = remember { Animatable(1.0f) }
    val density = LocalDensity.current

    val halfSizePx = with(density) { (ringSizeDp / 2).dp.toPx() }

    LaunchedEffect(position) {
        launch {
            scale.animateTo(
                targetValue = 1.0f,
                animationSpec = tween(durationMillis = 350, easing = FastOutSlowInEasing)
            )
        }
        launch {
            alpha.animateTo(
                targetValue = 0.0f,
                animationSpec = tween(durationMillis = 800, easing = FastOutSlowInEasing)
            )
            onDismiss()
        }
    }

    Box(
        modifier = modifier
            .offset {
                IntOffset(
                    x = (position.x - halfSizePx).roundToInt(),
                    y = (position.y - halfSizePx).roundToInt()
                )
            }
            .size(ringSizeDp.dp)
            .scale(scale.value)
            .alpha(alpha.value)
            .border(2.dp, MaterialTheme.colorScheme.primary, CircleShape)
    )
}
