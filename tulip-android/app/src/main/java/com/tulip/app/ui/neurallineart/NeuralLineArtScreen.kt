package com.tulip.app.ui.neurallineart

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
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
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.FloatState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.tulip.app.BuildConfig
import com.tulip.app.data.model.NeuralLineArtControls
import com.tulip.app.data.model.NeuralLineArtState
import com.tulip.app.data.model.NeuralStylePreset
import com.tulip.app.data.model.TraceColorMath
import com.tulip.app.data.repository.TulipSettingsRepository
import com.tulip.app.ui.filter.FilterBottomHud
import com.tulip.app.ui.filter.FilterParameterModalSheet
import com.tulip.app.ui.filter.FloatingParameterMenu
import com.tulip.app.ui.filter.PreviewViewportHolder
import com.tulip.app.ui.filter.ScrubParameter
import com.tulip.app.ui.filter.SettleJobHolder
import com.tulip.app.ui.filter.TwoAxisFirstRunGhostHint
import com.tulip.app.ui.filter.TwoAxisHapticType
import com.tulip.app.ui.filter.TwoAxisStageHost
import com.tulip.app.ui.filter.performTwoAxisHaptic
import com.tulip.app.ui.filter.rememberIsReducedMotion
import com.tulip.app.ui.filter.twoAxisPreviewPointerInput
import com.tulip.app.util.DebugTelemetry
import com.tulip.app.util.LayerTransformRouter
import com.tulip.app.util.NeuralLineArtProcessor
import com.tulip.app.util.Shaders
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.withContext
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun NeuralLineArtScreen(
    viewModel: NeuralLineArtViewModel,
    referenceBitmap: Bitmap?,
    onApply: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val settings by remember(context) {
        TulipSettingsRepository.getInstance(context).settings
    }.collectAsState()

    if (BuildConfig.DEBUG) {
        SideEffect {
            DebugTelemetry.onFilterScreenComposition()
        }
    }

    val uiState by viewModel.uiState.collectAsState()
    val view = LocalView.current
    val hapticFeedback = LocalHapticFeedback.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val coroutineScope = rememberCoroutineScope()

    DisposableEffect(lifecycleOwner, viewModel) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) {
                viewModel.onAppBackgrounded()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }
    val density = LocalDensity.current
    val isReducedMotion = rememberIsReducedMotion()
    var isStyleEditorOpen by remember(referenceBitmap) { mutableStateOf(false) }
    var isDarkPreviewBg by remember(settings.defaultLineArtDarkBg) {
        mutableStateOf(settings.defaultLineArtDarkBg)
    }
    var showExitConfirmDialog by remember { mutableStateOf(false) }

    BackHandler(enabled = isStyleEditorOpen) {
        isStyleEditorOpen = false
    }
    BackHandler(
        enabled = !isStyleEditorOpen &&
            uiState.queuedStyleIds.isNotEmpty() &&
            settings.confirmBackWhileRendering
    ) {
        showExitConfirmDialog = true
    }

    LaunchedEffect(viewModel) {
        viewModel.hapticEvents.collect { feedback ->
            if (settings.hapticFeedbackEnabled) {
                performTwoAxisHaptic(view, feedback)
            }
        }
    }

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

    val stageHost = remember(viewModel) {
        object : TwoAxisStageHost {
            override fun isGestureDisabled(): Boolean {
                val st = viewModel.uiState.value
                return st.isStudioRendering || st.contourBitmap == null
            }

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

    val selectedStyleLabel = remember(uiState.availableStyles, uiState.selectedStyleId) {
        uiState.availableStyles.firstOrNull { it.id == uiState.selectedStyleId }?.label
            ?: "Style Editor"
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
                IconButton(
                    onClick = {
                        if (isStyleEditorOpen) {
                            isStyleEditorOpen = false
                        } else if (uiState.queuedStyleIds.isNotEmpty() && settings.confirmBackWhileRendering) {
                            showExitConfirmDialog = true
                        } else {
                            viewModel.cancelPendingWork()
                            if (uiState.selectedStyleId != null && uiState.contourBitmap != null) {
                                onApply()
                            } else {
                                onBack()
                            }
                        }
                    }
                ) {
                    Icon(
                        imageVector = com.tulip.app.ui.components.TulipIcons.BackChevron,
                        contentDescription = "Back",
                        tint = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.size(22.dp)
                    )
                }

                Spacer(modifier = Modifier.weight(1f))

                Text(
                    text = when {
                        isStyleEditorOpen && uiState.isCompareHolding -> "Original"
                        isStyleEditorOpen -> selectedStyleLabel
                        else -> "Neural Line Art"
                    },
                    color = if (isStyleEditorOpen && uiState.isCompareHolding) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurface
                    },
                    fontSize = 17.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )

                Spacer(modifier = Modifier.weight(1f))

                Spacer(modifier = Modifier.width(48.dp))
            }
        }

        if (!isStyleEditorOpen) {
            // --- Mode 1: Full-Screen Vertical Style Gallery ---
            val queuedPulseAlpha = if (uiState.queuedStyleIds.isNotEmpty() && !isReducedMotion) {
                val pulseTransition = rememberInfiniteTransition(label = "queuedTilePulse")
                pulseTransition.animateFloat(
                    initialValue = 0.35f,
                    targetValue = 1.0f,
                    animationSpec = infiniteRepeatable(
                        animation = tween(durationMillis = 700),
                        repeatMode = RepeatMode.Reverse
                    ),
                    label = "queuedPulseAlpha"
                ).value
            } else {
                1.0f
            }
            val context = LocalContext.current
            val contourInvertFilter = remember {
                ColorFilter.colorMatrix(
                    ColorMatrix(
                        floatArrayOf(
                            -1f, 0f, 0f, 0f, 255f,
                            0f, -1f, 0f, 0f, 255f,
                            0f, 0f, -1f, 0f, 255f,
                            0f, 0f, 0f, 1f, 0f
                        )
                    )
                )
            }

            val baseAspectRatio by produceState(
                initialValue = 0.75f,
                key1 = uiState.imagePath,
                key2 = uiState.previewWorkingBitmap
            ) {
                val working = uiState.previewWorkingBitmap
                value = if (working != null && working.width > 0 && working.height > 0) {
                    (working.width.toFloat() / working.height.toFloat()).coerceIn(0.45f, 2.2f)
                } else if (uiState.imagePath.isNotBlank()) {
                    withContext(Dispatchers.IO) {
                        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                        BitmapFactory.decodeFile(uiState.imagePath, opts)
                        if (opts.outWidth > 0 && opts.outHeight > 0) {
                            (opts.outWidth.toFloat() / opts.outHeight.toFloat()).coerceIn(0.45f, 2.2f)
                        } else {
                            0.75f
                        }
                    }
                } else {
                    0.75f
                }
            }

            BoxWithConstraints(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            ) {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxSize()
                        .navigationBarsPadding(),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    items(
                        items = uiState.availableStyles,
                        key = { it.id }
                    ) { style ->
                        val isSelected = style.id == uiState.selectedStyleId
                        val isCached = style.id in uiState.cachedStyleIds
                        val isQueued = style.id in uiState.queuedStyleIds
                        val isActivelyRendering = isQueued && (
                            style.id == uiState.activeRenderingStyleId ||
                                (uiState.activeRenderingStyleId == null && uiState.queuedStyleIds.size == 1)
                            )
                        val queueIdx = uiState.queuedStyleOrder.indexOf(style.id)
                        val queuedPosition = when {
                            !isQueued || isActivelyRendering -> null
                            queueIdx >= 0 -> queueIdx + 1
                            else -> {
                                val waiting = uiState.queuedStyleIds.filter { it != uiState.activeRenderingStyleId }
                                (waiting.indexOf(style.id) + 1).coerceAtLeast(1)
                            }
                        }
                        val revision = uiState.styleRevisions[style.id] ?: 0L
                        NeuralStylePreviewCard(
                            style = style,
                            baseAspectRatio = baseAspectRatio,
                            imagePath = uiState.imagePath,
                            previewWorkingBitmap = uiState.previewWorkingBitmap,
                            isSelected = isSelected,
                            isCached = isCached,
                            isQueued = isQueued,
                            isActivelyRendering = isActivelyRendering,
                            queuedPosition = queuedPosition,
                            isStudioAvailable = uiState.isStudioAvailable,
                            revision = revision,
                            queuedPulseAlpha = queuedPulseAlpha,
                            isReducedMotion = isReducedMotion,
                            contourInvertFilter = contourInvertFilter,
                            styleValues = uiState.perStyleValues[style.id],
                            inMemoryThumb = uiState.renderedThumbnails[style.id],
                            loadThumbnail = { path, id ->
                                withContext(Dispatchers.IO) {
                                    NeuralLineArtProcessor.loadCachedThumbnail(
                                        context = context,
                                        imagePath = path,
                                        styleId = id,
                                        maxDim = 768
                                    )
                                }
                            },
                            onToggleSelect = {
                                viewModel.onSelectStyle(style.id, allowToggle = true)
                            },
                            onRerender = { viewModel.rerenderStyle(style.id) },
                            onOpenEditor = {
                                if (settings.hapticFeedbackEnabled) {
                                    hapticFeedback.performHapticFeedback(HapticFeedbackType.LongPress)
                                }
                                viewModel.onSelectStyle(style.id, allowToggle = false)
                                isStyleEditorOpen = true
                            }
                        )
                    }
                }
            }
        } else {
            // --- Mode 2: Dedicated Style Editor (Live Preview + Docked Controls) ---

        // --- Main Preview Stage ---
        BoxWithConstraints(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .clipToBounds()
                .semantics {
                    val stateVal = viewModel.uiState.value
                    val def = stateVal.controls.getOrNull(viewModel.liveActiveControlIndex.intValue)
                    if (def != null && !stateVal.isStudioRendering && stateVal.contourBitmap != null) {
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

                val activeStyleId = uiState.selectedStyleId ?: com.tulip.app.data.model.NeuralStylePresets.DEFAULT_STYLE_ID
                androidx.compose.runtime.key(activeStyleId) {
                    NeuralLineArtPreviewStage(
                        referenceBitmap = referenceBitmap,
                        previewWorkingBitmap = uiState.previewWorkingBitmap,
                        contourBitmap = uiState.contourBitmap,
                        selectedStyleId = activeStyleId,
                        isScrubbing = uiState.isScrubbing,
                        isCompareHolding = uiState.isCompareHolding,
                        isStudioRendering = uiState.isStudioRendering,
                        isReducedMotion = isReducedMotion,
                        isDarkPreviewBg = isDarkPreviewBg,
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
            }

            Box(
                modifier = Modifier
                    .align(Alignment.Center)
                    .fillMaxWidth()
                    .height(200.dp)
                    .systemGestureExclusion()
            )

            if (!uiState.isStudioRendering && uiState.contourBitmap != null && uiState.controls.isNotEmpty()) {
                FloatingParameterMenu(
                    visibleState = viewModel.liveMenuVisible,
                    controls = uiState.controls,
                    highlightedIndexState = viewModel.liveHighlightedIndex,
                    liveMenuPosition = viewModel.liveMenuPosition,
                    currentValues = uiState.currentValues,
                    isReducedMotion = isReducedMotion,
                    modifier = Modifier.fillMaxSize()
                )
            }

            TwoAxisFirstRunGhostHint(
                visible = uiState.isFirstRunHintVisible &&
                    !uiState.isStudioRendering &&
                    uiState.contourBitmap != null &&
                    !uiState.isScrubbing &&
                    !uiState.isCompareHolding,
                liveMenuVisible = viewModel.liveMenuVisible,
                modifier = Modifier.align(Alignment.Center)
            )

            // Compact White / Black preview backdrop toggle
            if (!uiState.isStudioRendering && !uiState.isCompareHolding && !uiState.isScrubbing) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(12.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .background(Color(0xCC161120))
                        .border(1.dp, Color(0x33FFFFFF), RoundedCornerShape(999.dp))
                        .padding(3.dp)
                ) {
                    listOf(false to "White", true to "Black").forEach { (dark, label) ->
                        val active = isDarkPreviewBg == dark
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(
                                    if (active) MaterialTheme.colorScheme.primary
                                    else Color.Transparent
                                )
                                .clickable { isDarkPreviewBg = dark }
                                .padding(horizontal = 9.dp, vertical = 5.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(10.dp)
                                    .clip(CircleShape)
                                    .background(if (dark) Color.Black else Color.White)
                                    .border(1.dp, MaterialTheme.colorScheme.outline, CircleShape)
                            )
                            Text(
                                text = label,
                                color = if (active) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                                fontSize = 11.sp,
                                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium
                            )
                        }
                    }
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
                    .padding(vertical = 10.dp)
            ) {
                if (!uiState.isStudioRendering && uiState.contourBitmap != null && uiState.controls.isNotEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 24.dp)
                            .systemGestureExclusion()
                    ) {
                        FilterBottomHud(
                            controls = uiState.controls,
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
                    }
                } else {
                    Spacer(modifier = Modifier.height(10.dp))
                }
            }
        }
        }
    }

    if (isStyleEditorOpen && uiState.isParameterSheetOpen && !uiState.isStudioRendering && uiState.contourBitmap != null) {
        FilterParameterModalSheet(
            controls = uiState.controls,
            activeControlIndex = viewModel.liveActiveControlIndex.intValue,
            currentValues = uiState.currentValues,
            onSelectControl = { idx -> viewModel.onSelectControlIndex(idx) },
            onDismiss = { viewModel.onToggleParameterSheet(false) }
        )
    }

    if (showExitConfirmDialog) {
        AlertDialog(
            onDismissRequest = { showExitConfirmDialog = false },
            containerColor = MaterialTheme.colorScheme.surface,
            titleContentColor = MaterialTheme.colorScheme.onSurface,
            textContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
            title = { Text("Cancel active renders and exit?") },
            text = {
                Text("${uiState.queuedStyleIds.size} style(s) are currently rendering or queued on PC Studio.")
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showExitConfirmDialog = false
                        viewModel.cancelPendingWork()
                        onBack()
                    }
                ) {
                    Text("Exit", color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showExitConfirmDialog = false }) {
                    Text("Keep Rendering", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold)
                }
            }
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun NeuralStylePreviewCard(
    style: NeuralStylePreset,
    baseAspectRatio: Float,
    imagePath: String,
    previewWorkingBitmap: Bitmap?,
    isSelected: Boolean,
    isCached: Boolean,
    isQueued: Boolean,
    isActivelyRendering: Boolean,
    queuedPosition: Int?,
    isStudioAvailable: Boolean,
    revision: Long,
    queuedPulseAlpha: Float,
    isReducedMotion: Boolean,
    contourInvertFilter: ColorFilter,
    styleValues: Map<String, Float>?,
    inMemoryThumb: Bitmap?,
    loadThumbnail: suspend (String, String) -> Bitmap?,
    onToggleSelect: () -> Unit,
    onRerender: () -> Unit,
    onOpenEditor: () -> Unit
) {
    val isEnabled = isCached || isQueued || isStudioAvailable
    val interaction = remember { MutableInteractionSource() }
    val isPressed by interaction.collectIsPressedAsState()
    val cardScale by animateFloatAsState(
        targetValue = if (isPressed && isEnabled && !isReducedMotion) 0.98f else 1f,
        animationSpec = tween(durationMillis = 80),
        label = "neuralCardPressScale"
    )

    val cachedThumb by produceState<Bitmap?>(
        initialValue = inMemoryThumb,
        key1 = imagePath,
        key2 = style.id,
        key3 = Triple(isCached, revision, inMemoryThumb)
    ) {
        value = if (inMemoryThumb != null) {
            inMemoryThumb
        } else if (isCached && imagePath.isNotBlank()) {
            loadThumbnail(imagePath, style.id)
        } else {
            null
        }
    }

    val cardAspectRatio = if (cachedThumb != null && cachedThumb!!.width > 0 && cachedThumb!!.height > 0) {
        (cachedThumb!!.width.toFloat() / cachedThumb!!.height.toFloat()).coerceIn(0.45f, 2.2f)
    } else {
        baseAspectRatio
    }

    val shape = RoundedCornerShape(20.dp)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(cardAspectRatio)
            .graphicsLayer {
                scaleX = cardScale
                scaleY = cardScale
            }
            .alpha(if (isEnabled) 1f else 0.45f)
            .clip(shape)
            .border(
                width = if (isSelected) 3.dp else 1.dp,
                color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                shape = shape
            )
            .background(MaterialTheme.colorScheme.surface)
            .combinedClickable(
                enabled = isEnabled,
                interactionSource = interaction,
                indication = LocalIndication.current,
                onClick = onToggleSelect,
                onLongClickLabel = "Edit style",
                onLongClick = onOpenEditor
            )
    ) {
        Crossfade(
            targetState = cachedThumb,
            animationSpec = tween(durationMillis = 350),
            label = "cardThumbReveal",
            modifier = Modifier.fillMaxSize()
        ) { thumb ->
            if (thumb != null) {
                val isEdited = styleValues != null && !NeuralLineArtControls.isNeutral(styleValues)
                if (isEdited && previewWorkingBitmap != null) {
                    BoxWithConstraints(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Color.White),
                        contentAlignment = Alignment.Center
                    ) {
                        val cardW = constraints.maxWidth.toFloat().coerceAtLeast(1f)
                        val cardH = constraints.maxHeight.toFloat().coerceAtLeast(1f)
                        val cardRenderEffect = remember(style.id, styleValues, thumb, cardW, cardH) {
                            Shaders.createNeuralLineArtRenderEffect(
                                width = cardW,
                                height = cardH,
                                contourBitmap = thumb,
                                state = NeuralLineArtState(
                                    isEnabled = true,
                                    styleId = style.id,
                                    values = styleValues!!
                                )
                            )?.asComposeRenderEffect()
                        }
                        Image(
                            bitmap = previewWorkingBitmap.asImageBitmap(),
                            contentDescription = style.label,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .fillMaxSize()
                                .graphicsLayer {
                                    renderEffect = cardRenderEffect
                                    if (cardRenderEffect != null) {
                                        compositingStrategy = CompositingStrategy.Offscreen
                                    }
                                }
                        )
                    }
                } else {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Color.White),
                        contentAlignment = Alignment.Center
                    ) {
                        Image(
                            bitmap = thumb.asImageBitmap(),
                            contentDescription = style.label,
                            contentScale = ContentScale.Crop,
                            colorFilter = contourInvertFilter,
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                }
            } else if (previewWorkingBitmap != null) {
                Image(
                    bitmap = previewWorkingBitmap.asImageBitmap(),
                    contentDescription = style.label,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .fillMaxSize()
                        .alpha(0.28f)
                )
            }
        }

        // Active rendering dot-matrix wave + "Doing Magic" reveal transition
        AnimatedVisibility(
            visible = isActivelyRendering,
            enter = fadeIn(animationSpec = tween(durationMillis = 200)),
            exit = fadeOut(animationSpec = tween(durationMillis = 350)),
            modifier = Modifier.fillMaxSize()
        ) {
            val magicAlpha = if (!isReducedMotion) {
                val magicTransition = rememberInfiniteTransition(label = "doingMagicLabel")
                val animatedAlpha by magicTransition.animateFloat(
                    initialValue = 0.68f,
                    targetValue = 1.0f,
                    animationSpec = infiniteRepeatable(
                        animation = tween(durationMillis = 1400, easing = FastOutSlowInEasing),
                        repeatMode = RepeatMode.Reverse
                    ),
                    label = "doingMagicAlpha"
                )
                animatedAlpha
            } else {
                1.0f
            }
            Box(modifier = Modifier.fillMaxSize()) {
                MagicDotMatrixOverlay(
                    isReducedMotion = isReducedMotion,
                    modifier = Modifier.fillMaxSize()
                )
                Box(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(12.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .background(Color(0xB80E0D16))
                        .border(1.dp, Color(0x55A855F7), RoundedCornerShape(999.dp))
                        .padding(horizontal = 13.dp, vertical = 7.dp)
                ) {
                    Text(
                        text = "Doing Magic",
                        color = Color.White,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.graphicsLayer { alpha = magicAlpha }
                    )
                }
            }
        }

        // Centered status badge for waiting queued or uncached cards
        if (isQueued && !isActivelyRendering) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color(0x661E1133).copy(alpha = 0.45f * queuedPulseAlpha)),
                contentAlignment = Alignment.Center
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.9f))
                        .border(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.6f), RoundedCornerShape(999.dp))
                        .padding(horizontal = 14.dp, vertical = 8.dp)
                ) {
                    Text(
                        text = "Queued (#${queuedPosition ?: 1})",
                        color = MaterialTheme.colorScheme.onSurface,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        } else if (!isQueued && !isCached) {
            Box(
                modifier = Modifier
                    .align(Alignment.Center)
                    .clip(RoundedCornerShape(999.dp))
                    .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.88f))
                    .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(999.dp))
                    .padding(horizontal = 14.dp, vertical = 7.dp)
            ) {
                Text(
                    text = if (isStudioAvailable) "Tap to render" else "Studio offline",
                    color = if (isStudioAvailable) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium
                )
            }
        }

        // Bottom dark gradient scrim for legibility on bright white line-art renders
        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .height(76.dp)
                .background(
                    brush = Brush.verticalGradient(
                        colors = listOf(Color.Transparent, Color.Black.copy(alpha = 0.72f))
                    )
                )
        )

        // Bottom-left: circular Re-render button (cached cards only, Studio connected, not queued)
        if (isCached && isStudioAvailable && !isQueued) {
            IconButton(
                onClick = onRerender,
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(12.dp)
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.94f))
                    .border(1.dp, MaterialTheme.colorScheme.outline, CircleShape)
            ) {
                Icon(
                    imageVector = Icons.Default.Refresh,
                    contentDescription = "Re-render ${style.label}",
                    tint = MaterialTheme.colorScheme.onPrimary,
                    modifier = Modifier.size(20.dp)
                )
            }
        }

        // Bottom-right: compact style name pill + status dot
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(12.dp)
                .clip(RoundedCornerShape(999.dp))
                .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.9f))
                .border(
                    width = 1.dp,
                    color = if (isSelected) MaterialTheme.colorScheme.primary.copy(alpha = 0.7f) else MaterialTheme.colorScheme.outline,
                    shape = RoundedCornerShape(999.dp)
                )
                .padding(horizontal = 12.dp, vertical = 6.dp)
        ) {
            if (isQueued) {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .graphicsLayer { alpha = queuedPulseAlpha }
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primary)
                )
            } else if (isCached) {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(Color(0xFF4ADE80))
                )
            }
            Text(
                text = style.label,
                color = MaterialTheme.colorScheme.onSurface,
                fontSize = 12.sp,
                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

private val MagicDotScrim = Color(0xD90A0A0F)
private val MagicDotSlate = Color(0xFF2A2D3E)
private val MagicDotIndigo = Color(0xFF6366F1)
private val MagicDotViolet = Color(0xFFA855F7)
private val MagicDotBlue = Color(0xFF60A5FA)

/**
 * Lightweight Compose Canvas dot-matrix wave animation drawn on a dark scrim.
 * Animates dot radius (1.2 dp .. 3.2 dp) and slate-to-glowing indigo/violet/blue
 * interference clusters with zero per-frame heap allocations.
 */
@Composable
fun MagicDotMatrixOverlay(
    modifier: Modifier = Modifier,
    isReducedMotion: Boolean = false
) {
    val phase = if (!isReducedMotion) {
        val transition = rememberInfiniteTransition(label = "magicDotMatrix")
        val animatedPhase by transition.animateFloat(
            initialValue = 0f,
            targetValue = (2.0 * PI).toFloat(),
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 2800, easing = LinearEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "magicDotPhase"
        )
        animatedPhase
    } else {
        0f
    }

    Canvas(
        modifier = modifier
            .clip(RoundedCornerShape(20.dp))
            .background(MagicDotScrim)
    ) {
        val width = size.width
        val height = size.height
        if (width <= 0f || height <= 0f) return@Canvas

        val spacingPx = 14.dp.toPx()
        val minRadiusPx = 1.2.dp.toPx()
        val maxRadiusPx = 3.2.dp.toPx()
        val radiusSpanPx = maxRadiusPx - minRadiusPx

        val cols = (width / spacingPx).toInt().coerceAtLeast(1)
        val rows = (height / spacingPx).toInt().coerceAtLeast(1)
        val startX = (width - (cols - 1) * spacingPx) * 0.5f
        val startY = (height - (rows - 1) * spacingPx) * 0.5f
        val invW = 1f / width
        val invH = 1f / height

        for (r in 0 until rows) {
            val y = startY + r * spacingPx
            val ny = y * invH
            val dy = ny - 0.5f
            for (c in 0 until cols) {
                val x = startX + c * spacingPx
                val nx = x * invW
                val dx = nx - 0.5f

                val w1 = sin(nx * 6.2f + ny * 4.8f - phase)
                val w2 = sin(hypot(dx, dy) * 10.5f - phase * 2f)
                val w3 = cos(nx * 4.0f - ny * 6.0f + phase)

                val t = ((w1 * 0.45f + w2 * 0.35f + w3 * 0.20f + 1f) * 0.5f).coerceIn(0f, 1f)
                val glow = t * t * (3f - 2f * t)

                val hueWave = (sin(nx * 3.5f - ny * 3.5f + phase) + 1f) * 0.5f
                val glowColor = if (hueWave < 0.5f) {
                    lerp(MagicDotIndigo, MagicDotViolet, hueWave * 2f)
                } else {
                    lerp(MagicDotViolet, MagicDotBlue, (hueWave - 0.5f) * 2f)
                }
                val dotColor = lerp(MagicDotSlate, glowColor, glow)
                    .copy(alpha = 0.38f + 0.62f * glow)

                drawCircle(
                    color = dotColor,
                    radius = minRadiusPx + radiusSpanPx * glow,
                    center = Offset(x, y)
                )
            }
        }
    }
}

@Composable
private fun NeuralLineArtPreviewStage(
    referenceBitmap: Bitmap?,
    previewWorkingBitmap: Bitmap?,
    contourBitmap: Bitmap?,
    selectedStyleId: String,
    isScrubbing: Boolean,
    isCompareHolding: Boolean,
    isStudioRendering: Boolean,
    isReducedMotion: Boolean,
    isDarkPreviewBg: Boolean,
    currentValues: Map<String, Float>,
    liveParams: Map<String, FloatState>,
    inspectScaleState: FloatState,
    inspectOffsetState: State<Offset>,
    drawWDp: Dp,
    drawHDp: Dp,
    drawWPx: Float,
    drawHPx: Float
) {
    val fullImageBitmap = remember(selectedStyleId, referenceBitmap) { referenceBitmap?.asImageBitmap() }
    val rawContourImageBitmap = remember(selectedStyleId, contourBitmap) { contourBitmap?.asImageBitmap() }
    val contourInvertFilter = remember {
        ColorFilter.colorMatrix(
            ColorMatrix(
                floatArrayOf(
                    -1f, 0f, 0f, 0f, 255f,
                    0f, -1f, 0f, 0f, 255f,
                    0f, 0f, -1f, 0f, 255f,
                    0f, 0f, 0f, 1f, 0f
                )
            )
        )
    }
    LaunchedEffect(referenceBitmap) {
        referenceBitmap?.prepareToDraw()
    }
    LaunchedEffect(previewWorkingBitmap) {
        previewWorkingBitmap?.prepareToDraw()
    }
    LaunchedEffect(contourBitmap) {
        contourBitmap?.prepareToDraw()
    }

    val directDrawer = remember(selectedStyleId, previewWorkingBitmap) {
        previewWorkingBitmap?.let { Shaders.NeuralLineArtDirectDrawer(it) }
    }

    val showSolidBackdrop = !isStudioRendering && !isCompareHolding && contourBitmap != null
    val committedShaderMix = remember(currentValues) {
        NeuralLineArtControls.shaderMixFactor(currentValues)
    }
    val isPureNeutralIdle = !isScrubbing &&
        !isStudioRendering &&
        !isCompareHolding &&
        contourBitmap != null &&
        committedShaderMix <= 0.001f

    val fullResRenderEffect = remember(
        selectedStyleId,
        currentValues,
        contourBitmap,
        isCompareHolding,
        isStudioRendering,
        isPureNeutralIdle,
        drawWPx,
        drawHPx
    ) {
        if (isStudioRendering || isCompareHolding || isPureNeutralIdle || contourBitmap == null) {
            null
        } else {
            Shaders.createNeuralLineArtRenderEffect(
                width = drawWPx,
                height = drawHPx,
                contourBitmap = contourBitmap,
                state = NeuralLineArtState(
                    isEnabled = true,
                    styleId = selectedStyleId,
                    values = currentValues
                )
            )?.asComposeRenderEffect()
        }
    }

    val showProxyOverlay = directDrawer != null &&
        contourBitmap != null &&
        !isStudioRendering &&
        !isCompareHolding &&
        isScrubbing

    fun currentLiveShaderMix(): Float {
        if (!isScrubbing) return committedShaderMix
        return NeuralLineArtControls.shaderMixFactorFromFloats(
            intensity = liveParams[NeuralLineArtControls.ID_INTENSITY]?.floatValue ?: 100f,
            strength = liveParams[NeuralLineArtControls.ID_STRENGTH]?.floatValue ?: 1f,
            thickness = liveParams[NeuralLineArtControls.ID_THICKNESS]?.floatValue ?: 30f,
            cleanup = liveParams[NeuralLineArtControls.ID_CLEANUP]?.floatValue ?: 0f,
            saturation = liveParams[NeuralLineArtControls.ID_SATURATION]?.floatValue ?: 0f,
            lightness = liveParams[NeuralLineArtControls.ID_LIGHTNESS]?.floatValue ?: 0f
        )
    }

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
                if (showSolidBackdrop) {
                    drawRect(color = if (isDarkPreviewBg) Color.Black else Color.White)
                }
            },
        contentAlignment = Alignment.Center
    ) {
        if (!isStudioRendering && !isCompareHolding && rawContourImageBitmap != null) {
            Image(
                bitmap = rawContourImageBitmap,
                contentDescription = "Neural Line Art Preview",
                contentScale = ContentScale.Fit,
                colorFilter = if (isDarkPreviewBg) null else contourInvertFilter,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        alpha = (1f - currentLiveShaderMix()).coerceIn(0f, 1f)
                    }
                    .drawWithContent {
                        drawContent()
                        if (BuildConfig.DEBUG && !isScrubbing && isPureNeutralIdle) {
                            DebugTelemetry.onPreviewStageDrawn(isFullRes = true)
                        }
                    }
            )
        }
        if (fullImageBitmap != null && (!isPureNeutralIdle || isCompareHolding || isStudioRendering)) {
            Image(
                bitmap = fullImageBitmap,
                contentDescription = "Neural Line Art Preview",
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .fillMaxSize()
                    .drawWithContent {
                        drawContent()
                        if (BuildConfig.DEBUG && !isScrubbing && !isPureNeutralIdle) {
                            DebugTelemetry.onPreviewStageDrawn(isFullRes = true)
                        }
                    }
                    .graphicsLayer {
                        alpha = when {
                            isCompareHolding || isStudioRendering -> 1f
                            showProxyOverlay -> 0f
                            else -> committedShaderMix
                        }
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
                        alpha = currentLiveShaderMix()
                    }
            ) {
                drawIntoCanvas { canvas ->
                    val drawn = directDrawer!!.draw(
                        canvas = canvas.nativeCanvas,
                        drawWidth = size.width,
                        drawHeight = size.height,
                        contourBitmap = contourBitmap,
                        liveParams = liveParams
                    )
                    if (drawn && BuildConfig.DEBUG) {
                        DebugTelemetry.onPreviewStageDrawn(isFullRes = false)
                    }
                }
            }
        }

        if (isStudioRendering) {
            NeuralStudioRenderingOverlay(
                isReducedMotion = isReducedMotion,
                modifier = Modifier.fillMaxSize()
            )
        }
    }
}

