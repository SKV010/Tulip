package com.tulip.app.data.model

import org.json.JSONObject
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Definition of a single parametric control for a filter.
 *
 * @property id Unique identifier for the control (e.g. "intensity", "thickness").
 * @property label User-facing label displayed in the readout and adjustment HUD.
 * @property min Minimum selectable value.
 * @property max Maximum selectable value.
 * @property default Default value when the filter is first chosen.
 * @property step Increment step for adjustments.
 * @property displayFormat Formatter for rendering the value in the readout.
 */
data class FilterControlDef(
    val id: String,
    val label: String,
    val min: Float,
    val max: Float,
    val default: Float,
    val step: Float = 1f,
    val displayFormat: (Float) -> String = { valInt -> String.format(Locale.US, "%.0f", valInt) }
)

/**
 * Metadata descriptor for a filter.
 *
 * @property id Unique filter identifier (e.g. "sketch").
 * @property name User-facing display name for the tile.
 * @property controls Ordered list of controls. First control is always Intensity.
 * @property requiresGuideMap Whether the shader expects the precomputed 1024 px ETF guide map.
 * @property outputsTransparency Whether the filter intentionally outputs transparent pixels (e.g. alpha knockout).
 */
data class FilterDescriptor(
    val id: String,
    val name: String,
    val controls: List<FilterControlDef>,
    val requiresGuideMap: Boolean = false,
    val outputsTransparency: Boolean = false
)

/**
 * Zero-allocation pure primitive HSL -> ARGB math and legacy Trace palette migration helpers.
 */
object TraceColorMath {
    const val DEFAULT_HUE = 0f
    const val DEFAULT_SATURATION = 100f
    const val DEFAULT_LIGHTNESS = 54f

    fun isHslControl(controlId: String): Boolean {
        return controlId == "hue" || controlId == "saturation" || controlId == "lightness"
    }

    /**
     * Converts HSL (`hueDeg` wrapped modulo 360, `satPct` and `lightPct` in 0..100) into
     * opaque `0xFFRRGGBB` ARGB without allocating any heap objects.
     */
    fun hslToArgb(hueDeg: Float, satPct: Float, lightPct: Float): Int {
        val h = ((hueDeg % 360f) + 360f) % 360f
        val s = satPct.coerceIn(0f, 100f) / 100f
        val l = lightPct.coerceIn(0f, 100f) / 100f

        val c = (1f - abs(2f * l - 1f)) * s
        val hPrime = h / 60f
        val x = c * (1f - abs((hPrime % 2f) - 1f))
        val m = l - c * 0.5f

        var r1 = 0f
        var g1 = 0f
        var b1 = 0f
        when {
            hPrime < 1f -> { r1 = c; g1 = x; b1 = 0f }
            hPrime < 2f -> { r1 = x; g1 = c; b1 = 0f }
            hPrime < 3f -> { r1 = 0f; g1 = c; b1 = x }
            hPrime < 4f -> { r1 = 0f; g1 = x; b1 = c }
            hPrime < 5f -> { r1 = x; g1 = 0f; b1 = c }
            else -> { r1 = c; g1 = 0f; b1 = x }
        }

        val r = ((r1 + m) * 255f).roundToInt().coerceIn(0, 255)
        val g = ((g1 + m) * 255f).roundToInt().coerceIn(0, 255)
        val b = ((b1 + m) * 255f).roundToInt().coerceIn(0, 255)
        return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }

    /**
     * Maps legacy `"color"` preset index `0..5` (`Red`, `Cyan`, `Blue`, `Green`, `White`, `Black`)
     * to its corresponding `"hue"`, `"saturation"`, or `"lightness"` channel value.
     */
    fun resolveLegacyColorHsl(legacyColorIndex: Float, channel: String): Float {
        val idx = legacyColorIndex.roundToInt().coerceIn(0, 5)
        return when (idx) {
            0 -> when (channel) { // Red (#FF3B30 -> canonical vibrant Trace red)
                "hue" -> DEFAULT_HUE
                "saturation" -> DEFAULT_SATURATION
                "lightness" -> DEFAULT_LIGHTNESS
                else -> 0f
            }
            1 -> when (channel) { // Cyan (#00E5FF)
                "hue" -> 186f
                "saturation" -> 100f
                "lightness" -> 50f
                else -> 0f
            }
            2 -> when (channel) { // Blue (#2979FF)
                "hue" -> 218f
                "saturation" -> 100f
                "lightness" -> 58f
                else -> 0f
            }
            3 -> when (channel) { // Green (#34C759)
                "hue" -> 135f
                "saturation" -> 59f
                "lightness" -> 49f
                else -> 0f
            }
            4 -> when (channel) { // White (#FFFFFF)
                "hue" -> 0f
                "saturation" -> 0f
                "lightness" -> 100f
                else -> 0f
            }
            else -> when (channel) { // Black (#141418 -> pure Black)
                "hue" -> 0f
                "saturation" -> 0f
                "lightness" -> 0f
                else -> 0f
            }
        }
    }

