package com.tulip.app.ui.filter

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Shader
import android.provider.Settings
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationState
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.animateDecay
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateTo
import androidx.compose.animation.core.exponentialDecay
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.FloatState
import androidx.compose.runtime.IntState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableFloatState
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tulip.app.BuildConfig
import com.tulip.app.data.model.FilterControlDef
import com.tulip.app.data.model.TraceColorMath
import com.tulip.app.util.DebugTelemetry
import com.tulip.app.util.LayerTransformRouter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.hypot

internal interface TwoAxisStageHost {
    fun isGestureDisabled(): Boolean
    fun buildScrubParameters(): List<ScrubParameter>
    fun onMenuVisibilityChange(visible: Boolean, highlightedIndex: Int)
    fun onMenuRawScroll(rawIndexFloat: Float)
    fun onSelectControlIndex(index: Int, emitHaptic: Boolean)
    fun onRawValueUpdate(paramId: String, rawValue: Float)
    fun onValueLiveUpdate(paramId: String, newValue: Float)
    fun onCommitScrub(paramId: String, prevValue: Float, nextValue: Float)
    fun onCompareStateChange(isComparing: Boolean)
    fun onScrubStateChange(isScrubbing: Boolean)
}

@Composable
internal fun rememberIsReducedMotion(): Boolean {
    val context = LocalContext.current
    return remember(context) {
        try {
            val scale = Settings.Global.getFloat(
                context.contentResolver,
                Settings.Global.ANIMATOR_DURATION_SCALE,
                1.0f
            )
            scale == 0f
        } catch (_: Throwable) {
            false
        }
    }
}

