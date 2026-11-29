package com.tulip.app.ui.breakdown

import android.graphics.Bitmap
import android.graphics.RectF
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import com.tulip.app.ui.components.TulipFloatingValuePill
import com.tulip.app.ui.components.TulipSlider
import com.tulip.app.ui.components.rememberIsolationAlpha
import java.util.Locale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tulip.app.data.model.BreakdownConfig
import com.tulip.app.util.Shaders

@Composable
fun BreakdownScreen(
    viewModel: BreakdownViewModel,
    referenceBitmap: Bitmap?,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val uiState by viewModel.uiState.collectAsState()
    val stagedConfig = uiState.stagedConfig

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        Column(
            modifier = Modifier.fillMaxSize()
        ) {
            var activeDragId by remember { mutableStateOf<String?>(null) }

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
                        text = "Breakdown",
                        color = MaterialTheme.colorScheme.onSurface,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.SemiBold
                    )

                    Spacer(modifier = Modifier.weight(1f))

                    Spacer(modifier = Modifier.width(48.dp))
                }
            }

            // --- Main Preview Area ---
            BoxWithConstraints(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentAlignment = Alignment.Center
            ) {
                if (referenceBitmap != null) {
                    val containerW = constraints.maxWidth.toFloat()
                    val containerH = constraints.maxHeight.toFloat()
                    val availableW = containerW * 0.85f
                    val availableH = containerH * 0.85f
                    val scale = minOf(availableW / referenceBitmap.width, availableH / referenceBitmap.height)
                    val drawW = referenceBitmap.width * scale
                    val drawH = referenceBitmap.height * scale

                    val density = LocalDensity.current
                    val drawWDp = with(density) { drawW.toDp() }
                    val drawHDp = with(density) { drawH.toDp() }

                    val imageRect = remember(drawW, drawH) {
                        RectF(0f, 0f, drawW, drawH)
                    }

                    val previewRenderEffect = remember(uiState.smoothedBitmap, stagedConfig, imageRect) {
                        Shaders.createBreakdownPreviewRenderEffect(
                            smoothedBitmap = uiState.smoothedBitmap,
                            config = stagedConfig,
                            imageRect = imageRect
                        )?.asComposeRenderEffect()
                    }

                    Box(
                        modifier = Modifier
                            .size(drawWDp, drawHDp)
                            .graphicsLayer {
                                renderEffect = previewRenderEffect
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Image(
                            bitmap = referenceBitmap.asImageBitmap(),
                            contentDescription = "Breakdown Preview",
                            contentScale = ContentScale.FillBounds,
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                } else {
                    Text(
                        text = "No reference image loaded",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 14.sp
                    )
                }

                // Text-free progress indicator during first background smoothing calculation
                if (uiState.isComputingSmoothing) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(36.dp),
                        color = MaterialTheme.colorScheme.primary,
                        strokeWidth = 3.dp
                    )
                }

                // Floating value pill while dragging Exposure or Smoothness
                val pillLabel = when (activeDragId) {
                    "exposure" -> "Exposure"
                    "smoothness" -> "Smoothness"
                    else -> ""
                }
                val pillValue = when (activeDragId) {
                    "exposure" -> String.format(Locale.US, "%+.2f", stagedConfig.exposure)
                    "smoothness" -> "${(stagedConfig.smoothness * 100f).toInt()}%"
                    else -> ""
                }
                TulipFloatingValuePill(
                    label = pillLabel,
                    valueText = pillValue,
                    visible = activeDragId != null,
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(top = 12.dp)
                )
            }

            // --- Bottom Control Tray ---
            Surface(
                color = MaterialTheme.colorScheme.surface,
                modifier = Modifier.fillMaxWidth()
            ) {
                val siblingAlpha = rememberIsolationAlpha(
                    visible = activeDragId == null,
                    label = "BreakdownSiblingAlpha"
                )
                val exposureRowAlpha = if (activeDragId == null || activeDragId == "exposure") 1f else siblingAlpha
                val smoothnessRowAlpha = if (activeDragId == null || activeDragId == "smoothness") 1f else siblingAlpha
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .padding(horizontal = 20.dp, vertical = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                // Row 1: Cut Out Switch
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .alpha(siblingAlpha),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Cut-Out",
                        color = MaterialTheme.colorScheme.onSurface,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.weight(1f)
                    )

                    Box(
                        modifier = Modifier
                            .size(width = 38.dp, height = 22.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(if (stagedConfig.cutOut) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant)
                            .clickable(enabled = activeDragId == null) { viewModel.setCutOut(!stagedConfig.cutOut) }
                            .padding(3.dp),
                        contentAlignment = if (stagedConfig.cutOut) Alignment.CenterEnd else Alignment.CenterStart
                    ) {
                        Box(
                            modifier = Modifier
                                .size(16.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.onPrimary)
                        )
                    }
                }

                // Row 2: Steps Stepper
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .alpha(siblingAlpha),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Steps",
                        color = MaterialTheme.colorScheme.onSurface,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.weight(1f)
                    )

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        // Current Steps Value
                        Text(
                            text = stagedConfig.steps.toString(),
                            color = MaterialTheme.colorScheme.onSurface,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.width(24.dp)
                        )

                        // Decrement Button (-)
                        Box(
                            modifier = Modifier
                                .size(32.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(MaterialTheme.colorScheme.surfaceVariant)
                                .clickable(enabled = activeDragId == null) { viewModel.decrementSteps() },
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "−",
                                color = MaterialTheme.colorScheme.onSurface,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }

                        // Increment Button (+)
                        Box(
                            modifier = Modifier
                                .size(32.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(MaterialTheme.colorScheme.surfaceVariant)
                                .clickable(enabled = activeDragId == null) { viewModel.incrementSteps() },
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "+",
                                color = MaterialTheme.colorScheme.onSurface,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }

                // Row 3: Exposure Slider (-1.0 EV to +1.0 EV, bipolar)
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .alpha(exposureRowAlpha),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .alpha(siblingAlpha),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Exposure",
                            color = MaterialTheme.colorScheme.onSurface,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium
                        )
                        Text(
                            text = String.format(Locale.US, "%+.2f", stagedConfig.exposure),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }

                    TulipSlider(
                        value = stagedConfig.exposure,
                        onValueChange = { viewModel.setExposure(it) },
                        valueRange = -1.0f..1.0f,
                        defaultValue = 0f,
                        bipolar = true,
                        onDragStateChanged = { dragging ->
                            activeDragId = if (dragging) "exposure" else null
                        },
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                // Row 4: Smoothness Slider (0% to 100%)
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .alpha(smoothnessRowAlpha),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .alpha(siblingAlpha),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Smoothness",
                            color = MaterialTheme.colorScheme.onSurface,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium
                        )
                        Text(
                            text = "${(stagedConfig.smoothness * 100f).toInt()}%",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }

                    TulipSlider(
                        value = stagedConfig.smoothness,
                        onValueChange = { viewModel.setSmoothness(it) },
                        valueRange = 0.0f..1.0f,
                        defaultValue = 0.5f,
                        onDragStateChanged = { dragging ->
                            activeDragId = if (dragging) "smoothness" else null
                        },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }
        }
    }
}
