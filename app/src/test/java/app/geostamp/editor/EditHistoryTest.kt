package app.geostamp.editor

import app.geostamp.stamp.StampDesign
import app.geostamp.stamp.StampPosition
import org.junit.Assert.*
import org.junit.Test

class EditHistoryTest {
    @Test fun batchStepsReplayOnlyWhenTheirOwnEntryIsLeftOrEntered() {
        val start = Draft()
        val history = EditHistory(start)
        val calls = mutableListOf<String>()
        val typed = start.copy(details = start.details.copy(title = "Delhi"))
        history.record(typed)
        history.mark(BatchStep({ calls += "undo" }, { calls += "redo" }))
        assertEquals(typed, history.current)
        history.undo()?.undo?.invoke()
        assertEquals(typed, history.current)
        history.undo()?.let { fail("Plain edits must not replay a batch step") }
        assertEquals(start, history.current)
        assertNull(history.redo())
        history.redo()?.redo?.invoke()
        assertEquals(listOf("undo", "redo"), calls)
    }

    @Test fun coalescesTypingAndGesturesWithoutLosingTheLastFrame() {
        val start = Draft()
        val history = EditHistory(start)
        val typed = start.copy(details = start.details.copy(title = "Delhi"))
        history.record(start.copy(details = start.details.copy(title = "D")), "title", 10L)
        history.record(typed, "title", 110L)
        val moved = typed.copy(design = StampDesign(StampPosition(1f, 0f, 0.7f, 45f)))
        history.record(typed.copy(design = StampDesign(StampPosition(0.3f, 0.5f))), "gesture")
        history.record(moved, "gesture")
        history.finish()
        history.undo()
        assertEquals(typed, history.current)
        history.undo()
        assertEquals(start, history.current)
        history.redo()
        history.redo()
        assertEquals(moved, history.current)
        history.undo()
        history.record(start)
        assertFalse(history.canRedo)
    }
}
