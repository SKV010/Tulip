package com.tulip.app.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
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
import androidx.compose.foundation.selection.selectable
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tulip.app.data.model.MoveTarget

enum class BottomTab {
    MOVE,
    OPACITY
}

@Composable
fun BottomControlBar(
    activeTab: BottomTab?,
    onTabSelected: (BottomTab) -> Unit,
    activeMoveTarget: MoveTarget,
    onMoveTargetSelected: (MoveTarget) -> Unit,
    onToggleHide: () -> Unit,
    isImageVisible: Boolean,
    onToggleImageVisibility: () -> Unit,
    imageOpacity: Float,
    onImageOpacityChange: (Float) -> Unit,
    gridOpacity: Float,
    onGridOpacityChange: (Float) -> Unit,
    isGridVisible: Boolean,
    onToggleGridVisibility: () -> Unit,
    isStrobeActive: Boolean = false,
    strobeSpeed: Float = 25f,
    onToggleStrobe: () -> Unit = {},
    onStrobeSpeedChange: (Float) -> Unit = {},
    onOpacityDragChanged: (label: String?) -> Unit = {},
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface)
    ) {
        // Subtle hairline divider
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(MaterialTheme.colorScheme.outline)
        )

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp)
        ) {
            // Expandable Top Section (Panel)
            var lastTab by remember { mutableStateOf(activeTab) }
            if (activeTab != null) lastTab = activeTab

            AnimatedVisibility(
                visible = activeTab != null,
                enter = expandVertically(tween(180), expandFrom = Alignment.Bottom) + fadeIn(tween(180)),
                exit = shrinkVertically(tween(140), shrinkTowards = Alignment.Bottom) + fadeOut(tween(140))
            ) {
                AnimatedContent(
                    targetState = lastTab,
                    transitionSpec = {
                        fadeIn(tween(160)) togetherWith fadeOut(tween(120))
                    },
                    label = "BottomPanelContent"
                ) { tab ->
                    when (tab) {
                        BottomTab.MOVE -> {
                            MoveTargetSelector(
                                activeTarget = activeMoveTarget,
                                onTargetSelected = onMoveTargetSelected,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(bottom = 10.dp)
                            )
                        }
                        BottomTab.OPACITY -> {
                            OpacityPanel(
                                imageOpacity = imageOpacity,
                                onImageOpacityChange = onImageOpacityChange,
                                isImageVisible = isImageVisible,
                                onToggleImageVisibility = onToggleImageVisibility,
                                gridOpacity = gridOpacity,
                                onGridOpacityChange = onGridOpacityChange,
                                isGridVisible = isGridVisible,
                                onToggleGridVisibility = onToggleGridVisibility,
                                isStrobeActive = isStrobeActive,
                                strobeSpeed = strobeSpeed,
                                onToggleStrobe = onToggleStrobe,
                                onStrobeSpeedChange = onStrobeSpeedChange,
                                onActiveDragChanged = onOpacityDragChanged,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(bottom = 10.dp)
                            )
                        }
                        null -> Unit
                    }
                }
            }

            // Primary Tabs Row (MOVE | OPACITY | HIDE)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                TabButton(
                    text = "Move",
                    icon = TulipIcons.Layers,
                    isSelected = activeTab == BottomTab.MOVE,
                    onClick = { onTabSelected(BottomTab.MOVE) },
                    modifier = Modifier.weight(1f)
                )

                TabButton(
                    text = "Opacity",
                    icon = TulipIcons.Contrast,
                    isSelected = activeTab == BottomTab.OPACITY,
                    onClick = { onTabSelected(BottomTab.OPACITY) },
                    modifier = Modifier.weight(1f)
                )

                TabButton(
                    text = "Hide",
                    icon = TulipIcons.EyeOff,
                    isSelected = false,
                    onClick = onToggleHide,
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

@Composable
fun MoveTargetSelector(
    activeTarget: MoveTarget,
    onTargetSelected: (MoveTarget) -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(MaterialTheme.colorScheme.background)
            .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(14.dp))
            .padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        MoveTarget.values().forEach { target ->
            val isSelected = target == activeTarget
            val icon = when (target) {
                MoveTarget.IMAGE -> TulipIcons.Image
                MoveTarget.CAMERA -> TulipIcons.ToolCamera
                MoveTarget.GRID -> TulipIcons.ToolGrid
            }
            val label = when (target) {
                MoveTarget.IMAGE -> "Image"
                MoveTarget.CAMERA -> "Camera"
                MoveTarget.GRID -> "Grid"
            }

            val bgColor by animateColorAsState(
                targetValue = if (isSelected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent,
                animationSpec = tween(150),
                label = "moveTargetBg"
            )
            val contentColor by animateColorAsState(
                targetValue = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                animationSpec = tween(150),
                label = "moveTargetContent"
            )

            Row(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(10.dp))
                    .background(bgColor)
                    .selectable(selected = isSelected, onClick = { onTargetSelected(target) })
                    .padding(horizontal = 8.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = label,
                    tint = contentColor,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = label,
                    color = contentColor,
                    fontSize = 12.sp,
                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                    maxLines = 1
                )
            }
        }
    }
}

@Composable
private fun TabButton(
    text: String,
    icon: ImageVector,
    isSelected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val bgColor by animateColorAsState(
        targetValue = if (isSelected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent,
        animationSpec = tween(150),
        label = "tabBg"
    )
    val contentColor by animateColorAsState(
        targetValue = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
        animationSpec = tween(150),
        label = "tabContent"
    )

    val iconScale by animateFloatAsState(
        targetValue = if (isSelected) 1.12f else 1f,
        animationSpec = TulipMotion.SnappySpring,
        label = "tabIconScale"
    )

    Row(
        modifier = modifier
            .tulipPressScale()
            .clip(RoundedCornerShape(12.dp))
            .background(bgColor)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 9.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = icon,
            contentDescription = text,
            tint = contentColor,
            modifier = Modifier
                .size(17.dp)
                .graphicsLayer {
                    scaleX = iconScale
                    scaleY = iconScale
                }
        )
        Spacer(modifier = Modifier.width(6.dp))
        Text(
            text = text,
            color = contentColor,
            fontSize = 13.sp,
            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
            maxLines = 1,
            softWrap = false
        )
    }
}
