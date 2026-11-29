package com.tulip.app

import androidx.compose.ui.geometry.Offset
import com.tulip.app.ui.filter.FilterPreviewTransform
import com.tulip.app.ui.filter.PreviewTransformState
import com.tulip.app.ui.filter.PreviewViewport
import com.tulip.app.util.LayerTransformRouter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FilterPreviewTransformTest {

    // Typical portrait photo inside vivo I2302 preview stage (0.92f fit -> 993.6 x 1324.8 inside 1080 x 1650)
    private val portraitViewport = PreviewViewport(
        stageWidth = 1080f,
        stageHeight = 1650f,
        baseWidth = 993.6f,
        baseHeight = 1324.8f
    )

    // Wide 4:3 landscape photo inside tall preview stage (baseHeight stays smaller than stageHeight at 1x)
    private val landscapeViewport = PreviewViewport(
        stageWidth = 1080f,
        stageHeight = 1650f,
        baseWidth = 993.6f,
        baseHeight = 745.2f
    )

    @Test
    fun `off-center pinch zoom keeps image point locked under centroid`() {
        val centroidFromCenter = Offset(240f, -310f)
        val initial = PreviewTransformState(scale = 1f, offset = Offset.Zero)
        val afterZoomIn = FilterPreviewTransform.applyGestureStep(
            current = initial,
            zoomChange = 3.0f,
            panChange = Offset.Zero,
            centroidFromStageCenter = centroidFromCenter,
            viewport = portraitViewport
        )

        // Screen point s = scale * pLocal + offset. At initial (1f, 0), pLocal == centroidFromCenter.
        // Verify after scaling to 3f, that same pLocal still lands within 1px of centroidFromCenter.
        val mappedBack = centroidFromCenter * afterZoomIn.scale + afterZoomIn.offset
        assertEquals(3.0f, afterZoomIn.scale, 1e-4f)
        assertEquals(centroidFromCenter.x, mappedBack.x, 1e-2f)
        assertEquals(centroidFromCenter.y, mappedBack.y, 1e-2f)
    }

    @Test
    fun `computeMaxOffset keeps short axis centered until scaled extent exceeds stage`() {
        // At 1.0x, base fits within 0.92f of stage -> zero panning room on both axes
        assertEquals(Offset.Zero, FilterPreviewTransform.computeMaxOffset(1.0f, portraitViewport))
        assertEquals(Offset.Zero, FilterPreviewTransform.computeMaxOffset(1.0f, landscapeViewport))

        // At 1.5x on 4:3 landscape: width = 1490.4 (> 1080 -> maxX = 205.2), height = 1117.8 (< 1650 -> maxY = 0)
        val landscape15 = FilterPreviewTransform.computeMaxOffset(1.5f, landscapeViewport)
        assertEquals((993.6f * 1.5f - 1080f) * 0.5f, landscape15.x, 1e-3f)
        assertEquals(0f, landscape15.y, 1e-3f)

        // At 3.0x on 4:3 landscape: both width and height exceed stage
        val landscape30 = FilterPreviewTransform.computeMaxOffset(3.0f, landscapeViewport)
        assertEquals((993.6f * 3.0f - 1080f) * 0.5f, landscape30.x, 1e-3f)
        assertEquals((745.2f * 3.0f - 1650f) * 0.5f, landscape30.y, 1e-3f)
    }

    @Test
    fun `panning past edge experiences rubber-band resistance and never exceeds overdrag cap`() {
        var state = PreviewTransformState(scale = 2.0f, offset = Offset.Zero)
        val maxOff = FilterPreviewTransform.computeMaxOffset(2.0f, portraitViewport)

        // Move straight to right edge (+maxOff.x) and try pushing +1200px beyond it
        state = FilterPreviewTransform.applyGestureStep(
            current = state,
            zoomChange = 1f,
            panChange = Offset(maxOff.x, 0f),
            centroidFromStageCenter = Offset.Zero,
            viewport = portraitViewport
        )
        assertEquals(maxOff.x, state.offset.x, 1e-2f)

        repeat(10) {
            state = FilterPreviewTransform.applyGestureStep(
                current = state,
                zoomChange = 1f,
                panChange = Offset(120f, 0f),
                centroidFromStageCenter = Offset.Zero,
                viewport = portraitViewport
            )
        }

        val maxHardLimit = maxOff.x + portraitViewport.maxOvershootPx
        assertTrue("Overdrag must exceed hard edge softly", state.offset.x > maxOff.x)
        assertTrue("Overdrag must never exceed maxHardLimit", state.offset.x <= maxHardLimit + 1e-3f)

        // Reversing inward recovers 1:1 immediately instead of sticking
        val beforeReverse = state.offset.x
        val reversed = FilterPreviewTransform.applyGestureStep(
            current = state,
            zoomChange = 1f,
            panChange = Offset(-20f, 0f),
            centroidFromStageCenter = Offset.Zero,
            viewport = portraitViewport
        )
        assertEquals(beforeReverse - 20f, reversed.offset.x, 1e-2f)
    }

    @Test
    fun `pinching below 1x allows damped under-zoom and clampSettledState bounces back to centered fit`() {
        var state = PreviewTransformState(scale = 1.0f, offset = Offset.Zero)
        repeat(8) {
            state = FilterPreviewTransform.applyGestureStep(
                current = state,
                zoomChange = 0.85f,
                panChange = Offset(15f, -10f),
                centroidFromStageCenter = Offset.Zero,
                viewport = portraitViewport
            )
        }

        assertTrue("Under-zoom during touch must be > 0.78f floor", state.scale >= LayerTransformRouter.ScaleLimits.MIN_FILTER_RUBBER_SCALE - 1e-4f)
        assertTrue("Under-zoom during touch must be < 1.0f", state.scale < 1.0f)

        val settled = FilterPreviewTransform.clampSettledState(state, portraitViewport)
        assertEquals(1.0f, settled.scale, 1e-4f)
        assertEquals(Offset.Zero, settled.offset)
    }

    @Test
    fun `pinching above max scale softens beyond 8x and settles cleanly clamped to 8x`() {
        var state = PreviewTransformState(scale = 8.0f, offset = Offset(3000f, -4000f))
        state = PreviewTransformState(
            scale = 8.0f,
            offset = FilterPreviewTransform.clampOffset(state.offset, 8.0f, portraitViewport)
        )

        repeat(6) {
            state = FilterPreviewTransform.applyGestureStep(
                current = state,
                zoomChange = 1.25f,
                panChange = Offset.Zero,
                centroidFromStageCenter = Offset.Zero,
                viewport = portraitViewport
            )
        }

        assertTrue("Active rubber zoom must remain <= 10f ceiling", state.scale <= LayerTransformRouter.ScaleLimits.MAX_FILTER_RUBBER_SCALE + 1e-4f)
        assertTrue("Active rubber zoom must go softly past 8f", state.scale > 8.0f)

        val settled = FilterPreviewTransform.clampSettledState(state, portraitViewport)
        assertEquals(8.0f, settled.scale, 1e-4f)
        val maxOff8 = FilterPreviewTransform.computeMaxOffset(8.0f, portraitViewport)
        assertTrue(settled.offset.x <= maxOff8.x + 1e-3f && settled.offset.x >= -maxOff8.x - 1e-3f)
        assertTrue(settled.offset.y <= maxOff8.y + 1e-3f && settled.offset.y >= -maxOff8.y - 1e-3f)
    }

    @Test
    fun `double tap toggles smoothly between centered 1x fit and clamped 2_5x focal zoom`() {
        val cornerTap = Offset(960f, 180f) // near top-right of 1080x1650 stage
        val zoomInTarget = FilterPreviewTransform.computeDoubleTapTarget(
            current = PreviewTransformState(scale = 1.0f, offset = Offset.Zero),
            tapPositionInStage = cornerTap,
            viewport = portraitViewport
        )
        assertEquals(LayerTransformRouter.ScaleLimits.DOUBLE_TAP_FILTER_PREVIEW_SCALE, zoomInTarget.scale, 1e-4f)

        val maxOff = FilterPreviewTransform.computeMaxOffset(zoomInTarget.scale, portraitViewport)
        assertTrue(zoomInTarget.offset.x in -maxOff.x..maxOff.x)
        assertTrue(zoomInTarget.offset.y in -maxOff.y..maxOff.y)
        // Top-right tap pans image down-left (negative X, positive Y)
        assertTrue(zoomInTarget.offset.x < 0f)
        assertTrue(zoomInTarget.offset.y > 0f)

        val zoomOutTarget = FilterPreviewTransform.computeDoubleTapTarget(
            current = zoomInTarget,
            tapPositionInStage = cornerTap,
            viewport = portraitViewport
        )
        assertEquals(1.0f, zoomOutTarget.scale, 1e-4f)
        assertEquals(Offset.Zero, zoomOutTarget.offset)
    }
}
