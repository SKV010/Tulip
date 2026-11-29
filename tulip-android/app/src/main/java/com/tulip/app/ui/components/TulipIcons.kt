package com.tulip.app.ui.components

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

private inline fun strokeIcon(
    name: String,
    strokeWidth: Float = 1.85f,
    crossinline block: PathBuilder.() -> Unit
): ImageVector = ImageVector.Builder(
    name = name,
    defaultWidth = 24.dp,
    defaultHeight = 24.dp,
    viewportWidth = 24f,
    viewportHeight = 24f
).apply {
    path(
        stroke = SolidColor(Color.White),
        strokeLineWidth = strokeWidth,
        strokeLineCap = StrokeCap.Round,
        strokeLineJoin = StrokeJoin.Round
    ) {
        block()
    }
}.build()

object TulipIcons {
    val Bookmark: ImageVector = ImageVector.Builder(
        name = "Bookmark",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f
    ).apply {
        path(fill = SolidColor(Color.White)) {
            moveTo(7f, 4f)
            horizontalLineTo(17f)
            verticalLineTo(20f)
            lineTo(12f, 16f)
            lineTo(7f, 20f)
            close()
        }
    }.build()

    val Camera: ImageVector = ImageVector.Builder(
        name = "Camera",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f
    ).apply {
        path(fill = SolidColor(Color.White)) {
            moveTo(9f, 2f)
            lineTo(7.17f, 4f)
            horizontalLineTo(4f)
            curveTo(2.9f, 4f, 2f, 4.9f, 2f, 6f)
            verticalLineTo(18f)
            curveTo(2f, 19.1f, 2.9f, 20f, 4f, 20f)
            horizontalLineTo(20f)
            curveTo(21.1f, 20f, 22f, 19.1f, 22f, 18f)
            verticalLineTo(6f)
            curveTo(22f, 4.9f, 21.1f, 4f, 20f, 4f)
            horizontalLineTo(16.83f)
            lineTo(15f, 2f)
            horizontalLineTo(9f)
            close()
            moveTo(12f, 17f)
            curveTo(9.24f, 17f, 7f, 14.76f, 7f, 12f)
            curveTo(7f, 9.24f, 9.24f, 7f, 12f, 7f)
            curveTo(14.76f, 7f, 17f, 9.24f, 17f, 12f)
            curveTo(17f, 14.76f, 14.76f, 17f, 12f, 17f)
            close()
        }
    }.build()

    val Undo: ImageVector = ImageVector.Builder(
        name = "Undo",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f
    ).apply {
        path(
            stroke = SolidColor(Color.White),
            strokeLineWidth = 1.85f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round
        ) {
            moveTo(9f, 7f)
            lineTo(4f, 12f)
            lineTo(9f, 17f)
            moveTo(4f, 12f)
            horizontalLineTo(14f)
            arcTo(
                horizontalEllipseRadius = 6f,
                verticalEllipseRadius = 6f,
                theta = 0f,
                isMoreThanHalf = false,
                isPositiveArc = true,
                x1 = 14f,
                y1 = 20f
            )
        }
    }.build()

    val Redo: ImageVector = ImageVector.Builder(
        name = "Redo",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f
    ).apply {
        path(
            stroke = SolidColor(Color.White),
            strokeLineWidth = 1.85f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round
        ) {
            moveTo(15f, 7f)
            lineTo(20f, 12f)
            lineTo(15f, 17f)
            moveTo(20f, 12f)
            horizontalLineTo(10f)
            arcTo(
                horizontalEllipseRadius = 6f,
                verticalEllipseRadius = 6f,
                theta = 0f,
                isMoreThanHalf = false,
                isPositiveArc = false,
                x1 = 10f,
                y1 = 20f
            )
        }
    }.build()

    val BackChevron: ImageVector = ImageVector.Builder(
        name = "BackChevron",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f
    ).apply {
        path(
            stroke = SolidColor(Color.White),
            strokeLineWidth = 1.85f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round
        ) {
            moveTo(15f, 5f)
            lineTo(8f, 12f)
            lineTo(15f, 19f)
        }
    }.build()

