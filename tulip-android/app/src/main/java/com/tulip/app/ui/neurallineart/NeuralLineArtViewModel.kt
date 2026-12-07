package com.tulip.app.ui.neurallineart

import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import androidx.compose.runtime.MutableFloatState
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.tulip.app.BuildConfig
import com.tulip.app.data.model.FilterControlDef
import com.tulip.app.data.model.NeuralLineArtControls
import com.tulip.app.data.model.NeuralLineArtState
import com.tulip.app.data.model.NeuralStylePreset
import com.tulip.app.data.model.NeuralStylePresets
import com.tulip.app.data.repository.PreferencesRepository
import com.tulip.app.data.repository.TulipSettingsRepository
import com.tulip.app.service.NeuralRenderForegroundService
import com.tulip.app.ui.filter.ScrubParameter
import com.tulip.app.ui.filter.TwoAxisConstants
import com.tulip.app.ui.filter.TwoAxisHapticType
import com.tulip.app.util.DebugTelemetry
import com.tulip.app.util.NeuralLineArtProcessor
import com.tulip.app.util.NeuralStudioClient
import com.tulip.app.util.SketchGuideProcessor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class NeuralLineArtUiState(
    val imagePath: String = "",
    val selectedStyleId: String? = null,
    val availableStyles: List<NeuralStylePreset> = NeuralStylePresets.ALL,
    val cachedStyleIds: Set<String> = emptySet(),
    val styleRevisions: Map<String, Long> = emptyMap(),
    val activeControlIndex: Int = 0,
    val highlightedControlIndex: Int = 0,
    val isVerticalMenuOpen: Boolean = false,
    val isScrubbing: Boolean = false,
    val isCompareHolding: Boolean = false,
    val isParameterSheetOpen: Boolean = false,
    val hasCompletedVerticalGesture: Boolean = false,
    val hasCompletedHorizontalGesture: Boolean = false,
    val currentValues: Map<String, Float> = NeuralLineArtControls.defaultValues(),
    val perStyleValues: Map<String, Map<String, Float>> = emptyMap(),
    val renderedThumbnails: Map<String, Bitmap> = emptyMap(),
    val previewWorkingBitmap: Bitmap? = null,
    val contourBitmap: Bitmap? = null,
    val isStudioAvailable: Boolean = false,
    val queuedStyleIds: Set<String> = emptySet(),
    val activeRenderingStyleId: String? = null,
    val queuedStyleOrder: List<String> = emptyList(),
    val renderingStyleId: String? = null,
    val controls: List<FilterControlDef> = NeuralLineArtControls.ALL_CONTROLS
) {
    val isStudioRendering: Boolean
        get() = selectedStyleId != null && selectedStyleId in queuedStyleIds

    val isFirstRunHintVisible: Boolean
        get() = !hasCompletedVerticalGesture || !hasCompletedHorizontalGesture

    val isApplyReady: Boolean
        get() = selectedStyleId != null && !isStudioRendering && contourBitmap != null
}

class NeuralLineArtViewModel(application: Application) : AndroidViewModel(application) {

    private val preferencesRepository = PreferencesRepository(application)
    private val settingsRepository = TulipSettingsRepository.getInstance(application)

    private val _uiState = MutableStateFlow(NeuralLineArtUiState())
    val uiState: StateFlow<NeuralLineArtUiState> = _uiState.asStateFlow()

    private val _hapticEvents = MutableSharedFlow<TwoAxisHapticType>(extraBufferCapacity = 16)
    val hapticEvents: SharedFlow<TwoAxisHapticType> = _hapticEvents.asSharedFlow()

