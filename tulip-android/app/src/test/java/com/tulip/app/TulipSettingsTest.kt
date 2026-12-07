package com.tulip.app

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.tulip.app.data.model.EditorLayout
import com.tulip.app.data.model.GestureSensitivity
import com.tulip.app.data.model.TulipSettings
import com.tulip.app.data.model.TulipTheme
import com.tulip.app.data.repository.TulipSettingsRepository
import com.tulip.app.ui.settings.SettingsViewModel
import com.tulip.app.util.NeuralStudioClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class TulipSettingsTest {

    @get:Rule
    val tmpFolder = TemporaryFolder()

    @Test
    fun defaults_matchSpecification() {
        val defaults = TulipSettings()
        assertEquals("tulip_dark", defaults.themeId)
        assertEquals(EditorLayout.DEFAULT, defaults.editorLayout)
        assertTrue(defaults.studioAutoDiscover)
        assertEquals("", defaults.studioManualHost)
        assertTrue(defaults.keepScreenAwake)
        assertFalse(defaults.defaultLineArtDarkBg)
        assertTrue(defaults.hapticFeedbackEnabled)
        assertEquals(1.0f, defaults.gestureSensitivity, 0.0001f)
        assertTrue(defaults.confirmBackWhileRendering)
        assertTrue(defaults.keepRenderingInBackground)
    }

    @Test
    fun tulipTheme_mapsIdsAndFallsBackToTulipDark() {
        assertEquals(5, TulipTheme.entries.size)
        assertEquals(TulipTheme.TULIP_DARK, TulipTheme.fromId("tulip_dark"))
        assertEquals(TulipTheme.OBSIDIAN_MONO, TulipTheme.fromId("obsidian_mono"))
        assertEquals(TulipTheme.GRAPHITE, TulipTheme.fromId("graphite"))
        assertEquals(TulipTheme.MIDNIGHT, TulipTheme.fromId("midnight"))
        assertEquals(TulipTheme.PAPER_LIGHT, TulipTheme.fromId("paper_light"))
        assertEquals(TulipTheme.TULIP_DARK, TulipTheme.fromId("unknown_theme"))
        assertEquals(TulipTheme.TULIP_DARK, TulipTheme.fromId(null))
    }

    @Test
    fun editorLayout_mapsIdsAndFallsBackToDefault() {
        assertEquals(2, EditorLayout.entries.size)
        assertEquals(EditorLayout.DEFAULT, EditorLayout.fromId("default"))
        assertEquals(EditorLayout.NEW_LAYOUT, EditorLayout.fromId("new_layout"))
        assertEquals(EditorLayout.DEFAULT, EditorLayout.fromId("unknown"))
        assertEquals(EditorLayout.DEFAULT, EditorLayout.fromId(null))
        assertEquals("Default", EditorLayout.DEFAULT.label)
        assertEquals("New layout", EditorLayout.NEW_LAYOUT.label)
    }

    @Test
    fun gestureSensitivity_mapsFactorsCorrectly() {
        assertEquals(GestureSensitivity.LOW, GestureSensitivity.fromFactor(0.65f))
        assertEquals(GestureSensitivity.MEDIUM, GestureSensitivity.fromFactor(1.0f))
        assertEquals(GestureSensitivity.HIGH, GestureSensitivity.fromFactor(1.4f))
        assertEquals(GestureSensitivity.LOW, GestureSensitivity.fromFactor(0.5f))
        assertEquals(GestureSensitivity.HIGH, GestureSensitivity.fromFactor(2.0f))
    }

    @Test
    fun repository_persistsUpdatesAndResetsToDefaults() = runBlocking {
        val prefsFile = tmpFolder.newFile("tulip_settings_test.preferences_pb")
        val scope1 = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val dataStore1 = PreferenceDataStoreFactory.create(
            scope = scope1,
            produceFile = { prefsFile }
        )
        val repo1 = TulipSettingsRepository(dataStore1, scope1)

        // Initial defaults
        assertEquals(TulipSettings(), repo1.settings.first())

        // Update every setting
        repo1.setThemeId(TulipTheme.PAPER_LIGHT.id)
        repo1.setEditorLayout(EditorLayout.NEW_LAYOUT)
        repo1.setStudioAutoDiscover(false)
        repo1.setStudioManualHost("  10.35.113.15:8765  ")
        repo1.setKeepScreenAwake(false)
        repo1.setDefaultLineArtDarkBg(true)
        repo1.setHapticFeedbackEnabled(false)
        repo1.setGestureSensitivity(GestureSensitivity.HIGH.factor)
        repo1.setConfirmBackWhileRendering(false)
        repo1.setKeepRenderingInBackground(false)

        val updated = repo1.settings.first { !it.studioAutoDiscover && !it.confirmBackWhileRendering && !it.keepRenderingInBackground }
        assertEquals("paper_light", updated.themeId)
        assertEquals(EditorLayout.NEW_LAYOUT, updated.editorLayout)
        assertFalse(updated.studioAutoDiscover)
        assertEquals("10.35.113.15:8765", updated.studioManualHost)
        assertFalse(updated.keepScreenAwake)
        assertTrue(updated.defaultLineArtDarkBg)
        assertFalse(updated.hapticFeedbackEnabled)
        assertEquals(1.4f, updated.gestureSensitivity, 0.0001f)
        assertFalse(updated.confirmBackWhileRendering)
        assertFalse(updated.keepRenderingInBackground)

        // Reset all
        repo1.resetAll()
        val reset = repo1.settings.first { it.studioAutoDiscover && it.studioManualHost.isEmpty() }
        assertEquals(TulipSettings(), reset)
        assertEquals("tulip_dark", reset.themeId)

        scope1.cancel()
    }

    @Test
    fun parseHostAndPort_handlesValidAndInvalidInputs() {
        assertEquals("10.35.113.15" to 8765, NeuralStudioClient.parseHostAndPort("10.35.113.15:8765"))
        assertEquals("192.168.1.5" to 9000, NeuralStudioClient.parseHostAndPort("http://192.168.1.5:9000/"))
        assertEquals("192.168.1.5" to 8765, NeuralStudioClient.parseHostAndPort("192.168.1.5"))
        assertNull(NeuralStudioClient.parseHostAndPort(""))
        assertNull(NeuralStudioClient.parseHostAndPort("   "))
        assertNull(NeuralStudioClient.parseHostAndPort("192.168.1.5:99999"))
        assertNull(NeuralStudioClient.parseHostAndPort(":8765"))
    }

    @Test
    fun formatByteSize_formatsHumanReadableUnits() {
        assertEquals("0 B", SettingsViewModel.formatByteSize(0L))
        assertEquals("512 B", SettingsViewModel.formatByteSize(512L))
        assertEquals("1.5 KB", SettingsViewModel.formatByteSize(1536L))
        assertEquals("1.0 MB", SettingsViewModel.formatByteSize(1024L * 1024L))
    }
}
