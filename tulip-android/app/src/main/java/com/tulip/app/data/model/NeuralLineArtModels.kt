package com.tulip.app.data.model

import kotlin.math.roundToInt

/**
 * Preset style definition matching imagetosketch.com's complete 27-style roster.
 */
data class NeuralStylePreset(
    val id: String,
    val label: String,
    val monogram: String
)

object NeuralStylePresets {
    const val DEFAULT_STYLE_ID = "clean_line_art"

    val ALL: List<NeuralStylePreset> = listOf(
        NeuralStylePreset("clean_line_art", "Clean Line Art", "CL"),
        NeuralStylePreset("portrait_line_art", "Portrait Line Art", "PL"),
        NeuralStylePreset("ink_drawing", "Ink Drawing", "IK"),
        NeuralStylePreset("contour_sketch", "Contour Sketch", "CT"),
        NeuralStylePreset("outline_drawing", "Outline Drawing", "OL"),
        NeuralStylePreset("pen_sketch", "Pen Sketch", "PN"),
        NeuralStylePreset("pencil_sketch", "Pencil Sketch", "PC"),
        NeuralStylePreset("face_outline_sketch", "Face Outline Sketch", "FO"),
        NeuralStylePreset("continuous_line_art", "Continuous Line Art", "CN"),
        NeuralStylePreset("minimal_line_drawing", "Minimal Line Drawing", "MN"),
        NeuralStylePreset("anime_line_art", "Anime Line Art", "AN"),
        NeuralStylePreset("comic_line_art", "Comic Line Art", "CM"),
        NeuralStylePreset("cartoon_sketch", "Cartoon Sketch", "CR"),
        NeuralStylePreset("engraving_style", "Engraving Style", "EG"),
        NeuralStylePreset("etching_sketch", "Etching Sketch", "ET"),
        NeuralStylePreset("technical_drawing", "Technical Drawing", "TD"),
        NeuralStylePreset("blueprint_sketch", "Blueprint Sketch", "BP"),
        NeuralStylePreset("wireframe_sketch", "Wireframe Sketch", "WF"),
        NeuralStylePreset("geometric_line_art", "Geometric Line Art", "GM"),
        NeuralStylePreset("abstract_line_art", "Abstract Line Art", "AB"),
        NeuralStylePreset("quick_sketch", "Quick Sketch", "QK"),
        NeuralStylePreset("rough_sketch", "Rough Sketch", "RG"),
        NeuralStylePreset("scribble_sketch", "Scribble Sketch", "SC"),
        NeuralStylePreset("simple_sketch", "Simple Sketch", "SM"),
        NeuralStylePreset("doodle_style", "Doodle Style", "DD"),
        NeuralStylePreset("icon_style_line", "Icon Style Line", "IC"),
        NeuralStylePreset("stick_drawing", "Stick Drawing", "ST")
    )

    private val byId: Map<String, NeuralStylePreset> = ALL.associateBy { it.id }

    private val validCustomSlugRegex = Regex("^custom_[a-z0-9_]+$")

    fun findById(id: String?): NeuralStylePreset? = if (id.isNullOrBlank()) null else byId[id]

    fun sanitizeStyleId(id: String?): String = when {
        id.isNullOrBlank() -> DEFAULT_STYLE_ID
        byId.containsKey(id) -> id
        validCustomSlugRegex.matches(id) -> id
        else -> DEFAULT_STYLE_ID
    }
}

/**
 * Active visual overlay mode resolved across Tulip's three mutually exclusive TOOLS modes.
 */
enum class EditorActiveVisualMode {
    ORIGINAL,
    BREAKDOWN,
    FILTER,
    NEURAL_LINE_ART
}

/**
 * Parameter definitions for Neural Line Art's 7 continuous 120 Hz AGSL styling controls.
 */
object NeuralLineArtControls {
    const val ID_INTENSITY = "intensity"
    const val ID_STRENGTH = "strength"
    const val ID_THICKNESS = "thickness"
    const val ID_CLEANUP = "cleanup"
    const val ID_HUE = "hue"
    const val ID_SATURATION = "saturation"
    const val ID_LIGHTNESS = "lightness"