    private var referenceBitmap: Bitmap? = null
    private var currentImagePath: String = ""
    private var studioContourCallback: ((Bitmap?, Bitmap) -> Unit)? = null
    private var resolvedStudioTarget: Pair<String, Int>? = null
    private var stagedValues: MutableMap<String, Float> = NeuralLineArtControls.defaultValues().toMutableMap()
    private val styleValuesMap = mutableMapOf<String, Map<String, Float>>()
    private val contourCache = mutableMapOf<String, Bitmap>()
    private val thumbnailCache = mutableMapOf<String, Bitmap>()
    private var proxyJob: Job? = null
    private var restoreJob: Job? = null
    private var studioProbeJob: Job? = null
    private var fastQueuePollJob: Job? = null
    private val studioJobs = mutableMapOf<String, Job>()
    private val renderScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private fun loadCachedStyleCatalog(): List<NeuralStylePreset> {
        val prefs = getApplication<Application>().getSharedPreferences("tulip_studio_prefs", Context.MODE_PRIVATE)
        val raw = prefs.getString("cached_style_catalog", null) ?: return NeuralStylePresets.ALL
        val parsed = NeuralStudioClient.parseStyleCatalogJson(raw)
        return if (parsed.isNotEmpty()) {
            parsed.map { NeuralStylePreset(it.id, it.name, it.shortCode) }
        } else {
            NeuralStylePresets.ALL
        }
    }

    private fun saveCachedStyleCatalog(tiles: List<NeuralStudioClient.StudioStyleTile>) {
        val prefs = getApplication<Application>().getSharedPreferences("tulip_studio_prefs", Context.MODE_PRIVATE)
        prefs.edit()
            .putString("cached_style_catalog", NeuralStudioClient.serializeStyleCatalogJson(tiles))
            .apply()
    }

    val liveParamStates: Map<String, MutableFloatState> = buildMap {
        NeuralLineArtControls.ALL_CONTROLS.forEach { def ->
            put(def.id, mutableFloatStateOf(def.default))
        }
    }

    val activeControlRawValue = mutableFloatStateOf(100f)
    val activeControlDisplayValue = mutableFloatStateOf(100f)
    val liveMenuPosition = mutableFloatStateOf(0f)
    val liveMenuVisible = mutableStateOf(false)
    val liveHighlightedIndex = mutableIntStateOf(0)
    val liveActiveControlIndex = mutableIntStateOf(0)

