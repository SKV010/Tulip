package com.tulip.app.ui.settings

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.tulip.app.data.model.EditorLayout
import com.tulip.app.data.model.TulipSettings
import com.tulip.app.data.repository.PreferencesRepository
import com.tulip.app.data.repository.TulipSettingsRepository
import com.tulip.app.util.NeuralLineArtProcessor
import com.tulip.app.util.NeuralStudioClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

sealed interface StudioConnectionState {
    data object Checking : StudioConnectionState
    data class Connected(val host: String) : StudioConnectionState
    data object Offline : StudioConnectionState
}

data class SettingsUiState(
    val studioStatus: StudioConnectionState = StudioConnectionState.Checking,
    val manualHostInput: String = "",
    val isManualHostDirty: Boolean = false,
    val isSyncingStyles: Boolean = false,
    val syncStatusMessage: String? = null,
    val cacheSizeBytes: Long = 0L,
    val cachedRenderCount: Int = 0,
    val isClearingCache: Boolean = false
)

class SettingsViewModel(application: Application) : AndroidViewModel(application) {

    private val settingsRepository = TulipSettingsRepository.getInstance(application)
    private val preferencesRepository = PreferencesRepository(application)

    val settings: StateFlow<TulipSettings> = settingsRepository.settings

    private val _uiState = MutableStateFlow(
        SettingsUiState(manualHostInput = settingsRepository.settings.value.studioManualHost)
    )
    val uiState: StateFlow<SettingsUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            settingsRepository.settings.collect { current ->
                _uiState.update { state ->
                    if (!state.isManualHostDirty) {
                        state.copy(manualHostInput = current.studioManualHost)
                    } else {
                        state
                    }
                }
            }
        }
        refreshCacheStats()
        testStudioConnection()
    }

    fun refreshOnEnter() {
        refreshCacheStats()
        testStudioConnection()
    }

    fun testStudioConnection() {
        viewModelScope.launch {
            _uiState.update { it.copy(studioStatus = StudioConnectionState.Checking) }
            val current = settings.value
            val savedHost = preferencesRepository.lastStudioHostFlow.firstOrNull()
            val target = NeuralStudioClient.resolveStudioTarget(
                lastSavedHost = savedHost,
                autoDiscover = current.studioAutoDiscover,
                manualHost = current.studioManualHost
            )
            if (target != null) {
                val formatted = NeuralStudioClient.formatHostAndPort(target.first, target.second)
                if (formatted != savedHost) {
                    preferencesRepository.setLastStudioHost(formatted)
                }
                _uiState.update {
                    it.copy(studioStatus = StudioConnectionState.Connected(formatted))
                }
                NeuralStudioClient.syncTheme(target.first, target.second, current.themeId)
            } else {
                _uiState.update {
                    it.copy(studioStatus = StudioConnectionState.Offline)
                }
            }
        }
    }

    fun setStudioAutoDiscover(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.setStudioAutoDiscover(enabled)
            testStudioConnection()
        }
    }

    fun onManualHostInputChange(value: String) {
        _uiState.update {
            it.copy(
                manualHostInput = value,
                isManualHostDirty = true
            )
        }
    }

    fun saveManualHost() {
        val trimmed = _uiState.value.manualHostInput.trim()
        viewModelScope.launch {
            settingsRepository.setStudioManualHost(trimmed)
            _uiState.update {
                it.copy(
                    manualHostInput = trimmed,
                    isManualHostDirty = false
                )
            }
            testStudioConnection()
        }
    }

    fun syncStyleCatalog() {
        if (_uiState.value.isSyncingStyles) return
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isSyncingStyles = true,
                    syncStatusMessage = null
                )
            }
            val current = settings.value
            val savedHost = preferencesRepository.lastStudioHostFlow.firstOrNull()
            val target = NeuralStudioClient.resolveStudioTarget(
                lastSavedHost = savedHost,
                autoDiscover = current.studioAutoDiscover,
                manualHost = current.studioManualHost
            )
            if (target == null) {
                _uiState.update {
                    it.copy(
                        isSyncingStyles = false,
                        studioStatus = StudioConnectionState.Offline,
                        syncStatusMessage = "Studio offline"
                    )
                }
                return@launch
            }

            val formatted = NeuralStudioClient.formatHostAndPort(target.first, target.second)
            NeuralStudioClient.syncTheme(target.first, target.second, current.themeId)
            val catalog = NeuralStudioClient.fetchStyleCatalog(target.first, target.second)
                ?.takeIf { it.isNotEmpty() }
                ?: NeuralStudioClient.fetchHealthInfo(target.first, target.second).styleCatalog

            if (catalog != null && catalog.isNotEmpty()) {
                withContext(Dispatchers.IO) {
                    val file = File(getApplication<Application>().filesDir, "neural_style_catalog.json")
                    file.writeText(NeuralStudioClient.serializeStyleCatalogJson(catalog))
                }
                _uiState.update {
                    it.copy(
                        isSyncingStyles = false,
                        studioStatus = StudioConnectionState.Connected(formatted),
                        syncStatusMessage = "Synced ${catalog.size} styles"
                    )
                }
            } else {
                _uiState.update {
                    it.copy(
                        isSyncingStyles = false,
                        studioStatus = StudioConnectionState.Connected(formatted),
                        syncStatusMessage = "No styles returned"
                    )
                }
            }
        }
    }

    fun setThemeId(themeId: String) {
        viewModelScope.launch {
            settingsRepository.setThemeId(themeId)
            val current = settings.value
            val savedHost = preferencesRepository.lastStudioHostFlow.firstOrNull()
            val target = NeuralStudioClient.resolveStudioTarget(
                lastSavedHost = savedHost,
                autoDiscover = current.studioAutoDiscover,
                manualHost = current.studioManualHost
            )
            if (target != null) {
                NeuralStudioClient.syncTheme(target.first, target.second, themeId)
            }
        }
    }

    fun setKeepScreenAwake(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.setKeepScreenAwake(enabled)
        }
    }

    fun setDefaultLineArtDarkBg(dark: Boolean) {
        viewModelScope.launch {
            settingsRepository.setDefaultLineArtDarkBg(dark)
        }
    }

    fun setHapticFeedbackEnabled(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.setHapticFeedbackEnabled(enabled)
        }
    }

    fun setGestureSensitivity(factor: Float) {
        viewModelScope.launch {
            settingsRepository.setGestureSensitivity(factor)
        }
    }

    fun setConfirmBackWhileRendering(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.setConfirmBackWhileRendering(enabled)
        }
    }

    fun setKeepRenderingInBackground(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.setKeepRenderingInBackground(enabled)
        }
    }

    fun setEditorLayout(layout: EditorLayout) {
        viewModelScope.launch {
            settingsRepository.setEditorLayout(layout)
        }
    }

    fun refreshCacheStats() {
        viewModelScope.launch {
            val stats = withContext(Dispatchers.IO) {
                NeuralLineArtProcessor.getCacheStats(getApplication())
            }
            _uiState.update {
                it.copy(
                    cacheSizeBytes = stats.totalBytes,
                    cachedRenderCount = stats.pngCount
                )
            }
        }
    }

    fun clearRenderCache() {
        if (_uiState.value.isClearingCache) return
        viewModelScope.launch {
            _uiState.update { it.copy(isClearingCache = true) }
            val stats = withContext(Dispatchers.IO) {
                val app = getApplication<Application>()
                NeuralLineArtProcessor.clearDiskCache(app)
                NeuralLineArtProcessor.getCacheStats(app)
            }
            _uiState.update {
                it.copy(
                    isClearingCache = false,
                    cacheSizeBytes = stats.totalBytes,
                    cachedRenderCount = stats.pngCount
                )
            }
        }
    }

    fun resetAllSettings() {
        viewModelScope.launch {
            settingsRepository.resetAll()
            _uiState.update {
                it.copy(
                    manualHostInput = "",
                    isManualHostDirty = false,
                    syncStatusMessage = null
                )
            }
            testStudioConnection()
        }
    }

    companion object {
        fun formatByteSize(bytes: Long): String {
            if (bytes <= 0L) return "0 B"
            if (bytes < 1024L) return "$bytes B"
            val kb = bytes / 1024.0
            if (kb < 1024.0) return String.format(Locale.US, "%.1f KB", kb)
            val mb = kb / 1024.0
            if (mb < 1024.0) return String.format(Locale.US, "%.1f MB", mb)
            val gb = mb / 1024.0
            return String.format(Locale.US, "%.2f GB", gb)
        }
    }
}
