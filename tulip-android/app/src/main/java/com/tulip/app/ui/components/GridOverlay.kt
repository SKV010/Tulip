package com.tulip.app.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.unit.dp
import com.tulip.app.data.model.GridConfig
import com.tulip.app.data.model.GridType
import com.tulip.app.data.model.Transform2D
import kotlin.math.hypot
import kotlin.math.sqrt
import kotlin.math.tan

private fun positiveMod(value: Float, mod: Float): Float {
    val r = value % mod
    return if (r < 0f) r + mod else r
}

@Composable
fun GridOverlay(
    gridConfigProvider: () -> GridConfig,
    gridTransformProvider: () -> Transform2D,
    teamTransformProvider: () -> Transform2D,
    modifier: Modifier = Modifier,
    accentColor: Color = MaterialTheme.colorScheme.primary
) {
    val gridPath = remember { Path() }

    Canvas(modifier = modifier.fillMaxSize()) {
        val gridConfig = gridConfigProvider()
        if (!gridConfig.isVisible || gridConfig.opacity <= 0.01f) return@Canvas

        val w = size.width
        val h = size.height
        if (w <= 0f || h <= 0f) return@Canvas

        val gridTransform = gridTransformProvider()
        val teamTransform = teamTransformProvider()

        val gridColor = gridConfig.resolveColor(accentColor)
            .copy(alpha = gridConfig.opacity.coerceIn(0.01f, 1f))

        // Clamp minimum rendered spacing to >= 16.dp in screen space to prevent line storms when zoomed out
        val minSpacingPx = 16.dp.toPx()
        val zoom = (gridTransform.scale * teamTransform.scale).coerceAtLeast(0.1f)
        val spacingPx = (gridConfig.spacingDp.dp.toPx() * zoom).coerceAtLeast(minSpacingPx)
        val strokePx = gridConfig.strokeWidthDp.dp.toPx().coerceIn(0.5f, 14f)

        val cx = w * 0.5f
        val cy = h * 0.5f
        val combinedOffsetX = teamTransform.offset.x + gridTransform.offset.x * teamTransform.scale
        val combinedOffsetY = teamTransform.offset.y + gridTransform.offset.y * teamTransform.scale
        val combinedRotation = teamTransform.rotationDegrees + gridTransform.rotationDegrees
        val originX = cx + combinedOffsetX
        val originY = cy + combinedOffsetY
        val diag = hypot(w, h)
        val minX = cx - diag
        val maxX = cx + diag
        val minY = cy - diag
        val maxY = cy + diag

        gridPath.reset()

        when (gridConfig.gridType) {
            GridType.SQUARE -> {
                appendInfiniteSquareGrid(gridPath, originX, originY, minX, maxX, minY, maxY, spacingPx)
            }
            GridType.DIAGONAL -> {
                appendInfiniteSquareGrid(gridPath, originX, originY, minX, maxX, minY, maxY, spacingPx)
                val diagStep = (spacingPx * sqrt(2f)).coerceAtLeast(minSpacingPx)
                val cOffset1 = originX - originY
                var c1 = minX - maxY - positiveMod((minX - maxY) - cOffset1, diagStep)
                val endC1 = maxX - minY
                while (c1 <= endC1) {
                    gridPath.moveTo(c1 + minY, minY)
                    gridPath.lineTo(c1 + maxY, maxY)
                    c1 += diagStep
                }
                val cOffset2 = originX + originY
                var c2 = minX + minY - positiveMod((minX + minY) - cOffset2, diagStep)
                val endC2 = maxX + maxY
                while (c2 <= endC2) {
                    gridPath.moveTo(c2 - minY, minY)
                    gridPath.lineTo(c2 - maxY, maxY)
                    c2 += diagStep
                }
            }
            GridType.ISOMETRIC -> {
                val rowSpacing = (spacingPx * 0.8660254f).coerceAtLeast(minSpacingPx)
                var y = minY + positiveMod(originY - minY, rowSpacing)
                while (y <= maxY) {
                    gridPath.moveTo(minX, y)
                    gridPath.lineTo(maxX, y)
                    y += rowSpacing
                }
                val slope = tan(Math.toRadians(60.0)).toFloat()
                val dxStep = spacingPx
                val cOffA = originX - originY / slope
                var cA = (minX - maxY / slope) - positiveMod((minX - maxY / slope) - cOffA, dxStep)
                val endCA = maxX - minY / slope
                while (cA <= endCA) {
                    gridPath.moveTo(cA + minY / slope, minY)
                    gridPath.lineTo(cA + maxY / slope, maxY)
                    cA += dxStep
                }
                val cOffB = originX + originY / slope
                var cB = (minX + minY / slope) - positiveMod((minX + minY / slope) - cOffB, dxStep)
                val endCB = maxX + maxY / slope
                while (cB <= endCB) {
                    gridPath.moveTo(cB - minY / slope, minY)
                    gridPath.lineTo(cB - maxY / slope, maxY)
                    cB += dxStep
                }
            }
        }

        clipRect(left = 0f, top = 0f, right = w, bottom = h) {
            withTransform({
                rotate(degrees = combinedRotation, pivot = Offset(cx, cy))
            }) {
                drawPath(
                    path = gridPath,
                    color = gridColor,
                    style = Stroke(width = strokePx)
                )
            }
        }
    }
}

private fun appendInfiniteSquareGrid(
    path: Path,
    originX: Float,
    originY: Float,
    minX: Float,
    maxX: Float,
    minY: Float,
    maxY: Float,
    spacingPx: Float
) {
    var x = minX + positiveMod(originX - minX, spacingPx)
    while (x <= maxX) {
        path.moveTo(x, minY)
        path.lineTo(x, maxY)
        x += spacingPx
    }

    var y = minY + positiveMod(originY - minY, spacingPx)
    while (y <= maxY) {
        path.moveTo(minX, y)
        path.lineTo(maxX, y)
        y += spacingPx
    }
}
