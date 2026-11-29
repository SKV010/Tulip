package com.tulip.app.ui.filter

import android.app.Application
import android.graphics.Bitmap
import android.util.Log
import androidx.compose.runtime.MutableFloatState
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.tulip.app.BuildConfig
import com.tulip.app.data.model.ActiveFilterState
import com.tulip.app.data.model.FilterControlDef
import com.tulip.app.data.model.FilterDescriptor
import com.tulip.app.data.model.FilterRegistry
import com.tulip.app.data.model.TraceColorMath
import com.tulip.app.data.repository.PreferencesRepository
import com.tulip.app.util.DebugTelemetry
import com.tulip.app.util.SketchGuideProcessor
import com.tulip.app.util.VisitFilterMemory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Filter tile UI data for the bottom tray.
 */
data class FilterTileUi(
    val id: String,
    val name: String,
    val thumbnail: Bitmap? = null
)

/**
 * Filter screen state.
 */
data class FilterUiState(
    val selectedTileId: String = FilterRegistry.ID_ORIGINAL,
    val availableTiles: List<FilterTileUi> = emptyList(),
    val activeControlIndex: Int = 0,
    val highlightedControlIndex: Int = 0,
    val isVerticalMenuOpen: Boolean = false,
    val isScrubbing: Boolean = false,
    val isCompareHolding: Boolean = false,
    val isParameterSheetOpen: Boolean = false,
    val hasCompletedVerticalGesture: Boolean = false,
    val hasCompletedHorizontalGesture: Boolean = false,
    val currentValues: Map<String, Float> = emptyMap(),
    val previewWorkingBitmap: Bitmap? = null,
    val sketchGuideBitmap: Bitmap? = null
) {
    val isOriginalSelected: Boolean
        get() = selectedTileId == FilterRegistry.ID_ORIGINAL

    val activeDescriptor: FilterDescriptor?
        get() = FilterRegistry.getDescriptor(selectedTileId)

    val activeControls: List<FilterControlDef>
        get() = activeDescriptor?.controls ?: emptyList()

    val currentControlDef: FilterControlDef?
        get() = activeControls.getOrNull(activeControlIndex)

    val previewedControlDef: FilterControlDef?
        get() = activeControls.getOrNull(
            if (isVerticalMenuOpen) highlightedControlIndex else activeControlIndex
        )

    val currentControlValue: Float
        get() = currentControlDef?.let { def ->
            currentValues[def.id] ?: def.default
        } ?: 0f

    val activeFilterState: ActiveFilterState?
        get() = if (isOriginalSelected) null else ActiveFilterState(selectedTileId, currentValues)

    val isFirstRunHintVisible: Boolean
        get() = !hasCompletedVerticalGesture || !hasCompletedHorizontalGesture
}

class FilterViewModel(application: Application) : AndroidViewModel(application) {

    private val preferencesRepository = PreferencesRepository(application)

    private val _uiState = MutableStateFlow(FilterUiState())
    val uiState: StateFlow<FilterUiState> = _uiState.asStateFlow()

    private val _hapticEvents = MutableSharedFlow<TwoAxisHapticType>(extraBufferCapacity = 16)
    val hapticEvents: SharedFlow<TwoAxisHapticType> = _hapticEvents.asSharedFlow()

    private var visitMemory: VisitFilterMemory = VisitFilterMemory(null)
    private var referenceBitmap: Bitmap? = null
    private var cachedThumbSource: Bitmap? = null
    private var proxyJob: Job? = null
    private var guideJob: Job? = null
    private var thumbJob: Job? = null

    // Pre-allocated live parameter pool across all registered filters read ONLY in draw/leaf scopes (0 recompositions/sec at 120 Hz)
    val liveParamStates: Map<String, MutableFloatState> = buildMap {
        FilterRegistry.ALL_FILTERS.forEach { descriptor ->
            descriptor.controls.forEach { control ->
                if (!containsKey(control.id)) {
                    put(control.id, mutableFloatStateOf(control.default))
                }
            }
        }
    }