internal fun Modifier.twoAxisPreviewPointerInput(
    key: Any?,
    isReducedMotion: Boolean,
    liveActiveControlIndex: IntState,
    liveMenuVisible: State<Boolean>,
    host: TwoAxisStageHost,
    inspectScaleState: MutableFloatState,
    inspectOffsetState: MutableState<Offset>,
    viewportHolder: PreviewViewportHolder,
    settleJobHolder: SettleJobHolder,
    coroutineScope: CoroutineScope,
    view: View,
    gestureSensitivity: Float = 1.0f,
    hapticEnabled: Boolean = true
): Modifier {
    return this.pointerInput(key, isReducedMotion, gestureSensitivity, hapticEnabled) {
        val viewportWidthDp = size.width / density
        val doubleTapSlopPx = TwoAxisConstants.DOUBLE_TAP_SLOP_DP * density

        var lastTapUpTimeMs = 0L
        var lastTapDownPos = Offset.Zero

        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            val gestureDisabled = host.isGestureDisabled()
            val activePointerIds = mutableSetOf(down.id.value)
            var gestureUsedMultiTouch = false
            var lastMultiTouchCount = 0
            var velocityTracker: VelocityTracker? = null
            var virtualPanPos = Offset.Zero
            var stayedInSlopForTap = true
            val tapSlopPx = viewConfiguration.touchSlop
            var lastChange = down
            var lastUpChange = down
            var endedWhilePending = false
            var lastPointerUptimeMs = down.uptimeMillis

            val controller: TwoAxisScrubController?
            val compareJob: Job?
            if (!gestureDisabled) {
                val scrubParams = host.buildScrubParameters()
                controller = TwoAxisScrubController(
                    params = scrubParams,
                    initialActiveIndex = liveActiveControlIndex.intValue,
                    getViewportWidthDp = { viewportWidthDp },
                    callbacks = object : TwoAxisGestureCallbacks {
                        override fun onMenuVisibilityChange(visible: Boolean, highlightedIndex: Int) {
                            if (BuildConfig.DEBUG) {
                                if (visible && !liveMenuVisible.value) {
                                    DebugTelemetry.onVerticalMenuStart()
                                } else if (visible) {
                                    DebugTelemetry.onVerticalMenuStepChange()
                                } else {
                                    DebugTelemetry.onVerticalMenuEnd()
                                }
                            }
                            host.onMenuVisibilityChange(visible, highlightedIndex)
                        }

                        override fun onMenuRawScroll(rawIndexFloat: Float) {
                            if (BuildConfig.DEBUG) {
                                DebugTelemetry.onVerticalMenuRawScroll()
                            }
                            host.onMenuRawScroll(rawIndexFloat)
                        }

                        override fun onActiveParameterChange(newIndex: Int) {
                            host.onSelectControlIndex(newIndex, emitHaptic = false)
                        }

                        override fun onRawValueUpdate(paramId: String, rawValue: Float) {
                            if (BuildConfig.DEBUG) {
                                DebugTelemetry.onPointerInputEvent(lastPointerUptimeMs)
                                DebugTelemetry.onValueUpdateDispatched()
                            }
                            host.onRawValueUpdate(paramId, rawValue)
                        }

                        override fun onValueLiveUpdate(paramId: String, newValue: Float) {
                            host.onValueLiveUpdate(paramId, newValue)
                        }

                        override fun onCommitScrub(paramId: String, prevValue: Float, nextValue: Float) {
                            host.onCommitScrub(paramId, prevValue, nextValue)
                        }

                        override fun onCompareStateChange(isComparing: Boolean) {
                            host.onCompareStateChange(isComparing)
                        }

                        override fun onHaptic(type: TwoAxisHapticType) {
                            if (!hapticEnabled) return
                            if (BuildConfig.DEBUG) {
                                DebugTelemetry.onHapticEmitted(type.name)
                            }
                            performTwoAxisHaptic(view, type)
                            if (BuildConfig.DEBUG) {
                                DebugTelemetry.onHapticPerformed(type.name)
                            }
                        }

                        override fun onMultiTouchDelegate(active: Boolean) {
                            if (active) gestureUsedMultiTouch = true
                        }

                        override fun onScrubStateChange(isScrubbing: Boolean) {
                            if (BuildConfig.DEBUG) {
                                if (isScrubbing) DebugTelemetry.onScrubStart()
                                else DebugTelemetry.onScrubEnd()
                            }
                            host.onScrubStateChange(isScrubbing)
                        }
                    },
                    clock = { android.os.SystemClock.uptimeMillis() },
                    sensitivityMultiplier = gestureSensitivity
                )
                controller.onPointerDown(
                    TwoAxisPointerInput(
                        id = down.id.value,
                        xDp = down.position.x / density,
                        yDp = down.position.y / density,
                        timeMs = down.uptimeMillis
                    )
                )
                compareJob = coroutineScope.launch {
                    delay(TwoAxisConstants.COMPARE_HOLD_MS)
                    controller.checkCompareTimer(android.os.SystemClock.uptimeMillis())
                }
            } else {
                controller = null
                compareJob = null
            }

            do {
                val event = awaitPointerEvent()
                val changes = event.changes

                for (i in changes.indices) {
                    val ch = changes[i]
                    val pid = ch.id.value
                    if (ch.pressed && activePointerIds.add(pid)) {
                        controller?.onPointerDown(
                            TwoAxisPointerInput(
                                id = pid,
                                xDp = ch.position.x / density,
                                yDp = ch.position.y / density,
                                timeMs = ch.uptimeMillis
                            )
                        )
                        if (activePointerIds.size >= 2 && !gestureUsedMultiTouch) {
                            gestureUsedMultiTouch = true
                            stayedInSlopForTap = false
                            compareJob?.cancel()
                            settleJobHolder.job?.cancel()
                            velocityTracker = VelocityTracker()
                            if (BuildConfig.DEBUG) DebugTelemetry.onPreviewNavStart()
                        }
                    } else if (!ch.pressed && activePointerIds.remove(pid)) {
                        lastUpChange = ch
                        if (activePointerIds.isEmpty()) {
                            endedWhilePending = controller == null ||
                                controller.state == TwoAxisGestureState.PENDING
                        }
                        controller?.onPointerUp(
                            TwoAxisPointerInput(
                                id = pid,
                                xDp = ch.position.x / density,
                                yDp = ch.position.y / density,
                                timeMs = ch.uptimeMillis
                            )
                        )
                    }
                    if ((ch.position - down.position).getDistance() > tapSlopPx) {
                        stayedInSlopForTap = false
                    }
                }

                var pressedCount = 0
                var primaryPressedChange = changes.firstOrNull()
                for (i in changes.indices) {
                    if (changes[i].pressed) {
                        if (pressedCount == 0) primaryPressedChange = changes[i]
                        pressedCount++
                    }
                }

                if (gestureUsedMultiTouch) {
                    if (pressedCount != lastMultiTouchCount) {
                        velocityTracker?.resetTracking()
                        virtualPanPos = Offset.Zero
                        lastMultiTouchCount = pressedCount
                    }
                    val step = computeContinuingTransformStep(event)
                    if (step.hasChanges) {
                        val viewport = viewportHolder.viewport
                        val next = FilterPreviewTransform.applyGestureStep(
                            current = PreviewTransformState(
                                inspectScaleState.floatValue,
                                inspectOffsetState.value
                            ),
                            zoomChange = step.zoom,
                            panChange = step.pan,
                            centroidFromStageCenter = step.prevCentroid - viewport.stageCenter,
                            viewport = viewport
                        )
                        inspectScaleState.floatValue = next.scale
                        inspectOffsetState.value = next.offset
                        virtualPanPos += step.pan
                        velocityTracker?.addPosition(step.latestUptimeMs, virtualPanPos)
                        if (BuildConfig.DEBUG) DebugTelemetry.onPreviewNavEvent()
                    }
                    for (i in changes.indices) {
                        changes[i].consume()
                    }
                    if (primaryPressedChange != null) {
                        lastChange = primaryPressedChange
                    }
                } else if (pressedCount == 1 && primaryPressedChange != null) {
                    val ch = primaryPressedChange
                    lastChange = ch
                    lastPointerUptimeMs = ch.uptimeMillis
                    if (controller != null) {
                        controller.onPointerMove(
                            TwoAxisPointerInput(
                                id = ch.id.value,
                                xDp = ch.position.x / density,
                                yDp = ch.position.y / density,
                                timeMs = ch.uptimeMillis
                            )
                        )
                    }
                    ch.consume()
                }
            } while (event.changes.any { it.pressed })

            compareJob?.cancel()
            if (activePointerIds.isNotEmpty()) {
                endedWhilePending = controller == null ||
                    controller.state == TwoAxisGestureState.PENDING
                controller?.onPointerUp(
                    TwoAxisPointerInput(
                        id = lastChange.id.value,
                        xDp = lastChange.position.x / density,
                        yDp = lastChange.position.y / density,
                        timeMs = lastChange.uptimeMillis
                    )
                )
                activePointerIds.clear()
            }

            if (gestureUsedMultiTouch) {
                lastTapUpTimeMs = 0L
                val vel = velocityTracker?.calculateVelocity()
                val releaseVelPx = if (vel != null) Offset(vel.x, vel.y) else Offset.Zero
                launchPreviewReleaseSettle(
                    scope = coroutineScope,
                    settleJobHolder = settleJobHolder,
                    releaseVelocity = releaseVelPx,
                    viewport = viewportHolder.viewport,
                    isReducedMotion = isReducedMotion,
                    scaleState = inspectScaleState,
                    offsetState = inspectOffsetState
                )
            } else {
                val upTimeMs = lastUpChange.uptimeMillis
                val holdMs = upTimeMs - down.uptimeMillis
                val isQuickCleanTap = stayedInSlopForTap &&
                    endedWhilePending &&
                    holdMs <= TwoAxisConstants.DOUBLE_TAP_MAX_HOLD_MS
                if (isQuickCleanTap) {
                    val gapMs = down.uptimeMillis - lastTapUpTimeMs
                    val withinSlop = (down.position - lastTapDownPos).getDistance() <= doubleTapSlopPx
                    if (lastTapUpTimeMs > 0L &&
                        gapMs <= TwoAxisConstants.DOUBLE_TAP_MAX_GAP_MS &&
                        withinSlop
                    ) {
                        lastTapUpTimeMs = 0L
                        if (BuildConfig.DEBUG) DebugTelemetry.onPreviewNavStart()
                        val target = FilterPreviewTransform.computeDoubleTapTarget(
                            current = PreviewTransformState(
                                inspectScaleState.floatValue,
                                inspectOffsetState.value
                            ),
                            tapPositionInStage = down.position,
                            viewport = viewportHolder.viewport
                        )
                        launchPreviewSpringTo(
                            scope = coroutineScope,
                            settleJobHolder = settleJobHolder,
                            targetScale = target.scale,
                            targetOffset = target.offset,
                            isReducedMotion = isReducedMotion,
                            scaleState = inspectScaleState,
                            offsetState = inspectOffsetState,
                            telemetryReason = "double_tap"
                        )
                    } else {
                        lastTapUpTimeMs = upTimeMs
                        lastTapDownPos = down.position
                    }
                } else {
                    lastTapUpTimeMs = 0L
                }
            }
        }
    }
}

