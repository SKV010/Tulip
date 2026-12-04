package com.tulip.app.data.model

import androidx.compose.ui.graphics.Color

enum class GridType(val label: String) {
    SQUARE("Square"),
    DIAGONAL("Diagonal"),
    ISOMETRIC("Isometric")
}

val GRID_COLORS = listOf(
    Color(0xFFFFFFFF), // 0: White
    Color(0xFF000000), // 1: Black
    Color(0xFFFFD60A), // 2: Yellow / Amber
    Color(0xFF38BDF8), // 3: Cyan
    Color(0xFFEF4444)  // 4: Red
)

data class GridConfig(
    val isVisible: Boolean = false,
    val opacity: Float = 0.40f,
    val colorIndex: Int = 0,
    val gridType: GridType = GridType.SQUARE,
    val spacingDp: Float = 44f,
    val strokeWidthDp: Float = 1f
) {
    val currentColor: Color get() = GRID_COLORS.getOrElse(colorIndex) { Color.White }

    @Suppress("UNUSED_PARAMETER")
    fun resolveColor(accentColor: Color = Color.Unspecified): Color = currentColor
}