    init {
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
        imagePath: String,
        committedState: NeuralLineArtState,
        cachedContourBitmap: Bitmap? = null,
        onContourComputed: ((Bitmap?, Bitmap) -> Unit)? = null
    ) {
        val isSameImage = imagePath.isNotBlank() &&
            imagePath == currentImagePath &&
            referenceBitmap === rawBitmap

        referenceBitmap = rawBitmap
        currentImagePath = imagePath
        studioContourCallback = onContourComputed
        rawBitmap?.prepareToDraw()

        if (isSameImage) {
            liveMenuVisible.value = false
            liveMenuPosition.floatValue = 0f
            val effectiveStyleId = _uiState.value.selectedStyleId
            val existingContour = if (effectiveStyleId != null) {
                contourCache[effectiveStyleId] ?: cachedContourBitmap
            } else {
                null
            }
            if (effectiveStyleId != null && existingContour != null) {
                existingContour.prepareToDraw()
                contourCache[effectiveStyleId] = existingContour
            }
            _uiState.update {
                it.copy(
                    contourBitmap = existingContour ?: if (effectiveStyleId != null) it.contourBitmap else null,
                    renderedThumbnails = thumbnailCache.toMap(),
                    perStyleValues = styleValuesMap.toMap(),
                    isVerticalMenuOpen = false,
                    isScrubbing = false,
                    isCompareHolding = false,
                    isParameterSheetOpen = false
                )
            }
            if (_uiState.value.previewWorkingBitmap == null && rawBitmap != null) {
                buildPreviewProxyAsync(rawBitmap)
            }
            return
        }

        proxyJob?.cancel()
        restoreJob?.cancel()
        studioProbeJob?.cancel()
        fastQueuePollJob?.cancel()
        studioJobs.values.forEach { it.cancel() }
        studioJobs.clear()
        contourCache.clear()
        thumbnailCache.clear()

        val sanitized = committedState.sanitized()
        stagedValues = sanitized.values.toMutableMap()
        liveMenuVisible.value = false
        liveHighlightedIndex.intValue = 0
        liveActiveControlIndex.intValue = 0
        liveMenuPosition.floatValue = 0f
        syncAllLiveStates(0)

        cachedContourBitmap?.prepareToDraw()
        val syncedStyles = loadCachedStyleCatalog()
        val effectiveStyleId = if (syncedStyles.any { it.id == sanitized.styleId }) {
            sanitized.styleId
        } else {
            syncedStyles.firstOrNull()?.id ?: NeuralStylePresets.DEFAULT_STYLE_ID
        }
        if (cachedContourBitmap != null) {
            contourCache[effectiveStyleId] = cachedContourBitmap
        }

        styleValuesMap.clear()
        if (!NeuralLineArtControls.isNeutral(sanitized.values)) {
            styleValuesMap[effectiveStyleId] = sanitized.values
        }

        val hasInitialSelection = sanitized.isEnabled || cachedContourBitmap != null
        _uiState.update {
            it.copy(
                imagePath = imagePath,
                selectedStyleId = if (hasInitialSelection) effectiveStyleId else null,
                availableStyles = syncedStyles,
                cachedStyleIds = emptySet(),
                styleRevisions = emptyMap(),
                activeControlIndex = 0,
                highlightedControlIndex = 0,
                isVerticalMenuOpen = false,
                isScrubbing = false,
                isCompareHolding = false,
                isParameterSheetOpen = false,
                currentValues = stagedValues.toMap(),
                perStyleValues = styleValuesMap.toMap(),
                renderedThumbnails = emptyMap(),
                previewWorkingBitmap = null,
                contourBitmap = cachedContourBitmap,
                queuedStyleIds = emptySet(),
                activeRenderingStyleId = null,
                queuedStyleOrder = emptyList(),
                renderingStyleId = null
            )
        }

        // Smart offline restore from per-image, per-style disk cache
        restoreJob = viewModelScope.launch(Dispatchers.IO) {
            val app = getApplication<Application>()
            val cachedIds = NeuralLineArtProcessor.getCachedStyleIds(app, imagePath)
            val targetStyleId = when {
                sanitized.styleId in cachedIds -> sanitized.styleId
                cachedIds.isNotEmpty() -> {
                    NeuralStylePresets.ALL.firstOrNull { it.id in cachedIds }?.id
                        ?: cachedIds.first()
                }
                else -> sanitized.styleId
            }
            val loadedContour = if (targetStyleId in cachedIds) {
                NeuralLineArtProcessor.loadCachedContour(app, imagePath, targetStyleId)
            } else {
                null
            }
            val loadedThumbs = LinkedHashMap<String, Bitmap>(cachedIds.size)
            for (id in cachedIds) {
                val thumb = NeuralLineArtProcessor.loadCachedThumbnail(app, imagePath, id, maxDim = 768)
                if (thumb != null) {
                    thumb.prepareToDraw()
                    loadedThumbs[id] = thumb
                }
            }
            withContext(Dispatchers.Main) {
                if (!isActive || referenceBitmap !== rawBitmap) return@withContext
                loadedContour?.prepareToDraw()
                if (loadedContour != null) {
                    contourCache[targetStyleId] = loadedContour
                }
                thumbnailCache.putAll(loadedThumbs)
                _uiState.update { state ->
                    val shouldSelectRestored = (sanitized.isEnabled || state.selectedStyleId != null) && loadedContour != null
                    state.copy(
                        selectedStyleId = if (shouldSelectRestored) targetStyleId else state.selectedStyleId,
                        cachedStyleIds = cachedIds,
                        renderedThumbnails = thumbnailCache.toMap(),
                        contourBitmap = if (shouldSelectRestored) loadedContour else state.contourBitmap
                    )
                }
                if (sanitized.isEnabled && loadedContour != null) {
                    studioContourCallback?.invoke(rawBitmap, loadedContour)
                }
            }
        }

        // Background PC Studio reachability & style catalog sync poll (3.5s interval, non-blocking)
        studioProbeJob = viewModelScope.launch {
            var lastSyncedTheme: Pair<Pair<String, Int>, String>? = null
            while (isActive) {
                val settings = settingsRepository.settings.value
                val savedHost = preferencesRepository.lastStudioHostFlow.firstOrNull()
                val target = NeuralStudioClient.resolveStudioTarget(
                    lastSavedHost = savedHost,
                    autoDiscover = settings.studioAutoDiscover,
                    manualHost = settings.studioManualHost
                )
                if (!isActive) break
                resolvedStudioTarget = target
                if (target != null) {
                    val formatted = NeuralStudioClient.formatHostAndPort(target.first, target.second)
                    if (formatted != savedHost) {
                        preferencesRepository.setLastStudioHost(formatted)
                    }
                }
                val healthInfo = if (target != null) {
                    NeuralStudioClient.fetchHealthInfo(target.first, target.second, timeoutMs = 1500)
                } else {
                    NeuralStudioClient.StudioHealthInfo(false, null)
                }
                if (!isActive) break
                if (target != null && healthInfo.isOk) {
                    val key = target to settings.themeId
                    if (lastSyncedTheme != key) {
                        if (NeuralStudioClient.syncTheme(target.first, target.second, settings.themeId)) {
                            lastSyncedTheme = key
                        }
                    }
                }
                val catalog = healthInfo.styleCatalog
                if (healthInfo.isOk && catalog != null && catalog.isNotEmpty()) {
                    withContext(Dispatchers.IO) {
                        saveCachedStyleCatalog(catalog)
                    }
                    val newStyles = catalog.map { NeuralStylePreset(it.id, it.name, it.shortCode) }
                    _uiState.update { st ->
                        val curSelected = st.selectedStyleId
                        val stillVisible = curSelected != null && newStyles.any { it.id == curSelected }
                        val nextSelected = when {
                            curSelected == null -> null
                            stillVisible || curSelected in st.queuedStyleIds -> curSelected
                            else -> null
                        }
                        st.copy(
                            isStudioAvailable = true,
                            availableStyles = newStyles,
                            selectedStyleId = nextSelected,
                            activeRenderingStyleId = healthInfo.activeStyle,
                            queuedStyleOrder = healthInfo.queuedStyles
                        )
                    }
                } else {
                    _uiState.update {
                        it.copy(
                            isStudioAvailable = target != null,
                            activeRenderingStyleId = if (healthInfo.isOk) healthInfo.activeStyle else null,
                            queuedStyleOrder = if (healthInfo.isOk) healthInfo.queuedStyles else emptyList()
                        )
                    }
                }
                delay(3500L)
            }
        }

        if (rawBitmap != null) {
            buildPreviewProxyAsync(rawBitmap)
        }
    }