    val activeControlRawValue = mutableFloatStateOf(100f)
    val activeControlDisplayValue = mutableFloatStateOf(100f)
    val liveMenuPosition = mutableFloatStateOf(0f)
    val liveMenuVisible = mutableStateOf(false)
    val liveHighlightedIndex = mutableIntStateOf(0)
    val liveActiveControlIndex = mutableIntStateOf(0)

    // Cached ~96px thumbnails
    private val thumbnailCache: MutableMap<String, Bitmap> = mutableMapOf()

    private fun buildAvailableTiles(): List<FilterTileUi> {
        return buildList {
            add(FilterTileUi(id = FilterRegistry.ID_ORIGINAL, name = "Original", thumbnail = thumbnailCache[FilterRegistry.ID_ORIGINAL]))
            FilterRegistry.ALL_FILTERS.forEach { descriptor ->
                add(FilterTileUi(id = descriptor.id, name = descriptor.name, thumbnail = thumbnailCache[descriptor.id]))
            }
        }
    }

    init {
        // Observe first-run gesture completion flags from DataStore
        viewModelScope.launch {
            preferencesRepository.hasCompletedVerticalGestureFlow.collect { completed ->
                _uiState.update { it.copy(hasCompletedVerticalGesture = completed) }
            }
        }
        viewModelScope.launch {
            preferencesRepository.hasCompletedHorizontalGestureFlow.collect { completed ->
                _uiState.update { it.copy(hasCompletedHorizontalGesture = completed) }
            }
        }
    }

    fun initialize(
        rawBitmap: Bitmap?,
        initialActiveFilter: ActiveFilterState? = null,
        cachedGuideBitmap: Bitmap? = null,
        onGuideComputed: ((Bitmap) -> Unit)? = null
    ) {
        val normalizedInitialFilter = if (initialActiveFilter?.filterId == FilterRegistry.ID_TRACE) {
            initialActiveFilter.copy(values = TraceColorMath.migrateLegacyTraceValues(initialActiveFilter.values))
        } else {
            initialActiveFilter
        }
        referenceBitmap = rawBitmap
        visitMemory = VisitFilterMemory(normalizedInitialFilter)
        rawBitmap?.prepareToDraw()

        proxyJob?.cancel()
        guideJob?.cancel()
        thumbJob?.cancel()

        if (rawBitmap !== cachedThumbSource) {
            thumbnailCache.clear()
            cachedThumbSource = rawBitmap
        }

        val selectedId = initialActiveFilter?.filterId ?: FilterRegistry.ID_ORIGINAL
        syncAllLiveStates(selectedId, 0)
        liveMenuVisible.value = false
        liveHighlightedIndex.intValue = 0
        liveActiveControlIndex.intValue = 0
        liveMenuPosition.floatValue = 0f

        val tiles = buildAvailableTiles()

        _uiState.update {
            it.copy(
                selectedTileId = selectedId,
                availableTiles = tiles,
                activeControlIndex = 0,
                highlightedControlIndex = 0,
                isVerticalMenuOpen = false,
                isScrubbing = false,
                isCompareHolding = false,
                isParameterSheetOpen = false,
                currentValues = visitMemory.getCurrentValues(),
                previewWorkingBitmap = null,
                sketchGuideBitmap = cachedGuideBitmap
            )
        }

        // Generate ~1024px working preview bitmap once off main thread and share it with SketchGuideProcessor
        if (rawBitmap != null) {
            proxyJob = viewModelScope.launch(Dispatchers.Default) {
                val workingPreview = SketchGuideProcessor.scaleToWorking1024(
                    rawBitmap,
                    TwoAxisConstants.PREVIEW_PROXY_MAX_DIM
                )
                if (BuildConfig.DEBUG) {
                    DebugTelemetry.logInfo(
                        "BITMAPS",
                        "raw=${rawBitmap.width}x${rawBitmap.height} proxy=${workingPreview.width}x${workingPreview.height}"
                    )
                }
                withContext(Dispatchers.Main) {
                    if (!isActive || referenceBitmap !== rawBitmap) return@withContext
                    workingPreview.prepareToDraw()
                    _uiState.update { it.copy(previewWorkingBitmap = workingPreview) }
                }
                if (cachedGuideBitmap == null &&
                    FilterRegistry.ALL_FILTERS.any { it.requiresGuideMap } &&
                    isActive &&
                    referenceBitmap === rawBitmap
                ) {
                    guideJob = launch(Dispatchers.Default) {
                        val result = SketchGuideProcessor.process(rawBitmap, preScaled1024 = workingPreview)
                        withContext(Dispatchers.Main) {
                            if (!isActive || referenceBitmap !== rawBitmap) return@withContext
                            result.guideBitmap.prepareToDraw()
                            _uiState.update { it.copy(sketchGuideBitmap = result.guideBitmap) }
                            onGuideComputed?.invoke(result.guideBitmap)
                        }
                    }
                }
            }
        }

        // Generate 96px thumbnails in background thread if not already cached
        val needsThumbnails = !thumbnailCache.containsKey(FilterRegistry.ID_ORIGINAL) ||
            FilterRegistry.ALL_FILTERS.any { !thumbnailCache.containsKey(it.id) }
        if (rawBitmap != null && needsThumbnails) {
            generateThumbnailsAsync(rawBitmap)
        }
    }

