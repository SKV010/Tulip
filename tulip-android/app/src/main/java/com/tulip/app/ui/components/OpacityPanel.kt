package com.tulip.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tulip.app.util.StrobeUtils
import kotlin.math.roundToInt

@Composable
fun OpacityPanel(
    imageOpacity: Float,
    onImageOpacityChange: (Float) -> Unit,
    isImageVisible: Boolean,
    onToggleImageVisibility: () -> Unit,
    gridOpacity: Float,
    onGridOpacityChange: (Float) -> Unit,
    isGridVisible: Boolean,
    onToggleGridVisibility: () -> Unit,
    isStrobeActive: Boolean = false,
    strobeSpeed: Float = 25f,
    onToggleStrobe: () -> Unit = {},
    onStrobeSpeedChange: (Float) -> Unit = {},
    onActiveDragChanged: (label: String?) -> Unit = {},
    modifier: Modifier = Modifier
) {
    var activeDragId by remember { mutableStateOf<String?>(null) }
    val siblingAlpha = rememberIsolationAlpha(
        visible = activeDragId == null,
        label = "OpacityPanelSiblingAlpha"
    )
    val imageRowAlpha = if (activeDragId == null || activeDragId == "image") 1f else siblingAlpha
    val gridRowAlpha = if (activeDragId == null || activeDragId == "grid") 1f else siblingAlpha
    val strobeRowAlpha = if (activeDragId == null || activeDragId == "strobe") 1f else siblingAlpha

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(MaterialTheme.colorScheme.background)
            .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(14.dp))
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        // Row 1: IMAGE Opacity Slider + Percentage + Visibility Switch
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .alpha(imageRowAlpha),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                imageVector = TulipIcons.Image,
                contentDescription = "Image Opacity",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .size(16.dp)
                    .alpha(siblingAlpha)
            )
            Text(
                text = "Image",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier
                    .width(42.dp)
                    .alpha(siblingAlpha)
            )
            TulipSlider(
                value = imageOpacity,
                onValueChange = onImageOpacityChange,
                valueRange = 0.05f..1.0f,
                defaultValue = 0.8f,
                onDragStateChanged = { dragging ->
                    activeDragId = if (dragging) "image" else null
                    onActiveDragChanged(if (dragging) "Image" else null)
                },
                modifier = Modifier.weight(1f)
            )
            Text(
                text = "${(imageOpacity * 100).roundToInt()}%",
                color = MaterialTheme.colorScheme.onSurface,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.End,
                modifier = Modifier
                    .width(34.dp)
                    .alpha(siblingAlpha)
            )

            Spacer(modifier = Modifier.width(2.dp))

            // Visibility Toggle Pill
            Box(
                modifier = Modifier
                    .alpha(siblingAlpha)
                    .size(width = 36.dp, height = 20.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(
                        if (isImageVisible) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.outline
                    )
                    .clickable(enabled = activeDragId == null, onClick = onToggleImageVisibility)
                    .padding(3.dp),
                contentAlignment = if (isImageVisible) Alignment.CenterEnd else Alignment.CenterStart
            ) {
                Box(
                    modifier = Modifier
                        .size(14.dp)
                        .clip(CircleShape)
                        .background(
                            if (isImageVisible) MaterialTheme.colorScheme.onPrimary
                            else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                )
            }
        }

        // Row 2: GRID Opacity Slider + Percentage
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .alpha(gridRowAlpha),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                imageVector = TulipIcons.ToolGrid,
                contentDescription = "Grid Opacity",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .size(16.dp)
                    .alpha(siblingAlpha)
            )
            Text(
                text = "Grid",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier
                    .width(42.dp)
                    .alpha(siblingAlpha)
            )
            TulipSlider(
                value = gridOpacity,
                onValueChange = onGridOpacityChange,
                valueRange = 0.05f..1.0f,
                defaultValue = 0.4f,
                onDragStateChanged = { dragging ->
                    activeDragId = if (dragging) "grid" else null
                    onActiveDragChanged(if (dragging) "Grid" else null)
                },
                modifier = Modifier.weight(1f)
            )
            Text(
                text = "${(gridOpacity * 100).roundToInt()}%",
                color = MaterialTheme.colorScheme.onSurface,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.End,
                modifier = Modifier
                    .width(34.dp)
                    .alpha(siblingAlpha)
            )

            Spacer(modifier = Modifier.width(2.dp))

            // Grid Visibility Toggle Pill
            Box(
                modifier = Modifier
                    .alpha(siblingAlpha)
                    .size(width = 36.dp, height = 20.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(
                        if (isGridVisible) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.outline
                    )
                    .clickable(enabled = activeDragId == null, onClick = onToggleGridVisibility)
                    .padding(3.dp),
                contentAlignment = if (isGridVisible) Alignment.CenterEnd else Alignment.CenterStart
            ) {
                Box(
                    modifier = Modifier
                        .size(14.dp)
                        .clip(CircleShape)
                        .background(
                            if (isGridVisible) MaterialTheme.colorScheme.onPrimary
                            else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                )
            }
        }

        // Row 3: STROBE Speed Slider (1.0 s .. 5.0 s) + Duration + ON/OFF Switch
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .alpha(strobeRowAlpha),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            val strobePeriodSec = StrobeUtils.speedSliderToPeriodSeconds(strobeSpeed)
            Icon(
                imageVector = TulipIcons.ToolStrobe,
                contentDescription = "Strobe Speed",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .size(16.dp)
                    .alpha(siblingAlpha)
            )
            Text(
                text = "Strobe",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier
                    .width(42.dp)
                    .alpha(siblingAlpha)
            )
            TulipSlider(
                value = strobeSpeed,
                onValueChange = onStrobeSpeedChange,
                valueRange = 0f..100f,
                defaultValue = 25f,
                onDragStateChanged = { dragging ->
                    activeDragId = if (dragging) "strobe" else null
                    onActiveDragChanged(if (dragging) "Strobe" else null)
                },
                modifier = Modifier.weight(1f)
            )
            Text(
                text = String.format("%.1f s", strobePeriodSec),
                color = MaterialTheme.colorScheme.onSurface,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.End,
                modifier = Modifier
                    .width(34.dp)
                    .alpha(siblingAlpha)
            )

            Spacer(modifier = Modifier.width(2.dp))

            // Strobe ON/OFF Toggle Pill
            Box(
                modifier = Modifier
                    .alpha(siblingAlpha)
                    .size(width = 36.dp, height = 20.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(
                        if (isStrobeActive) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.outline
                    )
                    .clickable(enabled = activeDragId == null, onClick = onToggleStrobe)
                    .padding(3.dp),
                contentAlignment = if (isStrobeActive) Alignment.CenterEnd else Alignment.CenterStart
            ) {
                Box(
                    modifier = Modifier
                        .size(14.dp)
                        .clip(CircleShape)
                        .background(
                            if (isStrobeActive) MaterialTheme.colorScheme.onPrimary
                            else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                )
            }
        }
    }
}
