package com.tulip.app.data.model

/**
 * Interval choices for Timelapse recording.
 * Supports 0.5 s, 1 s, 2 s, 5 s (default 1 s).
 */
enum class TimelapseInterval(val intervalSeconds: Float, val label: String) {
    HALF_SECOND(0.5f, "0.5 s"),
    ONE_S(1.0f, "1 s"),
    TWO_S(2.0f, "2 s"),
    FIVE_S(5.0f, "5 s");

    val intervalMillis: Long get() = (intervalSeconds * 1000f).toLong()

    companion object {
        val DEFAULT = ONE_S

        fun fromLabel(label: String?): TimelapseInterval {
            if (label.isNullOrBlank()) return DEFAULT
            return entries.firstOrNull { it.label.equals(label.trim(), ignoreCase = true) } ?: DEFAULT
        }

        fun fromSeconds(seconds: Float): TimelapseInterval {
            return entries.firstOrNull { kotlin.math.abs(it.intervalSeconds - seconds) < 0.05f } ?: DEFAULT
        }
    }
}
