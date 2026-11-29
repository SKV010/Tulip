package com.tulip.app

import com.tulip.app.data.model.RecordingFormat
import com.tulip.app.data.model.RecordingState
import com.tulip.app.data.model.RecordingStatus
import com.tulip.app.data.model.TimelapseInterval
import com.tulip.app.util.RecordingUtils
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar

class TimelapseTest {

    // --- Timestamp & Clip Math Tests ---

    @Test
    fun timestampMath_calculatesCorrectSequentialMicroseconds() {
        // At 30 fps, each frame is 1_000_000 / 30 = 33333.33 us
        assertEquals(0L, RecordingUtils.calculateFrameTimestampUs(0L, 30))
        assertEquals(33_333L, RecordingUtils.calculateFrameTimestampUs(1L, 30))
        assertEquals(66_666L, RecordingUtils.calculateFrameTimestampUs(2L, 30))
        assertEquals(1_000_000L, RecordingUtils.calculateFrameTimestampUs(30L, 30))
        assertEquals(2_000_000L, RecordingUtils.calculateFrameTimestampUs(60L, 30))
        assertEquals(60_000_000L, RecordingUtils.calculateFrameTimestampUs(1800L, 30))
    }

    @Test
    fun clipDuration_calculatesCorrectSeconds() {
        assertEquals(0L, RecordingUtils.calculateClipDurationSeconds(0L, 30))
        assertEquals(0L, RecordingUtils.calculateClipDurationSeconds(29L, 30))
        assertEquals(1L, RecordingUtils.calculateClipDurationSeconds(30L, 30))
        assertEquals(1L, RecordingUtils.calculateClipDurationSeconds(45L, 30))
        assertEquals(2L, RecordingUtils.calculateClipDurationSeconds(60L, 30))
        assertEquals(120L, RecordingUtils.calculateClipDurationSeconds(3600L, 30))
    }

    @Test
    fun formatClipDuration_formatsExpectedDisplay() {
        assertEquals("00:00", RecordingUtils.formatClipDuration(0L, 30))
        assertEquals("00:00", RecordingUtils.formatClipDuration(29L, 30))
        assertEquals("00:01", RecordingUtils.formatClipDuration(30L, 30))
        assertEquals("00:03", RecordingUtils.formatClipDuration(90L, 30))
        assertEquals("01:00", RecordingUtils.formatClipDuration(1800L, 30))
        assertEquals("01:00:00", RecordingUtils.formatClipDuration(108_000L, 30))
    }

    @Test
    fun timelapseIndicatorText_formatsExpectedLayout() {
        assertEquals(
            "00:05 • 5 frames (clip 00:00)",
            RecordingUtils.formatTimelapseIndicatorText(5L, 5L, 30)
        )
        assertEquals(
            "00:40 • 40 frames (clip 00:01)",
            RecordingUtils.formatTimelapseIndicatorText(40L, 40L, 30)
        )
        assertEquals(
            "01:00:00 • 3600 frames (clip 02:00)",
            RecordingUtils.formatTimelapseIndicatorText(3600L, 3600L, 30)
        )
    }

    // --- Timelapse Interval Option Tests ---

    @Test
    fun timelapseInterval_propertiesMatchSpecification() {
        assertEquals(0.5f, TimelapseInterval.HALF_SECOND.intervalSeconds, 0.001f)
        assertEquals(500L, TimelapseInterval.HALF_SECOND.intervalMillis)
        assertEquals("0.5 s", TimelapseInterval.HALF_SECOND.label)

        assertEquals(1.0f, TimelapseInterval.ONE_S.intervalSeconds, 0.001f)
        assertEquals(1000L, TimelapseInterval.ONE_S.intervalMillis)
        assertEquals("1 s", TimelapseInterval.ONE_S.label)

        assertEquals(2.0f, TimelapseInterval.TWO_S.intervalSeconds, 0.001f)
        assertEquals(2000L, TimelapseInterval.TWO_S.intervalMillis)
        assertEquals("2 s", TimelapseInterval.TWO_S.label)

        assertEquals(5.0f, TimelapseInterval.FIVE_S.intervalSeconds, 0.001f)
        assertEquals(5000L, TimelapseInterval.FIVE_S.intervalMillis)
        assertEquals("5 s", TimelapseInterval.FIVE_S.label)

        assertEquals(TimelapseInterval.ONE_S, TimelapseInterval.DEFAULT)
    }

    @Test
    fun timelapseInterval_fromLabel_parsesCorrectly() {
        assertEquals(TimelapseInterval.HALF_SECOND, TimelapseInterval.fromLabel("0.5 s"))
        assertEquals(TimelapseInterval.ONE_S, TimelapseInterval.fromLabel("1 s"))
        assertEquals(TimelapseInterval.TWO_S, TimelapseInterval.fromLabel("2 s"))
        assertEquals(TimelapseInterval.FIVE_S, TimelapseInterval.fromLabel("5 s"))
        assertEquals(TimelapseInterval.ONE_S, TimelapseInterval.fromLabel("unknown"))
        assertEquals(TimelapseInterval.ONE_S, TimelapseInterval.fromLabel(null))
    }

