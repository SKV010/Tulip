package com.tulip.app.util

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import android.provider.Settings
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object RecordingUtils {

    const val TIMELAPSE_OUTPUT_FPS = 30

    /**
     * Formats duration in seconds into mm:ss or hh:mm:ss (if duration >= 1 hour).
     */
    fun formatDuration(seconds: Long): String {
        val s = seconds.coerceAtLeast(0)
        val hours = s / 3600
        val minutes = (s % 3600) / 60
        val secs = s % 60
        return if (hours > 0) {
            String.format(Locale.US, "%02d:%02d:%02d", hours, minutes, secs)
        } else {
            String.format(Locale.US, "%02d:%02d", minutes, secs)
        }
    }

    /**
     * Calculates the clip duration in integer seconds from frame count and output FPS.
     */
    fun calculateClipDurationSeconds(frameCount: Long, fps: Int = TIMELAPSE_OUTPUT_FPS): Long {
        return frameCount.coerceAtLeast(0) / fps
    }

    /**
     * Formats clip duration for timelapse based on captured frame count and output FPS.
     * e.g., 40 frames at 30 fps = 1 s ("00:01").
     */
    fun formatClipDuration(frameCount: Long, fps: Int = TIMELAPSE_OUTPUT_FPS): String {
        val clipSeconds = calculateClipDurationSeconds(frameCount, fps)
        return formatDuration(clipSeconds)
    }

    /**
     * Calculates presentation timestamp in microseconds for frameIndex at output FPS.
     * Formula: frameIndex * 1_000_000 / fps
     */
    fun calculateFrameTimestampUs(frameIndex: Long, fps: Int = TIMELAPSE_OUTPUT_FPS): Long {
        return frameIndex.coerceAtLeast(0) * 1_000_000L / fps
    }

    /**
     * Formats display string for timelapse indicator.
     * e.g. "00:40 • 40 frames (clip 00:01)"
     */
    fun formatTimelapseIndicatorText(
        durationSeconds: Long,
        frameCount: Long,
        fps: Int = TIMELAPSE_OUTPUT_FPS
    ): String {
        val elapsed = formatDuration(durationSeconds)
        val clip = formatClipDuration(frameCount, fps)
        return "$elapsed • $frameCount frames (clip $clip)"
    }

    /**
     * Generates standard file name for normal video: Tulip_yyyyMMdd_HHmmss.mp4
     */
    fun generateFileName(date: Date = Date()): String {
        val format = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US)
        return "Tulip_${format.format(date)}.mp4"
    }

    /**
     * Generates file name for timelapse video: Tulip_TL_yyyyMMdd_HHmmss.mp4
     */
    fun generateTimelapseFileName(date: Date = Date()): String {
        val format = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US)
        return "Tulip_TL_${format.format(date)}.mp4"
    }

    /**
     * Computes target dimensions so the long side is at most [maxLongSide] (default 1920)
     * and both width and height are even integers (required for H.264 video encoders).
     */
    fun calculateTargetDimensions(
        sourceWidth: Int,
        sourceHeight: Int,
        maxLongSide: Int = 1920
    ): Pair<Int, Int> {
        val w = sourceWidth.coerceAtLeast(16)
        val h = sourceHeight.coerceAtLeast(16)
        val longSide = maxOf(w, h)
        val scale = if (longSide > maxLongSide) {
            maxLongSide.toFloat() / longSide.toFloat()
        } else {
            1.0f
        }

        var targetW = (w * scale).toInt()
        var targetH = (h * scale).toInt()

        // Ensure both dimensions are even
        if (targetW % 2 != 0) targetW--
        if (targetH % 2 != 0) targetH--

        return Pair(targetW.coerceAtLeast(16), targetH.coerceAtLeast(16))
    }

    /**
     * Checks if system animator/transition animations are enabled.
     * Returns false if the user has enabled "Remove animations" in accessibility settings.
     */
    fun areAnimationsEnabled(context: Context): Boolean {
        return try {
            val scale = Settings.Global.getFloat(
                context.contentResolver,
                Settings.Global.ANIMATOR_DURATION_SCALE,
                1.0f
            )
            scale != 0.0f
        } catch (_: Throwable) {
            true
        }
    }

    /**
     * Fallback query to find the most recently recorded video in Movies/Tulip from MediaStore.
     */
    fun findLatestRecordingUri(context: Context): Uri? {
        val projection = arrayOf(MediaStore.Video.Media._ID, MediaStore.Video.Media.DATE_ADDED)
        val sortOrder = "${MediaStore.Video.Media.DATE_ADDED} DESC"
        val selection = "${MediaStore.Video.Media.RELATIVE_PATH} LIKE ?"
        val selectionArgs = arrayOf("%Movies/Tulip%")

        return try {
            context.contentResolver.query(
                MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                projection,
                selection,
                selectionArgs,
                sortOrder
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val id = cursor.getLong(cursor.getColumnIndexOrThrow(MediaStore.Video.Media._ID))
                    ContentUris.withAppendedId(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, id)
                } else null
            }
        } catch (_: Throwable) {
            null
        }
    }
}
