package com.tulip.app.data.history

import com.tulip.app.data.model.GestureTarget
import com.tulip.app.data.model.Transform2D

/**
 * Represents an undoable/redoable state mutation in the Tulip Editor.
 */
sealed interface EditorAction {
    data class TransformChange(
        val target: GestureTarget,
        val before: Transform2D,
        val after: Transform2D
    ) : EditorAction
}
