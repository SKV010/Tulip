package com.tulip.app.ui.editor

import android.app.Activity
import android.os.SystemClock
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.TransformOrigin
import com.tulip.app.ui.components.tulipPressScale
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.tulip.app.data.model.BREAKDOWN_COLORS
import com.tulip.app.data.model.BreakdownRenderMode
import com.tulip.app.data.model.EditorLayout
import com.tulip.app.data.repository.TulipSettingsRepository
import com.tulip.app.ui.components.BottomControlBar
import com.tulip.app.ui.components.BottomTab
import com.tulip.app.ui.components.FocusRing
import com.tulip.app.ui.components.GridOverlay
import com.tulip.app.ui.components.MoveTargetSelector
import com.tulip.app.ui.components.OpacityPanel
import com.tulip.app.ui.components.RecordingIndicator
import com.tulip.app.ui.components.StrobeWarningDialog
import com.tulip.app.ui.components.ToolsMenuFlyout
import com.tulip.app.ui.components.TulipIcons
import com.tulip.app.ui.components.TulipSlider
import com.tulip.app.util.CameraLayoutUtils
import com.tulip.app.util.StrobeUtils
import kotlin.math.roundToInt
import kotlinx.coroutines.isActive

/**
 * Main drawing/tracing screen.
 * Displays live camera preview, reference image overlay, and grid inside a full-bleed dark stage.
 * Provides hierarchical transforms (Team / Layer), center Re-Focus with visual ring, and smooth strobe breathing.
 * Top bar and bottom bar float above the stage as overlays.
 */