    val Check: ImageVector = ImageVector.Builder(
        name = "Check",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f
    ).apply {
        path(
            stroke = SolidColor(Color.White),
            strokeLineWidth = 2.5f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round
        ) {
            moveTo(4f, 12f)
            lineTo(9f, 17f)
            lineTo(20f, 6f)
        }
    }.build()

    val Layers: ImageVector = ImageVector.Builder(
        name = "Layers",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f
    ).apply {
        path(fill = SolidColor(Color.White)) {
            moveTo(11.99f, 2f)
            lineTo(2f, 7f)
            lineTo(12f, 12f)
            lineTo(22f, 7f)
            close()
            moveTo(2f, 12f)
            lineTo(12f, 17f)
            lineTo(22f, 12f)
            lineTo(22f, 14f)
            lineTo(12f, 19f)
            lineTo(2f, 14f)
            close()
        }
    }.build()

    val Contrast: ImageVector = ImageVector.Builder(
        name = "Contrast",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f
    ).apply {
        path(fill = SolidColor(Color.White)) {
            moveTo(12f, 2f)
            curveTo(6.48f, 2f, 2f, 6.48f, 2f, 12f)
            curveTo(2f, 17.52f, 6.48f, 22f, 12f, 22f)
            curveTo(17.52f, 22f, 22f, 17.52f, 22f, 12f)
            curveTo(22f, 6.48f, 17.52f, 2f, 12f, 2f)
            close()
            moveTo(12f, 20f)
            verticalLineTo(4f)
            curveTo(16.41f, 4f, 20f, 7.59f, 20f, 12f)
            curveTo(20f, 16.41f, 16.41f, 20f, 12f, 20f)
            close()
        }
    }.build()

    val Image: ImageVector = ImageVector.Builder(
        name = "Image",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f
    ).apply {
        path(fill = SolidColor(Color.White)) {
            moveTo(21f, 19f)
            verticalLineTo(5f)
            curveTo(21f, 3.9f, 20.1f, 3f, 19f, 3f)
            horizontalLineTo(5f)
            curveTo(3.9f, 3f, 3f, 3.9f, 3f, 5f)
            verticalLineTo(19f)
            curveTo(3f, 20.1f, 3.9f, 21f, 5f, 21f)
            horizontalLineTo(19f)
            curveTo(20.1f, 21f, 21f, 20.1f, 21f, 19f)
            close()
            moveTo(8.5f, 13.5f)
            lineTo(11f, 16.51f)
            lineTo(14.5f, 12f)
            lineTo(19f, 18f)
            horizontalLineTo(5f)
            lineTo(8.5f, 13.5f)
            close()
        }
    }.build()

    // --- Minimal 1.85dp Stroke Tool & Submenu Icons ---
    val ToolCamera: ImageVector = strokeIcon("ToolCamera") {
        moveTo(4f, 7f)
        horizontalLineTo(7f)
        lineTo(9f, 4f)
        horizontalLineTo(15f)
        lineTo(17f, 7f)
        horizontalLineTo(20f)
        arcTo(2f, 2f, 0f, false, true, 22f, 9f)
        verticalLineTo(18f)
        arcTo(2f, 2f, 0f, false, true, 20f, 20f)
        horizontalLineTo(4f)
        arcTo(2f, 2f, 0f, false, true, 2f, 18f)
        verticalLineTo(9f)
        arcTo(2f, 2f, 0f, false, true, 4f, 7f)
        close()
        moveTo(12f, 10f)
        arcTo(3.5f, 3.5f, 0f, true, false, 12f, 17f)
        arcTo(3.5f, 3.5f, 0f, true, false, 12f, 10f)
        close()
    }