    val ALL_CONTROLS: List<FilterControlDef> = listOf(
        FilterControlDef(
            id = ID_INTENSITY,
            label = "Intensity",
            min = 0f,
            max = 100f,
            default = 100f,
            step = 1f,
            displayFormat = { "${it.roundToInt()}%" }
        ),
        FilterControlDef(
            id = ID_STRENGTH,
            label = "Strength",
            min = 1f,
            max = 100f,
            default = 1f,
            step = 1f,
            displayFormat = { "${it.roundToInt()}" }
        ),
        FilterControlDef(
            id = ID_THICKNESS,
            label = "Thickness",
            min = 1f,
            max = 100f,
            default = 30f,
            step = 1f,
            displayFormat = { "${it.roundToInt()}" }
        ),
        FilterControlDef(
            id = ID_CLEANUP,
            label = "Cleanup",
            min = 0f,
            max = 100f,
            default = 0f,
            step = 1f,
            displayFormat = { "${it.roundToInt()}" }
        ),
        FilterControlDef(
            id = ID_HUE,
            label = "Hue",
            min = 0f,
            max = 360f,
            default = 0f,
            step = 1f,
            displayFormat = { "${it.roundToInt()}°" }
        ),
        FilterControlDef(
            id = ID_SATURATION,
            label = "Saturation",
            min = 0f,
            max = 100f,
            default = 0f,
            step = 1f,
            displayFormat = { "${it.roundToInt()}%" }
        ),
        FilterControlDef(
            id = ID_LIGHTNESS,
            label = "Lightness",
            min = 0f,
            max = 100f,
            default = 0f,
            step = 1f,
            displayFormat = { "${it.roundToInt()}%" }
        )
    )

    fun defaultValues(): Map<String, Float> {
        return ALL_CONTROLS.associate { it.id to it.default }
    }

    fun sanitizeValues(raw: Map<String, Float>): Map<String, Float> {
        val sanitized = LinkedHashMap<String, Float>(ALL_CONTROLS.size)
        for (def in ALL_CONTROLS) {
            val v = raw[def.id] ?: def.default
            val safe = if (v.isFinite()) v.coerceIn(def.min, def.max) else def.default
            sanitized[def.id] = safe
        }
        return sanitized
    }

    fun isNeutral(values: Map<String, Float>): Boolean {
        return ALL_CONTROLS.all { def ->
            val v = values[def.id] ?: def.default
            kotlin.math.abs(v - def.default) < 0.01f
        }
    }

    /**
     * Smooth 0..1 blend weight from the untouched rendered PNG (0f at neutral)
     * to the AGSL shader output (1f once parameters meaningfully diverge),
     * preventing a sudden dark-line jump on touch or small initial scrubs.
     */
    fun shaderMixFactor(values: Map<String, Float>): Float {
        return shaderMixFactorFromFloats(
            intensity = values[ID_INTENSITY] ?: 100f,
            strength = values[ID_STRENGTH] ?: 1f,
            thickness = values[ID_THICKNESS] ?: 30f,
            cleanup = values[ID_CLEANUP] ?: 0f,
            saturation = values[ID_SATURATION] ?: 0f,
            lightness = values[ID_LIGHTNESS] ?: 0f
        )
    }

    fun shaderMixFactorFromFloats(
        intensity: Float,
        strength: Float,
        thickness: Float,
        cleanup: Float,
        saturation: Float,
        lightness: Float
    ): Float {
        val strengthMix = (strength - 1f).coerceAtLeast(0f) / 14f
        val thicknessMix = kotlin.math.abs(thickness - 30f) / 10f
        val cleanupMix = cleanup.coerceAtLeast(0f) / 10f
        val intensityMix = (100f - intensity).coerceAtLeast(0f) / 12f
        val satMix = saturation.coerceAtLeast(0f) / 12f
        val lightMix = kotlin.math.abs(lightness) / 12f
        return maxOf(strengthMix, thicknessMix, cleanupMix, intensityMix, satMix, lightMix)
            .coerceIn(0f, 1f)
    }
}

