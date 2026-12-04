package com.tulip.app.data.repository

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.tulip.app.data.model.RecordingFormat
import com.tulip.app.data.model.RecordingQuality
import com.tulip.app.data.model.TimelapseInterval
import com.tulip.app.data.tulipDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

class PreferencesRepository(private val context: Context) {

    private val strobeWarningKey = booleanPreferencesKey("has_seen_strobe_warning")
    private val recordingQualityKey = stringPreferencesKey("recording_quality")
    private val recordingFirstUseKey = booleanPreferencesKey("has_seen_recording_first_use")
    private val recordingFormatKey = stringPreferencesKey("recording_format")
    private val timelapseIntervalKey = stringPreferencesKey("timelapse_interval")
    private val timelapseFirstUseKey = booleanPreferencesKey("has_seen_timelapse_first_use")
    private val completedVerticalGestureKey = booleanPreferencesKey("has_completed_vertical_gesture")
    private val completedHorizontalGestureKey = booleanPreferencesKey("has_completed_horizontal_gesture")
    private val lastStudioHostKey = stringPreferencesKey("last_studio_host")

    val hasSeenStrobeWarningFlow: Flow<Boolean> = context.tulipDataStore.data.map { preferences ->
        preferences[strobeWarningKey] ?: false
    }

    suspend fun setHasSeenStrobeWarning(seen: Boolean) {
        context.tulipDataStore.edit { preferences ->
            preferences[strobeWarningKey] = seen
        }
    }

    val recordingQualityFlow: Flow<RecordingQuality> = context.tulipDataStore.data.map { preferences ->
        val raw = preferences[recordingQualityKey]
        RecordingQuality.fromLabel(raw)
    }

    suspend fun setRecordingQuality(quality: RecordingQuality) {
        context.tulipDataStore.edit { preferences ->
            preferences[recordingQualityKey] = quality.label
        }
    }

    val hasSeenRecordingFirstUseFlow: Flow<Boolean> = context.tulipDataStore.data.map { preferences ->
        preferences[recordingFirstUseKey] ?: false
    }

    suspend fun setHasSeenRecordingFirstUse(seen: Boolean) {
        context.tulipDataStore.edit { preferences ->
            preferences[recordingFirstUseKey] = seen
        }
    }

    val recordingFormatFlow: Flow<String> = context.tulipDataStore.data.map { preferences ->
        preferences[recordingFormatKey] ?: "video"
    }

    suspend fun setRecordingFormat(format: String) {
        context.tulipDataStore.edit { preferences ->
            preferences[recordingFormatKey] = format
        }
    }

    val timelapseIntervalFlow: Flow<TimelapseInterval> = context.tulipDataStore.data.map { preferences ->
        val raw = preferences[timelapseIntervalKey]
        TimelapseInterval.fromLabel(raw)
    }

    suspend fun setTimelapseInterval(interval: TimelapseInterval) {
        context.tulipDataStore.edit { preferences ->
            preferences[timelapseIntervalKey] = interval.label
        }
    }

    val hasSeenTimelapseFirstUseFlow: Flow<Boolean> = context.tulipDataStore.data.map { preferences ->
        preferences[timelapseFirstUseKey] ?: false
    }

    suspend fun setHasSeenTimelapseFirstUse(seen: Boolean) {
        context.tulipDataStore.edit { preferences ->
            preferences[timelapseFirstUseKey] = seen
        }
    }

    val hasCompletedVerticalGestureFlow: Flow<Boolean> = context.tulipDataStore.data.map { preferences ->
        preferences[completedVerticalGestureKey] ?: false
    }

    suspend fun setCompletedVerticalGesture(completed: Boolean) {
        context.tulipDataStore.edit { preferences ->
            preferences[completedVerticalGestureKey] = completed
        }
    }

    val hasCompletedHorizontalGestureFlow: Flow<Boolean> = context.tulipDataStore.data.map { preferences ->
        preferences[completedHorizontalGestureKey] ?: false
    }

    suspend fun setCompletedHorizontalGesture(completed: Boolean) {
        context.tulipDataStore.edit { preferences ->
            preferences[completedHorizontalGestureKey] = completed
        }
    }

    val lastStudioHostFlow: Flow<String?> = context.tulipDataStore.data.map { preferences ->
        preferences[lastStudioHostKey]
    }

    suspend fun setLastStudioHost(host: String) {
        context.tulipDataStore.edit { preferences ->
            preferences[lastStudioHostKey] = host
        }
    }
}