@Composable
internal fun TwoAxisFirstRunGhostHint(
    visible: Boolean,
    liveMenuVisible: State<Boolean>,
    modifier: Modifier = Modifier
) {
    if (!visible) return
    Box(
        modifier = modifier
            .graphicsLayer {
                alpha = if (liveMenuVisible.value) 0f else 1f
            }
            .clip(RoundedCornerShape(16.dp))
            .background(Color(0x88121018))
            .padding(16.dp),
        contentAlignment = Alignment.Center
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(20.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            val hintColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.85f)
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(text = "▲", color = hintColor, fontSize = 12.sp)
                Box(
                    modifier = Modifier
                        .width(2.dp)
                        .height(18.dp)
                        .background(hintColor)
                )
                Text(text = "▼", color = hintColor, fontSize = 12.sp)
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(text = "◀", color = hintColor, fontSize = 12.sp)
                Box(
                    modifier = Modifier
                        .height(2.dp)
                        .width(18.dp)
                        .background(hintColor)
                )
                Text(text = "▶", color = hintColor, fontSize = 12.sp)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FilterParameterModalSheet(
    controls: List<FilterControlDef>,
    activeControlIndex: Int,
    currentValues: Map<String, Float>,
    onSelectControl: (Int) -> Unit,
    onDismiss: () -> Unit
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surface,
        contentColor = MaterialTheme.colorScheme.onSurface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 12.dp)
                .navigationBarsPadding()
        ) {
            Text(
                text = "Adjust Parameters",
                color = MaterialTheme.colorScheme.onSurface,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(bottom = 12.dp)
            )

            controls.forEachIndexed { idx, def ->
                val isSelected = idx == activeControlIndex
                val valForDef = currentValues[def.id] ?: def.default

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(
                            if (isSelected) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f)
                        )
                        .clickable {
                            onSelectControl(idx)
                            onDismiss()
                        }
                        .padding(horizontal = 14.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = def.label,
                        color = if (isSelected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
                        fontSize = 14.sp,
                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal
                    )
                    ParameterValueReadout(
                        def = def,
                        value = valForDef,
                        currentValues = currentValues,
                        color = if (isSelected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.primary,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }

                Spacer(modifier = Modifier.height(8.dp))
            }
        }
    }
}