    val ToolGrid: ImageVector = strokeIcon("ToolGrid") {
        moveTo(3f, 5f)
        arcTo(2f, 2f, 0f, false, true, 5f, 3f)
        horizontalLineTo(19f)
        arcTo(2f, 2f, 0f, false, true, 21f, 5f)
        verticalLineTo(19f)
        arcTo(2f, 2f, 0f, false, true, 19f, 21f)
        horizontalLineTo(5f)
        arcTo(2f, 2f, 0f, false, true, 3f, 19f)
        close()
        moveTo(9f, 3f)
        verticalLineTo(21f)
        moveTo(15f, 3f)
        verticalLineTo(21f)
        moveTo(3f, 9f)
        horizontalLineTo(21f)
        moveTo(3f, 15f)
        horizontalLineTo(21f)
    }

    val ToolFlashlight: ImageVector = strokeIcon("ToolFlashlight") {
        moveTo(13f, 2f)
        lineTo(4f, 14f)
        horizontalLineTo(11f)
        lineTo(10f, 22f)
        lineTo(20f, 10f)
        horizontalLineTo(13f)
        close()
    }

    val ToolFilters: ImageVector = strokeIcon("ToolFilters") {
        moveTo(4f, 6f)
        horizontalLineTo(20f)
        moveTo(4f, 12f)
        horizontalLineTo(20f)
        moveTo(4f, 18f)
        horizontalLineTo(20f)
        moveTo(9f, 4f)
        verticalLineTo(8f)
        moveTo(15f, 10f)
        verticalLineTo(14f)
        moveTo(10f, 16f)
        verticalLineTo(20f)
    }

    val ToolBreakdown: ImageVector = strokeIcon("ToolBreakdown") {
        moveTo(12f, 3f)
        lineTo(3f, 7.5f)
        lineTo(12f, 12f)
        lineTo(21f, 7.5f)
        close()
        moveTo(3f, 12f)
        lineTo(12f, 16.5f)
        lineTo(21f, 12f)
        moveTo(3f, 16.5f)
        lineTo(12f, 21f)
        lineTo(21f, 16.5f)
    }

    val ToolNeuralLineArt: ImageVector = strokeIcon("ToolNeuralLineArt") {
        moveTo(12f, 19f)
        lineTo(19f, 12f)
        lineTo(22f, 15f)
        lineTo(15f, 22f)
        close()
        moveTo(18f, 13f)
        lineTo(16.5f, 5.5f)
        lineTo(2f, 2f)
        lineTo(5.5f, 16.5f)
        lineTo(13f, 18f)
        moveTo(2f, 2f)
        lineTo(9.5f, 9.5f)
    }

    val ToolRecord: ImageVector = strokeIcon("ToolRecord") {
        moveTo(12f, 3f)
        arcTo(9f, 9f, 0f, true, false, 12f, 21f)
        arcTo(9f, 9f, 0f, true, false, 12f, 3f)
        close()
        moveTo(12f, 8.5f)
        arcTo(3.5f, 3.5f, 0f, true, false, 12f, 15.5f)
        arcTo(3.5f, 3.5f, 0f, true, false, 12f, 8.5f)
        close()
    }

    val ToolStrobe: ImageVector = strokeIcon("ToolStrobe") {
        moveTo(3f, 12f)
        horizontalLineTo(7f)
        lineTo(10f, 4f)
        lineTo(14f, 20f)
        lineTo(17f, 12f)
        horizontalLineTo(21f)
    }

    val Focus: ImageVector = strokeIcon("Focus") {
        moveTo(12f, 4f)
        arcTo(8f, 8f, 0f, true, false, 12f, 20f)
        arcTo(8f, 8f, 0f, true, false, 12f, 4f)
        close()
        moveTo(12f, 9f)
        arcTo(3f, 3f, 0f, true, false, 12f, 15f)
        arcTo(3f, 3f, 0f, true, false, 12f, 9f)
        close()
        moveTo(12f, 2f)
        verticalLineTo(5f)
        moveTo(12f, 19f)
        verticalLineTo(22f)
        moveTo(2f, 12f)
        horizontalLineTo(5f)
        moveTo(19f, 12f)
        horizontalLineTo(22f)
    }