    private fun buildPreviewProxyAsync(rawBitmap: Bitmap) {
        proxyJob?.cancel()
        proxyJob = viewModelScope.launch(Dispatchers.Default) {
            val workingPreview = SketchGuideProcessor.scaleToWorking1024(
                rawBitmap,
                TwoAxisConstants.PREVIEW_PROXY_MAX_DIM
            )
            if (BuildConfig.DEBUG) {
                DebugTelemetry.logInfo(
                    "NEURAL_BITMAPS",
                    "raw=${rawBitmap.width}x${rawBitmap.height} proxy=${workingPreview.width}x${workingPreview.height}"
                )
            }
            withContext(Dispatchers.Main) {
                if (!isActive || referenceBitmap !== rawBitmap) return@withContext
                workingPreview.prepareToDraw()
                _uiState.update { it.copy(previewWorkingBitmap = workingPreview) }
            }
        }
    }

    fun onSelectStyle(styleId: String, allowToggle: Boolean = true) {
        val safeStyle = NeuralStylePresets.sanitizeStyleId(styleId)
        val state = _uiState.value
        if (allowToggle && safeStyle == state.selectedStyleId) {
            _uiState.update {
                it.copy(
                    selectedStyleId = null,
                    contourBitmap = null
                )
            }
            _hapticEvents.tryEmit(TwoAxisHapticType.SELECTION_TICK)
            return
        }
        if (!allowToggle &&
            safeStyle == state.selectedStyleId &&
            safeStyle in state.cachedStyleIds &&
            state.contourBitmap != null &&
            !state.isStudioRendering
        ) {
            return
        }

        val isCached = safeStyle in state.cachedStyleIds
        if (isCached) {
            val rawBitmap = referenceBitmap
            val styleVals = applyStyleSelectionValues(safeStyle)
            val inMemoryContour = contourCache[safeStyle]
            _uiState.update {
                it.copy(
                    selectedStyleId = safeStyle,
                    contourBitmap = inMemoryContour,
                    currentValues = styleVals
                )
            }
            _hapticEvents.tryEmit(TwoAxisHapticType.SELECTION_TICK)
            if (inMemoryContour != null) {
                studioContourCallback?.invoke(rawBitmap, inMemoryContour)
                return
            }
            viewModelScope.launch(Dispatchers.IO) {
                val loaded = NeuralLineArtProcessor.loadCachedContour(
                    context = getApplication(),
                    imagePath = currentImagePath,
                    styleId = safeStyle
                )
                val thumb = loaded?.let { createGalleryThumbnail(it) }
                withContext(Dispatchers.Main) {
                    if (!isActive || referenceBitmap !== rawBitmap) return@withContext
                    if (loaded != null) {
                        loaded.prepareToDraw()
                        thumb?.prepareToDraw()
                        contourCache[safeStyle] = loaded
                        if (thumb != null) {
                            thumbnailCache[safeStyle] = thumb
                        }
                        val isStillSelected = _uiState.value.selectedStyleId == safeStyle
                        _uiState.update {
                            it.copy(
                                contourBitmap = if (isStillSelected) loaded else it.contourBitmap,
                                renderedThumbnails = thumbnailCache.toMap()
                            )
                        }
                        if (isStillSelected) {
                            studioContourCallback?.invoke(rawBitmap, loaded)
                        }
                    } else if (_uiState.value.isStudioAvailable) {
                        renderStyleOnStudio(safeStyle)
                    }
                }
            }
            return
        }

        if (safeStyle in state.queuedStyleIds || studioJobs[safeStyle]?.isActive == true) {
            val styleVals = applyStyleSelectionValues(safeStyle)
            _uiState.update {
                it.copy(
                    selectedStyleId = safeStyle,
                    renderingStyleId = safeStyle,
                    currentValues = styleVals
                )
            }
            _hapticEvents.tryEmit(TwoAxisHapticType.SELECTION_TICK)
            return
        }

        if (!state.isStudioAvailable) {
            return
        }
        renderStyleOnStudio(safeStyle)
    }

