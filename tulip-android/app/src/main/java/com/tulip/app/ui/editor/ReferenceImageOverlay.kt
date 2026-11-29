package com.tulip.app.ui.editor

import android.graphics.Bitmap
import android.graphics.RectF
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import com.tulip.app.data.model.ActiveFilterState
import com.tulip.app.data.model.EditorActiveVisualMode
import com.tulip.app.data.model.EditorBreakdownState
import com.tulip.app.data.model.FilterRegistry
import com.tulip.app.data.model.NeuralLineArtState
import com.tulip.app.data.model.Transform2D
import com.tulip.app.data.model.VisualModeRouter
import com.tulip.app.util.Shaders
import com.tulip.app.util.StrobeUtils

@Composable
fun ReferenceImageOverlay(
    bitmap: Bitmap?,
    imageTransformProvider: () -> Transform2D,
    alphaProvider: () -> Float,
    breakdownState: EditorBreakdownState = EditorBreakdownState(),
    activeFilter: ActiveFilterState? = null,
    isFilterActive: Boolean = activeFilter != null,
    sketchGuideBitmap: Bitmap? = null,
    neuralLineArtState: NeuralLineArtState = NeuralLineArtState(),
    neuralContourBitmap: Bitmap? = null,
    modifier: Modifier = Modifier
) {
    if (bitmap == null) return

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .graphicsLayer {
                val t = imageTransformProvider()
                scaleX = t.scale
                scaleY = t.scale
                translationX = t.offset.x
                translationY = t.offset.y
                rotationZ = t.rotationDegrees
                alpha = alphaProvider()
            },
        contentAlignment = Alignment.Center
    ) {
        val containerW = constraints.maxWidth.toFloat()
        val containerH = constraints.maxHeight.toFloat()
        val availableW = containerW * 0.85f
        val availableH = containerH * 0.85f
        val scale = minOf(availableW / bitmap.width, availableH / bitmap.height)
        val drawW = bitmap.width * scale
        val drawH = bitmap.height * scale

        val density = LocalDensity.current
        val drawWDp = with(density) { drawW.toDp() }
        val drawHDp = with(density) { drawH.toDp() }

        val imageRect = remember(drawW, drawH) {
            RectF(0f, 0f, drawW, drawH)
        }

        val activeVisualMode = VisualModeRouter.resolveActiveVisualMode(
            isBreakdownActive = breakdownState.isBreakdownActive,
            isFilterActive = isFilterActive,
            activeFilter = activeFilter,
            isNeuralLineArtEnabled = neuralLineArtState.isEnabled
        )

        val activeRenderEffect = remember(
            activeVisualMode,
            breakdownState.config,
            breakdownState.activeStep,
            breakdownState.renderMode,
            breakdownState.smoothedBitmap,
            activeFilter,
            activeFilter?.filterId,
            activeFilter?.values,
            sketchGuideBitmap,
            neuralLineArtState,
            neuralLineArtState.isEnabled,
            neuralLineArtState.styleId,
            neuralLineArtState.values,
            neuralContourBitmap,
            drawW,
            drawH,
            imageRect
        ) {
            when (activeVisualMode) {
                EditorActiveVisualMode.BREAKDOWN -> {
                    Shaders.createBreakdownRenderEffect(
                        smoothedBitmap = breakdownState.smoothedBitmap,
                        config = breakdownState.config,
                        activeStep = breakdownState.activeStep,
                        mode = breakdownState.renderMode,
                        imageRect = imageRect,
                        alpha = 1.0f
                    )?.asComposeRenderEffect()
                }
                EditorActiveVisualMode.NEURAL_LINE_ART -> {
                    if (neuralContourBitmap != null &&
                        com.tulip.app.data.model.NeuralLineArtControls.isNeutral(neuralLineArtState.values)
                    ) {
                        null
                    } else {
                        Shaders.createNeuralLineArtRenderEffect(
                            width = drawW,
                            height = drawH,
                            contourBitmap = neuralContourBitmap,
                            state = neuralLineArtState
                        )?.asComposeRenderEffect()
                    }
                }
                EditorActiveVisualMode.FILTER -> {
                    val filter = activeFilter
                    if (filter != null && FilterRegistry.getDescriptor(filter.filterId) != null) {
                        Shaders.createFilterRenderEffect(
                            filterId = filter.filterId,
                            width = drawW,
                            height = drawH,
                            guideBitmap = sketchGuideBitmap,
                            values = filter.values
                        )?.asComposeRenderEffect()
                    } else {
                        null
                    }
                }
                EditorActiveVisualMode.ORIGINAL -> null
            }
        }

        val isNeuralNeutralPassthrough = activeVisualMode == EditorActiveVisualMode.NEURAL_LINE_ART &&
            neuralContourBitmap != null &&
            com.tulip.app.data.model.NeuralLineArtControls.isNeutral(neuralLineArtState.values)
        val displayBitmap = remember(bitmap, neuralContourBitmap, isNeuralNeutralPassthrough) {
            if (isNeuralNeutralPassthrough) neuralContourBitmap!!.asImageBitmap() else bitmap.asImageBitmap()
        }
        val neutralAlphaKnockoutFilter = remember {
            androidx.compose.ui.graphics.ColorFilter.colorMatrix(
                androidx.compose.ui.graphics.ColorMatrix(
                    floatArrayOf(
                        0f, 0f, 0f, 0f, 0f,
                        0f, 0f, 0f, 0f, 0f,
                        0f, 0f, 0f, 0f, 0f,
                        1f, 0f, 0f, 0f, 0f
                    )
                )
            )
        }

        Box(
            modifier = Modifier
                .size(drawWDp, drawHDp)
                .graphicsLayer {
                    renderEffect = activeRenderEffect
                    if (activeRenderEffect != null) {
                        compositingStrategy = CompositingStrategy.Offscreen
                    }
                },
            contentAlignment = Alignment.Center
        ) {
            Image(
                bitmap = displayBitmap,
                contentDescription = "Reference Image Overlay",
                colorFilter = if (isNeuralNeutralPassthrough) neutralAlphaKnockoutFilter else null,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.FillBounds
            )
        }
    }
}