    val Pause: ImageVector = strokeIcon("Pause") {
        moveTo(8f, 5f)
        verticalLineTo(19f)
        moveTo(16f, 5f)
        verticalLineTo(19f)
    }

    val Play: ImageVector = strokeIcon("Play") {
        moveTo(6f, 4f)
        lineTo(19f, 12f)
        lineTo(6f, 20f)
        close()
    }

    val EyeOn: ImageVector = strokeIcon("EyeOn") {
        moveTo(2f, 12f)
        curveTo(4.5f, 7f, 8f, 5f, 12f, 5f)
        curveTo(16f, 5f, 19.5f, 7f, 22f, 12f)
        curveTo(19.5f, 17f, 16f, 19f, 12f, 19f)
        curveTo(8f, 19f, 4.5f, 17f, 2f, 12f)
        close()
        moveTo(12f, 9f)
        arcTo(3f, 3f, 0f, true, false, 12f, 15f)
        arcTo(3f, 3f, 0f, true, false, 12f, 9f)
        close()
    }

    val EyeOff: ImageVector = strokeIcon("EyeOff") {
        moveTo(3f, 3f)
        lineTo(21f, 21f)
        moveTo(10.6f, 5.1f)
        curveTo(11.1f, 5f, 11.5f, 5f, 12f, 5f)
        curveTo(16f, 5f, 19.5f, 7f, 22f, 12f)
        curveTo(21f, 14f, 19.7f, 15.6f, 18.2f, 16.8f)
        moveTo(6.6f, 6.6f)
        curveTo(4.6f, 8f, 3.1f, 9.8f, 2f, 12f)
        curveTo(4.5f, 17f, 8f, 19f, 12f, 19f)
        curveTo(13.8f, 19f, 15.5f, 18.5f, 17f, 17.6f)
    }

    val Palette: ImageVector = strokeIcon("Palette") {
        moveTo(12f, 2f)
        arcTo(10f, 10f, 0f, true, false, 22f, 12f)
        curveTo(22f, 13.7f, 20.6f, 15f, 18.9f, 15f)
        horizontalLineTo(16.5f)
        arcTo(2f, 2f, 0f, false, false, 14.5f, 17f)
        curveTo(14.5f, 17.5f, 14.7f, 18f, 15f, 18.4f)
        curveTo(15.4f, 19f, 15.6f, 20f, 15f, 20.8f)
        curveTo(14.3f, 21.6f, 13.2f, 22f, 12f, 22f)
        moveTo(7.5f, 11.5f)
        horizontalLineTo(7.51f)
        moveTo(10f, 7.5f)
        horizontalLineTo(10.01f)
        moveTo(14.5f, 7.5f)
        horizontalLineTo(14.51f)
        moveTo(17f, 11.5f)
        horizontalLineTo(17.01f)
    }

    val Power: ImageVector = strokeIcon("Power") {
        moveTo(12f, 3f)
        verticalLineTo(11f)
        moveTo(17.6f, 6.4f)
        arcTo(8f, 8f, 0f, true, true, 6.4f, 6.4f)
    }

    val Export: ImageVector = strokeIcon("Export") {
        moveTo(12f, 15f)
        verticalLineTo(4f)
        moveTo(7f, 9f)
        lineTo(12f, 4f)
        lineTo(17f, 9f)
        moveTo(4f, 15f)
        verticalLineTo(19f)
        arcTo(2f, 2f, 0f, false, false, 6f, 21f)
        horizontalLineTo(18f)
        arcTo(2f, 2f, 0f, false, false, 20f, 19f)
        verticalLineTo(15f)
    }

    // --- Filter Tile Icons ---
    val FilterOriginal: ImageVector = strokeIcon("FilterOriginal") {
        moveTo(4f, 6f)
        arcTo(2f, 2f, 0f, false, true, 6f, 4f)
        horizontalLineTo(18f)
        arcTo(2f, 2f, 0f, false, true, 20f, 6f)
        verticalLineTo(18f)
        arcTo(2f, 2f, 0f, false, true, 18f, 20f)
        horizontalLineTo(6f)
        arcTo(2f, 2f, 0f, false, true, 4f, 18f)
        close()
        moveTo(4f, 16f)
        lineTo(9f, 11f)
        lineTo(14f, 16f)
        moveTo(13f, 15f)
        lineTo(16f, 12f)
        lineTo(20f, 16f)
    }

