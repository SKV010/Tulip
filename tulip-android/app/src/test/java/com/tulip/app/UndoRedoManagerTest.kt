package com.tulip.app

import androidx.compose.ui.geometry.Offset
import com.tulip.app.data.history.EditorAction
import com.tulip.app.data.history.UndoRedoManager
import com.tulip.app.data.model.GestureTarget
import com.tulip.app.data.model.Transform2D
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UndoRedoManagerTest {

    private fun createTransformAction(
        target: GestureTarget = GestureTarget.IMAGE,
        scaleBefore: Float = 1.0f,
        scaleAfter: Float = 1.5f,
        offsetBefore: Offset = Offset.Zero,
        offsetAfter: Offset = Offset(10f, 20f)
    ): EditorAction.TransformChange {
        return EditorAction.TransformChange(
            target = target,
            before = Transform2D(scale = scaleBefore, offset = offsetBefore),
            after = Transform2D(scale = scaleAfter, offset = offsetAfter)
        )
    }

    @Test
    fun testPush() {
        val manager = UndoRedoManager(maxCapacity = 30)
        assertFalse(manager.canUndo)
        assertFalse(manager.canRedo)
        assertEquals(0, manager.undoCount)

        val action = createTransformAction()
        val pushed = manager.push(action)

        assertTrue(pushed)
        assertTrue(manager.canUndo)
        assertFalse(manager.canRedo)
        assertEquals(1, manager.undoCount)
    }

    @Test
    fun testUndo() {
        val manager = UndoRedoManager(maxCapacity = 30)
        val action = createTransformAction(scaleBefore = 1.0f, scaleAfter = 2.0f)
        manager.push(action)

        assertTrue(manager.canUndo)
        val undone = manager.undo()

        assertNotNull(undone)
        assertEquals(action, undone)
        assertFalse(manager.canUndo)
        assertTrue(manager.canRedo)
        assertEquals(0, manager.undoCount)
        assertEquals(1, manager.redoCount)

        // Further undo should return null
        assertNull(manager.undo())
    }

    @Test
    fun testRedo() {
        val manager = UndoRedoManager(maxCapacity = 30)
        val action = createTransformAction(scaleBefore = 1.0f, scaleAfter = 2.0f)
        manager.push(action)
        manager.undo()

        assertTrue(manager.canRedo)
        val redone = manager.redo()

        assertNotNull(redone)
        assertEquals(action, redone)
        assertTrue(manager.canUndo)
        assertFalse(manager.canRedo)
        assertEquals(1, manager.undoCount)
        assertEquals(0, manager.redoCount)

        // Further redo should return null
        assertNull(manager.redo())
    }

    @Test
    fun testRedoClearedAfterNewAction() {
        val manager = UndoRedoManager(maxCapacity = 30)
        val action1 = createTransformAction(scaleBefore = 1.0f, scaleAfter = 2.0f)
        val action2 = createTransformAction(scaleBefore = 2.0f, scaleAfter = 2.5f)

        manager.push(action1)
        manager.undo() // Redo stack now contains action1
        assertTrue(manager.canRedo)
        assertEquals(1, manager.redoCount)

        // Pushing a new action must clear redo stack
        manager.push(action2)
        assertFalse(manager.canRedo)
        assertEquals(0, manager.redoCount)
        assertEquals(1, manager.undoCount)

        // Undoing should return action2, not action1
        val undone = manager.undo()
        assertEquals(action2, undone)
    }

    @Test
    fun testCapAt30() {
        val manager = UndoRedoManager(maxCapacity = 30)

        // Push 35 distinct actions
        for (i in 1..35) {
            val action = createTransformAction(
                scaleBefore = i.toFloat(),
                scaleAfter = (i + 1).toFloat()
            )
            manager.push(action)
        }

        // Cap must be strictly enforced at 30
        assertEquals(30, manager.undoCount)

        // The oldest 5 actions (1..5) should have been evicted.
        // Undoing 30 times should yield action 35 down to 6.
        for (i in 35 downTo 6) {
            val undone = manager.undo() as? EditorAction.TransformChange
            assertNotNull("Expected action for i=$i", undone)
            assertEquals(i.toFloat(), undone!!.before.scale, 0.001f)
            assertEquals((i + 1).toFloat(), undone.after.scale, 0.001f)
        }

        // Stack should now be exhausted
        assertEquals(0, manager.undoCount)
        assertFalse(manager.canUndo)
        assertNull(manager.undo())
    }

    @Test
    fun testIdentityActionIgnored() {
        val manager = UndoRedoManager(maxCapacity = 30)
        val identicalAction = EditorAction.TransformChange(
            target = GestureTarget.IMAGE,
            before = Transform2D(scale = 1.0f, offset = Offset(10f, 10f)),
            after = Transform2D(scale = 1.0f, offset = Offset(10f, 10f))
        )

        val pushed = manager.push(identicalAction)
        assertFalse(pushed)
        assertEquals(0, manager.undoCount)
        assertFalse(manager.canUndo)
    }
}
