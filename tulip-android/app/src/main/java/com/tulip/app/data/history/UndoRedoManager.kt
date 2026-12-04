package com.tulip.app.data.history

/**
 * Manages the undo/redo history stacks for the Tulip Editor.
 * Enforces an atomic 30-entry capacity limit and clears redo history
 * whenever a new action is performed.
 */
class UndoRedoManager(
    val maxCapacity: Int = 30
) {
    private val undoStack = ArrayDeque<EditorAction>()
    private val redoStack = ArrayDeque<EditorAction>()

    val canUndo: Boolean
        get() = undoStack.isNotEmpty()

    val canRedo: Boolean
        get() = redoStack.isNotEmpty()

    val undoCount: Int
        get() = undoStack.size

    val redoCount: Int
        get() = redoStack.size

    /**
     * Pushes a new action onto the undo stack.
     * If the action has no meaningful delta (e.g. before == after), it is ignored.
     * On push, any existing redo history is cleared and the undo stack is capped at [maxCapacity].
     */
    fun push(action: EditorAction): Boolean {
        if (action is EditorAction.TransformChange && action.before == action.after) {
            return false
        }
        while (undoStack.size >= maxCapacity) {
            undoStack.removeFirst()
        }
        undoStack.addLast(action)
        redoStack.clear()
        return true
    }

    /**
     * Reverts the most recent action and moves it onto the redo stack.
     * Returns the action to be reverted, or null if undo history is empty.
     */
    fun undo(): EditorAction? {
        if (undoStack.isEmpty()) return null
        val action = undoStack.removeLast()
        redoStack.addLast(action)
        return action
    }

    /**
     * Re-applies the most recently undone action and moves it back onto the undo stack.
     * Returns the action to be re-applied, or null if redo history is empty.
     */
    fun redo(): EditorAction? {
        if (redoStack.isEmpty()) return null
        val action = redoStack.removeLast()
        undoStack.addLast(action)
        return action
    }

    /**
     * Clears both undo and redo history.
     */
    fun clear() {
        undoStack.clear()
        redoStack.clear()
    }
}
