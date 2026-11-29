package com.tulip.app.ui.breakdown

import android.graphics.Bitmap
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.tulip.app.data.model.BreakdownConfig
import com.tulip.app.util.BreakdownProcessor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class BreakdownUiState(
    val stagedConfig: BreakdownConfig = BreakdownConfig.DEFAULT,
    val smoothedBitmap: Bitmap? = null,
    val isComputingSmoothing: Boolean = false
)

class BreakdownViewModel : ViewModel() {

    private val _uiState = MutableStateFlow(BreakdownUiState())
    val uiState: StateFlow<BreakdownUiState> = _uiState.asStateFlow()

    private var sourceBitmap: Bitmap? = null
    private var smoothingCallback: ((Bitmap) -> Unit)? = null
    private var smoothnessJob: Job? = null

    fun initialize(
        committedConfig: BreakdownConfig,
        cachedSmoothedBitmap: Bitmap? = null,
        referenceBitmap: Bitmap? = null,
        onSmoothingComputed: ((Bitmap) -> Unit)? = null
    ) {
        smoothnessJob?.cancel()
        smoothnessJob = null
        sourceBitmap = referenceBitmap
        smoothingCallback = onSmoothingComputed

        _uiState.update {
            it.copy(
                stagedConfig = committedConfig,
                smoothedBitmap = cachedSmoothedBitmap,
                isComputingSmoothing = cachedSmoothedBitmap == null && referenceBitmap != null
            )
        }

        if (cachedSmoothedBitmap == null && referenceBitmap != null) {
            smoothnessJob = viewModelScope.launch {
                val result = withContext(Dispatchers.Default) {
                    BreakdownProcessor.process(referenceBitmap, committedConfig.smoothness)
                }
                _uiState.update {
                    it.copy(
                        smoothedBitmap = result.smoothedBitmap,
                        isComputingSmoothing = false
                    )
                }
                onSmoothingComputed?.invoke(result.smoothedBitmap)
            }
        }
    }

    fun setCutOut(cutOut: Boolean) {
        _uiState.update {
            it.copy(stagedConfig = it.stagedConfig.withCutOut(cutOut))
        }
    }

    fun incrementSteps() {
        _uiState.update {
            val maxAllowed = it.stagedConfig.maxSteps
            val nextSteps = (it.stagedConfig.steps + 1).coerceAtMost(maxAllowed)
            it.copy(stagedConfig = it.stagedConfig.withSteps(nextSteps))
        }
    }

    fun decrementSteps() {
        _uiState.update {
            val nextSteps = (it.stagedConfig.steps - 1).coerceAtLeast(it.stagedConfig.minSteps)
            it.copy(stagedConfig = it.stagedConfig.withSteps(nextSteps))
        }
    }

    fun setExposure(exposure: Float) {
        _uiState.update {
            it.copy(stagedConfig = it.stagedConfig.withExposure(exposure))
        }
    }

    fun setSmoothness(smoothness: Float) {
        val nextConfig = _uiState.value.stagedConfig.withSmoothness(smoothness)
        _uiState.update { it.copy(stagedConfig = nextConfig) }

        val refBmp = sourceBitmap ?: return
        smoothnessJob?.cancel()
        smoothnessJob = viewModelScope.launch {
            delay(30L)
            val result = withContext(Dispatchers.Default) {
                BreakdownProcessor.process(refBmp, nextConfig.smoothness)
            }
            // Swap atomically without ever clearing the previous valid smoothedBitmap first
            _uiState.update {
                it.copy(
                    smoothedBitmap = result.smoothedBitmap,
                    isComputingSmoothing = false
                )
            }
            smoothingCallback?.invoke(result.smoothedBitmap)
        }
    }

    fun getStagedConfig(): BreakdownConfig = _uiState.value.stagedConfig

    override fun onCleared() {
        super.onCleared()
        smoothnessJob?.cancel()
    }
}