    /**
     * Forces a fresh PC Studio render for an already-cached style without deleting
     * the existing preview until the new PNG arrives.
     */
    fun rerenderStyle(styleId: String) {
        val safeStyle = NeuralStylePresets.sanitizeStyleId(styleId)
        val state = _uiState.value
        if (!state.isStudioAvailable) return
        if (safeStyle in state.queuedStyleIds || studioJobs[safeStyle]?.isActive == true) return
        renderStyleOnStudio(safeStyle)
    }

    private fun renderStyleOnStudio(styleId: String) {
        val rawBitmap = referenceBitmap ?: return
        if (studioJobs[styleId]?.isActive == true) return
        val previousStyleId = _uiState.value.selectedStyleId
        _uiState.update {
            it.copy(
                selectedStyleId = styleId,
                queuedStyleIds = it.queuedStyleIds + styleId,
                renderingStyleId = styleId
            )
        }
        _hapticEvents.tryEmit(TwoAxisHapticType.SELECTION_TICK)

        ensureFastQueuePolling()

        if (settingsRepository.settings.value.keepRenderingInBackground) {
            NeuralRenderForegroundService.start(getApplication())
        }

        val job = renderScope.launch {
            try {
                val settings = settingsRepository.settings.value
                val savedHost = preferencesRepository.lastStudioHostFlow.firstOrNull()
                val target = resolvedStudioTarget ?: NeuralStudioClient.resolveStudioTarget(
                    lastSavedHost = savedHost,
                    autoDiscover = settings.studioAutoDiscover,
                    manualHost = settings.studioManualHost
                )
                if (target == null) {
                    _uiState.update {
                        val remaining = it.queuedStyleIds - styleId
                        it.copy(
                            selectedStyleId = if (it.selectedStyleId == styleId) previousStyleId else it.selectedStyleId,
                            isStudioAvailable = false,
                            queuedStyleIds = remaining,
                            renderingStyleId = remaining.firstOrNull()
                        )
                    }
                    return@launch
                }
                resolvedStudioTarget = target
                val formatted = NeuralStudioClient.formatHostAndPort(target.first, target.second)
                if (formatted != savedHost) {
                    preferencesRepository.setLastStudioHost(formatted)
                }

                val pngBytes = NeuralStudioClient.renderContourPng(
                    host = target.first,
                    sourceBitmap = rawBitmap,
                    styleId = styleId,
                    port = target.second
                )
                val contour = withContext(Dispatchers.Default) {
                    NeuralLineArtProcessor.saveStudioContour(
                        context = getApplication(),
                        imagePath = currentImagePath,
                        styleId = styleId,
                        studioPngBytes = pngBytes
                    )
                }
                val thumb = withContext(Dispatchers.Default) {
                    createGalleryThumbnail(contour)
                }
                withContext(Dispatchers.Main) {
                    if (!isActive || referenceBitmap !== rawBitmap) return@withContext
                    contour.prepareToDraw()
                    thumb.prepareToDraw()
                    contourCache[styleId] = contour
                    thumbnailCache[styleId] = thumb
                    val isCurrentlySelected = _uiState.value.selectedStyleId == styleId
                    _uiState.update {
                        val remaining = it.queuedStyleIds - styleId
                        val nextRev = (it.styleRevisions[styleId] ?: 0L) + 1L
                        it.copy(
                            cachedStyleIds = it.cachedStyleIds + styleId,
                            styleRevisions = it.styleRevisions + (styleId to nextRev),
                            renderedThumbnails = thumbnailCache.toMap(),
                            contourBitmap = if (isCurrentlySelected) contour else it.contourBitmap,
                            isStudioAvailable = true,
                            queuedStyleIds = remaining,
                            renderingStyleId = remaining.firstOrNull()
                        )
                    }
                    if (isCurrentlySelected) {
                        studioContourCallback?.invoke(rawBitmap, contour)
                    }
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                if (BuildConfig.DEBUG) {
                    Log.w("NeuralLineArtVM", "PC Studio render failed for style=$styleId", t)
                }
                _uiState.update {
                    val remaining = it.queuedStyleIds - styleId
                    it.copy(
                        selectedStyleId = if (it.selectedStyleId == styleId) previousStyleId else it.selectedStyleId,
                        queuedStyleIds = remaining,
                        renderingStyleId = remaining.firstOrNull()
                    )
                }
            } finally {
                studioJobs.remove(styleId)
                if (studioJobs.isEmpty()) {
                    NeuralRenderForegroundService.stop(getApplication())
                }
            }
        }
        studioJobs[styleId] = job
    }

    private fun ensureFastQueuePolling() {
        if (fastQueuePollJob?.isActive == true) return
        fastQueuePollJob = renderScope.launch {
            while (isActive && (studioJobs.isNotEmpty() || _uiState.value.queuedStyleIds.isNotEmpty())) {
                val target = resolvedStudioTarget
                if (target != null) {
                    val info = withContext(Dispatchers.IO) {
                        NeuralStudioClient.fetchHealthInfo(target.first, target.second, timeoutMs = 1200)
                    }
                    if (!isActive) break
                    if (info.isOk) {
                        _uiState.update {
                            it.copy(
                                activeRenderingStyleId = info.activeStyle,
                                queuedStyleOrder = info.queuedStyles
                            )
                        }
                    }
                }
                delay(1000L)
            }
            if (isActive) {
                _uiState.update {
                    it.copy(
                        activeRenderingStyleId = null,
                        queuedStyleOrder = emptyList()
                    )
                }
            }
        }
    }

    private fun createGalleryThumbnail(contour: Bitmap, maxDim: Int = 768): Bitmap {
        val w = contour.width
        val h = contour.height
        if (w <= maxDim && h <= maxDim) return contour
        val scale = maxDim.toFloat() / maxOf(w, h).toFloat()
        val dstW = (w * scale).toInt().coerceAtLeast(1)
        val dstH = (h * scale).toInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(contour, dstW, dstH, true)
    }

    private fun applyStyleSelectionValues(styleId: String): Map<String, Float> {
        val next = styleValuesMap[styleId] ?: NeuralLineArtControls.defaultValues()
        stagedValues = next.toMutableMap()
        syncAllLiveStates(liveActiveControlIndex.intValue)
        return next
    }

    fun onResetParamsToDefaults(styleId: String): Boolean {
        val state = _uiState.value
        val defaults = NeuralLineArtControls.defaultValues()
        val hadStyleOverride = styleValuesMap.remove(styleId) != null
        val isSelected = styleId == state.selectedStyleId
        if (!hadStyleOverride && (!isSelected || stagedValues == defaults)) return false
        if (isSelected) {
            stagedValues = defaults.toMutableMap()
            syncAllLiveStates(liveActiveControlIndex.intValue)
        }
        _uiState.update {
            it.copy(
                currentValues = if (isSelected) defaults else it.currentValues,
                perStyleValues = styleValuesMap.toMap()
            )
        }
        return true
    }

    fun onSelectControlIndex(index: Int, emitHaptic: Boolean = true) {
        val controls = _uiState.value.controls
        if (index in controls.indices) {
            val wasMenuOpen = liveMenuVisible.value
            syncAllLiveStates(index)
            if (!wasMenuOpen) {
                liveMenuPosition.floatValue = index.toFloat()
            }
            liveActiveControlIndex.intValue = index
            liveHighlightedIndex.intValue = index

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
                _hapticEvents.tryEmit(TwoAxisHapticType.SELECTION_TICK)
            }
            markVerticalGestureCompleted()
        }
    }

