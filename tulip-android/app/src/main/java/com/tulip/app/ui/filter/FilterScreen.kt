package com.tulip.app.ui.filter

import android.graphics.Bitmap
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.scaleIn
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.FloatState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tulip.app.BuildConfig
import com.tulip.app.data.model.FilterDescriptor
import com.tulip.app.data.model.FilterRegistry
import com.tulip.app.data.model.TraceColorMath
import com.tulip.app.data.repository.TulipSettingsRepository
import com.tulip.app.ui.components.TulipIcons
import com.tulip.app.ui.theme.TulipBar
import com.tulip.app.ui.theme.TulipDim
import com.tulip.app.ui.theme.TulipInk
import com.tulip.app.ui.theme.TulipPurpleLight
import com.tulip.app.ui.theme.TulipPurpleStart
import com.tulip.app.util.DebugTelemetry
import com.tulip.app.util.KeepScreenOnEffect
import com.tulip.app.util.LayerTransformRouter
import com.tulip.app.util.Shaders
import kotlinx.coroutines.flow.collectLatest
import kotlin.math.roundToInt

/**
 * Filter Screen (Phase H3: Snapseed-Style 2-Axis Modal Gesture Controller).
 *
 * Implements:
 * - TwoAxisScrubController pure Kotlin state machine.
 * - Strict axis locking (horizontal scrub vs vertical parameter picker).
 * - Zero-jump entry, immediate boundary reversal, floating-point accumulator.
 * - 300ms compare hold inside slop (shows raw original with discreet "Original" pill).
 * - Multi-touch yield to 2-finger pinch/pan inspection (1x..8x) with 80ms grace rollback.
 * - Top HUD with tabular numbers, 3dp unipolar progress track, 0.75 idle / 1.0 scrubbing opacity.
 * - Floating vertical menu with 130ms in / 160ms out animations (reduced motion respected).
 * - System gesture exclusion (200dp vertical band centered over preview).
 * - Tappable parameter list sheet fallback and slider accessibility semantics.
 * - Icon-only first-run ghost hint (vertical & horizontal arrows, DataStore persisted).
 * - 1024px proxy rendering during scrubbing, full quality after release.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun FilterScreen(
    viewModel: FilterViewModel,
    referenceBitmap: Bitmap?,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val settings by remember(context) {
        TulipSettingsRepository.getInstance(context).settings
    }.collectAsState()

    KeepScreenOnEffect(keepOn = settings.keepScreenAwake)
    if (BuildConfig.DEBUG) {
        androidx.compose.runtime.SideEffect {
            com.tulip.app.util.DebugTelemetry.onFilterScreenComposition()
        }
    }

    val uiState by viewModel.uiState.collectAsState()
    val view = LocalView.current
    val coroutineScope = rememberCoroutineScope()
    val density = LocalDensity.current
    val isReducedMotion = rememberIsReducedMotion()

    val stageHost = remember(viewModel) {
        object : TwoAxisStageHost {
            override fun isGestureDisabled(): Boolean = viewModel.uiState.value.isOriginalSelected
            override fun buildScrubParameters(): List<ScrubParameter> = viewModel.buildScrubParameters()
            override fun onMenuVisibilityChange(visible: Boolean, highlightedIndex: Int) =
                viewModel.onMenuVisibilityChange(visible, highlightedIndex)
            override fun onMenuRawScroll(rawIndexFloat: Float) =
                viewModel.onMenuRawScroll(rawIndexFloat)
            override fun onSelectControlIndex(index: Int, emitHaptic: Boolean) =
                viewModel.onSelectControlIndex(index, emitHaptic)
            override fun onRawValueUpdate(paramId: String, rawValue: Float) =
                viewModel.onRawValueUpdate(paramId, rawValue)
            override fun onValueLiveUpdate(paramId: String, newValue: Float) =
                viewModel.onValueLiveUpdate(paramId, newValue)
            override fun onCommitScrub(paramId: String, prevValue: Float, nextValue: Float) =
                viewModel.onCommitScrub(paramId, prevValue, nextValue)
            override fun onCompareStateChange(isComparing: Boolean) =
                viewModel.onCompareStateChange(isComparing)
            override fun onScrubStateChange(isScrubbing: Boolean) =
                viewModel.onScrubStateChange(isScrubbing)
        }
    }

    // Handle non-gesture haptic feedback requests (reset, parameter sheet)
    LaunchedEffect(viewModel) {
        viewModel.hapticEvents.collect { feedback ->
            if (settings.hapticFeedbackEnabled) {
                performTwoAxisHaptic(view, feedback)
            }
        }
    }

    // Inspection zoom and pan state (preserved across filter tile switches; resets on new image or exit)
    val inspectScaleState = remember {
        mutableFloatStateOf(LayerTransformRouter.ScaleLimits.MIN_FILTER_PREVIEW_SCALE)
    }
    val inspectOffsetState = remember { mutableStateOf(Offset.Zero) }
    val viewportHolder = remember { PreviewViewportHolder() }
    val settleJobHolder = remember { SettleJobHolder() }

    LaunchedEffect(referenceBitmap) {
        settleJobHolder.job?.cancel()
        inspectScaleState.floatValue = LayerTransformRouter.ScaleLimits.MIN_FILTER_PREVIEW_SCALE
        inspectOffsetState.value = Offset.Zero
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        // --- Top Bar ---
        Surface(
            color = MaterialTheme.colorScheme.surface,
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .height(56.dp)
                    .padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onBack) {
                    Icon(
                        imageVector = com.tulip.app.ui.components.TulipIcons.BackChevron,
                        contentDescription = "Back",
                        tint = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.size(22.dp)
                    )
                }

                Spacer(modifier = Modifier.weight(1f))

                Text(
                    text = if (uiState.isCompareHolding) "Original" else "Filter",
                    color = if (uiState.isCompareHolding) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.SemiBold
                )

                Spacer(modifier = Modifier.weight(1f))

                Spacer(modifier = Modifier.width(48.dp))
            }
        }

        // --- Main Preview Stage ---
        BoxWithConstraints(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .clipToBounds()
                .semantics {
                    // Accessibility Slider Semantics
                    val stateVal = viewModel.uiState.value
                    val def = stateVal.activeControls.getOrNull(viewModel.liveActiveControlIndex.intValue)
                    if (def != null && !stateVal.isOriginalSelected) {
                        val currentVal = viewModel.activeControlDisplayValue.floatValue
                        val range = def.min..def.max
                        val steps = (((def.max - def.min) / def.step) - 1).toInt().coerceAtLeast(0)
                        progressBarRangeInfo = ProgressBarRangeInfo(
                            current = currentVal,
                            range = range,
                            steps = steps
                        )
                        setProgress { targetValue ->
                            val clamped = targetValue.coerceIn(def.min, def.max)
                            viewModel.onRawValueUpdate(def.id, clamped)
                            viewModel.onValueLiveUpdate(def.id, clamped)
                            viewModel.onCommitScrub(def.id, currentVal, clamped)
                            true
                        }
                    }
                }
                .twoAxisPreviewPointerInput(
                    key = viewModel,
                    isReducedMotion = isReducedMotion,
                    liveActiveControlIndex = viewModel.liveActiveControlIndex,
                    liveMenuVisible = viewModel.liveMenuVisible,
                    host = stageHost,
                    inspectScaleState = inspectScaleState,
                    inspectOffsetState = inspectOffsetState,
                    viewportHolder = viewportHolder,
                    settleJobHolder = settleJobHolder,
                    coroutineScope = coroutineScope,
                    view = view,
                    gestureSensitivity = settings.gestureSensitivity,
                    hapticEnabled = settings.hapticFeedbackEnabled
                ),
            contentAlignment = Alignment.Center
        ) {
            val sizeSource = referenceBitmap ?: uiState.previewWorkingBitmap
            if (sizeSource != null) {
                val stageW = constraints.maxWidth.toFloat()
                val stageH = constraints.maxHeight.toFloat()
                val availableW = stageW * 0.92f
                val availableH = stageH * 0.92f
                val scale = minOf(availableW / sizeSource.width, availableH / sizeSource.height)
                val drawW = sizeSource.width * scale
                val drawH = sizeSource.height * scale
                viewportHolder.update(stageW, stageH, drawW, drawH)
                val drawWDp = with(density) { drawW.toDp() }
                val drawHDp = with(density) { drawH.toDp() }

                FilterPreviewStage(
                    referenceBitmap = referenceBitmap,
                    previewWorkingBitmap = uiState.previewWorkingBitmap,
                    sketchGuideBitmap = uiState.sketchGuideBitmap,
                    selectedTileId = uiState.selectedTileId,
                    activeDescriptor = uiState.activeDescriptor,
                    isOriginalSelected = uiState.isOriginalSelected,
                    isScrubbing = uiState.isScrubbing,
                    isCompareHolding = uiState.isCompareHolding,
                    isReducedMotion = isReducedMotion,
                    currentValues = uiState.currentValues,
                    liveParams = viewModel.liveParamStates,
                    inspectScaleState = inspectScaleState,
                    inspectOffsetState = inspectOffsetState,
                    drawWDp = drawWDp,
                    drawHDp = drawHDp,
                    drawWPx = drawW,
                    drawHPx = drawH
                )
            }

            // System Gesture Exclusion: 200dp tall centered band (respects Android's 200dp per-edge vertical cap)
            Box(
                modifier = Modifier
                    .align(Alignment.Center)
                    .fillMaxWidth()
                    .height(200.dp)
                    .systemGestureExclusion()
            )

            // Pre-composed Borderless Vertical Parameter Menu (0 Frame-0 inflation, 0 screen recompositions)
            if (!uiState.isOriginalSelected && uiState.activeControls.isNotEmpty()) {
                FloatingParameterMenu(
                    visibleState = viewModel.liveMenuVisible,
                    controls = uiState.activeControls,
                    highlightedIndexState = viewModel.liveHighlightedIndex,
                    liveMenuPosition = viewModel.liveMenuPosition,
                    currentValues = uiState.currentValues,
                    isReducedMotion = isReducedMotion,
                    modifier = Modifier.fillMaxSize()
                )
            }

            // First-run Ghost Hint (Icons Only; visibility toggled in graphicsLayer to avoid recomposition)
            TwoAxisFirstRunGhostHint(
                visible = uiState.isFirstRunHintVisible && !uiState.isOriginalSelected &&
                    !uiState.isScrubbing && !uiState.isCompareHolding,
                liveMenuVisible = viewModel.liveMenuVisible,
                modifier = Modifier.align(Alignment.Center)
            )

            // Press-and-hold Before/After "Original" pill badge
            androidx.compose.animation.AnimatedVisibility(
                visible = uiState.isCompareHolding,
                enter = androidx.compose.animation.fadeIn(tween(100)) + scaleIn(
                    initialScale = 0.92f,
                    animationSpec = tween(120)
                ),
                exit = androidx.compose.animation.fadeOut(tween(120)),
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 14.dp)
            ) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.92f))
                        .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(999.dp))
                        .padding(horizontal = 14.dp, vertical = 6.dp)
                ) {
                    Text(
                        text = "Original",
                        color = MaterialTheme.colorScheme.primary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }

        // --- Bottom Tray ---
        val secondaryChromeAlpha = remember { Animatable(1f) }
        LaunchedEffect(uiState.isScrubbing, isReducedMotion) {
            snapshotFlow { Pair(uiState.isScrubbing, viewModel.liveMenuVisible.value) }
                .collectLatest { (scrubbing, menuOpen) ->
                    val target = when {
                        scrubbing -> 0.45f
                        menuOpen -> 0.55f
                        else -> 1.0f
                    }
                    if (isReducedMotion) {
                        secondaryChromeAlpha.snapTo(target)
                    } else if (target == 1.0f) {
                        secondaryChromeAlpha.animateTo(
                            targetValue = target,
                            animationSpec = tween(
                                durationMillis = 220,
                                easing = CubicBezierEasing(0.4f, 0.0f, 0.2f, 1.0f)
                            )
                        )
                    } else {
                        secondaryChromeAlpha.animateTo(
                            targetValue = target,
                            animationSpec = tween(durationMillis = 100)
                        )
                    }
                }
        }

        Surface(
            color = MaterialTheme.colorScheme.surface,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(bottom = 12.dp)
            ) {
                // Dedicated Parameter Control Bar + Tick-Mark Ruler (isolated leaf HUD)
                if (!uiState.isOriginalSelected && uiState.activeControls.isNotEmpty()) {
                    FilterBottomHud(
                        controls = uiState.activeControls,
                        activeControlIndexState = viewModel.liveActiveControlIndex,
                        highlightedIndexState = viewModel.liveHighlightedIndex,
                        isVerticalMenuOpenState = viewModel.liveMenuVisible,
                        isScrubbing = uiState.isScrubbing,
                        isReducedMotion = isReducedMotion,
                        rawValueState = viewModel.activeControlRawValue,
                        displayValueState = viewModel.activeControlDisplayValue,
                        liveParams = viewModel.liveParamStates,
                        onOpenParameterList = { viewModel.onToggleParameterSheet(true) }
                    )
                } else {
                    Spacer(modifier = Modifier.height(10.dp))
                }

                // Horizontal Tile Strip (Tap selects; long-press resets filter values)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .graphicsLayer { alpha = secondaryChromeAlpha.value }
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 14.dp),
                    horizontalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    uiState.availableTiles.forEach { tile ->
                        val isSelected = tile.id == uiState.selectedTileId
                        val tileInteraction = remember { MutableInteractionSource() }
                        val isTilePressed by tileInteraction.collectIsPressedAsState()
                        val tileScale by animateFloatAsState(
                            targetValue = if (isTilePressed && !isReducedMotion) 0.94f else 1f,
                            animationSpec = tween(durationMillis = 80),
                            label = "tilePressScale"
                        )

                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier
                                .width(64.dp)
                                .graphicsLayer {
                                    scaleX = tileScale
                                    scaleY = tileScale
                                }
                                .combinedClickable(
                                    interactionSource = tileInteraction,
                                    indication = LocalIndication.current,
                                    onClick = { viewModel.onSelectTile(tile.id) },
                                    onLongClickLabel = "Reset filter to defaults",
                                    onLongClick = {
                                        if (viewModel.onResetTileToDefaults(tile.id, emitHaptic = false) &&
                                            settings.hapticFeedbackEnabled
                                        ) {
                                            performTwoAxisHaptic(view, TwoAxisHapticType.SELECTION_TICK)
                                        }
                                    }
                                )
                        ) {
                            val thumbBorderWidth by animateDpAsState(
                                targetValue = if (isSelected) 2.dp else 1.dp,
                                animationSpec = tween(150),
                                label = "FilterThumbBorderWidth"
                            )
                            val thumbBorderColor by animateColorAsState(
                                targetValue = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                                animationSpec = tween(150),
                                label = "FilterThumbBorderColor"
                            )
                            val thumbElevation by animateDpAsState(
                                targetValue = if (isSelected) 6.dp else 0.dp,
                                animationSpec = tween(150),
                                label = "FilterThumbElevation"
                            )
                            Surface(
                                shadowElevation = thumbElevation,
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.surfaceVariant,
                                modifier = Modifier
                                    .size(62.dp)
                                    .border(
                                        width = thumbBorderWidth,
                                        color = thumbBorderColor,
                                        shape = RoundedCornerShape(12.dp)
                                    )
                            ) {
                                Box(
                                    modifier = Modifier.fillMaxSize(),
                                    contentAlignment = Alignment.Center
                                ) {
                                val thumbBmp = tile.thumbnail ?: referenceBitmap
                                val thumbImageBitmap = remember(thumbBmp) { thumbBmp?.asImageBitmap() }
                                if (thumbImageBitmap != null) {
                                    Image(
                                        bitmap = thumbImageBitmap,
                                        contentDescription = tile.name,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.fillMaxSize()
                                    )
                                }
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.BottomEnd)
                                        .padding(4.dp)
                                        .size(20.dp)
                                        .clip(CircleShape)
                                        .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.88f))
                                        .border(
                                            width = 0.75.dp,
                                            color = thumbBorderColor,
                                            shape = CircleShape
                                        ),
                                    contentAlignment = Alignment.Center
                                ) {
                                    androidx.compose.material3.Icon(
                                        imageVector = filterIconFor(tile.id),
                                        contentDescription = null,
                                        tint = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.size(12.dp)
                                    )
                                }
                                }
                            }

                            Spacer(modifier = Modifier.height(4.dp))

                            Text(
                                text = tile.name,
                                color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                fontSize = 11.sp,
                                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                                maxLines = 1
                            )
                        }
                    }
                }
            }
        }
    }

    // Modal Parameter List Sheet Fallback (Spec Section 8.5)
    if (uiState.isParameterSheetOpen && !uiState.isOriginalSelected) {
        FilterParameterModalSheet(
            controls = uiState.activeControls,
            activeControlIndex = viewModel.liveActiveControlIndex.intValue,
            currentValues = uiState.currentValues,
            onSelectControl = { idx -> viewModel.onSelectControlIndex(idx) },
            onDismiss = { viewModel.onToggleParameterSheet(false) }
        )
    }
}

private fun filterIconFor(tileId: String): androidx.compose.ui.graphics.vector.ImageVector = when (tileId) {
    FilterRegistry.ID_SKETCH -> TulipIcons.FilterSketch
    FilterRegistry.ID_TRACE -> TulipIcons.FilterTrace
    FilterRegistry.ID_GRAYSCALE -> TulipIcons.FilterGrayscale
    FilterRegistry.ID_VALUE -> TulipIcons.FilterValue
    FilterRegistry.ID_NOTAN -> TulipIcons.FilterNotan
    FilterRegistry.ID_SQUINT -> TulipIcons.EyeOn
    FilterRegistry.ID_INVERT -> TulipIcons.FilterInvert
    FilterRegistry.ID_HIGH_CONTRAST -> TulipIcons.FilterHighContrast
    FilterRegistry.ID_STENCIL -> TulipIcons.FilterStencil
    FilterRegistry.ID_POSTERISE -> TulipIcons.FilterPosterise
    else -> TulipIcons.FilterOriginal
}

@Composable
private fun FilterPreviewStage(
    referenceBitmap: Bitmap?,
    previewWorkingBitmap: Bitmap?,
    sketchGuideBitmap: Bitmap?,
    selectedTileId: String,
    activeDescriptor: FilterDescriptor?,
    isOriginalSelected: Boolean,
    isScrubbing: Boolean,
    isCompareHolding: Boolean,
    isReducedMotion: Boolean,
    currentValues: Map<String, Float>,
    liveParams: Map<String, FloatState>,
    inspectScaleState: FloatState,
    inspectOffsetState: androidx.compose.runtime.State<Offset>,
    drawWDp: Dp,
    drawHDp: Dp,
    drawWPx: Float,
    drawHPx: Float
) {
    val fullImageBitmap = remember(referenceBitmap) { referenceBitmap?.asImageBitmap() }
    LaunchedEffect(referenceBitmap) {
        referenceBitmap?.prepareToDraw()
    }
    LaunchedEffect(previewWorkingBitmap) {
        previewWorkingBitmap?.prepareToDraw()
    }
    LaunchedEffect(sketchGuideBitmap) {
        sketchGuideBitmap?.prepareToDraw()
    }

    val directDrawer = remember(previewWorkingBitmap) {
        previewWorkingBitmap?.let { Shaders.FilterDirectDrawer(it) }
    }

    val outputsTransparency = activeDescriptor?.outputsTransparency == true
    val checkerDensity = LocalDensity.current
    val checkerTilePx = with(checkerDensity) { 6.dp.toPx().roundToInt().coerceAtLeast(2) }
    val darkCheckerBrush = remember(checkerTilePx) {
        buildCheckerBrush(checkerTilePx, 0xFF1F1D26.toInt(), 0xFF25222D.toInt())
    }
    val lightCheckerBrush = remember(checkerTilePx) {
        buildCheckerBrush(checkerTilePx, 0xFFDCDCE2.toInt(), 0xFFE5E5EB.toInt())
    }
    val showCheckerboard = outputsTransparency && !isCompareHolding

    val proxyAlpha = remember { Animatable(0f) }
    var wasScrubbing by remember { mutableStateOf(false) }

    LaunchedEffect(isScrubbing, selectedTileId, isCompareHolding, directDrawer, outputsTransparency) {
        if (!outputsTransparency && directDrawer != null && activeDescriptor != null && !isCompareHolding) {
            if (isScrubbing) {
                wasScrubbing = true
                proxyAlpha.snapTo(1f)
            } else if (wasScrubbing) {
                wasScrubbing = false
                if (isReducedMotion) {
                    proxyAlpha.snapTo(0f)
                } else {
                    proxyAlpha.animateTo(
                        targetValue = 0f,
                        animationSpec = tween(
                            durationMillis = TwoAxisConstants.RELEASE_CROSSFADE_MS.toInt(),
                            easing = LinearOutSlowInEasing
                        )
                    )
                }
            }
        } else {
            wasScrubbing = false
            proxyAlpha.snapTo(0f)
        }
    }

    val fullResRenderEffect = remember(
        selectedTileId,
        activeDescriptor,
        currentValues,
        sketchGuideBitmap,
        isCompareHolding,
        isOriginalSelected,
        drawWPx,
        drawHPx
    ) {
        if (isCompareHolding || isOriginalSelected || activeDescriptor == null) {
            null
        } else {
            Shaders.createFilterRenderEffect(
                filterId = selectedTileId,
                width = drawWPx,
                height = drawHPx,
                guideBitmap = sketchGuideBitmap,
                values = currentValues
            )?.asComposeRenderEffect()
        }
    }

    val showProxyOverlay = directDrawer != null &&
        activeDescriptor != null &&
        !isCompareHolding &&
        if (outputsTransparency) {
            isScrubbing
        } else {
            isScrubbing || proxyAlpha.value > 0f
        }
    val activeProxyAlpha = if (outputsTransparency || isScrubbing) 1f else proxyAlpha.value

    Box(
        modifier = Modifier
            .size(drawWDp, drawHDp)
            .graphicsLayer {
                scaleX = inspectScaleState.floatValue
                scaleY = inspectScaleState.floatValue
                val offset = inspectOffsetState.value
                translationX = offset.x
                translationY = offset.y
            }
            .drawBehind {
                if (showCheckerboard) {
                    val lState = liveParams["lightness"]
                    val liveL = if (lState != null) lState.floatValue else TraceColorMath.DEFAULT_LIGHTNESS
                    drawAdaptiveCheckerboard(liveL, darkCheckerBrush, lightCheckerBrush)
                }
            },
        contentAlignment = Alignment.Center
    ) {
        if (fullImageBitmap != null) {
            // For opaque filters, keep FullResLayer opaque underneath for Sketch's crossfade.
            // For transparent filters, hide FullResLayer during scrub and swap atomically on commit.
            Image(
                bitmap = fullImageBitmap,
                contentDescription = "Filter Preview",
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .fillMaxSize()
                    .drawWithContent {
                        drawContent()
                        if (BuildConfig.DEBUG && !isScrubbing) {
                            DebugTelemetry.onPreviewStageDrawn(isFullRes = true)
                        }
                    }
                    .graphicsLayer {
                        alpha = if (outputsTransparency && showProxyOverlay) 0f else 1f
                        this.renderEffect = fullResRenderEffect
                        if (fullResRenderEffect != null) {
                            compositingStrategy = CompositingStrategy.Offscreen
                        }
                    }
            )
        }

        if (showProxyOverlay) {
            val proxyBmp = previewWorkingBitmap!!
            val proxyW = proxyBmp.width.toFloat().coerceAtLeast(1f)
            val proxyH = proxyBmp.height.toFloat().coerceAtLeast(1f)
            val density = LocalDensity.current
            val proxyWDp = with(density) { proxyW.toDp() }
            val proxyHDp = with(density) { proxyH.toDp() }

            Canvas(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .size(proxyWDp, proxyHDp)
                    .graphicsLayer {
                        compositingStrategy = CompositingStrategy.Offscreen
                        transformOrigin = TransformOrigin(0f, 0f)
                        scaleX = drawWPx / proxyW
                        scaleY = drawHPx / proxyH
                        alpha = activeProxyAlpha
                    }
            ) {
                drawIntoCanvas { canvas ->
                    val drawn = directDrawer!!.draw(
                        canvas = canvas.nativeCanvas,
                        filterId = selectedTileId,
                        drawWidth = size.width,
                        drawHeight = size.height,
                        guideBitmap = sketchGuideBitmap,
                        liveParams = liveParams
                    )
                    if (drawn && BuildConfig.DEBUG) {
                        DebugTelemetry.onPreviewStageDrawn(isFullRes = false)
                    }
                }
            }
        }
    }
}