    val FilterSketch: ImageVector = strokeIcon("FilterSketch") {
        moveTo(17f, 3f)
        lineTo(21f, 7f)
        lineTo(8f, 20f)
        horizontalLineTo(4f)
        verticalLineTo(16f)
        close()
        moveTo(14f, 6f)
        lineTo(18f, 10f)
    }

    val FilterTrace: ImageVector = strokeIcon("FilterTrace") {
        moveTo(4f, 18f)
        curveTo(8f, 6f, 16f, 18f, 20f, 6f)
        moveTo(4f, 18f)
        horizontalLineTo(4.01f)
        moveTo(20f, 6f)
        horizontalLineTo(20.01f)
    }

    val FilterGrayscale: ImageVector = strokeIcon("FilterGrayscale") {
        moveTo(12f, 3f)
        arcTo(9f, 9f, 0f, true, false, 12f, 21f)
        arcTo(9f, 9f, 0f, true, false, 12f, 3f)
        close()
        moveTo(12f, 3f)
        verticalLineTo(21f)
        moveTo(12f, 8f)
        lineTo(18f, 14f)
        moveTo(12f, 13f)
        lineTo(16f, 17f)
    }

    val FilterValue: ImageVector = strokeIcon("FilterValue") {
        moveTo(4f, 20f)
        verticalLineTo(14f)
        moveTo(9.3f, 20f)
        verticalLineTo(10f)
        moveTo(14.7f, 20f)
        verticalLineTo(6f)
        moveTo(20f, 20f)
        verticalLineTo(3f)
    }

    val FilterNotan: ImageVector = strokeIcon("FilterNotan") {
        moveTo(4f, 4f)
        horizontalLineTo(20f)
        verticalLineTo(20f)
        horizontalLineTo(4f)
        close()
        moveTo(4f, 20f)
        lineTo(20f, 4f)
    }

    val FilterInvert: ImageVector = strokeIcon("FilterInvert") {
        moveTo(7f, 16f)
        lineTo(3f, 12f)
        lineTo(7f, 8f)
        moveTo(3f, 12f)
        horizontalLineTo(16f)
        moveTo(17f, 8f)
        lineTo(21f, 12f)
        lineTo(17f, 16f)
        moveTo(21f, 12f)
        horizontalLineTo(8f)
    }

    val FilterHighContrast: ImageVector = strokeIcon("FilterHighContrast") {
        // Outer diamond + vertical split + right-half hatch
        moveTo(12f, 3f)
        lineTo(21f, 12f)
        lineTo(12f, 21f)
        lineTo(3f, 12f)
        close()
        moveTo(12f, 3f)
        verticalLineTo(21f)
        moveTo(12f, 8f)
        lineTo(17f, 13f)
        moveTo(12f, 13f)
        lineTo(15f, 16f)
    }

    val FilterStencil: ImageVector = strokeIcon("FilterStencil") {
        // Crisp stencil mask frame with inner cut-out silhouette
        moveTo(4f, 4f)
        horizontalLineTo(20f)
        verticalLineTo(20f)
        horizontalLineTo(4f)
        close()
        moveTo(9f, 8f)
        horizontalLineTo(15f)
        verticalLineTo(16f)
        horizontalLineTo(9f)
        close()
    }

    val FilterPosterise: ImageVector = strokeIcon("FilterPosterise") {
        // Three layered tonal bands / steps
        moveTo(4f, 6f)
        horizontalLineTo(20f)
        moveTo(4f, 12f)
        horizontalLineTo(20f)
        moveTo(4f, 18f)
        horizontalLineTo(20f)
        moveTo(8f, 6f)
        verticalLineTo(12f)
        moveTo(15f, 12f)
        verticalLineTo(18f)
    }
}