internal fun performTwoAxisHaptic(view: View, type: TwoAxisHapticType) {
    when (type) {
        TwoAxisHapticType.MENU_OPEN -> view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        TwoAxisHapticType.SELECTION_TICK -> view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
        TwoAxisHapticType.DEFAULT_CROSSING -> view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        TwoAxisHapticType.BOUNDARY -> view.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
    }
}

internal fun DrawScope.drawAdaptiveCheckerboard(
    liveLightness: Float,
    darkCheckerBrush: ShaderBrush,
    lightCheckerBrush: ShaderBrush
) {
    val t = ((46f - liveLightness) / 20f).coerceIn(0f, 1f)
    val lightAlpha = t * t * (3f - 2f * t)
    if (lightAlpha < 0.999f) {
        drawRect(brush = darkCheckerBrush)
    }
    if (lightAlpha > 0.001f) {
        drawRect(brush = lightCheckerBrush, alpha = lightAlpha)
    }
}

internal fun buildCheckerBrush(tilePx: Int, colorA: Int, colorB: Int): ShaderBrush {
    val sizePx = tilePx * 2
    val bmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
    val c = android.graphics.Canvas(bmp)
    val p = android.graphics.Paint().apply { isAntiAlias = false }
    p.color = colorA
    c.drawRect(0f, 0f, sizePx.toFloat(), sizePx.toFloat(), p)
    p.color = colorB
    c.drawRect(tilePx.toFloat(), 0f, sizePx.toFloat(), tilePx.toFloat(), p)
    c.drawRect(0f, tilePx.toFloat(), tilePx.toFloat(), sizePx.toFloat(), p)
    return ShaderBrush(BitmapShader(bmp, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT))
}

@Composable
internal fun FilterBottomHud(
    controls: List<FilterControlDef>,
    activeControlIndexState: IntState,
    highlightedIndexState: IntState,
    isVerticalMenuOpenState: State<Boolean>,
    isScrubbing: Boolean,
    isReducedMotion: Boolean,
    rawValueState: FloatState,
    displayValueState: FloatState,
    liveParams: Map<String, FloatState>,
    onOpenParameterList: () -> Unit,
    modifier: Modifier = Modifier
) {
    val previewIdx = if (isVerticalMenuOpenState.value) highlightedIndexState.intValue else activeControlIndexState.intValue
    val def = controls.getOrNull(previewIdx) ?: return
    val activeHudAlpha by animateFloatAsState(
        targetValue = if (isScrubbing) 1.0f else 0.88f,
        animationSpec = tween(durationMillis = 100),
        label = "hudAlpha"
    )
    val notchPath = remember { Path() }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = 4.dp, bottom = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
                .clickable(onClick = onOpenParameterList)
                .padding(horizontal = 24.dp)
        ) {
            AnimatedContent(
                targetState = def.label,
                transitionSpec = {
                    val spec = if (isReducedMotion) {
                        snap<Float>()
                    } else {
                        tween<Float>(durationMillis = 140)
                    }
                    (fadeIn(spec) togetherWith fadeOut(spec)) using SizeTransform(clip = false)
                },
                label = "hudLabelCrossfade",
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .graphicsLayer { alpha = activeHudAlpha }
            ) { label ->
                Text(
                    text = label,
                    color = MaterialTheme.colorScheme.onSurface,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1
                )
            }

            Box(
                modifier = Modifier
                    .align(Alignment.Center)
                    .graphicsLayer { alpha = activeHudAlpha }
            ) {
                HudValueText(def = def, displayValueState = displayValueState, liveParams = liveParams)
            }
        }

        val primaryColor = MaterialTheme.colorScheme.primary
        val onSurfaceColor = MaterialTheme.colorScheme.onSurface
        val outlineColor = MaterialTheme.colorScheme.outline

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp)
                .height(18.dp)
                .graphicsLayer { alpha = activeHudAlpha }
                .drawBehind {
                    val span = (def.max - def.min).coerceAtLeast(1e-4f)
                    val rawFrac = ((rawValueState.floatValue - def.min) / span).coerceIn(0f, 1f)
                    val defaultFrac = ((def.default - def.min) / span).coerceIn(0f, 1f)
                    val fillX = size.width * rawFrac
                    val defaultX = size.width * defaultFrac

                    val triHalfW = 3.2.dp.toPx()
                    val triH = 3.8.dp.toPx()
                    notchPath.reset()
                    notchPath.moveTo(defaultX - triHalfW, 0f)
                    notchPath.lineTo(defaultX + triHalfW, 0f)
                    notchPath.lineTo(defaultX, triH)
                    notchPath.close()
                    drawPath(path = notchPath, color = onSurfaceColor.copy(alpha = 0.8f))

                    val tickCount = 41
                    val tickTopY = 5.5.dp.toPx()
                    val tickBottomY = size.height - 2.dp.toPx()
                    val tickCenterY = (tickTopY + tickBottomY) * 0.5f
                    val idleHalfH = 3.0.dp.toPx()
                    val activeHalfH = 4.2.dp.toPx()
                    val tickWidth = 1.4.dp.toPx()

                    for (i in 0 until tickCount) {
                        val tFrac = i.toFloat() / (tickCount - 1)
                        val x = (tFrac * (size.width - tickWidth)).coerceIn(0f, size.width - tickWidth)
                        val isFilled = tFrac <= rawFrac + 0.005f
                        val halfH = if (isFilled) activeHalfH else idleHalfH
                        drawRect(
                            color = if (isFilled) primaryColor else outlineColor,
                            topLeft = Offset(x, tickCenterY - halfH),
                            size = Size(tickWidth, halfH * 2f)
                        )
                    }

                    val ribbonH = 2.dp.toPx()
                    if (fillX > 0f) {
                        drawRect(
                            color = primaryColor.copy(alpha = 0.85f),
                            topLeft = Offset(0f, tickCenterY - ribbonH * 0.5f),
                            size = Size(fillX, ribbonH)
                        )
                    }

                    val cursorW = 2.4.dp.toPx()
                    val cursorH = 11.dp.toPx()
                    val cursorX = (fillX - cursorW * 0.5f).coerceIn(0f, size.width - cursorW)
                    drawRoundRect(
                        color = onSurfaceColor,
                        topLeft = Offset(cursorX, tickCenterY - cursorH * 0.5f),
                        size = Size(cursorW, cursorH),
                        cornerRadius = CornerRadius(cursorW * 0.5f, cursorW * 0.5f)
                    )
                }
        )
    }
}

