package com.tulip.app.data.model

import androidx.compose.ui.geometry.Offset

data class Transform2D(
    val scale: Float = 1.0f,
    val rotationDegrees: Float = 0.0f,
    val offset: Offset = Offset.Zero
)
