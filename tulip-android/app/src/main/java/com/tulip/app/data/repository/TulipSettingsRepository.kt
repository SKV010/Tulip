package com.tulip.app.data.repository

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import com.tulip.app.data.model.EditorLayout
import com.tulip.app.data.model.GestureSensitivity
import com.tulip.app.data.model.TulipSettings
import com.tulip.app.data.model.TulipTheme
import com.tulip.app.data.tulipDataStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

class TulipSettingsRepository internal constructor(
    private val dataStore: DataStore<Preferences>,
    scope: CoroutineScope
) {
    private object Keys {
        val THEME_ID = stringPreferencesKey("settings_theme_id")
        val EDITOR_LAYOUT = stringPreferencesKey("settings_editor_layout")
        val STUDIO_AUTO_DISCOVER = booleanPreferencesKey("settings_studio_auto_discover")
        val STUDIO_MANUAL_HOST = stringPreferencesKey("settings_studio_manual_host")
        val KEEP_SCREEN_AWAKE = booleanPreferencesKey("settings_keep_screen_awake")
        val DEFAULT_LINE_ART_DARK_BG = booleanPreferencesKey("settings_default_lineart_dark_bg")
        val HAPTIC_FEEDBACK_ENABLED = booleanPreferencesKey("settings_haptic_feedback_enabled")
        val GESTURE_SENSITIVITY = floatPreferencesKey("settings_gesture_sensitivity")
        val CONFIRM_BACK_WHILE_RENDERING = booleanPreferencesKey("settings_confirm_back_while_rendering")
        val KEEP_RENDERING_IN_BACKGROUND = booleanPreferencesKey("settings_keep_rendering_in_background")
    }

    val settings: StateFlow<TulipSettings> = dataStore.data
        .map { prefs -> mapPreferences(prefs) }
        .stateIn(
            scope = scope,
            started = SharingStarted.Eagerly,
            initialValue = TulipSettings()
        )

    private fun mapPreferences(prefs: Preferences): TulipSettings {
        val defaults = TulipSettings()
        val rawSensitivity = prefs[Keys.GESTURE_SENSITIVITY] ?: defaults.gestureSensitivity
        val normalizedSensitivity = GestureSensitivity.fromFactor(rawSensitivity).factor
        val normalizedTheme = TulipTheme.fromId(prefs[Keys.THEME_ID]).id
        val normalizedLayout = EditorLayout.fromId(prefs[Keys.EDITOR_LAYOUT])
        return TulipSettings(
            themeId = normalizedTheme,
            editorLayout = normalizedLayout,
            studioAutoDiscover = prefs[Keys.STUDIO_AUTO_DISCOVER] ?: defaults.studioAutoDiscover,
            studioManualHost = prefs[Keys.STUDIO_MANUAL_HOST] ?: defaults.studioManualHost,
            keepScreenAwake = prefs[Keys.KEEP_SCREEN_AWAKE] ?: defaults.keepScreenAwake,
            defaultLineArtDarkBg = prefs[Keys.DEFAULT_LINE_ART_DARK_BG] ?: defaults.defaultLineArtDarkBg,
            hapticFeedbackEnabled = prefs[Keys.HAPTIC_FEEDBACK_ENABLED] ?: defaults.hapticFeedbackEnabled,
            gestureSensitivity = normalizedSensitivity,
            confirmBackWhileRendering = prefs[Keys.CONFIRM_BACK_WHILE_RENDERING]
                ?: defaults.confirmBackWhileRendering,
            keepRenderingInBackground = prefs[Keys.KEEP_RENDERING_IN_BACKGROUND]
                ?: defaults.keepRenderingInBackground
        )
    }

    suspend fun setThemeId(themeId: String) {
        val normalized = TulipTheme.fromId(themeId).id
        dataStore.edit { it[Keys.THEME_ID] = normalized }
    }

    suspend fun setEditorLayout(layout: EditorLayout) {
        dataStore.edit { it[Keys.EDITOR_LAYOUT] = layout.id }
    }

    suspend fun setStudioAutoDiscover(enabled: Boolean) {
        dataStore.edit { it[Keys.STUDIO_AUTO_DISCOVER] = enabled }
    }

    suspend fun setStudioManualHost(host: String) {
        dataStore.edit { it[Keys.STUDIO_MANUAL_HOST] = host.trim() }
    }

    suspend fun setKeepScreenAwake(enabled: Boolean) {
        dataStore.edit { it[Keys.KEEP_SCREEN_AWAKE] = enabled }
    }

    suspend fun setDefaultLineArtDarkBg(dark: Boolean) {
        dataStore.edit { it[Keys.DEFAULT_LINE_ART_DARK_BG] = dark }
    }

    suspend fun setHapticFeedbackEnabled(enabled: Boolean) {
        dataStore.edit { it[Keys.HAPTIC_FEEDBACK_ENABLED] = enabled }
    }

    suspend fun setGestureSensitivity(factor: Float) {
        val normalized = GestureSensitivity.fromFactor(factor).factor
        dataStore.edit { it[Keys.GESTURE_SENSITIVITY] = normalized }
    }

    suspend fun setConfirmBackWhileRendering(enabled: Boolean) {
        dataStore.edit { it[Keys.CONFIRM_BACK_WHILE_RENDERING] = enabled }
    }

    suspend fun setKeepRenderingInBackground(enabled: Boolean) {
        dataStore.edit { it[Keys.KEEP_RENDERING_IN_BACKGROUND] = enabled }
    }

    suspend fun resetAll() {
        dataStore.edit { prefs ->
            prefs.remove(Keys.THEME_ID)
            prefs.remove(Keys.EDITOR_LAYOUT)
            prefs.remove(Keys.STUDIO_AUTO_DISCOVER)
            prefs.remove(Keys.STUDIO_MANUAL_HOST)
            prefs.remove(Keys.KEEP_SCREEN_AWAKE)
            prefs.remove(Keys.DEFAULT_LINE_ART_DARK_BG)
            prefs.remove(Keys.HAPTIC_FEEDBACK_ENABLED)
            prefs.remove(Keys.GESTURE_SENSITIVITY)
            prefs.remove(Keys.CONFIRM_BACK_WHILE_RENDERING)
            prefs.remove(Keys.KEEP_RENDERING_IN_BACKGROUND)
        }
    }

    companion object {
        @Volatile
        private var instance: TulipSettingsRepository? = null

        fun getInstance(context: Context): TulipSettingsRepository {
            return instance ?: synchronized(this) {
                instance ?: TulipSettingsRepository(
                    dataStore = context.applicationContext.tulipDataStore,
                    scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
                ).also { instance = it }
            }
        }
    }
}
