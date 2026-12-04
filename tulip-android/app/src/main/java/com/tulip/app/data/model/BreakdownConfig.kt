package com.tulip.app.data.model

import androidx.compose.ui.graphics.Color

/**
 * 5 Standard Breakdown Colors matching DaVinci Eye empirical device observation:
 * 1. Red:    #FF3B30 (Default)
 * 2. Blue:   #007AFF
 * 3. Green:  #34C759
 * 4. Orange: #FF9500
 * 5. Purple: #AF52DE
 */
val BREAKDOWN_COLORS = listOf(
    Color(0xFFFF3B30), // Red (Default)
    Color(0xFF007AFF), // Blue
    Color(0xFF34C759), // Green
    Color(0xFFFF9500), // Orange
    Color(0xFFAF52DE)  // Purple
)

/**
 * Breakdown configuration holding:
 * - cutOut: true if exclusive/separated mode (Cutout ON, default observed in DaVinci Eye);
 *           false if cumulative/overlapping mode (Cutout OFF).
 * - steps: number of steps N (Cutout ON: 2..10; Cutout OFF: 1..9; default 4).
 * - exposure: exposure adjustment in photographic EV stops (-1.0f to +1.0f EV, default 0.0f).
 * - colorIndex: index into BREAKDOWN_COLORS (0: Red, 1: Blue, 2: Green, 3: Orange, 4: Purple).
 */
data class BreakdownConfig(
    val cutOut: Boolean = true,
    val steps: Int = 4,
    val exposure: Float = 0.0f,
    val colorIndex: Int = 0,
    val smoothness: Float = 0.5f
) {
    val currentColor: Color
        get() = BREAKDOWN_COLORS.getOrElse(colorIndex.coerceIn(0, BREAKDOWN_COLORS.size - 1)) { BREAKDOWN_COLORS[0] }

    val maxSteps: Int
        get() = if (cutOut) 10 else 9

    val minSteps: Int
        get() = if (cutOut) 2 else 1

    fun withCutOut(newCutOut: Boolean): BreakdownConfig {
        val minAllowed = if (newCutOut) 2 else 1
        val maxAllowed = if (newCutOut) 10 else 9
        val clampedSteps = steps.coerceIn(minAllowed, maxAllowed)
        return copy(cutOut = newCutOut, steps = clampedSteps)
    }

    fun withSteps(newSteps: Int): BreakdownConfig {
        val minAllowed = if (cutOut) 2 else 1
        val maxAllowed = if (cutOut) 10 else 9
        return copy(steps = newSteps.coerceIn(minAllowed, maxAllowed))
    }

    fun withExposure(newExposure: Float): BreakdownConfig {
        return copy(exposure = newExposure.coerceIn(-1.0f, 1.0f))
    }

    fun withColorIndex(index: Int): BreakdownConfig {
        return copy(colorIndex = index.coerceIn(0, BREAKDOWN_COLORS.size - 1))
    }

    fun withSmoothness(newSmoothness: Float): BreakdownConfig {
        return copy(smoothness = newSmoothness.coerceIn(0.0f, 1.0f))
    }

    fun nextColor(): BreakdownConfig {
        return copy(colorIndex = (colorIndex + 1) % BREAKDOWN_COLORS.size)
    }

    fun toJsonString(): String {
        return "{\"cutOut\":$cutOut,\"steps\":$steps,\"exposure\":$exposure,\"colorIndex\":$colorIndex,\"smoothness\":$smoothness}"
    }

    companion object {
        val DEFAULT = BreakdownConfig()

        fun fromJsonString(jsonStr: String?): BreakdownConfig {
            if (jsonStr.isNullOrBlank() || jsonStr == "null") return DEFAULT
            val map = mutableMapOf<String, String>()
            val regex = Regex(""""([a-zA-Z0-9_]+)"\s*:\s*(?:"([^"]*)"|([^,\}\s]+))""")
            for (match in regex.findAll(jsonStr)) {
                val key = match.groupValues[1]
                val stringVal = match.groupValues[2]
                val primitiveVal = match.groupValues[3]
                map[key] = if (stringVal.isNotEmpty()) stringVal else primitiveVal
            }

            val cutOut = map["cutOut"]?.toBooleanStrictOrNull() ?: true
            val rawSteps = map["steps"]?.toIntOrNull() ?: 4
            val minAllowed = if (cutOut) 2 else 1
            val maxAllowed = if (cutOut) 10 else 9
            val clampedSteps = rawSteps.coerceIn(minAllowed, maxAllowed)
            val exposure = (map["exposure"]?.toFloatOrNull() ?: 0.0f).coerceIn(-1.0f, 1.0f)
            val colorIndex = (map["colorIndex"]?.toIntOrNull() ?: 0).coerceIn(0, BREAKDOWN_COLORS.size - 1)
            val smoothness = (map["smoothness"]?.toFloatOrNull() ?: 0.5f).coerceIn(0.0f, 1.0f)

            return BreakdownConfig(
                cutOut = cutOut,
                steps = clampedSteps,
                exposure = exposure,
                colorIndex = colorIndex,
                smoothness = smoothness
            )
        }
    }
}
