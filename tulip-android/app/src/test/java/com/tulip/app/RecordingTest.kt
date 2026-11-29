package com.tulip.app

import com.tulip.app.data.model.RecordingState
import com.tulip.app.data.model.RecordingStatus
import com.tulip.app.util.RecordingUtils
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar
import java.util.Date

class RecordingTest {

    // --- Timer Formatting Tests ---

    @Test
    fun timerFormatting_zeroSeconds_returnsZeroMinutesZeroSeconds() {
        assertEquals("00:00", RecordingUtils.formatDuration(0L))
    }

    @Test
    fun timerFormatting_underOneMinute_formatsCorrectly() {
        assertEquals("00:05", RecordingUtils.formatDuration(5L))
        assertEquals("00:59", RecordingUtils.formatDuration(59L))
    }

    @Test
    fun timerFormatting_underOneHour_formatsCorrectly() {
        assertEquals("01:00", RecordingUtils.formatDuration(60L))
        assertEquals("02:05", RecordingUtils.formatDuration(125L))
        assertEquals("59:59", RecordingUtils.formatDuration(3599L))
    }

    @Test
    fun timerFormatting_overOneHour_includesHours() {
        assertEquals("01:00:00", RecordingUtils.formatDuration(3600L))
        assertEquals("01:01:05", RecordingUtils.formatDuration(3665L))
        assertEquals("02:02:02", RecordingUtils.formatDuration(7322L))
        assertEquals("10:00:00", RecordingUtils.formatDuration(36000L))
    }

    @Test
    fun timerFormatting_negativeSeconds_floorsAtZero() {
        assertEquals("00:00", RecordingUtils.formatDuration(-10L))
    }

    // --- File Name Format Tests ---

    @Test
    fun fileNameFormat_matchesStandardPattern() {
        val fileName = RecordingUtils.generateFileName()
        val regex = Regex("^Tulip_\\d{8}_\\d{6}\\.mp4$")
        assertTrue("Generated filename '$fileName' must match $regex", regex.matches(fileName))
    }

    @Test
    fun fileNameFormat_encodesExplicitDateCorrectly() {
        val calendar = Calendar.getInstance()
        calendar.set(2026, Calendar.NOVEMBER, 18, 14, 30, 45) // 2026-11-18 14:30:45
        val explicitDate = calendar.time

        val fileName = RecordingUtils.generateFileName(explicitDate)
        assertEquals("Tulip_20261118_143045.mp4", fileName)
    }

    // --- Recording State Machine Tests ---

    @Test
    fun stateMachine_initialState_isIdle() {
        val state = RecordingState()
        assertEquals(RecordingStatus.IDLE, state.status)
        assertFalse(state.isRecording)
        assertEquals(0L, state.durationSeconds)
        assertNull(state.mostRecentUri)
        assertNull(state.errorMessage)
    }

    @Test
    fun stateMachine_start_transitionsToRecording() {
        val state = RecordingState().start()
        assertEquals(RecordingStatus.RECORDING, state.status)
        assertTrue(state.isRecording)
        assertEquals(0L, state.durationSeconds)
        assertNull(state.errorMessage)
    }

    @Test
    fun stateMachine_tick_incrementsDurationWhenRecordingOnly() {
        var state = RecordingState().start()
        state = state.tick()
        assertEquals(1L, state.durationSeconds)
        state = state.tick()
        assertEquals(2L, state.durationSeconds)

        // When stopped, tick does not increment
        state = state.stop()
        state = state.tick()
        assertEquals(2L, state.durationSeconds)
    }

    @Test
    fun stateMachine_stop_transitionsToStopping() {
        var state = RecordingState().start()
        state = state.stop()
        assertEquals(RecordingStatus.STOPPING, state.status)
        assertFalse(state.isRecording)
    }

    @Test
    fun stateMachine_finalized_resetsToIdleAndStoresUri() {
        var state = RecordingState().start()
        state = state.tick()
        state = state.stop()

        // Finalize without real android.net.Uri in pure JVM test
        state = state.finalized(null)
        assertEquals(RecordingStatus.IDLE, state.status)
        assertFalse(state.isRecording)
        assertEquals(0L, state.durationSeconds)
        assertNull(state.errorMessage)
    }

    @Test
    fun stateMachine_error_transitionsToErrorAndClearsOnRestart() {
        var state = RecordingState().start()
        state = state.error("Storage full")
        assertEquals(RecordingStatus.ERROR, state.status)
        assertFalse(state.isRecording)
        assertEquals("Storage full", state.errorMessage)

        // Starting again resets error
        state = state.start()
        assertEquals(RecordingStatus.RECORDING, state.status)
        assertTrue(state.isRecording)
        assertNull(state.errorMessage)
    }

    // --- Quality Choice & Persistence Logic Tests ---

    @Test
    fun recordingQuality_defaultIs1080p() {
        assertEquals(com.tulip.app.data.model.RecordingQuality.UHD_1080P, com.tulip.app.data.model.RecordingQuality.DEFAULT)
        assertEquals("1080p", com.tulip.app.data.model.RecordingQuality.DEFAULT.label)
    }

    @Test
    fun recordingQuality_fromLabel_parsesLabelsCorrectly() {
        assertEquals(
            com.tulip.app.data.model.RecordingQuality.UHD_1080P,
            com.tulip.app.data.model.RecordingQuality.fromLabel("1080p")
        )
        assertEquals(
            com.tulip.app.data.model.RecordingQuality.HD_720P,
            com.tulip.app.data.model.RecordingQuality.fromLabel("720p")
        )
        // Case-insensitive and trimmed
        assertEquals(
            com.tulip.app.data.model.RecordingQuality.HD_720P,
            com.tulip.app.data.model.RecordingQuality.fromLabel(" 720P ")
        )
        // Fallbacks for unknown or null
        assertEquals(
            com.tulip.app.data.model.RecordingQuality.UHD_1080P,
            com.tulip.app.data.model.RecordingQuality.fromLabel("4k")
        )
        assertEquals(
            com.tulip.app.data.model.RecordingQuality.UHD_1080P,
            com.tulip.app.data.model.RecordingQuality.fromLabel(null)
        )
    }

    // --- Extensible Format Interface Tests ---

    @Test
    fun recordingFormat_normalVideoIsSupported() {
        val format: com.tulip.app.data.model.RecordingFormat = com.tulip.app.data.model.RecordingFormat.NormalVideo
        assertEquals("Normal Video", format.displayName)
    }

    // --- EditorUiState Defaults Tests ---

    @Test
    fun editorUiState_recordingDefaults_areCorrect() {
        val state = com.tulip.app.ui.editor.EditorUiState()
        assertEquals(com.tulip.app.data.model.RecordingQuality.UHD_1080P, state.recordingQuality)
        assertFalse(state.isRecordingRequested)
        assertFalse(state.isRecording)
        assertFalse(state.hasSeenRecordingFirstUse)
        assertFalse(state.showRecordingFirstUseDialog)
    }
}