    private fun generateThumbnailsAsync(bitmap: Bitmap) {
        thumbJob = viewModelScope.launch(Dispatchers.Default) {
            val downscaled = SketchGuideProcessor.scaleToWorking1024(bitmap, SketchGuideProcessor.THUMB_SIZE)
            if (!isActive || referenceBitmap !== bitmap) return@launch

            thumbnailCache[FilterRegistry.ID_ORIGINAL] = downscaled

            val renderedThumbs = SketchGuideProcessor.renderAllThumbnails96(downscaled)
            renderedThumbs.forEach { (id, bmp) ->
                thumbnailCache[id] = bmp
            }
            val updatedTiles = buildAvailableTiles()

            withContext(Dispatchers.Main) {
                if (!isActive || referenceBitmap !== bitmap) return@withContext
                _uiState.update { state ->
                    state.copy(availableTiles = updatedTiles)
                }
            }
        }
    }

    fun onSelectTile(tileId: String) {
        if (_uiState.value.selectedTileId == tileId) return

        visitMemory.selectFilter(tileId)
        syncAllLiveStates(tileId, 0)
        liveMenuVisible.value = false
        liveHighlightedIndex.intValue = 0
        liveActiveControlIndex.intValue = 0
        liveMenuPosition.floatValue = 0f
        _uiState.update {
            it.copy(
                selectedTileId = tileId,
                activeControlIndex = 0,
                highlightedControlIndex = 0,
                isVerticalMenuOpen = false,
                isScrubbing = false,
                currentValues = visitMemory.getCurrentValues()
            )
        }
    }

    fun onResetToDefaults(emitHaptic: Boolean = true) {
        visitMemory.resetCurrentFilterToDefaults()
        val state = _uiState.value
        syncAllLiveStates(state.selectedTileId, liveActiveControlIndex.intValue)
        _uiState.update {
            it.copy(
                currentValues = visitMemory.getCurrentValues()
            )
        }
        if (emitHaptic) {
            triggerHaptic(TwoAxisHapticType.SELECTION_TICK)
        }
    }