@Composable
fun EditorScreen(
    imagePath: String,
    viewModel: EditorViewModel,
    onBack: () -> Unit,
    onNavigateToFilter: () -> Unit,
    onNavigateToBreakdown: () -> Unit,
    onNavigateToNeuralLineArt: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val uiState by viewModel.uiState.collectAsState()
    val lifecycleOwner = LocalLifecycleOwner.current
    val context = LocalContext.current
    val settings by remember(context) {
        TulipSettingsRepository.getInstance(context).settings
    }.collectAsState()
    val isNewLayout = settings.editorLayout == EditorLayout.NEW_LAYOUT
    var currentStageCenter by remember { mutableStateOf(Offset.Zero) }
    var isGridSettingsOpen by remember { mutableStateOf(false) }
    var activeOpacityDragLabel by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(imagePath) {
        viewModel.initializeWithImage(imagePath)
    }

    // 1. Color drawer open closes the drawer first
    BackHandler(enabled = uiState.isBreakdownColorDrawerOpen) {
        viewModel.closeBreakdownColorDrawer()
    }

    // 2. Tools menu open closes the menu first
    BackHandler(enabled = uiState.isToolsMenuOpen || uiState.activeToolsSubMenu != null) {
        viewModel.closeToolsMenu()
    }

    // 3. Bottom panel (e.g. OPACITY drawer) open closes the bottom panel
    BackHandler(enabled = uiState.activeBottomTab != null) {
        viewModel.closeBottomTab()
    }

    // 4. System Back while hidden restores the GUI first
    BackHandler(enabled = uiState.isGuiHidden) {
        viewModel.showGui()
    }

    // Safety: Shut off Flashlight & Strobe when app goes to background or leaves Editor
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE || event == Lifecycle.Event.ON_STOP) {
                viewModel.onAppBackgrounded()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            viewModel.onExitEditor()
        }
    }

    val density = LocalDensity.current

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        // Stage: full-bleed edge-to-edge (1080x2400) stage clipped to bounds
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .clipToBounds()
                .background(MaterialTheme.colorScheme.background)
        ) {
            val stageWidthPx = with(density) { maxWidth.toPx() }
            val stageHeightPx = with(density) { maxHeight.toPx() }
            currentStageCenter = remember(stageWidthPx, stageHeightPx) {
                Offset(stageWidthPx / 2f, stageHeightPx / 2f)
            }
            val fittedRect = remember(stageWidthPx, stageHeightPx) {
                CameraLayoutUtils.calculateFitCenter(stageWidthPx, stageHeightPx, targetAspect = 3f / 4f)
            }
            val fittedWidthDp = with(density) { fittedRect.width.toDp() }
            val fittedHeightDp = with(density) { fittedRect.height.toDp() }

            LaunchedEffect(stageWidthPx, stageHeightPx) {
                if (stageWidthPx > 0f && stageHeightPx > 0f) {
                    viewModel.updateStageDimensions(stageWidthPx, stageHeightPx)
                }
            }

            LaunchedEffect(fittedRect.width, fittedRect.height) {
                if (fittedRect.width > 0f && fittedRect.height > 0f) {
                    viewModel.updateTimelapseOutputSize(fittedRect.width.toInt(), fittedRect.height.toInt())
                }
            }

            // Strobe smooth sinusoidal breathing animation
            val strobePeriodMs = remember(uiState.strobeSpeed) {
                StrobeUtils.speedSliderToPeriodMs(uiState.strobeSpeed)
            }
            var strobeFactor by remember { mutableFloatStateOf(1.0f) }

            LaunchedEffect(uiState.isStrobeActive, strobePeriodMs) {
                if (!uiState.isStrobeActive) {
                    strobeFactor = 1.0f
                    return@LaunchedEffect
                }
                val startTime = SystemClock.uptimeMillis()
                while (isActive) {
                    withFrameNanos { _ ->
                        val elapsed = SystemClock.uptimeMillis() - startTime
                        strobeFactor = StrobeUtils.calculateSinusoidalFactor(elapsed, strobePeriodMs)
                    }
                }
            }

            // Team Holder: wraps Camera, Grid, and Reference Image
            // Composes parent team transform (scale, translation) on top of child layers
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        val t = viewModel.liveTransforms.value.team
                        scaleX = t.scale
                        scaleY = t.scale
                        translationX = t.offset.x
                        translationY = t.offset.y
                    }
            ) {
                // Layer 0: Camera Preview (3:4 portrait, fitted and centered inside stage)
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        modifier = Modifier.size(fittedWidthDp, fittedHeightDp)
                    ) {
                        CameraPreview(
                            cameraTransformProvider = { viewModel.liveTransforms.value.camera },
                            isPaused = uiState.isCameraPaused,
                            isFlashlightOn = uiState.isFlashlightOn,
                            refocusTrigger = uiState.refocusTrigger,
                            isRecordingRequested = uiState.isRecordingRequested,
                            recordingQuality = uiState.recordingQuality,
                            recordingFormat = uiState.recordingFormat,
                            onRecordingStarted = { viewModel.onRecordingStarted() },
                            onFrameCaptured = { viewModel.onFrameCaptured() },
                            onRecordingFinalized = { uri -> viewModel.onRecordingFinalized(uri) },
                            onRecordingError = { err -> viewModel.onRecordingError(err) },
                            onPreviewSizeChanged = { w, h -> viewModel.updateTimelapseOutputSize(w, h) },
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                }

                // Layer 2: Reference Image Overlay (clipped to stage)
                ReferenceImageOverlay(
                    bitmap = uiState.referenceBitmap,
                    imageTransformProvider = { viewModel.liveTransforms.value.image },
                    alphaProvider = {
                        if (!uiState.isImageVisible) 0f
                        else StrobeUtils.calculateEffectiveAlpha(
                            uiState.imageOpacity,
                            if (uiState.isStrobeActive) strobeFactor else 1.0f
                        )
                    },
                    breakdownState = uiState.breakdownState,
                    activeFilter = uiState.activeFilter,
                    isFilterActive = uiState.isFilterActive,
                    sketchGuideBitmap = uiState.sketchGuideBitmap,
                    neuralLineArtState = uiState.neuralLineArtState,
                    neuralContourBitmap = uiState.neuralLineArtContourBitmap,
                    modifier = Modifier.fillMaxSize()
                )
            }

            // Layer 1 (Edge-to-Edge Infinite Grid): rendered across full stage viewport
            GridOverlay(
                gridConfigProvider = { uiState.gridConfig },
                gridTransformProvider = { viewModel.liveTransforms.value.grid },
                teamTransformProvider = { viewModel.liveTransforms.value.team },
                modifier = Modifier.fillMaxSize()
            )

            if (uiState.neuralLineArtState.isEnabled && uiState.isComputingNeuralLineArt) {
                CircularProgressIndicator(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .size(36.dp),
                    color = MaterialTheme.colorScheme.primary,
                    strokeWidth = 3.dp
                )
            }

            // Layer 2.5: Interactive Multi-Touch Gesture Canvas (pure transform gestures, canvas tap does nothing)
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .editorTransformGestures(
                        key = (uiState.activeBottomTab == BottomTab.MOVE) to uiState.activeMoveTarget,
                        onGestureStart = { viewModel.onGestureStart() },
                        onGesture = { pan, zoom, rot, centroid ->
                            viewModel.onGestureTransform(pan, zoom, rot, centroid)
                        },
                        onGestureEnd = { viewModel.onGestureEnd() }
                    )
            )

            // Layer 3: Visual Focus Ring (briefly animated on refocus)
            uiState.focusRingPosition?.let { ringPos ->
                FocusRing(
                    position = ringPos,
                    onDismiss = { viewModel.onClearFocusRing() }
                )
            }
        }

        // Floating Top Bar: overlaid at top of stage
        if (!uiState.isGuiHidden) {
            Surface(
                color = if (isNewLayout) Color.Transparent else MaterialTheme.colorScheme.surface,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .statusBarsPadding()
                        .height(56.dp)
                        .padding(horizontal = 14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                // Exit Back Button: 48dp touch target, 22dp chevron
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .clickable(
                            role = Role.Button,
                            interactionSource = remember { MutableInteractionSource() },
                            indication = ripple(bounded = false, radius = 24.dp),
                            onClick = onBack
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    if (isNewLayout) {
                        Box(
                            modifier = Modifier
                                .size(40.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(MaterialTheme.colorScheme.surfaceVariant),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = TulipIcons.BackChevron,
                                contentDescription = "Exit to Home",
                                tint = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                    } else {
                        Icon(
                            imageVector = TulipIcons.BackChevron,
                            contentDescription = "Exit to Home",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }

                if (!isNewLayout) {
                    Spacer(modifier = Modifier.width(12.dp))

                    // Undo Button: 48dp touch target, 40dp circle, 22dp icon, ~0.35 disabled alpha
                    TopBarCircleButton(
                        onClick = { viewModel.onUndo() },
                        enabled = uiState.canUndo,
                        contentDescription = "Undo",
                        icon = TulipIcons.Undo
                    )

                    Spacer(modifier = Modifier.width(12.dp))

                    // Redo Button: 48dp touch target, 40dp circle, 22dp icon, ~0.35 disabled alpha
                    TopBarCircleButton(
                        onClick = { viewModel.onRedo() },
                        enabled = uiState.canRedo,
                        contentDescription = "Redo",
                        icon = TulipIcons.Redo
                    )
                }

                Spacer(modifier = Modifier.weight(1f))

                // Recording Indicator (Red pulsing/steady dot + mm:ss timer)
                if (uiState.isRecording) {
                    RecordingIndicator(
                        durationSeconds = uiState.recordingDurationSeconds,
                        frameCount = uiState.recordingFrameCount,
                        isTimelapse = uiState.isTimelapseRecording,
                        modifier = Modifier.padding(end = 10.dp)
                    )
                }

                // TOOLS Pill Button or Breakdown Color Done Button
                if (uiState.isBreakdownColorDrawerOpen) {
                    Box(
                        modifier = Modifier
                            .size(48.dp)
                            .clickable(
                                role = Role.Button,
                                interactionSource = remember { MutableInteractionSource() },
                                indication = ripple(bounded = false, radius = 24.dp),
                                onClick = { viewModel.closeBreakdownColorDrawer() }
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        Box(
                            modifier = Modifier
                                .size(40.dp)
                                .clip(CircleShape)
                                .background(Color(0xFF34C759)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = TulipIcons.Check,
                                contentDescription = "Done Color Selection",
                                tint = Color.White,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                    }
                } else {
                    Box(
                        modifier = Modifier
                            .tulipPressScale()
                            .height(40.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(
                                if (uiState.isToolsMenuOpen) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.surfaceVariant
                                }
                            )
                            .clickable(
                                role = Role.Button,
                                interactionSource = remember { MutableInteractionSource() },
                                indication = ripple(bounded = true),
                                onClick = { viewModel.onToggleToolsMenu() }
                            )
                            .padding(horizontal = 14.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "TOOLS",
                            color = if (uiState.isToolsMenuOpen) {
                                MaterialTheme.colorScheme.onPrimary
                            } else {
                                MaterialTheme.colorScheme.onSurface
                            },
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            letterSpacing = 0.44.sp,
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                }
            }
        }
        } else {
            // Floating SHOW pill row when GUI is hidden
            Row(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .background(Color.Transparent)
                    .statusBarsPadding()
                    .height(56.dp)
                    .padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Floating SHOW Pill Button matching TOOLS pill style (40dp high)
                Box(
                    modifier = Modifier
                        .height(40.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(MaterialTheme.colorScheme.surface)
                        .clickable(
                            role = Role.Button,
                            interactionSource = remember { MutableInteractionSource() },
                            indication = ripple(bounded = true),
                            onClick = { viewModel.showGui() }
                        )
                        .padding(horizontal = 14.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "SHOW",
                        color = MaterialTheme.colorScheme.onSurface,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        letterSpacing = 0.44.sp,
                        maxLines = 1,
                        softWrap = false
                    )
                }

                Spacer(modifier = Modifier.weight(1f))

                // Recording Indicator stays visible during hidden mode
                if (uiState.isRecording) {
                    RecordingIndicator(
                        durationSeconds = uiState.recordingDurationSeconds,
                        frameCount = uiState.recordingFrameCount,
                        isTimelapse = uiState.isTimelapseRecording,
                        modifier = Modifier.padding(end = 10.dp)
                    )
                }
            }
        }

        // Floating Bottom Area: overlaid at bottom of stage
        if (!uiState.isGuiHidden) {
            Column(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                // Slices row: only shown when Breakdown is active and Color Drawer is not open
                AnimatedVisibility(
                    visible = uiState.isBreakdownActive && !uiState.isBreakdownColorDrawerOpen,
                    enter = expandVertically(tween(180)) + fadeIn(tween(160)),
                    exit = shrinkVertically(tween(140)) + fadeOut(tween(120))
                ) {
                    BreakdownChipsRow(
                        totalSteps = uiState.breakdownConfig.steps,
                        activeStep = uiState.activeBreakdownStep,
                        cutout = uiState.breakdownConfig.cutOut,
                        renderMode = uiState.breakdownRenderMode,
                        hapticFeedbackEnabled = settings.hapticFeedbackEnabled,
                        onSelectStep = { step -> viewModel.onSelectBreakdownStep(step) },
                        onSelectFinishing = { mode -> viewModel.onSelectBreakdownFinishing(mode) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 8.dp)
                    )
                }

                if (isNewLayout) {
                    if (uiState.isBreakdownColorDrawerOpen) {
                        Surface(
                            color = MaterialTheme.colorScheme.surface,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .navigationBarsPadding()
                            ) {
                                BreakdownColorDrawer(
                                    selectedColorIndex = uiState.breakdownConfig.colorIndex,
                                    onSelectColor = { idx -> viewModel.onSetBreakdownColor(idx) },
                                    onDone = { viewModel.closeBreakdownColorDrawer() },
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                        }
                    } else {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .navigationBarsPadding()
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                            horizontalAlignment = Alignment.Start
                        ) {
                            var lastTab by remember { mutableStateOf(uiState.activeBottomTab) }
                            if (uiState.activeBottomTab != null) lastTab = uiState.activeBottomTab

                            AnimatedVisibility(
                                visible = uiState.activeBottomTab != null,
                                enter = expandVertically(tween(180), expandFrom = Alignment.Bottom) + fadeIn(tween(180)),
                                exit = shrinkVertically(tween(140), shrinkTowards = Alignment.Bottom) + fadeOut(tween(140))
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(16.dp))
                                        .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.94f))
                                        .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(16.dp))
                                        .padding(12.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = when (lastTab) {
                                                BottomTab.MOVE -> "Move"
                                                BottomTab.OPACITY -> "Opacity"
                                                null -> ""
                                            },
                                            color = MaterialTheme.colorScheme.onSurface,
                                            fontSize = 14.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            modifier = Modifier.weight(1f)
                                        )
                                        IconButton(
                                            onClick = { viewModel.closeBottomTab() },
                                            modifier = Modifier.size(48.dp)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.Close,
                                                contentDescription = "Close",
                                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                                modifier = Modifier.size(18.dp)
                                            )
                                        }
                                    }

                                    AnimatedContent(
                                        targetState = lastTab,
                                        transitionSpec = {
                                            fadeIn(tween(160)) togetherWith fadeOut(tween(120))
                                        },
                                        label = "NewLayoutFloatingPanelContent"
                                    ) { tab ->
                                        when (tab) {
                                            BottomTab.MOVE -> {
                                                MoveTargetSelector(
                                                    activeTarget = uiState.activeMoveTarget,
                                                    onTargetSelected = { target -> viewModel.onMoveTargetSelected(target) },
                                                    modifier = Modifier.fillMaxWidth()
                                                )
                                            }
                                            BottomTab.OPACITY -> {
                                                OpacityPanel(
                                                    imageOpacity = uiState.imageOpacity,
                                                    onImageOpacityChange = { op -> viewModel.onImageOpacityChanged(op) },
                                                    isImageVisible = uiState.isImageVisible,
                                                    onToggleImageVisibility = { viewModel.toggleImageVisibility() },
                                                    gridOpacity = uiState.gridConfig.opacity,
                                                    onGridOpacityChange = { op -> viewModel.onGridOpacityChanged(op) },
                                                    isGridVisible = uiState.gridConfig.isVisible,
                                                    onToggleGridVisibility = { viewModel.onGridVisibilityToggled() },
                                                    isStrobeActive = uiState.isStrobeActive,
                                                    strobeSpeed = uiState.strobeSpeed,
                                                    onToggleStrobe = { viewModel.onToggleStrobe() },
                                                    onStrobeSpeedChange = { spd -> viewModel.onStrobeSpeedChange(spd) },
                                                    onActiveDragChanged = { label -> activeOpacityDragLabel = label },
                                                    modifier = Modifier.fillMaxWidth()
                                                )
                                            }
                                            null -> Unit
                                        }
                                    }
                                }
                            }

                            // Bottom-left floating Strobe toggle + Image Opacity slider
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                val strobeBg by animateColorAsState(
                                    targetValue = if (uiState.isStrobeActive) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.surface.copy(alpha = 0.86f)
                                    },
                                    animationSpec = tween(150),
                                    label = "newLayoutStrobeBg"
                                )
                                val strobeContentColor = if (uiState.isStrobeActive) {
                                    MaterialTheme.colorScheme.onPrimary
                                } else {
                                    MaterialTheme.colorScheme.onSurface
                                }

                                Row(
                                    modifier = Modifier
                                        .height(48.dp)
                                        .clip(RoundedCornerShape(14.dp))
                                        .background(strobeBg)
                                        .border(
                                            width = 1.dp,
                                            color = if (uiState.isStrobeActive) {
                                                MaterialTheme.colorScheme.primary
                                            } else {
                                                MaterialTheme.colorScheme.outline
                                            },
                                            shape = RoundedCornerShape(14.dp)
                                        )
                                        .clickable(
                                            role = Role.Button,
                                            onClick = { viewModel.onToggleStrobe() }
                                        )
                                        .padding(horizontal = 14.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Icon(
                                        imageVector = TulipIcons.ToolStrobe,
                                        contentDescription = "Strobe",
                                        tint = strobeContentColor,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Text(
                                        text = "Strobe",
                                        color = strobeContentColor,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        softWrap = false
                                    )
                                }

                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(48.dp)
                                        .clip(RoundedCornerShape(14.dp))
                                        .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.86f))
                                        .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(14.dp))
                                        .padding(horizontal = 12.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    TulipSlider(
                                        value = uiState.imageOpacity,
                                        onValueChange = { op -> viewModel.onImageOpacityChanged(op) },
                                        valueRange = 0.05f..1.0f,
                                        defaultValue = 0.8f,
                                        onDragStateChanged = { dragging ->
                                            activeOpacityDragLabel = if (dragging) "Image" else null
                                        },
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                }
                            }
                        }
                    }
                } else {
                    Surface(
                        color = MaterialTheme.colorScheme.surface,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .navigationBarsPadding()
                        ) {
                            if (uiState.isBreakdownColorDrawerOpen) {
                                BreakdownColorDrawer(
                                    selectedColorIndex = uiState.breakdownConfig.colorIndex,
                                    onSelectColor = { idx -> viewModel.onSetBreakdownColor(idx) },
                                    onDone = { viewModel.closeBreakdownColorDrawer() },
                                    modifier = Modifier.fillMaxWidth()
                                )
                            } else {
                                BottomControlBar(
                                    activeTab = uiState.activeBottomTab,
                                    onTabSelected = { tab -> viewModel.onBottomTabSelected(tab) },
                                    activeMoveTarget = uiState.activeMoveTarget,
                                    onMoveTargetSelected = { target -> viewModel.onMoveTargetSelected(target) },
                                    onToggleHide = { viewModel.onToggleGuiHide() },
                                    isImageVisible = uiState.isImageVisible,
                                    onToggleImageVisibility = { viewModel.toggleImageVisibility() },
                                    imageOpacity = uiState.imageOpacity,
                                    onImageOpacityChange = { op -> viewModel.onImageOpacityChanged(op) },
                                    gridOpacity = uiState.gridConfig.opacity,
                                    onGridOpacityChange = { op -> viewModel.onGridOpacityChanged(op) },
                                    isGridVisible = uiState.gridConfig.isVisible,
                                    onToggleGridVisibility = { viewModel.onGridVisibilityToggled() },
                                    isStrobeActive = uiState.isStrobeActive,
                                    strobeSpeed = uiState.strobeSpeed,
                                    onToggleStrobe = { viewModel.onToggleStrobe() },
                                    onStrobeSpeedChange = { spd -> viewModel.onStrobeSpeedChange(spd) },
                                    onOpacityDragChanged = { label -> activeOpacityDragLabel = label },
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                        }
                    }
                }
            }
        }

        // Layer 4: TOOLS Flyout Menu Overlay & Dismiss Backdrop
        if (activeOpacityDragLabel != null) {
            val pillValue = when (activeOpacityDragLabel) {
                "Image" -> "${(uiState.imageOpacity * 100f).toInt()}%"
                "Grid" -> "${(uiState.gridConfig.opacity * 100f).toInt()}%"
                "Strobe" -> String.format("%.1f s", StrobeUtils.speedSliderToPeriodSeconds(uiState.strobeSpeed))
                else -> ""
            }
            com.tulip.app.ui.components.TulipFloatingValuePill(
                label = activeOpacityDragLabel ?: "",
                valueText = pillValue,
                visible = true,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .statusBarsPadding()
                    .padding(top = 66.dp)
            )
        }

        if (uiState.isToolsMenuOpen) {
            // Dismiss Backdrop
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) {
                        viewModel.closeToolsMenu()
                    }
            )
        }

        // Flyout Container positioned below top bar
        Box(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .padding(top = 56.dp, end = 12.dp),
            contentAlignment = Alignment.TopEnd
        ) {
            AnimatedVisibility(
                visible = uiState.isToolsMenuOpen,
                enter = scaleIn(
                    initialScale = 0.92f,
                    transformOrigin = TransformOrigin(1f, 0f),
                    animationSpec = tween(160)
                ) + fadeIn(tween(160)),
                exit = scaleOut(
                    targetScale = 0.95f,
                    transformOrigin = TransformOrigin(1f, 0f),
                    animationSpec = tween(120)
                ) + fadeOut(tween(120))
            ) {
                ToolsMenuFlyout(
                    activeSubMenu = uiState.activeToolsSubMenu,
                    onSelectSubMenu = { sub -> viewModel.onSelectToolsSubMenu(sub) },
                    isCameraPaused = uiState.isCameraPaused,
                    onRefocusCamera = { viewModel.onRefocusCamera(currentStageCenter) },
                    onTogglePauseCamera = { viewModel.onTogglePauseCamera() },
                    gridConfig = uiState.gridConfig,
                    onToggleGrid = { viewModel.onGridVisibilityToggled() },
                    onCycleGridColor = { viewModel.onCycleGridColor() },
                    onOpenGridSettings = {
                        viewModel.closeToolsMenu()
                        isGridSettingsOpen = true
                    },
                    isFlashlightOn = uiState.isFlashlightOn,
                    onToggleFlashlight = { viewModel.onToggleFlashlight() },
                    onOpenFilterSettings = {
                        viewModel.closeToolsMenu()
                        onNavigateToFilter()
                    },
                    isBreakdownActive = uiState.isBreakdownActive,
                    onOpenBreakdownSetup = {
                        viewModel.closeToolsMenu()
                        onNavigateToBreakdown()
                    },
                    onToggleBreakdown = { viewModel.onToggleBreakdown() },
                    onOpenBreakdownColorDrawer = {
                        viewModel.closeToolsMenu()
                        viewModel.openBreakdownColorDrawer()
                    },
                    isNeuralLineArtActive = uiState.neuralLineArtState.isEnabled,
                    onOpenNeuralLineArtSettings = {
                        viewModel.closeToolsMenu()
                        onNavigateToNeuralLineArt()
                    },
                    onToggleNeuralLineArt = { viewModel.onToggleNeuralLineArt() },
                    isRecording = uiState.isRecording || uiState.isRecordingRequested,
                    recordingFormat = uiState.recordingFormat,
                    onRecordingFormatSelected = { format -> viewModel.onRecordingFormatSelected(format) },
                    timelapseInterval = uiState.timelapseInterval,
                    onTimelapseIntervalSelected = { interval -> viewModel.onTimelapseIntervalSelected(interval) },
                    timelapseOutputSize = uiState.timelapseOutputSize,
                    recordingQuality = uiState.recordingQuality,
                    onRecordingQualitySelected = { q -> viewModel.onRecordingQualitySelected(q) },
                    onToggleRecording = { viewModel.onToggleRecording() },
                    hasExportableRecording = uiState.hasExportableRecording || uiState.mostRecentVideoUri != null,
                    onExportRecording = {
                        viewModel.closeToolsMenu()
                        viewModel.exportRecording(context)
                    },
                    includeLayoutControls = isNewLayout,
                    canUndo = uiState.canUndo,
                    canRedo = uiState.canRedo,
                    onUndo = { viewModel.onUndo() },
                    onRedo = { viewModel.onRedo() },
                    onOpenMovePanel = {
                        viewModel.closeToolsMenu()
                        viewModel.onBottomTabSelected(BottomTab.MOVE)
                    },
                    onOpenOpacityPanel = {
                        viewModel.closeToolsMenu()
                        viewModel.onBottomTabSelected(BottomTab.OPACITY)
                    },
                    onHideUi = {
                        viewModel.closeToolsMenu()
                        viewModel.onToggleGuiHide()
                    },
                    onComingSoon = { msg -> viewModel.onComingSoon(msg) }
                )
            }
        }

        // Strobe First-Use Warning Dialog
        if (uiState.showStrobeWarningDialog) {
            StrobeWarningDialog(
                onProceed = { viewModel.onProceedStrobeWarning() },
                onCancel = { viewModel.onDismissStrobeWarning() }
            )
        }

        if (isGridSettingsOpen) {
            GridSettingsSheet(
                gridConfig = uiState.gridConfig,
                onSelectType = { type -> viewModel.onGridTypeChanged(type) },
                onSpacingChange = { sp -> viewModel.onGridSpacingChanged(sp) },
                onStrokeWidthChange = { sw -> viewModel.onGridStrokeWidthChanged(sw) },
                onSelectColor = { idx -> viewModel.onGridColorSelected(idx) },
                onDismiss = { isGridSettingsOpen = false }
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun GridSettingsSheet(
    gridConfig: com.tulip.app.data.model.GridConfig,
    onSelectType: (com.tulip.app.data.model.GridType) -> Unit,
    onSpacingChange: (Float) -> Unit,
    onStrokeWidthChange: (Float) -> Unit,
    onSelectColor: (Int) -> Unit,
    onDismiss: () -> Unit
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surface,
        contentColor = MaterialTheme.colorScheme.onSurface
    ) {
        var activeDragId by remember { mutableStateOf<String?>(null) }
        val siblingAlpha = com.tulip.app.ui.components.rememberIsolationAlpha(
            visible = activeDragId == null,
            label = "GridSheetSiblingAlpha"
        )
        val spacingAlpha = if (activeDragId == null || activeDragId == "spacing") 1f else siblingAlpha
        val thicknessAlpha = if (activeDragId == null || activeDragId == "thickness") 1f else siblingAlpha

        Box(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Text(
                text = "Grid Settings",
                color = MaterialTheme.colorScheme.onSurface,
                fontSize = 17.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.alpha(siblingAlpha)
            )

            // Grid Type selector
            Column(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.alpha(siblingAlpha)
            ) {
                Text(
                    text = "GRID TYPE",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = 0.8.sp
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    com.tulip.app.data.model.GridType.values().forEach { type ->
                        val isSelected = gridConfig.gridType == type
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier
                                .tulipPressScale()
                                .clip(RoundedCornerShape(10.dp))
                                .background(
                                    if (isSelected) MaterialTheme.colorScheme.primary
                                    else MaterialTheme.colorScheme.background
                                )
                                .border(
                                    width = 1.dp,
                                    color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                                    shape = RoundedCornerShape(10.dp)
                                )
                                .clickable { onSelectType(type) }
                                .padding(horizontal = 12.dp, vertical = 8.dp)
                        ) {
                            Icon(
                                imageVector = TulipIcons.ToolGrid,
                                contentDescription = type.label,
                                tint = if (isSelected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(15.dp)
                            )
                            Text(
                                text = type.label,
                                color = if (isSelected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
                                fontSize = 12.sp,
                                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium
                            )
                        }
                    }
                }
            }

            // Grid Size / Spacing slider
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .alpha(spacingAlpha),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .alpha(siblingAlpha),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "Grid Spacing",
                        color = MaterialTheme.colorScheme.onSurface,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium
                    )
                    Text(
                        text = "${gridConfig.spacingDp.toInt()} dp",
                        color = MaterialTheme.colorScheme.primary,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
                com.tulip.app.ui.components.TulipSlider(
                    value = gridConfig.spacingDp,
                    onValueChange = onSpacingChange,
                    valueRange = 20f..100f,
                    defaultValue = 44f,
                    onDragStateChanged = { dragging ->
                        activeDragId = if (dragging) "spacing" else null
                    }
                )
            }

            // Line Thickness slider
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .alpha(thicknessAlpha),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .alpha(siblingAlpha),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "Line Thickness",
                        color = MaterialTheme.colorScheme.onSurface,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium
                    )
                    Text(
                        text = String.format("%.1f dp", gridConfig.strokeWidthDp),
                        color = MaterialTheme.colorScheme.primary,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
                com.tulip.app.ui.components.TulipSlider(
                    value = gridConfig.strokeWidthDp,
                    onValueChange = onStrokeWidthChange,
                    valueRange = 0.5f..4.0f,
                    defaultValue = 1.0f,
                    onDragStateChanged = { dragging ->
                        activeDragId = if (dragging) "thickness" else null
                    }
                )
            }

            // Grid Color swatches
            Column(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.alpha(siblingAlpha)
            ) {
                Text(
                    text = "GRID COLOR",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = 0.8.sp
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    com.tulip.app.data.model.GRID_COLORS.forEachIndexed { index, swatchColor ->
                        val isSelected = gridConfig.colorIndex == index
                        val checkTint = if (swatchColor.luminance() > 0.45f) Color(0xFF111111) else Color.White
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .tulipPressScale()
                                .size(48.dp)
                                .clip(CircleShape)
                                .clickable { onSelectColor(index) }
                        ) {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .size(40.dp)
                                    .then(
                                        if (isSelected) {
                                            Modifier.border(
                                                width = 2.dp,
                                                color = MaterialTheme.colorScheme.primary,
                                                shape = CircleShape
                                            )
                                        } else {
                                            Modifier
                                        }
                                    )
                                    .padding(4.dp)
                                    .clip(CircleShape)
                                    .background(swatchColor)
                                    .border(
                                        width = 1.dp,
                                        color = MaterialTheme.colorScheme.outlineVariant,
                                        shape = CircleShape
                                    )
                            ) {
                                if (isSelected) {
                                    Icon(
                                        imageVector = TulipIcons.Check,
                                        contentDescription = "Selected",
                                        tint = checkTint,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(6.dp))
        }

        val pillLabel = when (activeDragId) {
            "spacing" -> "Grid Spacing"
            "thickness" -> "Line Thickness"
            else -> ""
        }
        val pillValue = when (activeDragId) {
            "spacing" -> "${gridConfig.spacingDp.toInt()} dp"
            "thickness" -> String.format("%.1f dp", gridConfig.strokeWidthDp)
            else -> ""
        }
        com.tulip.app.ui.components.TulipFloatingValuePill(
            label = pillLabel,
            valueText = pillValue,
            visible = activeDragId != null,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = 4.dp)
        )
        }
    }
}

/**
 * Top bar circular action button (40dp circle in 48dp touch target).
 * Meets vertical and horizontal accessibility touch target specifications (48dp x 48dp)
 * while maintaining a distinct visual circle and 12dp gap with neighboring buttons.
 */
@Composable
private fun TopBarCircleButton(
    onClick: () -> Unit,
    enabled: Boolean,
    contentDescription: String,
    icon: ImageVector,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .size(48.dp)
            .alpha(if (enabled) 1.0f else 0.35f)
            .clickable(
                enabled = enabled,
                role = Role.Button,
                interactionSource = remember { MutableInteractionSource() },
                indication = ripple(bounded = false, radius = 24.dp),
                onClick = onClick
            ),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.surfaceVariant),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = contentDescription,
                tint = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.size(22.dp)
            )
        }
    }
}