    @Test
    fun timelapseInterval_fromSeconds_parsesCorrectly() {
        assertEquals(TimelapseInterval.HALF_SECOND, TimelapseInterval.fromSeconds(0.5f))
        assertEquals(TimelapseInterval.ONE_S, TimelapseInterval.fromSeconds(1.0f))
        assertEquals(TimelapseInterval.TWO_S, TimelapseInterval.fromSeconds(2.0f))
        assertEquals(TimelapseInterval.FIVE_S, TimelapseInterval.fromSeconds(5.0f))
        assertEquals(TimelapseInterval.ONE_S, TimelapseInterval.fromSeconds(99.0f))
    }

    // --- Target Dimension Math Tests ---

    @Test
    fun calculateTargetDimensions_respectsMaxLongSideAndEvenDimensions() {
        // Standard 1080p within maxLongSide 1920
        val (w1, h1) = RecordingUtils.calculateTargetDimensions(1080, 1920, maxLongSide = 1920)
        assertEquals(1080, w1)
        assertEquals(1920, h1)
        assertTrue(w1 % 2 == 0)
        assertTrue(h1 % 2 == 0)

        // 4K portrait 2160x3840 scaled down to 1920 long side
        val (w2, h2) = RecordingUtils.calculateTargetDimensions(2160, 3840, maxLongSide = 1920)
        assertEquals(1080, w2)
        assertEquals(1920, h2)
        assertTrue(w2 % 2 == 0)
        assertTrue(h2 % 2 == 0)

        // 4:3 image 4000x3000 scaled down to 1920 on long side
        val (w3, h3) = RecordingUtils.calculateTargetDimensions(4000, 3000, maxLongSide = 1920)
        assertEquals(1920, w3)
        assertEquals(1440, h3)
        assertTrue(w3 % 2 == 0)
        assertTrue(h3 % 2 == 0)

        // Odd source dimension coerced to even integers
        val (w4, h4) = RecordingUtils.calculateTargetDimensions(721, 1281, maxLongSide = 1920)
        assertTrue(w4 % 2 == 0)
        assertTrue(h4 % 2 == 0)

        // 20:9 screen 1080x2400 (e.g. vivo I2302) scales to 864x1920
        val (w5, h5) = RecordingUtils.calculateTargetDimensions(1080, 2400, maxLongSide = 1920)
        assertEquals(864, w5)
        assertEquals(1920, h5)
        assertTrue(w5 % 2 == 0)
        assertTrue(h5 % 2 == 0)
    }

    // --- File Name Generation Tests ---

    @Test
    fun fileNameFormat_timelapse_matchesStandardPattern() {
        val fileName = RecordingUtils.generateTimelapseFileName()
        val regex = Regex("^Tulip_TL_\\d{8}_\\d{6}\\.mp4$")
        assertTrue("Generated filename '$fileName' must match $regex", regex.matches(fileName))
    }

    @Test
    fun fileNameFormat_timelapse_encodesExplicitDateCorrectly() {
        val calendar = Calendar.getInstance()
        calendar.set(2026, Calendar.NOVEMBER, 18, 15, 45, 12)
        val explicitDate = calendar.time

        val fileName = RecordingUtils.generateTimelapseFileName(explicitDate)
        assertEquals("Tulip_TL_20261118_154512.mp4", fileName)
    }

    // --- State Machine Tests for Both Formats ---

    @Test
    fun recordingState_normalVideoTransitions() {
        var state = RecordingState()
        assertEquals(RecordingFormat.NormalVideo, state.format)
        assertFalse(state.isRecording)

        state = state.start(RecordingFormat.NormalVideo)
        assertTrue(state.isRecording)
        assertEquals(RecordingStatus.RECORDING, state.status)
        assertEquals(RecordingFormat.NormalVideo, state.format)
        assertEquals(0L, state.frameCount)

        state = state.tick()
        assertEquals(1L, state.durationSeconds)

        state = state.stop()
        assertFalse(state.isRecording)
        assertEquals(RecordingStatus.STOPPING, state.status)

        state = state.finalized(null)
        assertFalse(state.isRecording)
        assertEquals(RecordingStatus.IDLE, state.status)
    }

    @Test
    fun recordingState_timelapseTransitionsAndFrameCount() {
        val format = RecordingFormat.Timelapse(TimelapseInterval.HALF_SECOND)
        var state = RecordingState()

        state = state.start(format)
        assertTrue(state.isRecording)
        assertEquals(RecordingStatus.RECORDING, state.status)
        assertEquals(format, state.format)
        assertEquals(0L, state.frameCount)
        assertEquals(0L, state.clipDurationSeconds)

        // Record 30 frames
        repeat(30) {
            state = state.recordFrame()
        }
        assertEquals(30L, state.frameCount)
        assertEquals(1L, state.clipDurationSeconds)

        // Record another 30 frames (60 total -> 2 s clip)
        repeat(30) {
            state = state.recordFrame()
        }
        assertEquals(60L, state.frameCount)
        assertEquals(2L, state.clipDurationSeconds)

        state = state.stop()
        assertFalse(state.isRecording)
        assertEquals(RecordingStatus.STOPPING, state.status)

        state = state.finalized(null)
        assertFalse(state.isRecording)
        assertEquals(RecordingStatus.IDLE, state.status)
    }
}