    /**
     * Resets an adjustable filter tile to its default parameters when long-pressed.
     * Selects the tile first if another tile was active. Returns true if reset ran.
     */
    fun onResetTileToDefaults(tileId: String, emitHaptic: Boolean = false): Boolean {
        if (tileId == FilterRegistry.ID_ORIGINAL) return false
        val state = _uiState.value
        if (state.selectedTileId != tileId) {
            visitMemory.selectFilter(tileId)
        }
        visitMemory.resetCurrentFilterToDefaults()
        val keepControlIndex = if (state.selectedTileId == tileId) liveActiveControlIndex.intValue else 0
        syncAllLiveStates(tileId, keepControlIndex)
        liveMenuVisible.value = false
        liveHighlightedIndex.intValue = keepControlIndex
        liveActiveControlIndex.intValue = keepControlIndex
        liveMenuPosition.floatValue = keepControlIndex.toFloat()
        _uiState.update {
            it.copy(
                selectedTileId = tileId,
                activeControlIndex = keepControlIndex,
                highlightedControlIndex = keepControlIndex,
                isVerticalMenuOpen = false,
                isScrubbing = false,
                currentValues = visitMemory.getCurrentValues()
            )
        }
        if (emitHaptic) {
            triggerHaptic(TwoAxisHapticType.SELECTION_TICK)
        }
        return true
    }

    fun onSelectControlIndex(index: Int, emitHaptic: Boolean = true) {
        val state = _uiState.value
        val controls = state.activeControls
        if (index in controls.indices) {
            val wasMenuOpen = liveMenuVisible.value
            syncAllLiveStates(state.selectedTileId, index)
            if (!wasMenuOpen) {
                liveMenuPosition.floatValue = index.toFloat()
            }
            liveActiveControlIndex.intValue = index
            liveHighlightedIndex.intValue = index

            // Skip synchronous _uiState emission on vertical-menu finger lift so the exit fade suffers 0 recomposition stalls
            if (emitHaptic || !wasMenuOpen) {
                _uiState.update {
                    it.copy(
                        activeControlIndex = index,
                        highlightedControlIndex = index,
                        isVerticalMenuOpen = false
                    )
                }
            }
            if (emitHaptic) {
                triggerHaptic(TwoAxisHapticType.SELECTION_TICK)
            }
            markVerticalGestureCompleted()
        }
    }

    /**
     * Unsnapped float updates on every horizontal pointer event during scrub.
     * Mutates only primitive MutableFloatStates read in draw scopes (0 recompositions).
     */
    fun onRawValueUpdate(paramId: String, rawValue: Float) {
        updateLiveParamFloat(paramId, rawValue)
        activeControlRawValue.floatValue = rawValue
    }

    /**
     * Snapped step updates during active scrub.
     * Persists in VisitFilterMemory and updates the leaf HUD number state without emitting _uiState.
     */
    fun onValueLiveUpdate(paramId: String, newValue: Float) {
        visitMemory.updateControl(paramId, newValue)
        activeControlDisplayValue.floatValue = newValue
    }

    fun onCommitScrub(paramId: String, prevValue: Float, nextValue: Float) {
        visitMemory.updateControl(paramId, nextValue)
        val activeIdx = liveActiveControlIndex.intValue
        syncAllLiveStates(_uiState.value.selectedTileId, activeIdx)
        _uiState.update {
            it.copy(
                isScrubbing = false,
                activeControlIndex = activeIdx,
                highlightedControlIndex = activeIdx,
                currentValues = visitMemory.getCurrentValues()
            )
        }
        markHorizontalGestureCompleted()
    }

    private fun updateLiveParamFloat(paramId: String, value: Float) {
        liveParamStates[paramId]?.floatValue = value
    }

    private fun syncAllLiveStates(selectedId: String, controlIndex: Int) {
        val vals = visitMemory.getCurrentValues()
        val controls = FilterRegistry.getDescriptor(selectedId)?.controls ?: emptyList()
        for (i in controls.indices) {
            val def = controls[i]
            liveParamStates[def.id]?.floatValue = vals[def.id] ?: def.default
        }

        val def = controls.getOrNull(controlIndex)
        val activeVal = if (def != null) (vals[def.id] ?: def.default) else 0f
        activeControlRawValue.floatValue = activeVal
        activeControlDisplayValue.floatValue = activeVal
    }