@Composable
internal fun LiveTraceHslSwatchDot(
    liveParams: Map<String, FloatState>,
    size: Dp = 10.dp
) {
    Box(
        modifier = Modifier
            .size(size)
            .clip(CircleShape)
            .drawBehind {
                val hState = liveParams["hue"]
                val sState = liveParams["saturation"]
                val lState = liveParams["lightness"]
                val h = if (hState != null) hState.floatValue else TraceColorMath.DEFAULT_HUE
                val s = if (sState != null) sState.floatValue else TraceColorMath.DEFAULT_SATURATION
                val l = if (lState != null) lState.floatValue else TraceColorMath.DEFAULT_LIGHTNESS
                drawRect(Color(TraceColorMath.hslToArgb(h, s, l)))
            }
            .border(1.dp, Color(0x66FFFFFF), CircleShape)
    )
}

@Composable
internal fun TraceHslSwatchDot(
    argb: Int,
    size: Dp = 10.dp
) {
    Box(
        modifier = Modifier
            .size(size)
            .clip(CircleShape)
            .background(Color(argb))
            .border(1.dp, Color(0x66FFFFFF), CircleShape)
    )
}

@Composable
internal fun ParameterValueReadout(
    def: FilterControlDef,
    value: Float,
    currentValues: Map<String, Float>,
    color: Color,
    fontSize: TextUnit,
    fontWeight: FontWeight
) {
    val formattedValue = def.displayFormat(value)
    if (TraceColorMath.isHslControl(def.id)) {
        val hue = currentValues["hue"] ?: TraceColorMath.DEFAULT_HUE
        val sat = currentValues["saturation"] ?: TraceColorMath.DEFAULT_SATURATION
        val light = currentValues["lightness"] ?: TraceColorMath.DEFAULT_LIGHTNESS
        val swatchArgb = TraceColorMath.hslToArgb(hue, sat, light)
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            TraceHslSwatchDot(argb = swatchArgb)
            Text(
                text = formattedValue,
                color = color,
                fontSize = fontSize,
                fontWeight = fontWeight,
                maxLines = 1,
                softWrap = false,
                style = TextStyle(fontFeatureSettings = "tnum")
            )
        }
    } else {
        Text(
            text = formattedValue,
            color = color,
            fontSize = fontSize,
            fontWeight = fontWeight,
            maxLines = 1,
            softWrap = false,
            style = TextStyle(fontFeatureSettings = "tnum")
        )
    }
}

@Composable
internal fun HudValueText(
    def: FilterControlDef,
    displayValueState: FloatState,
    liveParams: Map<String, FloatState>
) {
    val displayVal = displayValueState.floatValue
    val formattedValue = def.displayFormat(displayVal)
    if (BuildConfig.DEBUG) {
        SideEffect {
            DebugTelemetry.onHudComposition(formattedValue)
        }
    }
    if (TraceColorMath.isHslControl(def.id)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            LiveTraceHslSwatchDot(liveParams = liveParams)
            Text(
                text = formattedValue,
                color = MaterialTheme.colorScheme.onSurface,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                softWrap = false,
                style = TextStyle(fontFeatureSettings = "tnum")
            )
        }
    } else {
        Text(
            text = formattedValue,
            color = MaterialTheme.colorScheme.onSurface,
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            softWrap = false,
            style = TextStyle(fontFeatureSettings = "tnum")
        )
    }
}