    fun onRawValueUpdate(paramId: String, rawValue: Float) {
        liveParamStates[paramId]?.floatValue = rawValue
        activeControlRawValue.floatValue = rawValue
    }

    fun onValueLiveUpdate(paramId: String, newValue: Float) {
        stagedValues[paramId] = newValue
        activeControlDisplayValue.floatValue = newValue
    }

    fun onCommitScrub(paramId: String, prevValue: Float, nextValue: Float) {
        stagedValues[paramId] = nextValue
        val activeIdx = liveActiveControlIndex.intValue
        syncAllLiveStates(activeIdx)
        val snapshot = stagedValues.toMap()
        val selectedId = _uiState.value.selectedStyleId
        if (selectedId != null) {
            if (NeuralLineArtControls.isNeutral(snapshot)) {
                styleValuesMap.remove(selectedId)
            } else {
                styleValuesMap[selectedId] = snapshot
            }
        }
        _uiState.update {
            it.copy(
                isScrubbing = false,
                activeControlIndex = activeIdx,
                highlightedControlIndex = activeIdx,
                currentValues = snapshot,
                perStyleValues = styleValuesMap.toMap()
            )
        }
        markHorizontalGestureCompleted()
    }

    private fun syncAllLiveStates(controlIndex: Int) {
        val controls = NeuralLineArtControls.ALL_CONTROLS
        for (i in controls.indices) {
            val def = controls[i]
            liveParamStates[def.id]?.floatValue = stagedValues[def.id] ?: def.default
        }
        val def = controls.getOrNull(controlIndex)
        val activeVal = if (def != null) (stagedValues[def.id] ?: def.default) else 0f
        activeControlRawValue.floatValue = activeVal
        activeControlDisplayValue.floatValue = activeVal
    }

