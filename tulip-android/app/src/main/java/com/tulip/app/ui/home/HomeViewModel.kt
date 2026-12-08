package com.tulip.app.ui.home

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.tulip.app.data.model.SavedImage
import com.tulip.app.data.repository.SavedImageRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class HomeUiState(
    val isBookmarkSheetOpen: Boolean = false,
    val isSettingsDialogOpen: Boolean = false,
    val isImporting: Boolean = false
)

class HomeViewModel(application: Application) : AndroidViewModel(application) {

    private val repository = SavedImageRepository(application)

    private val _uiState = MutableStateFlow(HomeUiState())
    val uiState: StateFlow<HomeUiState> = _uiState.asStateFlow()

    val savedImages: StateFlow<List<SavedImage>> = repository.savedImagesFlow.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    fun onBookmarkClicked() {
        _uiState.value = _uiState.value.copy(isBookmarkSheetOpen = true)
    }

    fun onDismissBookmark() {
        _uiState.value = _uiState.value.copy(isBookmarkSheetOpen = false)
    }

    fun onSettingsClicked() {
        _uiState.value = _uiState.value.copy(isSettingsDialogOpen = true)
    }

    fun onDismissSettings() {
        _uiState.value = _uiState.value.copy(isSettingsDialogOpen = false)
    }

    fun importImageFromUri(
        uri: Uri,
        onError: (Throwable) -> Unit = {},
        onSaved: (String) -> Unit
    ) {
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isImporting = true)
            try {
                val saved = repository.saveImageFromUri(uri)
                onSaved(saved.filePath)
            } catch (t: Throwable) {
                onError(t)
            } finally {
                _uiState.value = _uiState.value.copy(isImporting = false)
            }
        }
    }

    fun deleteImage(id: String) {
        viewModelScope.launch {
            repository.deleteSavedImage(id)
        }
    }
}