/**
 * Breakdown Step Chips Row + 3 Icon-Only Finishing Buttons.
 * Displays step numbers (1..N) with gray swatches:
 * - Cutout OFF: g = (N - k) / N (lightest at step 1)
 * - Cutout ON:  g = (k - 1) / N (darkest at step 1)
 * Followed by 3 finishing buttons (Combined, Full B&W, Original Color).
 */
@Composable
private fun BreakdownChipsRow(
    totalSteps: Int,
    activeStep: Int,
    cutout: Boolean,
    renderMode: BreakdownRenderMode,
    hapticFeedbackEnabled: Boolean,
    onSelectStep: (Int) -> Unit,
    onSelectFinishing: (BreakdownRenderMode) -> Unit,
    modifier: Modifier = Modifier
) {
    val haptic = LocalHapticFeedback.current
    val density = LocalDensity.current
    val scrollState = rememberScrollState()

    fun fireStepHapticIfEnabled() {
        if (hapticFeedbackEnabled) {
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        }
    }

    LaunchedEffect(activeStep, totalSteps) {
        if (scrollState.maxValue > 0) {
            val stridePx = with(density) { 66.dp.roundToPx() }
            val targetScroll = ((activeStep - 2).coerceAtLeast(0) * stridePx).coerceIn(0, scrollState.maxValue)
            scrollState.animateScrollTo(targetScroll)
        }
    }

    val tileShape = RoundedCornerShape(14.dp)

    // Single Unified Horizontal Scrollable Strip (Steps 1..N + Divider + 3 Mode Tiles)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .systemGestureExclusion()
            .horizontalScroll(scrollState)
            .padding(horizontal = 16.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        for (stepNumber in 1..totalSteps) {
            val isSelected = (renderMode == BreakdownRenderMode.STEP && activeStep == stepNumber)
            val g = if (!cutout) {
                (totalSteps - stepNumber).toFloat() / totalSteps
            } else {
                (stepNumber - 1).toFloat() / totalSteps
            }.coerceIn(0.0f, 1.0f)

            val swatchColor = Color(g, g, g, 1.0f)
            val textColor = if (g > 0.55f) Color(0xFF18181B) else Color.White
            val stepBorderColor by animateColorAsState(
                targetValue = if (isSelected) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.outline
                },
                animationSpec = tween(150),
                label = "BreakdownStepBorder"
            )

            Box(
                modifier = Modifier
                    .tulipPressScale()
                    .size(56.dp)
                    .clip(tileShape)
                    .background(swatchColor)
                    .border(
                        width = if (isSelected) 2.dp else 1.dp,
                        color = stepBorderColor,
                        shape = tileShape
                    )
                    .clickable {
                        if (stepNumber != activeStep || renderMode != BreakdownRenderMode.STEP) {
                            fireStepHapticIfEnabled()
                        }
                        onSelectStep(stepNumber)
                    },
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "$stepNumber",
                    color = textColor,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1
                )
            }
        }

        Box(
            modifier = Modifier
                .width(1.dp)
                .height(40.dp)
                .background(MaterialTheme.colorScheme.outline)
        )

        // 3 Icon-Only Finishing Buttons: Combined, Full B&W, Original Color
        val finishingModes = listOf(
            Triple(BreakdownRenderMode.COMBINED, TulipIcons.Layers, "Combined Breakdown"),
            Triple(BreakdownRenderMode.FULL_GRAYSCALE, TulipIcons.Contrast, "Full B&W"),
            Triple(BreakdownRenderMode.ORIGINAL_COLOR, TulipIcons.Image, "Original Color")
        )
        finishingModes.forEach { (mode, icon, desc) ->
            val isSelected = renderMode == mode
            val modeBgColor by animateColorAsState(
                targetValue = if (isSelected) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.surface
                },
                animationSpec = tween(150),
                label = "BreakdownModeBg"
            )
            val modeBorderColor by animateColorAsState(
                targetValue = if (isSelected) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.outline
                },
                animationSpec = tween(150),
                label = "BreakdownModeBorder"
            )
            Box(
                modifier = Modifier
                    .tulipPressScale()
                    .size(56.dp)
                    .clip(tileShape)
                    .background(modeBgColor)
                    .border(
                        width = if (isSelected) 2.dp else 1.dp,
                        color = modeBorderColor,
                        shape = tileShape
                    )
                    .clickable {
                        if (renderMode != mode) {
                            fireStepHapticIfEnabled()
                        }
                        onSelectFinishing(mode)
                    },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = desc,
                    tint = if (isSelected) {
                        MaterialTheme.colorScheme.onPrimary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    modifier = Modifier.size(26.dp)
                )
            }
        }
    }
}

/**
 * Breakdown Color Drawer.
 * Replaces the bottom control bar to let the user select between 5 standard colors.
 */
@Composable
private fun BreakdownColorDrawer(
    selectedColorIndex: Int,
    onSelectColor: (Int) -> Unit,
    onDone: () -> Unit,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface)
            .border(width = 1.dp, color = MaterialTheme.colorScheme.outline)
            .padding(vertical = 16.dp, horizontal = 20.dp),
        contentAlignment = Alignment.Center
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically
        ) {
            BREAKDOWN_COLORS.forEachIndexed { index, color ->
                val isSelected = index == selectedColorIndex
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .clip(CircleShape)
                        .background(color)
                        .border(
                            width = if (isSelected) 2.5.dp else 1.dp,
                            color = if (isSelected) Color.White else Color(0x40FFFFFF),
                            shape = CircleShape
                        )
                        .clickable { onSelectColor(index) },
                    contentAlignment = Alignment.Center
                ) {
                    if (isSelected) {
                        Icon(
                            imageVector = TulipIcons.Check,
                            contentDescription = "Selected Color",
                            tint = Color.White,
                            modifier = Modifier.size(24.dp)
                        )
                    }
                }
            }
        }
    }
}
