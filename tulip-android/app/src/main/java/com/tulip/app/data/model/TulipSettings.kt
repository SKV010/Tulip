package com.tulip.app.data.model

import kotlin.math.abs

enum class TulipTheme(val id: String, val label: String) {
    TULIP_DARK("tulip_dark", "Tulip Dark"),
    OBSIDIAN_MONO("obsidian_mono", "Obsidian Mono"),
    GRAPHITE("graphite", "Graphite"),
    MIDNIGHT("midnight", "Midnight"),
    PAPER_LIGHT("paper_light", "Paper Light");

    companion object {
        fun fromId(id: String?): TulipTheme {
            return entries.firstOrNull { it.id == id } ?: TULIP_DARK
        }
    }
}

enum class GestureSensitivity(val label: String, val factor: Float) {
    LOW("Low", 0.65f),
    MEDIUM("Medium", 1.0f),
    HIGH("High", 1.4f);

    companion object {
        fun fromFactor(factor: Float): GestureSensitivity {
            return entries.minByOrNull { abs(it.factor - factor) } ?: MEDIUM
        }
    }
}

enum class EditorLayout(val id: String, val label: String) {
    DEFAULT("default", "Default"),
    NEW_LAYOUT("new_layout", "New layout");

    companion object {
        fun fromId(id: String?): EditorLayout {
            return entries.firstOrNull { it.id == id } ?: DEFAULT
        }
    }
}

data class TulipSettings(
    val themeId: String = TulipTheme.TULIP_DARK.id,
    val editorLayout: EditorLayout = EditorLayout.DEFAULT,
    val studioAutoDiscover: Boolean = true,
    val studioManualHost: String = "",
    val keepScreenAwake: Boolean = true,
    val defaultLineArtDarkBg: Boolean = false,
    val hapticFeedbackEnabled: Boolean = true,
    val gestureSensitivity: Float = GestureSensitivity.MEDIUM.factor,
    val confirmBackWhileRendering: Boolean = true,
    val keepRenderingInBackground: Boolean = true
)
