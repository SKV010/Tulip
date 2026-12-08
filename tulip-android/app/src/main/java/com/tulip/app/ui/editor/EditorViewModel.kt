package com.tulip.app.ui.editor

import android.app.Application
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Log
import android.widget.Toast
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.toArgb
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.tulip.app.BuildConfig
import com.tulip.app.data.history.EditorAction
import com.tulip.app.data.history.UndoRedoManager
import com.tulip.app.data.model.EditorTransforms
import com.tulip.app.data.model.GRID_COLORS
import com.tulip.app.data.model.GestureTarget
import com.tulip.app.data.model.GridConfig
import com.tulip.app.data.model.GridType
import com.tulip.app.data.model.MoveTarget
import com.tulip.app.data.model.NeuralLineArtState
import com.tulip.app.data.model.Transform2D
import com.tulip.app.data.model.VisualModeRouter
import com.tulip.app.data.repository.PreferencesRepository
import com.tulip.app.ui.components.BottomTab
import com.tulip.app.ui.components.ToolSubMenu
import com.tulip.app.util.BreakdownEngine
import com.tulip.app.util.LayerTransformRouter
import com.tulip.app.util.StrobeUtils
import com.tulip.app.util.TimelapseEncoder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

data class EditorUiState(
    val imagePath: String = "",
    val referenceBitmap: Bitmap? = null,
    val teamTransform: Transform2D = Transform2D(),
    val imageTransform: Transform2D = Transform2D(),
    val cameraTransform: Transform2D = Transform2D(),
    val gridTransform: Transform2D = Transform2D(),
    val activeMoveTarget: MoveTarget = MoveTarget.IMAGE,
    val activeBottomTab: BottomTab? = null,
    val isImageVisible: Boolean = true,
    val isGuiHidden: Boolean = false,
    val imageOpacity: Float = 0.65f,
    val gridConfig: GridConfig = GridConfig(isVisible = false, opacity = 0.40f),
    val isCameraPaused: Boolean = false,
    val canUndo: Boolean = false,
    val canRedo: Boolean = false,

    // Phase 4 additions
    val isToolsMenuOpen: Boolean = false,
    val activeToolsSubMenu: ToolSubMenu? = null,
    val isFlashlightOn: Boolean = false,
    val refocusTrigger: Int = 0,
    val focusRingPosition: Offset? = null,
    val isStrobeActive: Boolean = false,
    val strobeSpeed: Float = 25f, // 2.0 s default in [1.0 s .. 5.0 s]
    val showStrobeWarningDialog: Boolean = false,
    val hasSeenStrobeWarning: Boolean = false,

    // Phase F7b additions: Breakdown Rebuilt to Spec
    val breakdownState: com.tulip.app.data.model.EditorBreakdownState = com.tulip.app.data.model.EditorBreakdownState(),
    val isBreakdownColorDrawerOpen: Boolean = false,

    // Phase 7 additions
    val isRecordingRequested: Boolean = false,
    val recordingQuality: com.tulip.app.data.model.RecordingQuality = com.tulip.app.data.model.RecordingQuality.DEFAULT,
    val recordingFormat: com.tulip.app.data.model.RecordingFormat = com.tulip.app.data.model.RecordingFormat.NormalVideo,
    val timelapseInterval: com.tulip.app.data.model.TimelapseInterval = com.tulip.app.data.model.TimelapseInterval.DEFAULT,
    val timelapseOutputSize: String = "1080 x 1440",
    val recordingState: com.tulip.app.data.model.RecordingState = com.tulip.app.data.model.RecordingState(),
    val hasExportableRecording: Boolean = false,
    val hasSeenRecordingFirstUse: Boolean = false,
    val showRecordingFirstUseDialog: Boolean = false,
    val hasSeenTimelapseFirstUse: Boolean = false,
    val showTimelapseFirstUseDialog: Boolean = false,
    val activeFilter: com.tulip.app.data.model.ActiveFilterState? = null,
    val isFilterActive: Boolean = false,
    val sketchGuideBitmap: Bitmap? = null,
    val isComputingSketchGuide: Boolean = false,
    val neuralLineArtState: NeuralLineArtState = NeuralLineArtState(),
    val neuralLineArtContourBitmap: Bitmap? = null,
    val isComputingNeuralLineArt: Boolean = false
) {
    val transforms: EditorTransforms
        get() = EditorTransforms(
            team = teamTransform,
            image = imageTransform,
            camera = cameraTransform,
            grid = gridTransform
        )

    val breakdownConfig: com.tulip.app.data.model.BreakdownConfig get() = breakdownState.config
    val isBreakdownActive: Boolean get() = breakdownState.isBreakdownActive
    val activeBreakdownStep: Int get() = breakdownState.activeStep
    val breakdownRenderMode: com.tulip.app.data.model.BreakdownRenderMode get() = breakdownState.renderMode

    val isRecording: Boolean get() = recordingState.isRecording
    val isTimelapseRecording: Boolean get() = isRecording && recordingFormat is com.tulip.app.data.model.RecordingFormat.Timelapse
    val recordingDurationSeconds: Long get() = recordingState.durationSeconds
    val recordingFrameCount: Long get() = recordingState.frameCount
    val mostRecentVideoUri: Uri? get() = recordingState.mostRecentUri
}