    fun onMenuRawScroll(rawIndexFloat: Float) {
        liveMenuPosition.floatValue = rawIndexFloat
    }

    fun onMenuVisibilityChange(visible: Boolean, highlightedIndex: Int) {
        val activeIdx = liveActiveControlIndex.intValue
        val previewIndex = if (visible) highlightedIndex else activeIdx
        syncAllLiveStates(previewIndex)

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
            syncAllLiveStates(activeIdx)
            val snapshot = stagedValues.toMap()
            val selectedId = _uiState.value.selectedStyleId
            if (selectedId != null) {
                if (NeuralLineArtControls.isNeutral(snapshot)) {
                    styleValuesMap.remove(selectedId)
                } else {
                    styleValuesMap[selectedId] = snapshot
                }
            }
            _uiState.update {
                it.copy(
                    isScrubbing = false,
                    activeControlIndex = activeIdx,
                    highlightedControlIndex = activeIdx,
                    currentValues = snapshot,
                    perStyleValues = styleValuesMap.toMap()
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

    fun buildScrubParameters(): List<ScrubParameter> {
        return NeuralLineArtControls.ALL_CONTROLS.map { def ->
            ScrubParameter(
                id = def.id,
                label = def.label,
                min = def.min,
                max = def.max,
                defaultValue = def.default,
                value = stagedValues[def.id] ?: def.default,
                step = def.step
            )
        }
    }

    fun getCommittedState(): NeuralLineArtState {
        val state = _uiState.value
        val selectedId = state.selectedStyleId
        return NeuralLineArtState(
            isEnabled = selectedId != null,
            styleId = selectedId ?: NeuralStylePresets.DEFAULT_STYLE_ID,
            values = state.currentValues.toMap()
        ).sanitized()
    }

    private fun markVerticalGestureCompleted() {
        if (!_uiState.value.hasCompletedVerticalGesture) {
            viewModelScope.launch {
                preferencesRepository.setCompletedVerticalGesture(true)
            }
        }
    }

    private fun markHorizontalGestureCompleted() {
        if (!_uiState.value.hasCompletedHorizontalGesture) {
            viewModelScope.launch {
                preferencesRepository.setCompletedHorizontalGesture(true)
            }
        }
    }

    fun onAppBackgrounded() {
        if (studioJobs.isEmpty() && _uiState.value.queuedStyleIds.isEmpty()) return
        if (settingsRepository.settings.value.keepRenderingInBackground) {
            NeuralRenderForegroundService.start(getApplication())
        } else {
            cancelPendingWork()
        }
    }

    fun cancelPendingWork() {
        proxyJob?.cancel()
        restoreJob?.cancel()
        studioProbeJob?.cancel()
        fastQueuePollJob?.cancel()
        studioJobs.values.forEach { it.cancel() }
        studioJobs.clear()
        NeuralRenderForegroundService.stop(getApplication())
        _uiState.update {
            it.copy(
                queuedStyleIds = emptySet(),
                activeRenderingStyleId = null,
                queuedStyleOrder = emptyList(),
                renderingStyleId = null
            )
        }
    }

    override fun onCleared() {
        super.onCleared()
        cancelPendingWork()
        renderScope.cancel()
    }
}