/**
 * Persistent configuration and toggle state for Neural Line Art (always Knockout).
 */
data class NeuralLineArtState(
    val isEnabled: Boolean = false,
    val styleId: String = NeuralStylePresets.DEFAULT_STYLE_ID,
    val values: Map<String, Float> = NeuralLineArtControls.defaultValues()
) {
    fun getControlValue(controlId: String, default: Float): Float {
        return values[controlId] ?: default
    }

    val intensityFraction: Float
        get() = ((values[NeuralLineArtControls.ID_INTENSITY] ?: 100f) / 100f).coerceIn(0f, 1f)

    fun sanitized(): NeuralLineArtState {
        return copy(
            styleId = NeuralStylePresets.sanitizeStyleId(styleId),
            values = NeuralLineArtControls.sanitizeValues(values)
        )
    }

    fun toJsonString(): String {
        val safeStyle = NeuralStylePresets.sanitizeStyleId(styleId)
        val safeValues = NeuralLineArtControls.sanitizeValues(values)
        val valsStr = safeValues.entries.joinToString(",") { "\"${it.key}\":${it.value}" }
        return "{\"isEnabled\":$isEnabled,\"styleId\":\"$safeStyle\",\"values\":{$valsStr}}"
    }

    companion object {
        val DEFAULT = NeuralLineArtState()

        fun fromJsonString(jsonStr: String?): NeuralLineArtState {
            if (jsonStr.isNullOrBlank() || jsonStr == "null" || jsonStr == "{}") return DEFAULT

            val enabledMatch = Regex(""""isEnabled"\s*:\s*(true|false)""").find(jsonStr)
            val isEnabled = enabledMatch?.groupValues?.get(1)?.toBooleanStrictOrNull() ?: false

            val styleMatch = Regex(""""styleId"\s*:\s*"([^"]*)"""").find(jsonStr)
            val styleId = NeuralStylePresets.sanitizeStyleId(styleMatch?.groupValues?.get(1))

            val parsedValues = mutableMapOf<String, Float>()
            val valuesBlockMatch = Regex(""""values"\s*:\s*\{([^}]*)\}""").find(jsonStr)
            if (valuesBlockMatch != null) {
                val valuesContent = valuesBlockMatch.groupValues[1]
                val pairRegex = Regex(""""([a-zA-Z0-9_]+)"\s*:\s*([0-9.-]+)""")
                for (m in pairRegex.findAll(valuesContent)) {
                    val k = m.groupValues[1]
                    val v = m.groupValues[2].toFloatOrNull() ?: continue
                    parsedValues[k] = v
                }
            }

            return NeuralLineArtState(
                isEnabled = isEnabled,
                styleId = styleId,
                values = NeuralLineArtControls.sanitizeValues(parsedValues)
            )
        }
    }
}

/**
 * Pure-Kotlin mutually exclusive mode resolver and transition helpers across
 * Filters, Breakdown, and Neural Line Art.
 */
object VisualModeRouter {

    data class ModeFlagsSnapshot(
        val isBreakdownActive: Boolean,
        val isFilterActive: Boolean,
        val activeFilter: ActiveFilterState?,
        val neuralLineArt: NeuralLineArtState
    )

    fun resolveActiveVisualMode(
        isBreakdownActive: Boolean,
        isFilterActive: Boolean,
        activeFilter: ActiveFilterState?,
        isNeuralLineArtEnabled: Boolean
    ): EditorActiveVisualMode {
        return when {
            isBreakdownActive -> EditorActiveVisualMode.BREAKDOWN
            isNeuralLineArtEnabled -> EditorActiveVisualMode.NEURAL_LINE_ART
            isFilterActive && activeFilter != null -> EditorActiveVisualMode.FILTER
            else -> EditorActiveVisualMode.ORIGINAL
        }
    }

    /**
     * Normalizes persisted/loaded active flags so at most one mode is active at a time
     * while preserving every mode's tuned configuration.
     */
    fun normalizeLoadedFlags(
        isBreakdownActive: Boolean,
        isFilterActive: Boolean,
        activeFilter: ActiveFilterState?,
        neuralLineArt: NeuralLineArtState
    ): ModeFlagsSnapshot {
        return when (resolveActiveVisualMode(isBreakdownActive, isFilterActive, activeFilter, neuralLineArt.isEnabled)) {
            EditorActiveVisualMode.BREAKDOWN -> ModeFlagsSnapshot(
                isBreakdownActive = true,
                isFilterActive = false,
                activeFilter = activeFilter,
                neuralLineArt = neuralLineArt.copy(isEnabled = false)
            )
            EditorActiveVisualMode.NEURAL_LINE_ART -> ModeFlagsSnapshot(
                isBreakdownActive = false,
                isFilterActive = false,
                activeFilter = activeFilter,
                neuralLineArt = neuralLineArt.copy(isEnabled = true)
            )
            EditorActiveVisualMode.FILTER -> ModeFlagsSnapshot(
                isBreakdownActive = false,
                isFilterActive = true,
                activeFilter = activeFilter,
                neuralLineArt = neuralLineArt.copy(isEnabled = false)
            )
            EditorActiveVisualMode.ORIGINAL -> ModeFlagsSnapshot(
                isBreakdownActive = false,
                isFilterActive = false,
                activeFilter = activeFilter,
                neuralLineArt = neuralLineArt.copy(isEnabled = false)
            )
        }
    }

    fun applyBreakdown(
        activeFilter: ActiveFilterState?,
        neuralLineArt: NeuralLineArtState
    ): ModeFlagsSnapshot {
        return ModeFlagsSnapshot(
            isBreakdownActive = true,
            isFilterActive = false,
            activeFilter = activeFilter,
            neuralLineArt = neuralLineArt.copy(isEnabled = false)
        )
    }

    fun toggleBreakdown(
        currentlyActive: Boolean,
        activeFilter: ActiveFilterState?,
        neuralLineArt: NeuralLineArtState
    ): ModeFlagsSnapshot {
        val nextBreakdown = !currentlyActive
        return ModeFlagsSnapshot(
            isBreakdownActive = nextBreakdown,
            isFilterActive = false,
            activeFilter = activeFilter,
            neuralLineArt = if (nextBreakdown) neuralLineArt.copy(isEnabled = false) else neuralLineArt.copy(isEnabled = false)
        )
    }

    fun applyFilter(
        committedFilter: ActiveFilterState?,
        neuralLineArt: NeuralLineArtState
    ): ModeFlagsSnapshot {
        return if (committedFilter != null) {
            ModeFlagsSnapshot(
                isBreakdownActive = false,
                isFilterActive = true,
                activeFilter = committedFilter,
                neuralLineArt = neuralLineArt.copy(isEnabled = false)
            )
        } else {
            ModeFlagsSnapshot(
                isBreakdownActive = false,
                isFilterActive = false,
                activeFilter = null,
                neuralLineArt = neuralLineArt.copy(isEnabled = false)
            )
        }
    }

    fun applyNeuralLineArt(
        committedState: NeuralLineArtState,
        activeFilter: ActiveFilterState?
    ): ModeFlagsSnapshot {
        return ModeFlagsSnapshot(
            isBreakdownActive = false,
            isFilterActive = false,
            activeFilter = activeFilter,
            neuralLineArt = committedState.sanitized().copy(isEnabled = true)
        )
    }

    fun toggleNeuralLineArt(
        current: NeuralLineArtState,
        activeFilter: ActiveFilterState?
    ): ModeFlagsSnapshot {
        val nextEnabled = !current.isEnabled
        return ModeFlagsSnapshot(
            isBreakdownActive = false,
            isFilterActive = false,
            activeFilter = activeFilter,
            neuralLineArt = current.sanitized().copy(isEnabled = nextEnabled)
        )
    }
}