class EditorViewModel @JvmOverloads constructor(
    application: Application,
    private val undoRedoManager: UndoRedoManager = UndoRedoManager(maxCapacity = 30),
    private val preferencesRepository: PreferencesRepository = PreferencesRepository(application),
    private val savedImageRepository: com.tulip.app.data.repository.SavedImageRepository = com.tulip.app.data.repository.SavedImageRepository(application)
) : AndroidViewModel(application) {

    private val _uiState = MutableStateFlow(EditorUiState(gridConfig = loadSavedGridPrefs(application)))
    val uiState: StateFlow<EditorUiState> = _uiState.asStateFlow()

    val liveTransforms = androidx.compose.runtime.mutableStateOf(EditorTransforms())

    private fun loadSavedGridPrefs(app: Application): GridConfig {
        val prefs = app.getSharedPreferences("tulip_grid_prefs", android.content.Context.MODE_PRIVATE)
        val typeName = prefs.getString("grid_type", GridType.SQUARE.name)
        val gridType = GridType.values().firstOrNull { it.name == typeName } ?: GridType.SQUARE
        val spacingDp = prefs.getFloat("grid_spacing_dp", 44f).coerceIn(20f, 100f)
        val strokeWidthDp = prefs.getFloat("grid_stroke_dp", 1f).coerceIn(0.5f, 4f)
        val colorIndex = prefs.getInt("grid_color_idx", 0).coerceIn(0, GRID_COLORS.lastIndex)
        return GridConfig(
            gridType = gridType,
            spacingDp = spacingDp,
            strokeWidthDp = strokeWidthDp,
            colorIndex = colorIndex
        )
    }

    private fun saveGridPrefs(cfg: GridConfig) {
        val prefs = getApplication<Application>().getSharedPreferences("tulip_grid_prefs", android.content.Context.MODE_PRIVATE)
        prefs.edit()
            .putString("grid_type", cfg.gridType.name)
            .putFloat("grid_spacing_dp", cfg.spacingDp)
            .putFloat("grid_stroke_dp", cfg.strokeWidthDp)
            .putInt("grid_color_idx", cfg.colorIndex)
            .apply()
    }

    private var gridPrefsSaveJob: Job? = null
    private var drawingPersistJob: Job? = null

    private fun saveGridPrefsDebounced(cfg: GridConfig) {
        gridPrefsSaveJob?.cancel()
        gridPrefsSaveJob = viewModelScope.launch {
            delay(280L)
            saveGridPrefs(cfg)
        }
    }

    private fun persistCurrentDrawingStateDebounced() {
        drawingPersistJob?.cancel()
        drawingPersistJob = viewModelScope.launch {
            delay(280L)
            persistCurrentDrawingState()
        }
    }

    private var gestureStartTarget: GestureTarget? = null
    private var gestureStartTransform: Transform2D? = null
    private var strobeJob: Job? = null
    private var recordingTimerJob: Job? = null
    private var sketchGuideJob: Job? = null
    private var neuralLineArtJob: Job? = null

    init {
        viewModelScope.launch {
            preferencesRepository.hasSeenStrobeWarningFlow.collect { seen ->
                _uiState.update { it.copy(hasSeenStrobeWarning = seen) }
            }
        }
        viewModelScope.launch {
            preferencesRepository.recordingQualityFlow.collect { quality ->
                _uiState.update { it.copy(recordingQuality = quality) }
            }
        }
        viewModelScope.launch {
            preferencesRepository.hasSeenRecordingFirstUseFlow.collect { seen ->
                _uiState.update { it.copy(hasSeenRecordingFirstUse = seen) }
            }
        }
        viewModelScope.launch {
            preferencesRepository.recordingFormatFlow.collect { formatStr ->
                val interval = _uiState.value.timelapseInterval
                _uiState.update { it.copy(recordingFormat = com.tulip.app.data.model.RecordingFormat.fromType(formatStr, interval)) }
            }
        }
        viewModelScope.launch {
            preferencesRepository.timelapseIntervalFlow.collect { interval ->
                _uiState.update { current ->
                    val updatedFormat = if (current.recordingFormat is com.tulip.app.data.model.RecordingFormat.Timelapse) {
                        com.tulip.app.data.model.RecordingFormat.Timelapse(interval)
                    } else {
                        current.recordingFormat
                    }
                    current.copy(timelapseInterval = interval, recordingFormat = updatedFormat)
                }
            }
        }
        viewModelScope.launch {
            preferencesRepository.hasSeenTimelapseFirstUseFlow.collect { seen ->
                _uiState.update { it.copy(hasSeenTimelapseFirstUse = seen) }
            }
        }

        viewModelScope.launch(Dispatchers.IO) {
            val latest = com.tulip.app.util.RecordingUtils.findLatestRecordingUri(getApplication())
            if (latest != null) {
                _uiState.update {
                    it.copy(
                        hasExportableRecording = true,
                        recordingState = if (it.recordingState.mostRecentUri == null) {
                            it.recordingState.copy(mostRecentUri = latest)
                        } else it.recordingState
                    )
                }
            }
        }
    }

    fun updateTimelapseOutputSize(width: Int, height: Int) {
        if (width <= 0 || height <= 0) return
        val (w, h) = TimelapseEncoder.determineDimensions(width, height)
        _uiState.update { it.copy(timelapseOutputSize = "$w x $h") }
    }

    fun initializeWithImage(path: String) {
        if (_uiState.value.imagePath == path && _uiState.value.referenceBitmap != null) return

        sketchGuideJob?.cancel()
        sketchGuideJob = null
        neuralLineArtJob?.cancel()
        neuralLineArtJob = null
        breakdownSmoothingJob?.cancel()
        breakdownSmoothingJob = null
        undoRedoManager.clear()
        _uiState.update {
            it.copy(
                imagePath = path,
                canUndo = false,
                canRedo = false,
                cameraTransform = Transform2D(),
                gridTransform = Transform2D(),
                activeBottomTab = null,
                isToolsMenuOpen = false,
                activeToolsSubMenu = null,
                isBreakdownColorDrawerOpen = false,
                sketchGuideBitmap = null,
                isComputingSketchGuide = false,
                neuralLineArtContourBitmap = null,
                isComputingNeuralLineArt = false,
                breakdownState = it.breakdownState.copy(
                    smoothedBitmap = null,
                    isComputingSmoothing = false
                )
            )
        }
        viewModelScope.launch {
            val bitmap = withContext(Dispatchers.IO) {
                val file = File(path)
                if (file.exists()) {
                    BitmapFactory.decodeFile(file.absolutePath)
                } else null
            }
            val savedDrawing = withContext(Dispatchers.IO) {
                savedImageRepository.getSavedImageByPath(path)
            }
            if (_uiState.value.imagePath != path) return@launch
            if (savedDrawing != null && bitmap != null) {
                val normalizedModes = VisualModeRouter.normalizeLoadedFlags(
                    isBreakdownActive = savedDrawing.isBreakdownActive,
                    isFilterActive = savedDrawing.isFilterActive,
                    activeFilter = savedDrawing.activeFilter,
                    neuralLineArt = savedDrawing.neuralLineArt
                )
                val nextBreakdown = com.tulip.app.data.model.EditorBreakdownState(
                    isBreakdownActive = normalizedModes.isBreakdownActive,
                    config = savedDrawing.breakdownConfig,
                    activeStep = savedDrawing.activeBreakdownStep,
                    renderMode = com.tulip.app.data.model.BreakdownRenderMode.STEP
                )
                _uiState.update {
                    it.copy(
                        referenceBitmap = bitmap,
                        breakdownState = nextBreakdown,
                        imageTransform = savedDrawing.imageTransform,
                        teamTransform = savedDrawing.teamTransform,
                        imageOpacity = savedDrawing.imageOpacity,
                        activeFilter = normalizedModes.activeFilter,
                        isFilterActive = normalizedModes.isFilterActive,
                        neuralLineArtState = normalizedModes.neuralLineArt,
                        gridConfig = it.gridConfig.copy(
                            isVisible = savedDrawing.isGridVisible,
                            opacity = savedDrawing.gridOpacity
                        )
                    )
                }
                liveTransforms.value = _uiState.value.transforms
                if (normalizedModes.isBreakdownActive) {
                    ensureSmoothedBitmapComputed(bitmap)
                }
                if (normalizedModes.isFilterActive &&
                    com.tulip.app.data.model.FilterRegistry.requiresGuideMap(normalizedModes.activeFilter?.filterId)
                ) {
                    ensureSketchGuideComputed(bitmap, path)
                }
                if (normalizedModes.neuralLineArt.isEnabled) {
                    ensureNeuralLineArtContourComputed(bitmap, path)
                }
            } else {
                _uiState.update {
                    it.copy(
                        referenceBitmap = bitmap,
                        breakdownState = com.tulip.app.data.model.EditorBreakdownState(),
                        activeFilter = null,
                        isFilterActive = false,
                        neuralLineArtState = NeuralLineArtState(),
                        neuralLineArtContourBitmap = null,
                        isComputingNeuralLineArt = false
                    )
                }
            }
        }
    }

    // --- TOOLS Menu & Submenu Navigation ---

    fun onToggleToolsMenu() {
        _uiState.update {
            val nextOpen = !it.isToolsMenuOpen
            it.copy(
                isToolsMenuOpen = nextOpen,
                activeToolsSubMenu = if (nextOpen) it.activeToolsSubMenu else null,
                activeBottomTab = if (nextOpen && it.activeBottomTab == BottomTab.MOVE) null else it.activeBottomTab
            )
        }
    }

    fun closeToolsMenu() {
        _uiState.update { it.copy(isToolsMenuOpen = false, activeToolsSubMenu = null) }
    }

    fun onSelectToolsSubMenu(subMenu: ToolSubMenu?) {
        _uiState.update { it.copy(activeToolsSubMenu = subMenu) }
    }

    fun onComingSoon(message: String = "Coming soon") {
        // No-op (action confirmation toast removed per F4b)
    }

    // --- Camera Controls (Re-Focus, Pause) ---

    fun onRefocusCamera(stageCenter: Offset = Offset.Zero) {
        _uiState.update {
            it.copy(
                focusRingPosition = if (stageCenter != Offset.Zero) stageCenter else it.focusRingPosition,
                refocusTrigger = it.refocusTrigger + 1
            )
        }
    }

    fun onClearFocusRing() {
        _uiState.update { it.copy(focusRingPosition = null) }
    }

    fun onTogglePauseCamera() {
        val nextPaused = !_uiState.value.isCameraPaused
        _uiState.update { it.copy(isCameraPaused = nextPaused) }
    }

    // --- Flashlight (CameraX Torch) ---

    fun onToggleFlashlight() {
        val nextState = !_uiState.value.isFlashlightOn
        _uiState.update { it.copy(isFlashlightOn = nextState) }
    }

    // --- Strobe Engine (Smooth Breathing Fade) ---

    fun onToggleStrobe() {
        if (_uiState.value.isStrobeActive) {
            stopStrobe()
        } else {
            if (!_uiState.value.hasSeenStrobeWarning) {
                _uiState.update { it.copy(showStrobeWarningDialog = true) }
            } else {
                startStrobe()
            }
        }
    }

    fun onProceedStrobeWarning() {
        _uiState.update { it.copy(showStrobeWarningDialog = false, hasSeenStrobeWarning = true) }
        viewModelScope.launch {
            preferencesRepository.setHasSeenStrobeWarning(true)
        }
        startStrobe()
    }

    fun onDismissStrobeWarning() {
        _uiState.update { it.copy(showStrobeWarningDialog = false) }
    }

    fun onStrobeSpeedChange(speed: Float) {
        _uiState.update { it.copy(strobeSpeed = speed.coerceIn(0f, 100f)) }
    }

    private fun startStrobe() {
        strobeJob?.cancel()
        strobeJob = null
        _uiState.update { it.copy(isStrobeActive = true) }
    }

    fun stopStrobe() {
        strobeJob?.cancel()
        strobeJob = null
        _uiState.update { it.copy(isStrobeActive = false) }
    }

    // --- Phase F7b: Breakdown Actions ---

    fun applyBreakdown(config: com.tulip.app.data.model.BreakdownConfig) {
        val current = _uiState.value
        val smoothnessChanged = config.smoothness != current.breakdownState.config.smoothness
        val nextBreakdown = current.breakdownState.applyConfig(config)
        val nextModes = VisualModeRouter.applyBreakdown(current.activeFilter, current.neuralLineArtState)
        _uiState.update {
            it.copy(
                breakdownState = nextBreakdown,
                activeFilter = nextModes.activeFilter,
                isFilterActive = nextModes.isFilterActive,
                neuralLineArtState = nextModes.neuralLineArt
            )
        }
        ensureSmoothedBitmapComputed(forceRecompute = smoothnessChanged)
        persistVisualModeState(current.imagePath)
    }

    fun onApplyFilter(filterState: com.tulip.app.data.model.ActiveFilterState?) {
        val current = _uiState.value
        val nextModes = VisualModeRouter.applyFilter(filterState, current.neuralLineArtState)
        _uiState.update {
            it.copy(
                breakdownState = it.breakdownState.copy(isBreakdownActive = nextModes.isBreakdownActive),
                activeFilter = nextModes.activeFilter,
                isFilterActive = nextModes.isFilterActive,
                neuralLineArtState = nextModes.neuralLineArt
            )
        }
        if (nextModes.isFilterActive && com.tulip.app.data.model.FilterRegistry.requiresGuideMap(filterState?.filterId)) {
            ensureSketchGuideComputed()
        }
        persistVisualModeState(current.imagePath)
    }

    fun onApplyNeuralLineArt(committedState: NeuralLineArtState, contourBitmap: Bitmap? = null) {
        val current = _uiState.value
        val nextModes = VisualModeRouter.applyNeuralLineArt(committedState, current.activeFilter)
        val resolvedContour = contourBitmap ?: current.neuralLineArtContourBitmap
        resolvedContour?.prepareToDraw()
        _uiState.update {
            it.copy(
                breakdownState = it.breakdownState.copy(isBreakdownActive = nextModes.isBreakdownActive),
                activeFilter = nextModes.activeFilter,
                isFilterActive = nextModes.isFilterActive,
                neuralLineArtState = nextModes.neuralLineArt,
                neuralLineArtContourBitmap = resolvedContour
            )
        }
        if (resolvedContour == null) {
            ensureNeuralLineArtContourComputed(styleId = nextModes.neuralLineArt.styleId)
        }
        persistVisualModeState(current.imagePath)
    }

    fun onToggleNeuralLineArt() {
        val current = _uiState.value
        val nextModes = VisualModeRouter.toggleNeuralLineArt(current.neuralLineArtState, current.activeFilter)
        _uiState.update {
            it.copy(
                breakdownState = it.breakdownState.copy(isBreakdownActive = nextModes.isBreakdownActive),
                activeFilter = nextModes.activeFilter,
                isFilterActive = nextModes.isFilterActive,
                neuralLineArtState = nextModes.neuralLineArt
            )
        }
        if (nextModes.neuralLineArt.isEnabled) {
            ensureNeuralLineArtContourComputed(styleId = nextModes.neuralLineArt.styleId)
        }
        persistVisualModeState(current.imagePath)
    }

    fun onSelectNeuralLineArtPreset(styleId: String) {
        val current = _uiState.value
        val sanitizedId = com.tulip.app.data.model.NeuralStylePresets.sanitizeStyleId(styleId)
        val nextNlaState = current.neuralLineArtState.copy(isEnabled = true, styleId = sanitizedId)
        val nextModes = VisualModeRouter.applyNeuralLineArt(nextNlaState, current.activeFilter)
        val sameStyleCached = if (current.neuralLineArtState.styleId == sanitizedId) {
            current.neuralLineArtContourBitmap
        } else {
            null
        }
        _uiState.update {
            it.copy(
                breakdownState = it.breakdownState.copy(isBreakdownActive = nextModes.isBreakdownActive),
                activeFilter = nextModes.activeFilter,
                isFilterActive = nextModes.isFilterActive,
                neuralLineArtState = nextModes.neuralLineArt,
                neuralLineArtContourBitmap = sameStyleCached
            )
        }
        if (sameStyleCached == null) {
            ensureNeuralLineArtContourComputed(styleId = sanitizedId, renderIfMissing = true)
        }
        persistVisualModeState(current.imagePath)
    }

    fun setNeuralLineArtContourBitmap(expectedSourceBitmap: Bitmap?, contourBitmap: Bitmap) {
        val current = _uiState.value
        if (expectedSourceBitmap != null && current.referenceBitmap !== expectedSourceBitmap) {
            return
        }
        _uiState.update {
            it.copy(
                neuralLineArtContourBitmap = contourBitmap,
                isComputingNeuralLineArt = false
            )
        }
    }

    fun ensureNeuralLineArtContourComputed(
        bmp: Bitmap? = _uiState.value.referenceBitmap,
        expectedPath: String = _uiState.value.imagePath,
        styleId: String = _uiState.value.neuralLineArtState.styleId,
        renderIfMissing: Boolean = false
    ) {
        val bitmap = bmp ?: _uiState.value.referenceBitmap ?: return
        val current = _uiState.value
        if (current.isComputingNeuralLineArt && !renderIfMissing) {
            return
        }
        _uiState.update { it.copy(isComputingNeuralLineArt = true) }
        neuralLineArtJob?.cancel()
        neuralLineArtJob = viewModelScope.launch {
            val loaded = runCatching {
                withContext(Dispatchers.IO) {
                    val app = getApplication<android.app.Application>()
                    com.tulip.app.util.NeuralLineArtProcessor.loadCachedContour(
                        context = app,
                        imagePath = expectedPath,
                        styleId = styleId
                    ) ?: if (renderIfMissing) {
                        val settings = com.tulip.app.data.repository.TulipSettingsRepository
                            .getInstance(app)
                            .settings
                            .value
                        val lastHost = preferencesRepository.lastStudioHostFlow.firstOrNull()
                        val target = com.tulip.app.util.NeuralStudioClient.resolveStudioTarget(
                            lastSavedHost = lastHost,
                            autoDiscover = settings.studioAutoDiscover,
                            manualHost = settings.studioManualHost
                        )
                        if (target != null) {
                            val formatted = com.tulip.app.util.NeuralStudioClient.formatHostAndPort(
                                target.first,
                                target.second
                            )
                            if (formatted != lastHost) {
                                preferencesRepository.setLastStudioHost(formatted)
                            }
                            val pngBytes = com.tulip.app.util.NeuralStudioClient.renderContourPng(
                                host = target.first,
                                sourceBitmap = bitmap,
                                styleId = styleId,
                                port = target.second
                            )
                            com.tulip.app.util.NeuralLineArtProcessor.saveStudioContour(
                                context = app,
                                imagePath = expectedPath,
                                styleId = styleId,
                                studioPngBytes = pngBytes
                            )
                        } else {
                            null
                        }
                    } else {
                        val firstCached = com.tulip.app.util.NeuralLineArtProcessor
                            .getCachedStyleIds(app, expectedPath)
                            .firstOrNull()
                        if (firstCached != null) {
                            com.tulip.app.util.NeuralLineArtProcessor.loadCachedContour(
                                context = app,
                                imagePath = expectedPath,
                                styleId = firstCached
                            )
                        } else {
                            null
                        }
                    }
                }
            }.getOrElse { error ->
                if (BuildConfig.DEBUG) {
                    Log.e("TulipEditor", "Failed to load cached Neural Line Art contour", error)
                }
                null
            }
            val latest = _uiState.value
            if (latest.imagePath == expectedPath && latest.referenceBitmap === bitmap) {
                if (loaded != null) {
                    loaded.prepareToDraw()
                    _uiState.update {
                        it.copy(
                            neuralLineArtContourBitmap = loaded,
                            isComputingNeuralLineArt = false
                        )
                    }
                } else {
                    _uiState.update { it.copy(isComputingNeuralLineArt = false) }
                }
            }
        }
    }

    private fun persistVisualModeState(path: String) {
        if (path.isEmpty()) return
        val snapshot = _uiState.value
        viewModelScope.launch(Dispatchers.IO) {
            savedImageRepository.updateVisualModeStateByPath(
                filePath = path,
                breakdownConfig = snapshot.breakdownState.config,
                isBreakdownActive = snapshot.breakdownState.isBreakdownActive,
                activeBreakdownStep = snapshot.breakdownState.activeStep,
                activeFilter = snapshot.activeFilter,
                isFilterActive = snapshot.isFilterActive,
                neuralLineArt = snapshot.neuralLineArtState
            )
        }
    }

    fun applyBreakdownConfig(config: com.tulip.app.data.model.BreakdownConfig) {
        applyBreakdown(config)
    }

    fun onStepBreakdownPrevious() {
        val prev = _uiState.value.breakdownState.stepPrevious().activeStep
        onSelectBreakdownStep(prev)
    }

    fun onStepBreakdownNext() {
        val next = _uiState.value.breakdownState.stepNext().activeStep
        onSelectBreakdownStep(next)
    }

    fun onSelectBreakdownStep(step: Int) {
        val nextBreakdown = _uiState.value.breakdownState.selectStep(step)
        _uiState.update { it.copy(breakdownState = nextBreakdown) }
        val currentPath = _uiState.value.imagePath
        if (currentPath.isNotEmpty()) {
            viewModelScope.launch(Dispatchers.IO) {
                savedImageRepository.updateBreakdownStateByPath(
                    filePath = currentPath,
                    config = nextBreakdown.config,
                    isActive = nextBreakdown.isBreakdownActive,
                    activeStep = nextBreakdown.activeStep
                )
            }
        }
    }

    fun onSelectBreakdownFinishing(mode: com.tulip.app.data.model.BreakdownRenderMode) {
        val next = _uiState.value.breakdownState.selectFinishing(mode)
        _uiState.update { it.copy(breakdownState = next) }
    }

    fun onSetBreakdownColor(colorIndex: Int) {
        val nextBreakdown = _uiState.value.breakdownState.setColorIndex(colorIndex)
        _uiState.update { it.copy(breakdownState = nextBreakdown) }
        val currentPath = _uiState.value.imagePath
        if (currentPath.isNotEmpty()) {
            viewModelScope.launch(Dispatchers.IO) {
                savedImageRepository.updateBreakdownStateByPath(
                    filePath = currentPath,
                    config = nextBreakdown.config,
                    isActive = nextBreakdown.isBreakdownActive,
                    activeStep = nextBreakdown.activeStep
                )
            }
        }
    }

    fun setSmoothedBitmap(bitmap: Bitmap) {
        _uiState.update {
            it.copy(breakdownState = it.breakdownState.copy(smoothedBitmap = bitmap, isComputingSmoothing = false))
        }
    }

    fun setSketchGuideBitmap(expectedSourceBitmap: Bitmap?, guideBitmap: Bitmap) {
        val current = _uiState.value
        if (expectedSourceBitmap != null && current.referenceBitmap !== expectedSourceBitmap) {
            return
        }
        _uiState.update {
            it.copy(sketchGuideBitmap = guideBitmap, isComputingSketchGuide = false)
        }
    }

    fun ensureSketchGuideComputed(
        bmp: Bitmap? = _uiState.value.referenceBitmap,
        expectedPath: String = _uiState.value.imagePath
    ) {
        val bitmap = bmp ?: _uiState.value.referenceBitmap ?: return
        val current = _uiState.value
        if (current.sketchGuideBitmap != null || current.isComputingSketchGuide) {
            return
        }
        _uiState.update { it.copy(isComputingSketchGuide = true) }
        sketchGuideJob?.cancel()
        sketchGuideJob = viewModelScope.launch {
            val result = withContext(Dispatchers.Default) {
                com.tulip.app.util.SketchGuideProcessor.process(bitmap)
            }
            val latest = _uiState.value
            if (latest.imagePath == expectedPath && latest.referenceBitmap === bitmap) {
                _uiState.update {
                    it.copy(
                        sketchGuideBitmap = result.guideBitmap,
                        isComputingSketchGuide = false
                    )
                }
            }
        }
    }

    private var breakdownSmoothingJob: Job? = null

    override fun onCleared() {
        super.onCleared()
        sketchGuideJob?.cancel()
        neuralLineArtJob?.cancel()
        breakdownSmoothingJob?.cancel()
        strobeJob?.cancel()
        recordingTimerJob?.cancel()
    }

    fun ensureSmoothedBitmapComputed(
        bmp: Bitmap? = _uiState.value.referenceBitmap,
        expectedPath: String = _uiState.value.imagePath,
        forceRecompute: Boolean = false
    ) {
        val bitmap = bmp ?: _uiState.value.referenceBitmap ?: return
        val currentState = _uiState.value.breakdownState
        if (!forceRecompute && (currentState.smoothedBitmap != null || currentState.isComputingSmoothing)) {
            return
        }
        val smoothness = currentState.config.smoothness
        // Never null out existing smoothedBitmap while recomputing; swap atomically when ready.
        _uiState.update {
            it.copy(breakdownState = it.breakdownState.copy(isComputingSmoothing = currentState.smoothedBitmap == null))
        }
        breakdownSmoothingJob?.cancel()
        breakdownSmoothingJob = viewModelScope.launch {
            val result = withContext(Dispatchers.Default) {
                com.tulip.app.util.BreakdownProcessor.process(bitmap, smoothness)
            }
            val latest = _uiState.value
            if (latest.imagePath == expectedPath && latest.referenceBitmap === bitmap) {
                _uiState.update {
                    it.copy(
                        breakdownState = it.breakdownState.copy(
                            smoothedBitmap = result.smoothedBitmap,
                            isComputingSmoothing = false
                        )
                    )
                }
            } else {
                _uiState.update {
                    it.copy(breakdownState = it.breakdownState.copy(isComputingSmoothing = false))
                }
            }
        }
    }

    fun openBreakdownColorDrawer() {
        _uiState.update {
            it.copy(
                isBreakdownColorDrawerOpen = true,
                isToolsMenuOpen = false,
                activeToolsSubMenu = null
            )
        }
    }

    fun closeBreakdownColorDrawer() {
        _uiState.update { it.copy(isBreakdownColorDrawerOpen = false) }
    }

    fun onToggleBreakdown() {
        val current = _uiState.value
        val nextModes = VisualModeRouter.toggleBreakdown(
            currentlyActive = current.breakdownState.isBreakdownActive,
            activeFilter = current.activeFilter,
            neuralLineArt = current.neuralLineArtState
        )
        val nextBreakdown = current.breakdownState.copy(
            isBreakdownActive = nextModes.isBreakdownActive,
            renderMode = com.tulip.app.data.model.BreakdownRenderMode.STEP
        )
        _uiState.update {
            it.copy(
                breakdownState = nextBreakdown,
                activeFilter = nextModes.activeFilter,
                isFilterActive = nextModes.isFilterActive,
                neuralLineArtState = nextModes.neuralLineArt
            )
        }
        if (nextBreakdown.isBreakdownActive) {
            ensureSmoothedBitmapComputed()
        } else {
            breakdownSmoothingJob?.cancel()
            breakdownSmoothingJob = null
            _uiState.update {
                it.copy(
                    breakdownState = it.breakdownState.copy(
                        smoothedBitmap = null,
                        isComputingSmoothing = false
                    )
                )
            }
        }
        persistVisualModeState(current.imagePath)
    }

    fun onCycleBreakdownColor() {
        val next = _uiState.value.breakdownState.cycleColor()
        _uiState.update { it.copy(breakdownState = next) }
    }

    // --- Phase 7: Video & Timelapse Recording Actions ---

    fun onRecordingFormatSelected(format: com.tulip.app.data.model.RecordingFormat) {
        if (_uiState.value.isRecording || _uiState.value.isRecordingRequested) return
        viewModelScope.launch {
            val formatStr = when (format) {
                is com.tulip.app.data.model.RecordingFormat.Timelapse -> "timelapse"
                else -> "video"
            }
            preferencesRepository.setRecordingFormat(formatStr)
            _uiState.update { it.copy(recordingFormat = format) }
        }
    }

    fun onTimelapseIntervalSelected(interval: com.tulip.app.data.model.TimelapseInterval) {
        if (_uiState.value.isRecording || _uiState.value.isRecordingRequested) return
        viewModelScope.launch {
            preferencesRepository.setTimelapseInterval(interval)
            _uiState.update { current ->
                val updatedFormat = if (current.recordingFormat is com.tulip.app.data.model.RecordingFormat.Timelapse) {
                    com.tulip.app.data.model.RecordingFormat.Timelapse(interval)
                } else {
                    current.recordingFormat
                }
                current.copy(timelapseInterval = interval, recordingFormat = updatedFormat)
            }
        }
    }

    fun onRecordingQualitySelected(quality: com.tulip.app.data.model.RecordingQuality) {
        if (_uiState.value.isRecording || _uiState.value.isRecordingRequested) return
        viewModelScope.launch {
            preferencesRepository.setRecordingQuality(quality)
        }
    }

    fun onToggleRecording() {
        val current = _uiState.value
        if (current.isRecording || current.isRecordingRequested) {
            stopRecording()
        } else {
            startRecordingInternal()
        }
    }

    fun onConfirmRecordingFirstUse() {
        startRecordingInternal()
    }

    fun onDismissRecordingFirstUse() {
    }

    fun onConfirmTimelapseFirstUse() {
        startRecordingInternal()
    }

    fun onDismissTimelapseFirstUse() {
    }

    private fun startRecordingInternal() {
        _uiState.update { it.copy(isRecordingRequested = true) }
    }

    fun onRecordingStarted() {
        val fmt = _uiState.value.recordingFormat
        _uiState.update { it.copy(recordingState = it.recordingState.start(fmt)) }
        recordingTimerJob?.cancel()
        recordingTimerJob = viewModelScope.launch {
            while (isActive) {
                delay(1000)
                _uiState.update { it.copy(recordingState = it.recordingState.tick()) }
            }
        }
    }

    fun onFrameCaptured() {
        _uiState.update { it.copy(recordingState = it.recordingState.recordFrame()) }
    }

    fun onRecordingFinalized(uri: Uri?) {
        recordingTimerJob?.cancel()
        recordingTimerJob = null
        _uiState.update {
            it.copy(
                isRecordingRequested = false,
                hasExportableRecording = it.hasExportableRecording || uri != null,
                recordingState = it.recordingState.finalized(uri)
            )
        }
    }

    fun onRecordingError(message: String) {
        recordingTimerJob?.cancel()
        recordingTimerJob = null
        _uiState.update {
            it.copy(
                isRecordingRequested = false,
                recordingState = it.recordingState.error(message)
            )
        }
    }

    fun stopRecording() {
        recordingTimerJob?.cancel()
        recordingTimerJob = null
        _uiState.update {
            it.copy(
                isRecordingRequested = false,
                recordingState = it.recordingState.stop()
            )
        }
    }

    fun exportRecording(context: Context) {
        val current = _uiState.value
        if (current.isRecording || current.isRecordingRequested) return
        val uri = current.mostRecentVideoUri ?: com.tulip.app.util.RecordingUtils.findLatestRecordingUri(context)
            ?: return

        try {
            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                type = "video/mp4"
                putExtra(Intent.EXTRA_STREAM, uri)
                clipData = android.content.ClipData.newRawUri("Tulip Video", uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            val chooser = Intent.createChooser(shareIntent, "Share Tulip Video").apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(chooser)
        } catch (e: Exception) {
            if (BuildConfig.DEBUG) {
                Log.e("TulipEditor", "Unable to share video", e)
            }
        }
    }

    // --- Lifecycle Cleanup & State Persistence ---

    fun persistCurrentDrawingState() {
        val currentPath = _uiState.value.imagePath
        if (currentPath.isNotEmpty()) {
            val state = _uiState.value
            viewModelScope.launch(Dispatchers.IO) {
                savedImageRepository.updateDrawingStateByPath(
                    filePath = currentPath,
                    imageTransform = state.imageTransform,
                    teamTransform = state.teamTransform,
                    imageOpacity = state.imageOpacity,
                    isGridVisible = state.gridConfig.isVisible,
                    gridOpacity = state.gridConfig.opacity
                )
            }
        }
    }

    fun onExitEditor() {
        persistCurrentDrawingState()
        neuralLineArtJob?.cancel()
        neuralLineArtJob = null
        stopStrobe()
        stopRecording()
        _uiState.update {
            it.copy(
                isToolsMenuOpen = false,
                isComputingNeuralLineArt = false
            )
        }
    }

    fun onExitToHome() {
        _uiState.update { it.copy(isFlashlightOn = false) }
    }

    fun onAppBackgrounded() {
        persistCurrentDrawingState()
        neuralLineArtJob?.cancel()
        neuralLineArtJob = null
        stopStrobe()
        stopRecording()
        _uiState.update {
            it.copy(
                isFlashlightOn = false,
                isToolsMenuOpen = false,
                isComputingNeuralLineArt = false
            )
        }
    }

    // --- Grid Controls ---

    fun onGridVisibilityToggled() {
        val cfg = _uiState.value.gridConfig
        val nextVisible = !cfg.isVisible
        _uiState.update { it.copy(gridConfig = cfg.copy(isVisible = nextVisible)) }
        persistCurrentDrawingState()
    }

    fun onGridOpacityChanged(opacity: Float) {
        val cfg = _uiState.value.gridConfig
        _uiState.update { it.copy(gridConfig = cfg.copy(opacity = opacity)) }
        persistCurrentDrawingStateDebounced()
    }

    fun onCycleGridColor() {
        val cfg = _uiState.value.gridConfig
        val nextIndex = (cfg.colorIndex + 1) % GRID_COLORS.size
        val nextCfg = cfg.copy(colorIndex = nextIndex)
        _uiState.update { it.copy(gridConfig = nextCfg) }
        saveGridPrefs(nextCfg)
    }

    fun onGridColorSelected(index: Int) {
        val cfg = _uiState.value.gridConfig
        val nextCfg = cfg.copy(colorIndex = index.coerceIn(0, GRID_COLORS.lastIndex))
        _uiState.update { it.copy(gridConfig = nextCfg) }
        saveGridPrefs(nextCfg)
    }

    fun onGridTypeChanged(type: GridType) {
        val cfg = _uiState.value.gridConfig
        val nextCfg = cfg.copy(gridType = type)
        _uiState.update { it.copy(gridConfig = nextCfg) }
        saveGridPrefs(nextCfg)
    }

    fun onGridSpacingChanged(spacingDp: Float) {
        val cfg = _uiState.value.gridConfig
        val nextCfg = cfg.copy(spacingDp = spacingDp.coerceIn(20f, 100f))
        _uiState.update { it.copy(gridConfig = nextCfg) }
        saveGridPrefsDebounced(nextCfg)
    }

    fun onGridStrokeWidthChanged(strokeWidthDp: Float) {
        val cfg = _uiState.value.gridConfig
        val nextCfg = cfg.copy(strokeWidthDp = strokeWidthDp.coerceIn(0.5f, 4f))
        _uiState.update { it.copy(gridConfig = nextCfg) }
        saveGridPrefsDebounced(nextCfg)
    }

    // --- Gesture & Transform Engine ---

    private var stageWidthPx: Float = LayerTransformRouter.PanningBounds.DEFAULT_STAGE_WIDTH
    private var stageHeightPx: Float = LayerTransformRouter.PanningBounds.DEFAULT_STAGE_HEIGHT

    fun updateStageDimensions(w: Float, h: Float) {
        if (w > 0f && h > 0f) {
            stageWidthPx = w
            stageHeightPx = h
        }
    }

    fun onGestureStart() {
        val target = LayerTransformRouter.resolveGestureTarget(
            activeBottomTab = _uiState.value.activeBottomTab,
            activeMoveTarget = _uiState.value.activeMoveTarget
        )
        gestureStartTarget = target
        liveTransforms.value = _uiState.value.transforms
        gestureStartTransform = liveTransforms.value.getTransform(target)
    }

    fun onGestureTransform(
        pan: Offset,
        zoom: Float,
        rotation: Float,
        centroid: Offset = Offset.Zero
    ) {
        val currentTransforms = liveTransforms.value
        val (_, updatedTransforms) = LayerTransformRouter.routeGestureTransform(
            currentTransforms = currentTransforms,
            activeBottomTab = _uiState.value.activeBottomTab,
            activeMoveTarget = _uiState.value.activeMoveTarget,
            pan = pan,
            zoom = zoom,
            rotation = rotation,
            centroid = centroid,
            stageWidth = stageWidthPx,
            stageHeight = stageHeightPx
        )
        liveTransforms.value = updatedTransforms
    }

    fun onGestureEnd() {
        val target = gestureStartTarget ?: return
        val initial = gestureStartTransform ?: return
        gestureStartTarget = null
        gestureStartTransform = null

        val finalTransforms = liveTransforms.value
        _uiState.update {
            it.copy(
                teamTransform = finalTransforms.team,
                imageTransform = finalTransforms.image,
                cameraTransform = finalTransforms.camera,
                gridTransform = finalTransforms.grid
            )
        }

        val current = finalTransforms.getTransform(target)
        if (initial != current) {
            Log.w("TulipEditor", "Gesture completed on $target: before=$initial, after=$current")
            undoRedoManager.push(
                EditorAction.TransformChange(
                    target = target,
                    before = initial,
                    after = current
                )
            )
            updateUndoRedoAvailability()
            persistCurrentDrawingState()
        }
    }

    // --- Undo / Redo Actions ---

    /**
     * Debug helper to set transform directly at extremes for Phase G1 verification.
     * Strictly gated behind BuildConfig.DEBUG.
     */
    fun debugSetTransform(target: GestureTarget, scale: Float, offset: Offset = Offset.Zero, rotation: Float = 0f) {
        if (!BuildConfig.DEBUG) return
        val clampedScale = when (target) {
            GestureTarget.TEAM -> scale.coerceIn(LayerTransformRouter.ScaleLimits.MIN_TEAM_SCALE, LayerTransformRouter.ScaleLimits.MAX_TEAM_SCALE)
            GestureTarget.IMAGE -> scale.coerceIn(LayerTransformRouter.ScaleLimits.MIN_IMAGE_SCALE, LayerTransformRouter.ScaleLimits.MAX_IMAGE_SCALE)
            GestureTarget.CAMERA -> scale.coerceIn(LayerTransformRouter.ScaleLimits.MIN_CAMERA_SCALE, LayerTransformRouter.ScaleLimits.MAX_CAMERA_SCALE)
            GestureTarget.GRID -> scale.coerceIn(LayerTransformRouter.ScaleLimits.MIN_GRID_SCALE, LayerTransformRouter.ScaleLimits.MAX_GRID_SCALE)
        }
        val clampedOffset = LayerTransformRouter.PanningBounds.clampOffset(
            offset = offset,
            scale = clampedScale,
            stageWidth = stageWidthPx,
            stageHeight = stageHeightPx
        )
        val updated = Transform2D(scale = clampedScale, rotationDegrees = rotation, offset = clampedOffset)
        setTransform(target, updated)
    }

    fun debugShowStrobeWarningDialog() {
        if (!BuildConfig.DEBUG) return
        _uiState.update { it.copy(showStrobeWarningDialog = true) }
    }

    fun onUndo() {
        val action = undoRedoManager.undo() ?: return
        if (action is EditorAction.TransformChange) {
            setTransform(action.target, action.before)
        }
        updateUndoRedoAvailability()
    }

    fun onRedo() {
        val action = undoRedoManager.redo() ?: return
        if (action is EditorAction.TransformChange) {
            setTransform(action.target, action.after)
        }
        updateUndoRedoAvailability()
    }

    private fun updateUndoRedoAvailability() {
        _uiState.update {
            it.copy(
                canUndo = undoRedoManager.canUndo,
                canRedo = undoRedoManager.canRedo
            )
        }
    }

    fun getCurrentTransform(target: GestureTarget): Transform2D = when (target) {
        GestureTarget.TEAM -> _uiState.value.teamTransform
        GestureTarget.IMAGE -> _uiState.value.imageTransform
        GestureTarget.CAMERA -> _uiState.value.cameraTransform
        GestureTarget.GRID -> _uiState.value.gridTransform
    }

    fun setTransform(target: GestureTarget, transform: Transform2D) {
        val safeTransform = if (target == GestureTarget.CAMERA || target == GestureTarget.TEAM) {
            transform.copy(rotationDegrees = 0f)
        } else {
            transform
        }
        _uiState.update {
            when (target) {
                GestureTarget.TEAM -> it.copy(teamTransform = safeTransform)
                GestureTarget.IMAGE -> it.copy(imageTransform = safeTransform)
                GestureTarget.CAMERA -> it.copy(cameraTransform = safeTransform)
                GestureTarget.GRID -> it.copy(gridTransform = safeTransform)
            }
        }
        liveTransforms.value = _uiState.value.transforms
    }

    // --- Bottom Bar Controls ---

    fun onBottomTabSelected(tab: BottomTab) {
        val current = _uiState.value.activeBottomTab
        _uiState.update {
            it.copy(activeBottomTab = if (current == tab) null else tab)
        }
    }

    fun closeBottomTab() {
        _uiState.update { it.copy(activeBottomTab = null) }
    }

    fun onMoveTargetSelected(target: MoveTarget) {
        Log.w("TulipEditor", "onMoveTargetSelected: $target")
        _uiState.update { it.copy(activeMoveTarget = target) }
    }

    fun toggleImageVisibility() {
        val next = !_uiState.value.isImageVisible
        _uiState.update { it.copy(isImageVisible = next) }
    }

    fun onToggleGuiHide() {
        _uiState.update {
            it.copy(
                isGuiHidden = true,
                activeBottomTab = null,
                isToolsMenuOpen = false
            )
        }
    }

    fun showGui() {
        _uiState.update { it.copy(isGuiHidden = false) }
    }

    fun onToggleHide() {
        onToggleGuiHide()
    }

    fun onImageOpacityChanged(opacity: Float) {
        _uiState.update { it.copy(imageOpacity = opacity) }
        persistCurrentDrawingStateDebounced()
    }

    private fun showToast(message: String) {
        try {
            Toast.makeText(getApplication(), message, Toast.LENGTH_SHORT).show()
        } catch (_: Exception) {
        }
    }
}