@Composable
internal fun FloatingParameterMenu(
    visibleState: State<Boolean>,
    controls: List<FilterControlDef>,
    highlightedIndexState: IntState,
    liveMenuPosition: FloatState,
    currentValues: Map<String, Float>,
    isReducedMotion: Boolean,
    modifier: Modifier = Modifier
) {
    val scrimAlpha = remember { Animatable(0f) }
    val menuAlpha = remember { Animatable(0f) }
    val menuScale = remember { Animatable(if (isReducedMotion) 1f else 0.985f) }
    val rowHeight = TwoAxisConstants.MENU_STEP_HEIGHT_DP.dp
    val density = LocalDensity.current
    val rowHeightPx = with(density) { rowHeight.toPx() }
    val listCenterIndex = ((controls.size - 1).coerceAtLeast(0)) / 2f

    LaunchedEffect(isReducedMotion) {
        snapshotFlow { visibleState.value }
            .collectLatest { visible ->
                if (visible) {
                    if (isReducedMotion) {
                        scrimAlpha.snapTo(1f)
                        menuAlpha.snapTo(1f)
                        menuScale.snapTo(1f)
                    } else {
                        if (menuAlpha.value == 0f) {
                            menuScale.snapTo(0.985f)
                        }
                        val enterEasing = CubicBezierEasing(0.2f, 0.0f, 0.0f, 1.0f)
                        val scrimEnterMs = (TwoAxisConstants.MENU_ENTER_DURATION_MS * (1f - scrimAlpha.value))
                            .toInt().coerceIn(50, TwoAxisConstants.MENU_ENTER_DURATION_MS)
                        val contentEnterMs = (TwoAxisConstants.MENU_ENTER_DURATION_MS * (1f - menuAlpha.value))
                            .toInt().coerceIn(50, TwoAxisConstants.MENU_ENTER_DURATION_MS)
                        coroutineScope {
                            launch {
                                scrimAlpha.animateTo(
                                    targetValue = 1f,
                                    animationSpec = tween(durationMillis = scrimEnterMs, easing = enterEasing)
                                )
                            }
                            launch {
                                menuAlpha.animateTo(
                                    targetValue = 1f,
                                    animationSpec = tween(durationMillis = contentEnterMs, easing = enterEasing)
                                )
                            }
                            launch {
                                menuScale.animateTo(
                                    targetValue = 1f,
                                    animationSpec = tween(durationMillis = contentEnterMs, easing = enterEasing)
                                )
                            }
                        }
                    }
                } else {
                    if (scrimAlpha.value == 0f && menuAlpha.value == 0f) return@collectLatest
                    if (isReducedMotion) {
                        scrimAlpha.snapTo(0f)
                        menuAlpha.snapTo(0f)
                        menuScale.snapTo(1f)
                        if (BuildConfig.DEBUG) DebugTelemetry.onVerticalMenuExitEnd()
                    } else {
                        val smoothExitEasing = CubicBezierEasing(0.4f, 0.0f, 0.2f, 1.0f)
                        val contentExitMs = (TwoAxisConstants.MENU_CONTENT_EXIT_DURATION_MS * menuAlpha.value)
                            .toInt().coerceAtLeast(80)
                        val scrimExitMs = (TwoAxisConstants.MENU_SCRIM_EXIT_DURATION_MS * scrimAlpha.value)
                            .toInt().coerceAtLeast(100)
                        coroutineScope {
                            launch {
                                scrimAlpha.animateTo(
                                    targetValue = 0f,
                                    animationSpec = tween(durationMillis = scrimExitMs, easing = smoothExitEasing)
                                )
                            }
                            launch {
                                menuAlpha.animateTo(
                                    targetValue = 0f,
                                    animationSpec = tween(durationMillis = contentExitMs, easing = smoothExitEasing)
                                )
                            }
                            launch {
                                menuScale.animateTo(
                                    targetValue = 0.99f,
                                    animationSpec = tween(durationMillis = contentExitMs, easing = smoothExitEasing)
                                )
                            }
                        }
                        if (BuildConfig.DEBUG) DebugTelemetry.onVerticalMenuExitEnd()
                    }
                }
            }
    }

    val scrimColor = MaterialTheme.colorScheme.background
    Box(
        modifier = modifier
            .clipToBounds()
            .drawBehind {
                val a = scrimAlpha.value
                if (a > 0.001f) {
                    drawRect(color = scrimColor.copy(alpha = 0.62f * a))
                }
            },
        contentAlignment = Alignment.Center
    ) {
        ParameterMenuRowsColumn(
            controls = controls,
            currentValues = currentValues,
            rowHeight = rowHeight,
            labelColor = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.82f),
            valueColor = MaterialTheme.colorScheme.onBackground,
            labelWeight = FontWeight.Medium,
            valueWeight = FontWeight.Normal,
            modifier = Modifier
                .align(Alignment.Center)
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .graphicsLayer {
                    alpha = menuAlpha.value
                    val visualIdx = if (isReducedMotion) {
                        highlightedIndexState.intValue.toFloat()
                    } else {
                        liveMenuPosition.floatValue
                    }
                    translationY = (listCenterIndex - visualIdx) * rowHeightPx
                    scaleX = menuScale.value
                    scaleY = menuScale.value
                }
                .drawWithContent {
                    if (menuAlpha.value > 0.001f) {
                        drawContent()
                    }
                }
        )

        StationaryHighlightPill(
            controls = controls,
            highlightedIndexState = highlightedIndexState,
            currentValues = currentValues,
            rowHeight = rowHeight,
            menuAlpha = menuAlpha,
            menuScale = menuScale,
            isReducedMotion = isReducedMotion,
            modifier = Modifier
                .align(Alignment.Center)
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
        )
    }
}

