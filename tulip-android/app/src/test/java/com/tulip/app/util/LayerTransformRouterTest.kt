package com.tulip.app.util

import androidx.compose.ui.geometry.Offset
import com.tulip.app.data.history.EditorAction
import com.tulip.app.data.history.UndoRedoManager
import com.tulip.app.data.model.EditorTransforms
import com.tulip.app.data.model.GestureTarget
import com.tulip.app.data.model.MoveTarget
import com.tulip.app.data.model.Transform2D
import com.tulip.app.ui.components.BottomTab
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LayerTransformRouterTest {

    // --- 1. Target Resolution for Every Tab & Target ---

    @Test
    fun testResolveGestureTarget_outsideMoveMode_alwaysRoutesToTeam() {
        // null tab (collapsed / default)
        assertEquals(
            GestureTarget.TEAM,
            LayerTransformRouter.resolveGestureTarget(activeBottomTab = null, activeMoveTarget = MoveTarget.IMAGE)
        )
        assertEquals(
            GestureTarget.TEAM,
            LayerTransformRouter.resolveGestureTarget(activeBottomTab = null, activeMoveTarget = MoveTarget.CAMERA)
        )
        assertEquals(
            GestureTarget.TEAM,
            LayerTransformRouter.resolveGestureTarget(activeBottomTab = null, activeMoveTarget = MoveTarget.GRID)
        )

        // OPACITY tab
        assertEquals(
            GestureTarget.TEAM,
            LayerTransformRouter.resolveGestureTarget(activeBottomTab = BottomTab.OPACITY, activeMoveTarget = MoveTarget.IMAGE)
        )
        assertEquals(
            GestureTarget.TEAM,
            LayerTransformRouter.resolveGestureTarget(activeBottomTab = BottomTab.OPACITY, activeMoveTarget = MoveTarget.CAMERA)
        )
        assertEquals(
            GestureTarget.TEAM,
            LayerTransformRouter.resolveGestureTarget(activeBottomTab = BottomTab.OPACITY, activeMoveTarget = MoveTarget.GRID)
        )
    }

    @Test
    fun testResolveGestureTarget_insideMoveMode_routesToChosenTarget() {
        assertEquals(
            GestureTarget.IMAGE,
            LayerTransformRouter.resolveGestureTarget(activeBottomTab = BottomTab.MOVE, activeMoveTarget = MoveTarget.IMAGE)
        )
        assertEquals(
            GestureTarget.CAMERA,
            LayerTransformRouter.resolveGestureTarget(activeBottomTab = BottomTab.MOVE, activeMoveTarget = MoveTarget.CAMERA)
        )
        assertEquals(
            GestureTarget.GRID,
            LayerTransformRouter.resolveGestureTarget(activeBottomTab = BottomTab.MOVE, activeMoveTarget = MoveTarget.GRID)
        )
    }

    // --- 2. Pan, Zoom, Twist in Team Mode ---

    @Test
    fun testTeamMode_panAndZoomApply_twistIgnored() {
        val initial = EditorTransforms()

        // 1-finger drag in Team mode
        val (target1, state1) = LayerTransformRouter.routeGestureTransform(
            currentTransforms = initial,
            activeBottomTab = null,
            activeMoveTarget = MoveTarget.IMAGE,
            pan = Offset(50f, -30f),
            zoom = 1f,
            rotation = 0f
        )
        assertEquals(GestureTarget.TEAM, target1)
        assertEquals(Offset(50f, -30f), state1.team.offset)
        assertEquals(1f, state1.team.scale, 0.001f)
        assertEquals(0f, state1.team.rotationDegrees, 0.001f)
        // Child layers remain unchanged
        assertEquals(Transform2D(), state1.image)
        assertEquals(Transform2D(), state1.camera)
        assertEquals(Transform2D(), state1.grid)

        // Pinch and twist in Team mode
        val (target2, state2) = LayerTransformRouter.routeGestureTransform(
            currentTransforms = state1,
            activeBottomTab = null,
            activeMoveTarget = MoveTarget.IMAGE,
            pan = Offset.Zero,
            zoom = 1.5f,
            rotation = 45f // Twist must be ignored
        )
        assertEquals(GestureTarget.TEAM, target2)
        assertEquals(1.5f, state2.team.scale, 0.001f)
        assertEquals("Team twist must be strictly ignored (0 rotation)", 0f, state2.team.rotationDegrees, 0.001f)
    }

    // --- 3. Camera Layer Rotation Lock ---

    @Test
    fun testCameraTarget_neverRotates() {
        val initial = EditorTransforms()

        val (target, state) = LayerTransformRouter.routeGestureTransform(
            currentTransforms = initial,
            activeBottomTab = BottomTab.MOVE,
            activeMoveTarget = MoveTarget.CAMERA,
            pan = Offset(10f, 20f),
            zoom = 1.2f,
            rotation = 90f // Attempt twist on camera
        )

        assertEquals(GestureTarget.CAMERA, target)
        assertEquals("Camera rotation must remain strictly 0.0 degrees", 0f, state.camera.rotationDegrees, 0.001f)
        assertEquals(1.2f, state.camera.scale, 0.001f)
        assertEquals(Offset(10f, 20f), state.camera.offset)
        // Team and other layers unchanged
        assertEquals(Transform2D(), state.team)
        assertEquals(Transform2D(), state.image)
        assertEquals(Transform2D(), state.grid)
    }

    // --- 4. Image and Grid Rotate Freely ---

    @Test
    fun testImageAndGrid_twistRotates() {
        val initial = EditorTransforms()

        // Twist IMAGE
        val (targetImg, stateImg) = LayerTransformRouter.routeGestureTransform(
            currentTransforms = initial,
            activeBottomTab = BottomTab.MOVE,
            activeMoveTarget = MoveTarget.IMAGE,
            pan = Offset.Zero,
            zoom = 1f,
            rotation = 35f
        )
        assertEquals(GestureTarget.IMAGE, targetImg)
        assertEquals(35f, stateImg.image.rotationDegrees, 0.001f)

        // Twist GRID with negative rotation
        val (targetGrid, stateGrid) = LayerTransformRouter.routeGestureTransform(
            currentTransforms = initial,
            activeBottomTab = BottomTab.MOVE,
            activeMoveTarget = MoveTarget.GRID,
            pan = Offset.Zero,
            zoom = 1f,
            rotation = -40f
        )
        assertEquals(GestureTarget.GRID, targetGrid)
        assertEquals(320f, stateGrid.grid.rotationDegrees, 0.001f)
    }

    // --- 5. Scale Limits & Clamping ---

    @Test
    fun testScaleClamping_forAllTargets() {
        val initial = EditorTransforms()

        // TEAM clamp [0.2, 40.0]
        val clampedTeamMin = LayerTransformRouter.applyTransform(
            current = initial.team,
            target = GestureTarget.TEAM,
            pan = Offset.Zero,
            zoom = 0.05f, // Below 0.2
            rotation = 0f
        )
        assertEquals(0.2f, clampedTeamMin.scale, 0.001f)

        val clampedTeamMax = LayerTransformRouter.applyTransform(
            current = initial.team,
            target = GestureTarget.TEAM,
            pan = Offset.Zero,
            zoom = 100f, // Above 40.0
            rotation = 0f
        )
        assertEquals(40.0f, clampedTeamMax.scale, 0.001f)

        // IMAGE clamp [0.1, 80.0]
        val clampedImgMin = LayerTransformRouter.applyTransform(
            current = initial.image,
            target = GestureTarget.IMAGE,
            pan = Offset.Zero,
            zoom = 0.01f, // Below 0.1
            rotation = 0f
        )
        assertEquals(0.1f, clampedImgMin.scale, 0.001f)

        val clampedImgMax = LayerTransformRouter.applyTransform(
            current = initial.image,
            target = GestureTarget.IMAGE,
            pan = Offset.Zero,
            zoom = 200f, // Above 80.0
            rotation = 0f
        )
        assertEquals(80.0f, clampedImgMax.scale, 0.001f)

        // CAMERA clamp [0.4, 20.0]
        val clampedCamMin = LayerTransformRouter.applyTransform(
            current = initial.camera,
            target = GestureTarget.CAMERA,
            pan = Offset.Zero,
            zoom = 0.1f, // Below 0.4
            rotation = 0f
        )
        assertEquals(0.4f, clampedCamMin.scale, 0.001f)

        val clampedCamMax = LayerTransformRouter.applyTransform(
            current = initial.camera,
            target = GestureTarget.CAMERA,
            pan = Offset.Zero,
            zoom = 50f, // Above 20.0
            rotation = 0f
        )
        assertEquals(20.0f, clampedCamMax.scale, 0.001f)

        // GRID clamp [0.4, 40.0]
        val clampedGridMin = LayerTransformRouter.applyTransform(
            current = initial.grid,
            target = GestureTarget.GRID,
            pan = Offset.Zero,
            zoom = 0.1f, // Below 0.4
            rotation = 0f
        )
        assertEquals(0.4f, clampedGridMin.scale, 0.001f)

        val clampedGridMax = LayerTransformRouter.applyTransform(
            current = initial.grid,
            target = GestureTarget.GRID,
            pan = Offset.Zero,
            zoom = 100f, // Above 40.0
            rotation = 0f
        )
        assertEquals(40.0f, clampedGridMax.scale, 0.001f)
    }

    @Test
    fun testExtremeTransformComposition() {
        // Extreme scale composition: team at 40x, image at 80x -> 3200x total scale
        val parent = Transform2D(scale = 40.0f, rotationDegrees = 0f, offset = Offset(100f, 50f))
        val child = Transform2D(scale = 80.0f, rotationDegrees = 45f, offset = Offset(10f, 5f))

        val composed = LayerTransformRouter.composeTransforms(parent, child)

        assertEquals(3200.0f, composed.scale, 0.001f)
        assertEquals(45f, composed.rotationDegrees, 0.001f)
        // finalOffset = parent.offset + parent.scale * child.offset
        // x = 100 + 40 * 10 = 500
        // y = 50 + 40 * 5 = 250
        assertEquals(Offset(500f, 250f), composed.offset)

        // Extreme zoom out composition: team at 0.2x, image at 0.1x -> 0.02x total scale
        val parentMin = Transform2D(scale = 0.2f, rotationDegrees = 0f, offset = Offset.Zero)
        val childMin = Transform2D(scale = 0.1f, rotationDegrees = 0f, offset = Offset.Zero)
        val composedMin = LayerTransformRouter.composeTransforms(parentMin, childMin)
        assertEquals(0.02f, composedMin.scale, 0.0001f)
    }

    @Test
    fun testOffsetClamping_preventsInfiniteTranslation() {
        val initial = Transform2D(scale = 1.0f, rotationDegrees = 0f, offset = Offset.Zero)

        val extremePan = LayerTransformRouter.applyTransform(
            current = initial,
            target = GestureTarget.IMAGE,
            pan = Offset(50_000f, -80_000f),
            zoom = 1.0f,
            rotation = 0f
        )

        val expectedMaxX = LayerTransformRouter.PanningBounds.calculateMaxOffset(1.0f, LayerTransformRouter.PanningBounds.DEFAULT_STAGE_WIDTH)
        val expectedMaxY = LayerTransformRouter.PanningBounds.calculateMaxOffset(1.0f, LayerTransformRouter.PanningBounds.DEFAULT_STAGE_HEIGHT)
        assertEquals(expectedMaxX, extremePan.offset.x, 0.001f)
        assertEquals(-expectedMaxY, extremePan.offset.y, 0.001f)
    }

    // --- 6. Scale Around Centroid Math ---

    @Test
    fun testScaleAroundCentroid_anchorsPointUnderGesture() {
        val current = Transform2D(scale = 1.0f, rotationDegrees = 0f, offset = Offset.Zero)
        val centroid = Offset(200f, 100f) // Pinch centered at (200, 100) relative to viewport center

        // Zoom 2x around centroid
        val updated = LayerTransformRouter.applyTransform(
            current = current,
            target = GestureTarget.TEAM,
            pan = Offset.Zero,
            zoom = 2.0f,
            rotation = 0f,
            centroid = centroid
        )

        assertEquals(2.0f, updated.scale, 0.001f)
        // With scale 2x, point P=(200, 100) at screen position 200 should remain at 200:
        // P * 2 + offset = 200 => 200 * 2 + offset = 200 => offset = -200
        assertEquals(Offset(-200f, -100f), updated.offset)
    }

    // --- 7. Parent Transform Composition Math ---

    @Test
    fun testComposeTransforms_mathematicalAccuracy() {
        val parent = Transform2D(scale = 2.0f, rotationDegrees = 0f, offset = Offset(100f, 50f))
        val child = Transform2D(scale = 1.5f, rotationDegrees = 30f, offset = Offset(20f, -10f))

        val composed = LayerTransformRouter.composeTransforms(parent, child)

        assertEquals(3.0f, composed.scale, 0.001f) // 2.0 * 1.5
        assertEquals(30f, composed.rotationDegrees, 0.001f)
        // finalOffset = parent.offset + parent.scale * child.offset
        // x = 100 + 2.0 * 20 = 140
        // y = 50 + 2.0 * (-10) = 30
        assertEquals(Offset(140f, 30f), composed.offset)
    }

    // --- 8. Undo / Redo Ordering with Mixed Team & Layer Entries ---

    @Test
    fun testUndoRedo_mixedTeamAndLayerEntries() {
        val undoRedo = UndoRedoManager(maxCapacity = 30)
        var transforms = EditorTransforms()

        // 1. Team Pan Gesture outside MOVE mode
        val t0 = transforms.team
        val (_, s1) = LayerTransformRouter.routeGestureTransform(
            currentTransforms = transforms,
            activeBottomTab = null,
            activeMoveTarget = MoveTarget.IMAGE,
            pan = Offset(100f, 50f),
            zoom = 1f,
            rotation = 0f
        )
        undoRedo.push(
            EditorAction.TransformChange(
                target = GestureTarget.TEAM,
                before = t0,
                after = s1.team
            )
        )
        transforms = s1

        // 2. Enter MOVE mode, twist IMAGE layer
        val img0 = transforms.image
        val (_, s2) = LayerTransformRouter.routeGestureTransform(
            currentTransforms = transforms,
            activeBottomTab = BottomTab.MOVE,
            activeMoveTarget = MoveTarget.IMAGE,
            pan = Offset.Zero,
            zoom = 1f,
            rotation = 45f
        )
        undoRedo.push(
            EditorAction.TransformChange(
                target = GestureTarget.IMAGE,
                before = img0,
                after = s2.image
            )
        )
        transforms = s2

        // 3. Switch target to CAMERA, scale CAMERA layer
        val cam0 = transforms.camera
        val (_, s3) = LayerTransformRouter.routeGestureTransform(
            currentTransforms = transforms,
            activeBottomTab = BottomTab.MOVE,
            activeMoveTarget = MoveTarget.CAMERA,
            pan = Offset.Zero,
            zoom = 1.8f,
            rotation = 0f
        )
        undoRedo.push(
            EditorAction.TransformChange(
                target = GestureTarget.CAMERA,
                before = cam0,
                after = s3.camera
            )
        )
        transforms = s3

        // Verify current states
        assertEquals(Offset(100f, 50f), transforms.team.offset)
        assertEquals(45f, transforms.image.rotationDegrees, 0.001f)
        assertEquals(1.8f, transforms.camera.scale, 0.001f)
        assertEquals(3, undoRedo.undoCount)

        // Undo 1: should revert CAMERA back to scale 1.0f
        val a1 = undoRedo.undo() as EditorAction.TransformChange
        assertEquals(GestureTarget.CAMERA, a1.target)
        transforms = transforms.withTransform(a1.target, a1.before)
        assertEquals(1.0f, transforms.camera.scale, 0.001f)
        assertEquals(45f, transforms.image.rotationDegrees, 0.001f)
        assertEquals(Offset(100f, 50f), transforms.team.offset)

        // Undo 2: should revert IMAGE rotation back to 0f
        val a2 = undoRedo.undo() as EditorAction.TransformChange
        assertEquals(GestureTarget.IMAGE, a2.target)
        transforms = transforms.withTransform(a2.target, a2.before)
        assertEquals(0f, transforms.image.rotationDegrees, 0.001f)
        assertEquals(Offset(100f, 50f), transforms.team.offset)

        // Undo 3: should revert TEAM offset back to Zero
        val a3 = undoRedo.undo() as EditorAction.TransformChange
        assertEquals(GestureTarget.TEAM, a3.target)
        transforms = transforms.withTransform(a3.target, a3.before)
        assertEquals(Offset.Zero, transforms.team.offset)

        // Redo 1: restores TEAM offset
        val r1 = undoRedo.redo() as EditorAction.TransformChange
        assertEquals(GestureTarget.TEAM, r1.target)
        transforms = transforms.withTransform(r1.target, r1.after)
        assertEquals(Offset(100f, 50f), transforms.team.offset)

        // Redo 2: restores IMAGE rotation
        val r2 = undoRedo.redo() as EditorAction.TransformChange
        assertEquals(GestureTarget.IMAGE, r2.target)
        transforms = transforms.withTransform(r2.target, r2.after)
        assertEquals(45f, transforms.image.rotationDegrees, 0.001f)

        // Redo 3: restores CAMERA scale
        val r3 = undoRedo.redo() as EditorAction.TransformChange
        assertEquals(GestureTarget.CAMERA, r3.target)
        transforms = transforms.withTransform(r3.target, r3.after)
        assertEquals(1.8f, transforms.camera.scale, 0.001f)
    }

    // --- 11. Dynamic Panning Limits (Phase G1b) ---

    @Test
    fun testCalculateMaxOffset_scalesFrom0_05To40() {
        val stageW = 1080f
        val stageH = 2000f

        // Scale 0.05 (micro zoom)
        val max005X = LayerTransformRouter.PanningBounds.calculateMaxOffset(0.05f, stageW)
        // Scaled half = 0.05 * 540 = 27; stage half = 540; delta = min(48, 0.25 * 54) = 13.5
        assertEquals(27f + 540f - 13.5f, max005X, 0.01f)

        // Scale 1.0 (normal)
        val max1X = LayerTransformRouter.PanningBounds.calculateMaxOffset(1.0f, stageW)
        // Scaled half = 540; stage half = 540; delta = 48
        assertEquals(540f + 540f - 48f, max1X, 0.01f)

        // Scale 20.0 (extreme team zoom)
        val max20X = LayerTransformRouter.PanningBounds.calculateMaxOffset(20.0f, stageW)
        val max20Y = LayerTransformRouter.PanningBounds.calculateMaxOffset(20.0f, stageH)
        // R_x = 20 * 540 = 10800; stage half = 540; delta = 48 -> 11292
        assertEquals(10800f + 540f - 48f, max20X, 0.01f)
        // R_y = 20 * 1000 = 20000; stage half = 1000; delta = 48 -> 20952
        assertEquals(20000f + 1000f - 48f, max20Y, 0.01f)

        // Scale 40.0 (extreme image zoom)
        val max40X = LayerTransformRouter.PanningBounds.calculateMaxOffset(40.0f, stageW)
        val max40Y = LayerTransformRouter.PanningBounds.calculateMaxOffset(40.0f, stageH)
        assertEquals(21600f + 540f - 48f, max40X, 0.01f)
        assertEquals(40000f + 1000f - 48f, max40Y, 0.01f)
    }

    @Test
    fun testEdgeReachability_at20xAnd40x() {
        val stageW = 1080f
        val stageH = 2000f

        // At 20x:
        val max20X = LayerTransformRouter.PanningBounds.calculateMaxOffset(20.0f, stageW)
        val max20Y = LayerTransformRouter.PanningBounds.calculateMaxOffset(20.0f, stageH)

        // Bringing Left Edge onto stage: offset must be +(R_x - stageW/2) = +10,260
        val leftEdgeOnStageX = 20f * (stageW / 2f) - (stageW / 2f)
        assertTrue("Left edge must be reachable at 20x", leftEdgeOnStageX <= max20X)

        // Bringing Right Edge onto stage: offset must be -(R_x - stageW/2) = -10,260
        val rightEdgeOnStageX = -leftEdgeOnStageX
        assertTrue("Right edge must be reachable at 20x", rightEdgeOnStageX >= -max20X)

        // Bringing Top Edge onto stage: offset must be +(R_y - stageH/2) = +19,000
        val topEdgeOnStageY = 20f * (stageH / 2f) - (stageH / 2f)
        assertTrue("Top edge must be reachable at 20x", topEdgeOnStageY <= max20Y)

        // Bringing Bottom Edge onto stage: offset must be -(R_y - stageH/2) = -19,000
        val bottomEdgeOnStageY = -topEdgeOnStageY
        assertTrue("Bottom edge must be reachable at 20x", bottomEdgeOnStageY >= -max20Y)

        // At 40x (max Team):
        val max40X = LayerTransformRouter.PanningBounds.calculateMaxOffset(40.0f, stageW)
        val max40Y = LayerTransformRouter.PanningBounds.calculateMaxOffset(40.0f, stageH)

        val left40X = 40f * (stageW / 2f) - (stageW / 2f)
        assertTrue("Left edge must be reachable at 40x", left40X <= max40X)

        val right40X = -left40X
        assertTrue("Right edge must be reachable at 40x", right40X >= -max40X)

        val top40Y = 40f * (stageH / 2f) - (stageH / 2f)
        assertTrue("Top edge must be reachable at 40x", top40Y <= max40Y)

        val bottom40Y = -top40Y
        assertTrue("Bottom edge must be reachable at 40x", bottom40Y >= -max40Y)

        // At 80x (max Image):
        val max80X = LayerTransformRouter.PanningBounds.calculateMaxOffset(80.0f, stageW)
        val max80Y = LayerTransformRouter.PanningBounds.calculateMaxOffset(80.0f, stageH)

        val left80X = 80f * (stageW / 2f) - (stageW / 2f)
        assertTrue("Left edge must be reachable at 80x", left80X <= max80X)

        val right80X = -left80X
        assertTrue("Right edge must be reachable at 80x", right80X >= -max80X)

        val top80Y = 80f * (stageH / 2f) - (stageH / 2f)
        assertTrue("Top edge must be reachable at 80x", top80Y <= max80Y)

        val bottom80Y = -top80Y
        assertTrue("Bottom edge must be reachable at 80x", bottom80Y >= -max80Y)
    }

    @Test
    fun testMinimumVisiblePortion_at0_1x() {
        val stageW = 1080f
        val stageH = 2000f

        val scale = 0.1f
        val maxOffsetX = LayerTransformRouter.PanningBounds.calculateMaxOffset(scale, stageW)

        // Simulate an extreme fling pan off to the right
        val extremeOffset = Offset(99999f, 99999f)
        val clamped = LayerTransformRouter.PanningBounds.clampOffset(extremeOffset, scale, stageW, stageH)

        assertEquals(maxOffsetX, clamped.x, 0.01f)

        // Calculate left edge of thumbnail at maximum clamped offset
        val thumbnailHalfWidth = scale * (stageW / 2f)
        val leftEdge = clamped.x - thumbnailHalfWidth
        val stageRightBorder = stageW / 2f

        // Visible portion remaining inside stage:
        val visibleWidth = stageRightBorder - leftEdge
        val totalThumbnailWidth = scale * stageW
        val visibleFraction = visibleWidth / totalThumbnailWidth

        assertTrue("At least 25% of the thumbnail must remain on screen at 0.1x", visibleFraction >= 0.249f)
        assertTrue("Visible width must be at least 25px", visibleWidth >= 25f)
    }

    @Test
    fun testComposedTransformExtremes_teamTimesLayer() {
        val stageW = 1080f
        val stageH = 2000f

        // Team 40x * Image 80x = 3200x composed
        val composed3200Scale = 40.0f * 80.0f
        val max3200X = LayerTransformRouter.PanningBounds.calculateMaxOffset(composed3200Scale, stageW)
        val max3200Y = LayerTransformRouter.PanningBounds.calculateMaxOffset(composed3200Scale, stageH)

        // 3200 * 540 = 1,728,000; + 540 - 48 = 1,728,492
        assertEquals(1728492f, max3200X, 1.0f)
        // 3200 * 1000 = 3,200,000; + 1000 - 48 = 3,200,952
        assertEquals(3200952f, max3200Y, 1.0f)

        val hugeOffset = Offset(5_000_000f, -5_000_000f)
        val clampedHuge = LayerTransformRouter.PanningBounds.clampOffset(hugeOffset, composed3200Scale, stageW, stageH)
        assertEquals(max3200X, clampedHuge.x, 0.01f)
        assertEquals(-max3200Y, clampedHuge.y, 0.01f)

        // Team 0.2x * Image 0.1x = 0.02x composed
        val composedMicroScale = 0.2f * 0.1f
        val maxMicroX = LayerTransformRouter.PanningBounds.calculateMaxOffset(composedMicroScale, stageW)
        // 0.02 * 540 = 10.8; + 540 - (0.25 * 21.6 = 5.4) = 545.4
        assertEquals(545.4f, maxMicroX, 0.01f)
    }

    @Test
    fun testRouteGestureTransform_clampsComposedPosition() {
        val stageW = 1080f
        val stageH = 2000f

        // When Image has non-zero offset and Team is panned
        val initial = EditorTransforms(
            team = Transform2D(scale = 20.0f, offset = Offset.Zero),
            image = Transform2D(scale = 1.0f, offset = Offset(100f, 0f))
        )

        // Fling Team horizontally by 50,000px
        val (target, updated) = LayerTransformRouter.routeGestureTransform(
            currentTransforms = initial,
            activeBottomTab = null,
            activeMoveTarget = MoveTarget.IMAGE,
            pan = Offset(50000f, 0f),
            zoom = 1f,
            rotation = 0f,
            stageWidth = stageW,
            stageHeight = stageH
        )

        assertEquals(GestureTarget.TEAM, target)

        // Check composed position: team.offset + team.scale * image.offset
        val composedX = updated.team.offset.x + updated.team.scale * updated.image.offset.x
        val maxComposedX = LayerTransformRouter.PanningBounds.calculateMaxOffset(20.0f * 1.0f, stageW)

        assertTrue(
            "Composed X ($composedX) must be clamped to <= max ($maxComposedX)",
            composedX <= maxComposedX + 0.01f
        )
    }
}