    /**
     * Migrates legacy saved Trace values containing `"color"` into `(hue, saturation, lightness)`
     * ONLY when `"hue"`, `"saturation"`, and `"lightness"` are all absent.
     */
    fun migrateLegacyTraceValues(values: Map<String, Float>): Map<String, Float> {
        val hasAnyHsl = values.containsKey("hue") ||
            values.containsKey("saturation") ||
            values.containsKey("lightness")
        if (hasAnyHsl) return values

        val legacyColor = values["color"] ?: return values
        val migrated = LinkedHashMap<String, Float>(values.size + 2)
        for ((k, v) in values) {
            if (k != "color") {
                migrated[k] = v
            }
        }
        migrated["hue"] = resolveLegacyColorHsl(legacyColor, "hue")
        migrated["saturation"] = resolveLegacyColorHsl(legacyColor, "saturation")
        migrated["lightness"] = resolveLegacyColorHsl(legacyColor, "lightness")
        return migrated
    }
}

/**
 * State representing an active filter and its current control values.
 *
 * @property filterId Unique filter identifier (e.g. "sketch").
 * @property values Map of controlId -> value.
 */
data class ActiveFilterState(
    val filterId: String,
    val values: Map<String, Float> = emptyMap()
) {
    fun getControlValue(controlId: String, default: Float): Float = values[controlId] ?: default

    /**
     * Normalized intensity blend factor in 0.0f .. 1.0f.
     * 0.0f means exactly the original image.
     * 1.0f means full filter effect.
     */
    val intensityFraction: Float
        get() = (values["intensity"] ?: 100f).coerceIn(0f, 100f) / 100f

    fun toJsonString(): String {
        val valsStr = values.entries.joinToString(",") { "\"${it.key}\":${it.value}" }
        return "{\"filterId\":\"$filterId\",\"values\":{$valsStr}}"
    }

    companion object {
        fun fromJsonString(jsonStr: String?): ActiveFilterState? {
            if (jsonStr.isNullOrBlank() || jsonStr == "null" || jsonStr == "{}") return null
            val idMatch = Regex(""""filterId"\s*:\s*"([^"]*)"""").find(jsonStr) ?: return null
            val filterId = idMatch.groupValues[1]
            if (filterId.isBlank()) return null

            val valuesMap = mutableMapOf<String, Float>()
            val valuesBlockMatch = Regex(""""values"\s*:\s*\{([^}]*)\}""").find(jsonStr)
            if (valuesBlockMatch != null) {
                val valuesContent = valuesBlockMatch.groupValues[1]
                val pairRegex = Regex(""""([a-zA-Z0-9_]+)"\s*:\s*([0-9.-]+)""")
                for (m in pairRegex.findAll(valuesContent)) {
                    val k = m.groupValues[1]
                    val v = m.groupValues[2].toFloatOrNull() ?: continue
                    valuesMap[k] = v
                }
            }
            return ActiveFilterState(filterId, valuesMap)
        }
    }
}

/**
 * Global registry of available filters in Tulip.
 */
object FilterRegistry {
    const val ID_ORIGINAL = "original"
    const val ID_SKETCH = "sketch"
    const val ID_TRACE = "trace"
    const val ID_GRAYSCALE = "grayscale"
    const val ID_VALUE = "value"
    const val ID_NOTAN = "notan"
    const val ID_SQUINT = "squint"
    const val ID_INVERT = "invert"
    const val ID_HIGH_CONTRAST = "high_contrast"
    const val ID_STENCIL = "stencil"
    const val ID_POSTERISE = "posterise"

    val INTENSITY_CONTROL = FilterControlDef(
        id = "intensity",
        label = "Intensity",
        min = 0f,
        max = 100f,
        default = 100f,
        step = 1f,
        displayFormat = { "${it.toInt()}%" }
    )

    val SKETCH_DESCRIPTOR = FilterDescriptor(
        id = ID_SKETCH,
        name = "Sketch",
        requiresGuideMap = true,
        outputsTransparency = false,
        controls = listOf(
            INTENSITY_CONTROL,
            FilterControlDef(
                id = "thickness",
                label = "Thickness",
                min = 1f,
                max = 100f,
                default = 30f,
                step = 1f,
                displayFormat = { "${it.toInt()}" }
            ),
            FilterControlDef(
                id = "detail",
                label = "Detail",
                min = 1f,
                max = 100f,
                default = 55f,
                step = 1f,
                displayFormat = { "${it.toInt()}" }
            ),
            FilterControlDef(
                id = "darkness",
                label = "Darkness",
                min = 1f,
                max = 100f,
                default = 60f,
                step = 1f,
                displayFormat = { "${it.toInt()}" }
            ),
            FilterControlDef(
                id = "shading",
                label = "Shading",
                min = 0f,
                max = 100f,
                default = 35f,
                step = 1f,
                displayFormat = { "${it.toInt()}" }
            ),
            FilterControlDef(
                id = "smoothness",
                label = "Smoothness",
                min = 0f,
                max = 100f,
                default = 30f,
                step = 1f,
                displayFormat = { "${it.toInt()}" }
            )
        )
    )

    val TRACE_DESCRIPTOR = FilterDescriptor(
        id = ID_TRACE,
        name = "Trace",
        requiresGuideMap = true,
        outputsTransparency = true,
        controls = listOf(
            INTENSITY_CONTROL,
            FilterControlDef(
                id = "hue",
                label = "Hue",
                min = 0f,
                max = 360f,
                default = TraceColorMath.DEFAULT_HUE,
                step = 1f,
                displayFormat = { "${it.roundToInt()}°" }
            ),
            FilterControlDef(
                id = "saturation",
                label = "Saturation",
                min = 0f,
                max = 100f,
                default = TraceColorMath.DEFAULT_SATURATION,
                step = 1f,
                displayFormat = { "${it.roundToInt()}%" }
            ),
            FilterControlDef(
                id = "lightness",
                label = "Lightness",
                min = 0f,
                max = 100f,
                default = TraceColorMath.DEFAULT_LIGHTNESS,
                step = 1f,
                displayFormat = { "${it.roundToInt()}%" }
            ),
            FilterControlDef(
                id = "thickness",
                label = "Thickness",
                min = 1f,
                max = 100f,
                default = 30f,
                step = 1f,
                displayFormat = { "${it.toInt()}" }
            ),
            FilterControlDef(
                id = "detail",
                label = "Detail",
                min = 1f,
                max = 100f,
                default = 55f,
                step = 1f,
                displayFormat = { "${it.toInt()}" }
            ),
            FilterControlDef(
                id = "smoothness",
                label = "Smoothness",
                min = 0f,
                max = 100f,
                default = 30f,
                step = 1f,
                displayFormat = { "${it.toInt()}" }
            )
        )
    )

    val GRAYSCALE_DESCRIPTOR = FilterDescriptor(
        id = ID_GRAYSCALE,
        name = "Grayscale",
        requiresGuideMap = false,
        outputsTransparency = false,
        controls = listOf(
            INTENSITY_CONTROL,
            FilterControlDef(
                id = "contrast",
                label = "Contrast",
                min = -100f,
                max = 100f,
                default = 0f,
                step = 1f,
                displayFormat = { formatSigned(it) }
            ),
            FilterControlDef(
                id = "brightness",
                label = "Brightness",
                min = -100f,
                max = 100f,
                default = 0f,
                step = 1f,
                displayFormat = { formatSigned(it) }
            ),
            FilterControlDef(
                id = "highlights",
                label = "Highlights",
                min = -100f,
                max = 100f,
                default = 0f,
                step = 1f,
                displayFormat = { formatSigned(it) }
            ),
            FilterControlDef(
                id = "shadows",
                label = "Shadows",
                min = -100f,
                max = 100f,
                default = 0f,
                step = 1f,
                displayFormat = { formatSigned(it) }
            ),
            FilterControlDef(
                id = "channel_balance",
                label = "Channel Balance",
                min = -100f,
                max = 100f,
                default = 0f,
                step = 1f,
                displayFormat = { formatSigned(it) }
            )
        )
    )

    private fun formatSigned(value: Float): String {
        val rounded = value.roundToInt()
        return if (rounded > 0) "+$rounded" else "$rounded"
    }

    val VALUE_DESCRIPTOR = FilterDescriptor(
        id = ID_VALUE,
        name = "Value",
        requiresGuideMap = false,
        outputsTransparency = false,
        controls = listOf(
            INTENSITY_CONTROL,
            FilterControlDef(
                id = "levels",
                label = "Levels",
                min = 2f,
                max = 10f,
                default = 4f,
                step = 1f,
                displayFormat = { "${it.roundToInt()}" }
            ),
            FilterControlDef(
                id = "smoothness",
                label = "Smoothness",
                min = 0f,
                max = 100f,
                default = 15f,
                step = 1f,
                displayFormat = { "${it.roundToInt()}" }
            ),
            FilterControlDef(
                id = "contrast",
                label = "Contrast",
                min = -100f,
                max = 100f,
                default = 0f,
                step = 1f,
                displayFormat = { formatSigned(it) }
            ),
            FilterControlDef(
                id = "brightness",
                label = "Brightness",
                min = -100f,
                max = 100f,
                default = 0f,
                step = 1f,
                displayFormat = { formatSigned(it) }
            )
        )
    )

    val NOTAN_DESCRIPTOR = FilterDescriptor(
        id = ID_NOTAN,
        name = "Notan",
        requiresGuideMap = false,
        outputsTransparency = false,
        controls = listOf(
            INTENSITY_CONTROL,
            FilterControlDef(
                id = "threshold",
                label = "Threshold",
                min = 0f,
                max = 100f,
                default = 50f,
                step = 1f,
                displayFormat = { "${it.roundToInt()}" }
            ),
            FilterControlDef(
                id = "midtone",
                label = "Midtone",
                min = 0f,
                max = 100f,
                default = 0f,
                step = 1f,
                displayFormat = { "${it.roundToInt()}" }
            ),
            FilterControlDef(
                id = "pre_blur",
                label = "Pre-Blur",
                min = 0f,
                max = 100f,
                default = 20f,
                step = 1f,
                displayFormat = { "${it.roundToInt()}" }
            ),
            FilterControlDef(
                id = "softness",
                label = "Softness",
                min = 0f,
                max = 100f,
                default = 5f,
                step = 1f,
                displayFormat = { "${it.roundToInt()}" }
            )
        )
    )

    val SQUINT_DESCRIPTOR = FilterDescriptor(
        id = ID_SQUINT,
        name = "Squint",
        requiresGuideMap = false,
        outputsTransparency = false,
        controls = listOf(
            INTENSITY_CONTROL,
            FilterControlDef(
                id = "blur",
                label = "Blur",
                min = 0f,
                max = 100f,
                default = 45f,
                step = 1f,
                displayFormat = { "${it.roundToInt()}" }
            ),
            FilterControlDef(
                id = "contrast",
                label = "Contrast",
                min = -100f,
                max = 100f,
                default = 25f,
                step = 1f,
                displayFormat = { formatSigned(it) }
            ),
            FilterControlDef(
                id = "desaturate",
                label = "Desaturate",
                min = 0f,
                max = 100f,
                default = 30f,
                step = 1f,
                displayFormat = { "${it.roundToInt()}%" }
            ),
            FilterControlDef(
                id = "brightness",
                label = "Brightness",
                min = -100f,
                max = 100f,
                default = 0f,
                step = 1f,
                displayFormat = { formatSigned(it) }
            )
        )
    )

    val INVERT_DESCRIPTOR = FilterDescriptor(
        id = ID_INVERT,
        name = "Invert",
        requiresGuideMap = false,
        outputsTransparency = false,
        controls = listOf(
            INTENSITY_CONTROL,
            FilterControlDef(
                id = "strength",
                label = "Strength",
                min = 0f,
                max = 100f,
                default = 100f,
                step = 1f,
                displayFormat = { "${it.roundToInt()}%" }
            ),
            FilterControlDef(
                id = "desaturate",
                label = "Desaturate",
                min = 0f,
                max = 100f,
                default = 0f,
                step = 1f,
                displayFormat = { "${it.roundToInt()}%" }
            ),
            FilterControlDef(
                id = "contrast",
                label = "Contrast",
                min = -100f,
                max = 100f,
                default = 0f,
                step = 1f,
                displayFormat = { formatSigned(it) }
            ),
            FilterControlDef(
                id = "brightness",
                label = "Brightness",
                min = -100f,
                max = 100f,
                default = 0f,
                step = 1f,
                displayFormat = { formatSigned(it) }
            )
        )
    )

    val HIGH_CONTRAST_DESCRIPTOR = FilterDescriptor(
        id = ID_HIGH_CONTRAST,
        name = "Contrast",
        requiresGuideMap = false,
        outputsTransparency = false,
        controls = listOf(
            INTENSITY_CONTROL,
            FilterControlDef(
                id = "contrast",
                label = "Contrast",
                min = -100f,
                max = 100f,
                default = 60f,
                step = 1f,
                displayFormat = { formatSigned(it) }
            ),
            FilterControlDef(
                id = "brightness",
                label = "Brightness",
                min = -100f,
                max = 100f,
                default = 0f,
                step = 1f,
                displayFormat = { formatSigned(it) }
            ),
            FilterControlDef(
                id = "saturation",
                label = "Saturation",
                min = 0f,
                max = 100f,
                default = 100f,
                step = 1f,
                displayFormat = { "${it.roundToInt()}%" }
            )
        )
    )

    val STENCIL_DESCRIPTOR = FilterDescriptor(
        id = ID_STENCIL,
        name = "Stencil",
        requiresGuideMap = false,
        outputsTransparency = false,
        controls = listOf(
            INTENSITY_CONTROL,
            FilterControlDef(
                id = "threshold",
                label = "Threshold",
                min = 5f,
                max = 95f,
                default = 50f,
                step = 1f,
                displayFormat = { "${it.roundToInt()}%" }
            ),
            FilterControlDef(
                id = "softness",
                label = "Softness",
                min = 0f,
                max = 100f,
                default = 10f,
                step = 1f,
                displayFormat = { "${it.roundToInt()}%" }
            )
        )
    )

    val POSTERISE_DESCRIPTOR = FilterDescriptor(
        id = ID_POSTERISE,
        name = "Posterise",
        requiresGuideMap = false,
        outputsTransparency = false,
        controls = listOf(
            INTENSITY_CONTROL,
            FilterControlDef(
                id = "levels",
                label = "Levels",
                min = 2f,
                max = 12f,
                default = 5f,
                step = 1f,
                displayFormat = { "${it.roundToInt()}" }
            ),
            FilterControlDef(
                id = "saturation",
                label = "Saturation",
                min = 0f,
                max = 150f,
                default = 100f,
                step = 1f,
                displayFormat = { "${it.roundToInt()}%" }
            ),
            FilterControlDef(
                id = "contrast",
                label = "Contrast",
                min = -100f,
                max = 100f,
                default = 15f,
                step = 1f,
                displayFormat = { formatSigned(it) }
            )
        )
    )

    val ALL_FILTERS: List<FilterDescriptor> = listOf(
        SKETCH_DESCRIPTOR,
        TRACE_DESCRIPTOR,
        GRAYSCALE_DESCRIPTOR,
        VALUE_DESCRIPTOR,
        NOTAN_DESCRIPTOR,
        SQUINT_DESCRIPTOR,
        INVERT_DESCRIPTOR,
        HIGH_CONTRAST_DESCRIPTOR,
        STENCIL_DESCRIPTOR,
        POSTERISE_DESCRIPTOR
    )

    fun getDescriptor(filterId: String?): FilterDescriptor? {
        return ALL_FILTERS.firstOrNull { it.id == filterId }
    }

    fun requiresGuideMap(filterId: String?): Boolean {
        return getDescriptor(filterId)?.requiresGuideMap == true
    }

    /**
     * Builds a default [ActiveFilterState] for the specified filter ID.
     */
    fun createDefaultState(filterId: String): ActiveFilterState {
        val descriptor = getDescriptor(filterId) ?: return ActiveFilterState(filterId)
        val defaultMap = descriptor.controls.associate { it.id to it.default }
        return ActiveFilterState(filterId, defaultMap)
    }
}