    /**
     * Unsnapped vertical menu index position on every vertical pointer event.
     * Mutates only primitive MutableFloatState read inside graphicsLayer (0 recompositions).
     */
    fun onMenuRawScroll(rawIndexFloat: Float) {
        liveMenuPosition.floatValue = rawIndexFloat
    }

    fun onMenuVisibilityChange(visible: Boolean, highlightedIndex: Int) {
        val state = _uiState.value
        val activeIdx = liveActiveControlIndex.intValue
        val previewIndex = if (visible) highlightedIndex else activeIdx
        syncAllLiveStates(state.selectedTileId, previewIndex)

        liveMenuVisible.value = visible
        liveHighlightedIndex.intValue = previewIndex

        if (!visible && highlightedIndex != activeIdx) {
            markVerticalGestureCompleted()
        }
    }

    fun onCompareStateChange(isComparing: Boolean) {
        _uiState.update { it.copy(isCompareHolding = isComparing) }
    }

    fun onScrubStateChange(isScrubbing: Boolean) {
        if (isScrubbing) {
            _uiState.update { it.copy(isScrubbing = true) }
            markHorizontalGestureCompleted()
        } else {
            val state = _uiState.value
            if (!state.isScrubbing) return
            val activeIdx = liveActiveControlIndex.intValue
            syncAllLiveStates(state.selectedTileId, activeIdx)
            _uiState.update {
                it.copy(
                    isScrubbing = false,
                    activeControlIndex = activeIdx,
                    highlightedControlIndex = activeIdx,
                    currentValues = visitMemory.getCurrentValues()
                )
            }
        }
    }

    fun onToggleParameterSheet(open: Boolean) {
        val activeIdx = liveActiveControlIndex.intValue
        _uiState.update {
            it.copy(
                isParameterSheetOpen = open,
                activeControlIndex = activeIdx,
                highlightedControlIndex = activeIdx
            )
        }
    }

    fun triggerHaptic(type: TwoAxisHapticType) {
        if (BuildConfig.DEBUG) {
            val state = _uiState.value
            val def = state.activeControls.getOrNull(liveActiveControlIndex.intValue)
            val paramId = def?.id ?: "none"
            val paramVal = def?.let { visitMemory.getCurrentValues()[it.id] ?: it.default } ?: 0f
            Log.i("TulipHaptic", "Haptic triggered: $type for param=$paramId at value=$paramVal")
        }
        _hapticEvents.tryEmit(type)
    }

    fun markVerticalGestureCompleted() {
        if (!_uiState.value.hasCompletedVerticalGesture) {
            viewModelScope.launch {
                preferencesRepository.setCompletedVerticalGesture(true)
            }
        }
    }

    fun markHorizontalGestureCompleted() {
        if (!_uiState.value.hasCompletedHorizontalGesture) {
            viewModelScope.launch {
                preferencesRepository.setCompletedHorizontalGesture(true)
            }
        }
    }

    fun buildScrubParameters(): List<ScrubParameter> {
        val controls = _uiState.value.activeControls
        val values = visitMemory.getCurrentValues()
        return controls.map { def ->
            ScrubParameter(
                id = def.id,
                label = def.label,
                min = def.min,
                max = def.max,
                defaultValue = def.default,
                value = values[def.id] ?: def.default,
                step = def.step
            )
        }
    }

    fun getCommittedFilter(): ActiveFilterState? {
        return visitMemory.getCommittedFilterState()
    }

    override fun onCleared() {
        super.onCleared()
        proxyJob?.cancel()
        guideJob?.cancel()
        thumbJob?.cancel()
    }
}
