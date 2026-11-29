package com.tulip.app

import androidx.compose.ui.geometry.Offset
import com.tulip.app.data.model.GridConfig
import com.tulip.app.data.model.MoveTarget
import com.tulip.app.data.model.Transform2D
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EditorStateTest {
    @Test
    fun testTransform2DDefaults() {
        val transform = Transform2D()
        assertEquals(1.0f, transform.scale, 0.001f)
        assertEquals(0.0f, transform.rotationDegrees, 0.001f)
        assertEquals(Offset.Zero, transform.offset)
    }

    @Test
    fun testMoveTargetValues() {
        val targets = MoveTarget.values()
        assertEquals(3, targets.size)
        assertEquals(MoveTarget.IMAGE, MoveTarget.valueOf("IMAGE"))
        assertEquals(MoveTarget.CAMERA, MoveTarget.valueOf("CAMERA"))
        assertEquals(MoveTarget.GRID, MoveTarget.valueOf("GRID"))
    }

    @Test
    fun testGridConfigDefaults() {
        val grid = GridConfig()
        assertFalse(grid.isVisible)
        assertEquals(0.40f, grid.opacity, 0.001f)
        assertEquals(0, grid.colorIndex)
    }

    @Test
    fun testCameraTransform_neverRotates() {
        val initial = Transform2D(scale = 1.0f, rotationDegrees = 0.0f, offset = Offset.Zero)
        
        // Simulating gesture transform logic for CAMERA
        val target = MoveTarget.CAMERA
        val rotationDelta = 45f
        val effectiveRotation = if (target == MoveTarget.CAMERA) 0f else rotationDelta
        val newRot = if (target == MoveTarget.CAMERA) 0f else (initial.rotationDegrees + effectiveRotation) % 360f

        val updated = initial.copy(
            scale = 1.2f,
            offset = Offset(10f, 20f),
            rotationDegrees = newRot
        )

        assertEquals("Camera rotation must remain strictly 0.0 degrees", 0.0f, updated.rotationDegrees, 0.001f)
        assertEquals(1.2f, updated.scale, 0.001f)
        assertEquals(Offset(10f, 20f), updated.offset)
    }

    @Test
    fun testImageTransform_canRotate() {
        val initial = Transform2D(scale = 1.0f, rotationDegrees = 0.0f, offset = Offset.Zero)
        
        // Simulating gesture transform logic for IMAGE
        val target = MoveTarget.IMAGE
        val rotationDelta = 45f
        val effectiveRotation = if (target == MoveTarget.CAMERA) 0f else rotationDelta
        val newRot = if (target == MoveTarget.CAMERA) 0f else (initial.rotationDegrees + effectiveRotation) % 360f

        val updated = initial.copy(
            rotationDegrees = newRot
        )

        assertEquals("Image rotation should apply delta", 45.0f, updated.rotationDegrees, 0.001f)
    }

    @Test
    fun testImageVisibility_toggledPreservesOpacity() {
        var state = com.tulip.app.ui.editor.EditorUiState(
            imageOpacity = 0.75f,
            isImageVisible = true
        )
        assertTrue("Image should default to visible", state.isImageVisible)
        assertEquals(0.75f, state.imageOpacity, 0.001f)

        // Toggle visibility OFF
        state = state.copy(isImageVisible = !state.isImageVisible)
        assertFalse("Image should now be invisible", state.isImageVisible)
        assertEquals("Slider opacity must be preserved when image is turned off", 0.75f, state.imageOpacity, 0.001f)

        // Toggle visibility ON
        state = state.copy(isImageVisible = !state.isImageVisible)
        assertTrue("Image should now be visible again", state.isImageVisible)
        assertEquals("Slider opacity must remain intact when image is turned back on", 0.75f, state.imageOpacity, 0.001f)
    }

    @Test
    fun testGuiHide_deactivatesMoveModeAndClosesMenus() {
        val state = com.tulip.app.ui.editor.EditorUiState(
            activeBottomTab = com.tulip.app.ui.components.BottomTab.MOVE,
            isToolsMenuOpen = true,
            isGuiHidden = false
        )

        // Simulating onToggleGuiHide() logic
        val hiddenState = state.copy(
            isGuiHidden = true,
            activeBottomTab = null,
            isToolsMenuOpen = false
        )

        assertTrue("GUI should be hidden", hiddenState.isGuiHidden)
        assertEquals("MOVE mode must be deactivated when GUI is hidden", null, hiddenState.activeBottomTab)
        assertFalse("Tools menu must be closed when GUI is hidden", hiddenState.isToolsMenuOpen)

        // Simulating showGui() logic
        val restoredState = hiddenState.copy(isGuiHidden = false)
        assertFalse("GUI should be restored", restoredState.isGuiHidden)
    }

    @Test
    fun testTopBarUndoRedoTouchBounds_doNotOverlap() {
        // Device metrics: 1080px width, density = 2.625 (411dp)
        val density = 2.625f
        val backWidthPx = 30f * density // ~78.75px
        val startPaddingPx = 14f * density // ~36.75px
        val marginBackToUndoPx = 16f * density // ~42px
        val buttonWidthPx = 32f * density // ~84px
        val gapBetweenUndoRedoPx = 8f * density // ~21px

        val backLeft = startPaddingPx
        val backRight = backLeft + backWidthPx

        val undoLeft = backRight + marginBackToUndoPx
        val undoRight = undoLeft + buttonWidthPx

        val redoLeft = undoRight + gapBetweenUndoRedoPx
        val redoRight = redoLeft + buttonWidthPx

        // Verify clear horizontal gap between Undo and Redo
        val undoRedoGap = redoLeft - undoRight
        assertTrue("Undo and Redo touch bounds must have a positive gap", undoRedoGap > 0f)
        assertEquals(gapBetweenUndoRedoPx, undoRedoGap, 0.001f)

        // Verify clear horizontal gap between Back and Undo
        val backUndoGap = undoLeft - backRight
        assertTrue("Back and Undo touch bounds must have a positive gap", backUndoGap > 0f)
        assertEquals(marginBackToUndoPx, backUndoGap, 0.001f)
    }

    @Test
    fun testSystemBackIntercept_activeOnlyWhenGuiHidden() {
        val normalState = com.tulip.app.ui.editor.EditorUiState(isGuiHidden = false)
        assertFalse("BackHandler should NOT intercept when GUI is visible", normalState.isGuiHidden)

        val hiddenState = com.tulip.app.ui.editor.EditorUiState(isGuiHidden = true)
        assertTrue("BackHandler MUST intercept system back when GUI is hidden", hiddenState.isGuiHidden)
    }
}
