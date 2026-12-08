package com.tulip.app.ui.neurallineart

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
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
import androidx.compose.foundation.Image
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.material.icons.Icons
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.tulip.app.BuildConfig
import com.tulip.app.data.model.NeuralLineArtControls
import com.tulip.app.data.model.NeuralLineArtState
import com.tulip.app.data.model.NeuralStylePreset
import com.tulip.app.data.repository.TulipSettingsRepository
import com.tulip.app.ui.filter.performTwoAxisHaptic
import com.tulip.app.ui.filter.rememberIsReducedMotion
import com.tulip.app.util.DebugTelemetry
import com.tulip.app.util.NeuralLineArtProcessor
import com.tulip.app.util.Shaders
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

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
    val lifecycleOwner = LocalLifecycleOwner.current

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
    val isReducedMotion = rememberIsReducedMotion()
    var showExitConfirmDialog by remember { mutableStateOf(false) }

    BackHandler(
        enabled = uiState.queuedStyleIds.isNotEmpty() &&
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
                        if (uiState.queuedStyleIds.isNotEmpty() && settings.confirmBackWhileRendering) {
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
                    text = "Neural Line Art",
                    color = MaterialTheme.colorScheme.onSurface,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )

                Spacer(modifier = Modifier.weight(1f))

                Spacer(modifier = Modifier.width(48.dp))
            }
        }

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
                            onRerender = { viewModel.rerenderStyle(style.id) }
                        )
                    }
                }
            }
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
    onRerender: () -> Unit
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
            .clickable(
                enabled = isEnabled,
                interactionSource = interaction,
                indication = LocalIndication.current,
                onClick = onToggleSelect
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