@Composable
private fun StationaryHighlightPill(
    controls: List<FilterControlDef>,
    highlightedIndexState: IntState,
    currentValues: Map<String, Float>,
    rowHeight: Dp,
    menuAlpha: Animatable<Float, *>,
    menuScale: Animatable<Float, *>,
    isReducedMotion: Boolean,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .height(rowHeight)
            .graphicsLayer {
                alpha = menuAlpha.value
                scaleX = menuScale.value
                scaleY = menuScale.value
            }
            .drawWithContent {
                if (menuAlpha.value > 0.001f) {
                    drawContent()
                }
            }
            .clip(RoundedCornerShape(10.dp))
            .background(MaterialTheme.colorScheme.primary),
        contentAlignment = Alignment.Center
    ) {
        val highlightedDef = controls.getOrNull(highlightedIndexState.intValue)
        if (highlightedDef != null) {
            AnimatedContent(
                targetState = highlightedDef,
                transitionSpec = {
                    val spec = if (isReducedMotion) {
                        snap<Float>()
                    } else {
                        tween<Float>(durationMillis = TwoAxisConstants.MENU_HIGHLIGHT_FADE_MS)
                    }
                    (fadeIn(spec) togetherWith fadeOut(spec)) using SizeTransform(clip = false)
                },
                label = "pillHighlightCrossfade"
            ) { def ->
                val valForDef = currentValues[def.id] ?: def.default
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(rowHeight)
                        .padding(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = def.label,
                        color = MaterialTheme.colorScheme.onPrimary,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1
                    )
                    ParameterValueReadout(
                        def = def,
                        value = valForDef,
                        currentValues = currentValues,
                        color = MaterialTheme.colorScheme.onPrimary,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    }
}

@Composable
private fun ParameterMenuRowsColumn(
    controls: List<FilterControlDef>,
    currentValues: Map<String, Float>,
    rowHeight: Dp,
    labelColor: Color,
    valueColor: Color,
    labelWeight: FontWeight,
    valueWeight: FontWeight,
    modifier: Modifier = Modifier
) {
    Column(modifier = modifier) {
        controls.forEach { def ->
            val valForDef = currentValues[def.id] ?: def.default
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(rowHeight)
                    .padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = def.label,
                    color = labelColor,
                    fontSize = 15.sp,
                    fontWeight = labelWeight,
                    maxLines = 1
                )
                ParameterValueReadout(
                    def = def,
                    value = valForDef,
                    currentValues = currentValues,
                    color = valueColor,
                    fontSize = 15.sp,
                    fontWeight = valueWeight
                )
            }
        }
    }
}

internal class PreviewViewportHolder {
    var viewport: PreviewViewport = PreviewViewport()
        private set

    fun update(stageWidth: Float, stageHeight: Float, baseWidth: Float, baseHeight: Float) {
        if (viewport.stageWidth != stageWidth ||
            viewport.stageHeight != stageHeight ||
            viewport.baseWidth != baseWidth ||
            viewport.baseHeight != baseHeight
        ) {
            viewport = PreviewViewport(stageWidth, stageHeight, baseWidth, baseHeight)
        }
    }
}

internal class SettleJobHolder {
    var job: Job? = null
}

internal data class TransformDelta(
    val zoom: Float,
    val pan: Offset,
    val prevCentroid: Offset,
    val latestUptimeMs: Long,
    val hasChanges: Boolean
)

internal fun computeContinuingTransformStep(event: PointerEvent): TransformDelta {
    val changes = event.changes
    var count = 0
    var prevSumX = 0f
    var prevSumY = 0f
    var currSumX = 0f
    var currSumY = 0f
    var maxUptime = 0L

    for (i in changes.indices) {
        val c = changes[i]
        if (c.pressed && c.previousPressed) {
            count++
            prevSumX += c.previousPosition.x
            prevSumY += c.previousPosition.y
            currSumX += c.position.x
            currSumY += c.position.y
            if (c.uptimeMillis > maxUptime) maxUptime = c.uptimeMillis
        }
    }

    if (count == 0) {
        return TransformDelta(1f, Offset.Zero, Offset.Zero, 0L, hasChanges = false)
    }

    val prevCx = prevSumX / count
    val prevCy = prevSumY / count
    val currCx = currSumX / count
    val currCy = currSumY / count
    val pan = Offset(currCx - prevCx, currCy - prevCy)

    if (count == 1) {
        return TransformDelta(1f, pan, Offset(prevCx, prevCy), maxUptime, hasChanges = true)
    }

    var prevDistSum = 0f
    var currDistSum = 0f
    for (i in changes.indices) {
        val c = changes[i]
        if (c.pressed && c.previousPressed) {
            prevDistSum += hypot(c.previousPosition.x - prevCx, c.previousPosition.y - prevCy)
            currDistSum += hypot(c.position.x - currCx, c.position.y - currCy)
        }
    }
    val prevAvgDist = prevDistSum / count
    val currAvgDist = currDistSum / count
    val zoom = if (prevAvgDist > 1e-3f) currAvgDist / prevAvgDist else 1f

    return TransformDelta(zoom, pan, Offset(prevCx, prevCy), maxUptime, hasChanges = true)
}

