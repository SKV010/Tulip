package com.tulip.app.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tulip.app.ui.theme.TulipInk
import com.tulip.app.util.RecordingUtils

@Composable
fun RecordingIndicator(
    durationSeconds: Long,
    frameCount: Long = 0L,
    isTimelapse: Boolean = false,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val animationsEnabled = remember { RecordingUtils.areAnimationsEnabled(context) }

    val dotAlpha = if (animationsEnabled) {
        val infiniteTransition = rememberInfiniteTransition(label = "recordingDotPulsing")
        val alpha by infiniteTransition.animateFloat(
            initialValue = 1.0f,
            targetValue = 0.2f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 500, easing = LinearEasing),
                repeatMode = RepeatMode.Reverse
            ),
            label = "recordingDotAlpha"
        )
        alpha
    } else {
        1.0f
    }

    val displayText = if (isTimelapse) {
        RecordingUtils.formatTimelapseIndicatorText(durationSeconds, frameCount)
    } else {
        RecordingUtils.formatDuration(durationSeconds)
    }

    Row(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(Color(0xAA000000))
            .padding(horizontal = 9.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // Red dot matching prototype .rec i
        Box(
            modifier = Modifier
                .size(8.dp)
                .alpha(dotAlpha)
                .clip(CircleShape)
                .background(Color(0xFFFF3B5C))
        )

        Spacer(modifier = Modifier.width(6.dp))

        // Running timer mm:ss (or timelapse info)
        Text(
            text = displayText,
            color = TulipInk,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold
        )
    }
}
