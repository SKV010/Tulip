package com.tulip.app.data.model

/**
 * Extensible sealed interface for recording formats.
 * Supports NormalVideo (Phase 7a) and Timelapse (Phase 7b).
 */
sealed interface RecordingFormat {
    val displayName: String

    data object NormalVideo : RecordingFormat {
        override val displayName: String = "Normal Video"
    }

    data class Timelapse(
        val interval: TimelapseInterval = TimelapseInterval.DEFAULT
    ) : RecordingFormat {
        override val displayName: String = "Timelapse"
    }

    companion object {
        fun fromType(type: String?, interval: TimelapseInterval = TimelapseInterval.DEFAULT): RecordingFormat {
            return when (type?.lowercase()?.trim()) {
                "timelapse" -> Timelapse(interval)
                else -> NormalVideo
            }
        }
    }
}