internal fun launchPreviewSpringTo(
    scope: CoroutineScope,
    settleJobHolder: SettleJobHolder,
    targetScale: Float,
    targetOffset: Offset,
    isReducedMotion: Boolean,
    scaleState: MutableFloatState,
    offsetState: MutableState<Offset>,
    telemetryReason: String
) {
    settleJobHolder.job?.cancel()
    if (isReducedMotion) {
        scaleState.floatValue = targetScale
        offsetState.value = targetOffset
        if (BuildConfig.DEBUG) {
            DebugTelemetry.onPreviewNavEnd(telemetryReason, targetScale, targetOffset.x, targetOffset.y)
        }
        return
    }
    settleJobHolder.job = scope.launch {
        val startScale = scaleState.floatValue
        val startOffset = offsetState.value
        val scaleSpec = spring<Float>(
            dampingRatio = TwoAxisConstants.PREVIEW_SPRING_DAMPING_RATIO,
            stiffness = TwoAxisConstants.PREVIEW_SPRING_STIFFNESS
        )
        val offsetSpec = spring<Offset>(
            dampingRatio = TwoAxisConstants.PREVIEW_SPRING_DAMPING_RATIO,
            stiffness = TwoAxisConstants.PREVIEW_SPRING_STIFFNESS
        )
        coroutineScope {
            if (abs(startScale - targetScale) > 0.0005f) {
                launch {
                    AnimationState(initialValue = startScale).animateTo(
                        targetValue = targetScale,
                        animationSpec = scaleSpec
                    ) {
                        scaleState.floatValue = value
                    }
                }
            } else {
                scaleState.floatValue = targetScale
            }
            if ((startOffset - targetOffset).getDistance() > 0.5f) {
                launch {
                    AnimationState(
                        typeConverter = Offset.VectorConverter,
                        initialValue = startOffset
                    ).animateTo(
                        targetValue = targetOffset,
                        animationSpec = offsetSpec
                    ) {
                        offsetState.value = value
                    }
                }
            } else {
                offsetState.value = targetOffset
            }
        }
        if (BuildConfig.DEBUG) {
            DebugTelemetry.onPreviewNavEnd(
                telemetryReason,
                scaleState.floatValue,
                offsetState.value.x,
                offsetState.value.y
            )
        }
    }
}

internal fun launchPreviewReleaseSettle(
    scope: CoroutineScope,
    settleJobHolder: SettleJobHolder,
    releaseVelocity: Offset,
    viewport: PreviewViewport,
    isReducedMotion: Boolean,
    scaleState: MutableFloatState,
    offsetState: MutableState<Offset>
) {
    val current = PreviewTransformState(scaleState.floatValue, offsetState.value)
    val settled = FilterPreviewTransform.clampSettledState(current, viewport)
    val minScale = LayerTransformRouter.ScaleLimits.MIN_FILTER_PREVIEW_SCALE
    val needsScaleReset = abs(current.scale - settled.scale) > 0.001f ||
        (settled.scale <= minScale + 0.002f && (current.scale != minScale || current.offset != Offset.Zero))
    val needsOffsetClamp = (current.offset - settled.offset).getDistance() > 0.5f

    if (needsScaleReset || needsOffsetClamp || isReducedMotion) {
        launchPreviewSpringTo(
            scope = scope,
            settleJobHolder = settleJobHolder,
            targetScale = settled.scale,
            targetOffset = settled.offset,
            isReducedMotion = isReducedMotion,
            scaleState = scaleState,
            offsetState = offsetState,
            telemetryReason = "spring_settle"
        )
        return
    }

    val speed = releaseVelocity.getDistance()
    if (speed >= TwoAxisConstants.PREVIEW_MIN_FLING_VEL_PX_S && settled.scale > minScale + 0.01f) {
        settleJobHolder.job?.cancel()
        settleJobHolder.job = scope.launch {
            val maxOff = FilterPreviewTransform.computeMaxOffset(settled.scale, viewport)
            AnimationState(
                typeConverter = Offset.VectorConverter,
                initialValue = settled.offset,
                initialVelocity = releaseVelocity
            ).animateDecay(
                animationSpec = exponentialDecay(
                    frictionMultiplier = TwoAxisConstants.PREVIEW_FLING_FRICTION
                )
            ) {
                val clamped = Offset(
                    x = value.x.coerceIn(-maxOff.x, maxOff.x),
                    y = value.y.coerceIn(-maxOff.y, maxOff.y)
                )
                offsetState.value = clamped
                val atEdgeX = clamped.x != value.x || maxOff.x <= 0f
                val atEdgeY = clamped.y != value.y || maxOff.y <= 0f
                if (atEdgeX && atEdgeY) {
                    cancelAnimation()
                }
            }
            if (BuildConfig.DEBUG) {
                DebugTelemetry.onPreviewNavEnd(
                    "fling_decay",
                    scaleState.floatValue,
                    offsetState.value.x,
                    offsetState.value.y
                )
            }
        }
    } else if (BuildConfig.DEBUG) {
        DebugTelemetry.onPreviewNavEnd("settled_idle", settled.scale, settled.offset.x, settled.offset.y)
    }
}
