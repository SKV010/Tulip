package com.tulip.app.data.model

enum class RecordingQuality(val label: String) {
    UHD_1080P("1080p"),
    HD_720P("720p");

    companion object {
        val DEFAULT = UHD_1080P

        fun fromLabel(label: String?): RecordingQuality {
            if (label == null) return DEFAULT
            return entries.find { it.label.equals(label.trim(), ignoreCase = true) } ?: DEFAULT
        }
    }
}
