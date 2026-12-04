package com.tulip.app.data.model

import android.net.Uri

enum class RecordingStatus {
    IDLE,
    RECORDING,
    STOPPING,
    ERROR
}

/**
 * Pure Kotlin state model for video and timelapse recording.
 * Decoupled from Android lifecycle for JVM unit testing.
 */
data class RecordingState(
    val status: RecordingStatus = RecordingStatus.IDLE,
    val durationSeconds: Long = 0L,
    val frameCount: Long = 0L,
    val format: RecordingFormat = RecordingFormat.NormalVideo,
    val mostRecentUri: Uri? = null,
    val errorMessage: String? = null
) {
    val isRecording: Boolean get() = status == RecordingStatus.RECORDING

    val clipDurationSeconds: Long get() = frameCount / 30L

    fun start(format: RecordingFormat = this.format): RecordingState = copy(
        status = RecordingStatus.RECORDING,
        durationSeconds = 0L,
        frameCount = 0L,
        format = format,
        errorMessage = null
    )

    fun tick(): RecordingState = if (status == RecordingStatus.RECORDING) {
        copy(durationSeconds = durationSeconds + 1L)
    } else {
        this
    }

    fun recordFrame(): RecordingState = if (status == RecordingStatus.RECORDING) {
        copy(frameCount = frameCount + 1L)
    } else {
        this
    }

    fun stop(): RecordingState = copy(status = RecordingStatus.STOPPING)

    fun finalized(uri: Uri?): RecordingState = copy(
        status = RecordingStatus.IDLE,
        durationSeconds = 0L,
        frameCount = 0L,
        mostRecentUri = uri ?: mostRecentUri,
        errorMessage = null
    )

    fun error(message: String): RecordingState = copy(
        status = RecordingStatus.ERROR,
        durationSeconds = 0L,
        frameCount = 0L,
        errorMessage = message
    )
}
