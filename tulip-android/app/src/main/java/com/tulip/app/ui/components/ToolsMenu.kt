package com.tulip.app.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tulip.app.data.model.GridConfig
import com.tulip.app.data.model.RecordingFormat
import com.tulip.app.data.model.RecordingQuality
import com.tulip.app.data.model.TimelapseInterval

enum class ToolSubMenu(val label: String, val icon: ImageVector) {
    CAMERA("Camera", TulipIcons.ToolCamera),
    GRID("Grid", TulipIcons.ToolGrid),
    FLASHLIGHT("Flashlight", TulipIcons.ToolFlashlight),
    FILTERS("Filters", TulipIcons.ToolFilters),
    BREAKDOWN("Breakdown", TulipIcons.ToolBreakdown),
    NEURAL_LINE_ART("Neural Line Art", TulipIcons.ToolNeuralLineArt),
    RECORD("Record", TulipIcons.ToolRecord)
}

@Composable
fun ToolsMenuFlyout(
    activeSubMenu: ToolSubMenu?,
    onSelectSubMenu: (ToolSubMenu?) -> Unit,
    isCameraPaused: Boolean,
    onRefocusCamera: () -> Unit,
    onTogglePauseCamera: () -> Unit,
    gridConfig: GridConfig,
    onToggleGrid: () -> Unit,
    onCycleGridColor: () -> Unit,
    onOpenGridSettings: () -> Unit = {},
    isFlashlightOn: Boolean,
    onToggleFlashlight: () -> Unit,
    onOpenFilterSettings: () -> Unit = {},
    isBreakdownActive: Boolean = false,
    onOpenBreakdownSetup: () -> Unit = {},
    onToggleBreakdown: () -> Unit = {},
    onOpenBreakdownColorDrawer: () -> Unit = {},
    isNeuralLineArtActive: Boolean = false,
    onOpenNeuralLineArtSettings: () -> Unit = {},
    onToggleNeuralLineArt: () -> Unit = {},
    isRecording: Boolean = false,
    recordingFormat: RecordingFormat = RecordingFormat.NormalVideo,
    onRecordingFormatSelected: (RecordingFormat) -> Unit = {},
    timelapseInterval: TimelapseInterval = TimelapseInterval.DEFAULT,
    onTimelapseIntervalSelected: (TimelapseInterval) -> Unit = {},
    timelapseOutputSize: String = "1080 x 1440",
    recordingQuality: RecordingQuality = RecordingQuality.DEFAULT,
    onRecordingQualitySelected: (RecordingQuality) -> Unit = {},
    onToggleRecording: () -> Unit = {},
    hasExportableRecording: Boolean = false,
    onExportRecording: () -> Unit = {},
    includeLayoutControls: Boolean = false,
    canUndo: Boolean = false,
    canRedo: Boolean = false,
    onUndo: () -> Unit = {},
    onRedo: () -> Unit = {},
    onOpenMovePanel: () -> Unit = {},
    onOpenOpacityPanel: () -> Unit = {},
    onHideUi: () -> Unit = {},
    onComingSoon: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .width(220.dp)
            .shadow(elevation = 16.dp, shape = RoundedCornerShape(12.dp))
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surface)
            .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(12.dp))
            .padding(6.dp)
    ) {
        AnimatedContent(
            targetState = activeSubMenu,
            transitionSpec = {
                val forward = targetState != null
                (slideInHorizontally(tween(160)) { if (forward) it / 4 else -it / 4 } + fadeIn(tween(160)))
                    .togetherWith(
                        slideOutHorizontally(tween(120)) { if (forward) -it / 4 else it / 4 } + fadeOut(tween(120))
                    )
            },
            label = "ToolsSubMenuTransition"
        ) { currentSubMenu ->
        if (currentSubMenu == null) {
            // Main TOOLS List
            Column {
                if (includeLayoutControls) {
                    MenuItemRow(
                        title = "Undo",
                        leadingIcon = TulipIcons.Undo,
                        enabled = canUndo,
                        onClick = onUndo
                    )
                    MenuItemRow(
                        title = "Redo",
                        leadingIcon = TulipIcons.Redo,
                        enabled = canRedo,
                        onClick = onRedo
                    )
                    HorizontalDivider(
                        color = MaterialTheme.colorScheme.outline,
                        modifier = Modifier.padding(vertical = 4.dp)
                    )
                }
                ToolSubMenu.values().forEach { subMenu ->
                    MenuItemRow(
                        title = subMenu.label,
                        leadingIcon = subMenu.icon,
                        trailing = {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(16.dp)
                            )
                        },
                        onClick = {
                            if (subMenu == ToolSubMenu.FILTERS) {
                                onOpenFilterSettings()
                            } else {
                                onSelectSubMenu(subMenu)
                            }
                        }
                    )
                }
                if (includeLayoutControls) {
                    HorizontalDivider(
                        color = MaterialTheme.colorScheme.outline,
                        modifier = Modifier.padding(vertical = 4.dp)
                    )
                    MenuItemRow(
                        title = "Move",
                        leadingIcon = TulipIcons.Layers,
                        onClick = onOpenMovePanel
                    )
                    MenuItemRow(
                        title = "Opacity",
                        leadingIcon = TulipIcons.Contrast,
                        onClick = onOpenOpacityPanel
                    )
                    HorizontalDivider(
                        color = MaterialTheme.colorScheme.outline,
                        modifier = Modifier.padding(vertical = 4.dp)
                    )
                    MenuItemRow(
                        title = "Hide",
                        leadingIcon = TulipIcons.EyeOff,
                        onClick = onHideUi
                    )
                }
            }
        } else {
            // Active Submenu
            Column {
                // Back header
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 2.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(
                        onClick = { onSelectSubMenu(null) },
                        modifier = Modifier.size(24.dp)
                    ) {
                        Icon(
                            imageVector = TulipIcons.BackChevron,
                            contentDescription = "Back to Tools",
                            tint = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                    Text(
                        text = currentSubMenu.label,
                        color = MaterialTheme.colorScheme.onSurface,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(start = 4.dp)
                    )
                }

                HorizontalDivider(
                    color = MaterialTheme.colorScheme.outline,
                    modifier = Modifier.padding(vertical = 4.dp)
                )

                when (currentSubMenu) {
                    ToolSubMenu.CAMERA -> {
                        MenuItemRow(
                            title = "Re-Focus",
                            leadingIcon = TulipIcons.Focus,
                            onClick = onRefocusCamera
                        )
                        MenuItemRow(
                            title = if (isCameraPaused) "Resume Camera" else "Pause Camera",
                            leadingIcon = if (isCameraPaused) TulipIcons.Play else TulipIcons.Pause,
                            onClick = onTogglePauseCamera
                        )
                    }
                    ToolSubMenu.GRID -> {
                        MenuItemRow(
                            title = "Grid Settings",
                            leadingIcon = TulipIcons.ToolGrid,
                            onClick = onOpenGridSettings
                        )
                        MenuItemRow(
                            title = "Grid Color",
                            leadingIcon = TulipIcons.Palette,
                            trailing = {
                                Box(
                                    modifier = Modifier
                                        .size(12.dp)
                                        .clip(CircleShape)
                                        .background(gridConfig.resolveColor(MaterialTheme.colorScheme.primary))
                                        .border(1.dp, MaterialTheme.colorScheme.outline, CircleShape)
                                        .clickable { onCycleGridColor() }
                                )
                            },
                            onClick = onCycleGridColor
                        )
                    }
                    ToolSubMenu.FLASHLIGHT -> {
                        MenuItemRow(
                            title = if (isFlashlightOn) "Turn off" else "Turn on",
                            leadingIcon = TulipIcons.Power,
                            isActive = isFlashlightOn,
                            onClick = onToggleFlashlight
                        )
                    }
                    ToolSubMenu.FILTERS -> {
                        MenuItemRow(
                            title = "Filter Settings",
                            leadingIcon = TulipIcons.ToolFilters,
                            onClick = onOpenFilterSettings
                        )
                    }
                    ToolSubMenu.BREAKDOWN -> {
                        MenuItemRow(
                            title = if (isBreakdownActive) "Breakdown Settings" else "Breakdown Setup",
                            leadingIcon = TulipIcons.ToolBreakdown,
                            onClick = onOpenBreakdownSetup
                        )
                        MenuItemRow(
                            title = if (isBreakdownActive) "Breakdown Off" else "Breakdown On",
                            leadingIcon = if (isBreakdownActive) TulipIcons.EyeOff else TulipIcons.EyeOn,
                            isActive = isBreakdownActive,
                            onClick = onToggleBreakdown
                        )
                        MenuItemRow(
                            title = "Breakdown Color",
                            leadingIcon = TulipIcons.Palette,
                            onClick = onOpenBreakdownColorDrawer
                        )
                    }
                    ToolSubMenu.NEURAL_LINE_ART -> {
                        MenuItemRow(
                            title = "Line Art Settings",
                            leadingIcon = TulipIcons.ToolNeuralLineArt,
                            onClick = onOpenNeuralLineArtSettings
                        )
                        MenuItemRow(
                            title = if (isNeuralLineArtActive) "Line Art Off" else "Line Art On",
                            leadingIcon = if (isNeuralLineArtActive) TulipIcons.EyeOff else TulipIcons.EyeOn,
                            isActive = isNeuralLineArtActive,
                            onClick = onToggleNeuralLineArt
                        )
                    }
                    ToolSubMenu.RECORD -> {
                        MenuItemRow(
                            title = if (isRecording) "Stop Recording" else "Record",
                            leadingIcon = if (isRecording) TulipIcons.Pause else TulipIcons.ToolRecord,
                            isActive = isRecording,
                            onClick = onToggleRecording
                        )
                        // Format selector row: [ Video ] [ Timelapse ]
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 8.dp, vertical = 5.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Format",
                                color = MaterialTheme.colorScheme.onSurface,
                                fontSize = 12.sp
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                val isVideo = recordingFormat is RecordingFormat.NormalVideo
                                val isTimelapse = recordingFormat is RecordingFormat.Timelapse
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(6.dp))
                                        .background(if (isVideo) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant)
                                        .clickable(enabled = !isRecording) {
                                            onRecordingFormatSelected(RecordingFormat.NormalVideo)
                                        }
                                        .padding(horizontal = 7.dp, vertical = 4.dp)
                                ) {
                                    Text(
                                        text = "Video",
                                        color = if (isVideo) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                                        fontSize = 11.sp,
                                        fontWeight = if (isVideo) FontWeight.SemiBold else FontWeight.Normal,
                                        maxLines = 1,
                                        softWrap = false
                                    )
                                }
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(6.dp))
                                        .background(if (isTimelapse) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant)
                                        .clickable(enabled = !isRecording) {
                                            onRecordingFormatSelected(RecordingFormat.Timelapse(timelapseInterval))
                                        }
                                        .padding(horizontal = 7.dp, vertical = 4.dp)
                                ) {
                                    Text(
                                        text = "Timelapse",
                                        color = if (isTimelapse) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                                        fontSize = 11.sp,
                                        fontWeight = if (isTimelapse) FontWeight.SemiBold else FontWeight.Normal,
                                        maxLines = 1,
                                        softWrap = false
                                    )
                                }
                            }
                        }

                        if (recordingFormat is RecordingFormat.NormalVideo) {
                            // Quality selector row for Video
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 8.dp, vertical = 5.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "Quality",
                                    color = MaterialTheme.colorScheme.onSurface,
                                    fontSize = 12.sp
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    RecordingQuality.entries.forEach { q ->
                                        val isSelected = q == recordingQuality
                                        Box(
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(6.dp))
                                                .background(if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant)
                                                .clickable(enabled = !isRecording) { onRecordingQualitySelected(q) }
                                                .padding(horizontal = 8.dp, vertical = 4.dp)
                                        ) {
                                            Text(
                                                text = q.label,
                                                color = if (isSelected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                                                fontSize = 11.sp,
                                                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal
                                            )
                                        }
                                    }
                                }
                            }
                        } else {
                            // Interval selector for Timelapse (full-width row for comfortable pill spacing)
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 8.dp, vertical = 6.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = "Interval",
                                    color = MaterialTheme.colorScheme.onSurface,
                                    fontSize = 12.sp
                                )
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    TimelapseInterval.entries.forEach { interval ->
                                        val isSelected = interval == timelapseInterval
                                        Box(
                                            contentAlignment = Alignment.Center,
                                            modifier = Modifier
                                                .weight(1f)
                                                .clip(RoundedCornerShape(6.dp))
                                                .background(if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant)
                                                .clickable(enabled = !isRecording) { onTimelapseIntervalSelected(interval) }
                                                .padding(vertical = 6.dp)
                                        ) {
                                            Text(
                                                text = interval.label,
                                                color = if (isSelected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                                                fontSize = 11.sp,
                                                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                                                maxLines = 1,
                                                softWrap = false
                                            )
                                        }
                                    }
                                }
                            }

                            // Resolution info row for Timelapse
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 8.dp, vertical = 4.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "Output",
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    fontSize = 11.sp
                                )
                                Text(
                                    text = timelapseOutputSize,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Medium
                                )
                            }
                        }

                        // Static helper text explaining recording scope
                        Text(
                            text = "Records the raw camera only; overlay, grid and zoom are not in the video.",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = 11.sp,
                            lineHeight = 15.sp,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 8.dp, vertical = 6.dp)
                        )

                        MenuItemRow(
                            title = "Export",
                            leadingIcon = TulipIcons.Export,
                            enabled = hasExportableRecording && !isRecording,
                            onClick = onExportRecording
                        )
                    }
                }
            }
        }
        }
    }
}

@Composable
private fun MenuItemRow(
    title: String,
    leadingIcon: ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    isActive: Boolean = false,
    enabled: Boolean = true,
    trailing: @Composable (() -> Unit)? = null
) {
    val contentAlpha = if (enabled) 1f else 0.42f
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.weight(1f)
        ) {
            Icon(
                imageVector = leadingIcon,
                contentDescription = null,
                tint = (if (isActive) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                    .copy(alpha = contentAlpha),
                modifier = Modifier.size(20.dp)
            )
            Spacer(modifier = Modifier.width(10.dp))
            Text(
                text = title,
                color = (if (isActive) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
                    .copy(alpha = contentAlpha),
                fontSize = 12.sp,
                fontWeight = if (isActive) FontWeight.SemiBold else FontWeight.Normal
            )
        }
        trailing?.invoke()
    }
}
