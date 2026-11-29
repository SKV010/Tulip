package com.tulip.app.ui.theme

import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color

val TulipBlack = Color(0xFF000000)
val TulipBackground = Color(0xFF16131C)
val TulipSurface = Color(0xFF1E1B24)
val TulipChip = Color(0xFF3A3643)
val TulipPurpleStart = Color(0xFF8A1FE8)
val TulipPurpleEnd = Color(0xFF2C0A5E)
val TulipPurpleLight = Color(0xFFB25CFF)
val TulipInk = Color(0xFFF3EEFC)
val TulipDim = Color(0xFF8D8799)
val TulipBar = Color(0xFF1E1B24)
val TulipRed = Color(0xFFFF3B5C)

// Gradients
val TulipButtonGradient = Brush.radialGradient(
    colors = listOf(TulipPurpleLight, TulipPurpleStart, TulipPurpleEnd)
)

val TulipMiniButtonGradient = Brush.linearGradient(
    colors = listOf(Color(0xFF6A16BD), TulipPurpleEnd)
)