/**
 * Custom GPU-friendly Compose Canvas loading experience shown strictly while PC Studio renders:
 * centered 3-arc morphing ink-ribbon orbit over a soft dark scrim.
 */
@Composable
private fun NeuralStudioRenderingOverlay(
    isReducedMotion: Boolean,
    modifier: Modifier = Modifier
) {
    val primaryColor = MaterialTheme.colorScheme.primary
    val onSurfaceColor = MaterialTheme.colorScheme.onSurface
    val scrimColor = MaterialTheme.colorScheme.background

    if (isReducedMotion) {
        Canvas(modifier = modifier) {
            drawRect(color = scrimColor.copy(alpha = 0.4f))
            val radius = minOf(size.width, size.height) * 0.14f
            val center = Offset(size.width * 0.5f, size.height * 0.5f)
            drawCircle(
                color = primaryColor.copy(alpha = 0.55f),
                radius = radius,
                center = center,
                style = Stroke(width = 2.5.dp.toPx())
            )
        }
        return
    }

    val infiniteTransition = rememberInfiniteTransition(label = "neuralStudioRender")
    val orbitAngle by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2600, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "orbitAngle"
    )
    val breath by infiniteTransition.animateFloat(
        initialValue = 0.35f,
        targetValue = 0.95f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1400, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "breath"
    )

    Canvas(modifier = modifier) {
        drawRect(color = scrimColor.copy(alpha = 0.4f))

        // Multi-arc morphing ink-ribbon orbit
        val baseRadius = minOf(size.width, size.height) * 0.13f
        val cx = size.width * 0.5f
        val cy = size.height * 0.5f
        val strokeMain = 2.8.dp.toPx()
        val strokeFine = 1.8.dp.toPx()

        drawArc(
            color = primaryColor.copy(alpha = 0.85f * breath),
            startAngle = orbitAngle,
            sweepAngle = 110f + 45f * breath,
            useCenter = false,
            topLeft = Offset(cx - baseRadius, cy - baseRadius),
            size = Size(baseRadius * 2f, baseRadius * 2f),
            style = Stroke(width = strokeMain, cap = StrokeCap.Round)
        )

        val r2 = baseRadius * 0.72f
        drawArc(
            color = primaryColor.copy(alpha = 0.90f),
            startAngle = -orbitAngle * 1.35f + 90f,
            sweepAngle = 140f - 35f * breath,
            useCenter = false,
            topLeft = Offset(cx - r2, cy - r2),
            size = Size(r2 * 2f, r2 * 2f),
            style = Stroke(width = strokeFine, cap = StrokeCap.Round)
        )

        val r3 = baseRadius * 1.28f
        drawArc(
            color = onSurfaceColor.copy(alpha = 0.45f * breath),
            startAngle = orbitAngle * 0.7f + 210f,
            sweepAngle = 75f + 40f * breath,
            useCenter = false,
            topLeft = Offset(cx - r3, cy - r3),
            size = Size(r3 * 2f, r3 * 2f),
            style = Stroke(width = strokeFine, cap = StrokeCap.Round)
        )
    }
}
