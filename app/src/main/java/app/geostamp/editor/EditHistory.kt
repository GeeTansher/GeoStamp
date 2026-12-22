package app.geostamp.editor

import app.geostamp.stamp.StampDesign
import app.geostamp.location.LocationMedia
import app.geostamp.photo.PhotoCrop

data class Draft(
    val details: StampDetails = StampDetails.now(),
    val design: StampDesign = StampDesign(),
    val media: LocationMedia? = null,
    val crop: PhotoCrop = PhotoCrop.Full,
) {
    fun withDetails(next: StampDetails) = copy(details = next, media = media?.takeIf { it.point == next.point })
    fun stamp() = details.stamp(media)
}

// A change that also touched the other photos of a batch, so undo and redo must replay it for all of them.
class BatchStep(val undo: () -> Unit, val redo: () -> Unit)

class EditHistory(initial: Draft) {
    private class Step(val draft: Draft, val batch: BatchStep? = null)

    private val past = ArrayDeque<Step>()
    private val future = ArrayDeque<Step>()
    private var step = Step(initial)
    private var group: String? = null
    private var lastTime = 0L
    val current get() = step.draft
    val canUndo get() = past.isNotEmpty()
    val canRedo get() = future.isNotEmpty()

    fun record(next: Draft, key: String? = null, now: Long = 0) {
        if (current == next) return
        if (key == null || group != key || now - lastTime > 800L) keep()
        step = Step(next)
        group = key
        lastTime = now
        future.clear()
    }

    fun mark(batch: BatchStep) {
        finish()
        keep()
        step = Step(current, batch)
        future.clear()
    }

    private fun keep() {
        if (past.size == 30) past.removeFirst()
        past.addLast(step)
    }

    fun finish() { group = null }

    fun undo(): BatchStep? {
        finish()
        if (!canUndo) return null
        val left = step
        future.addLast(left)
        step = past.removeLast()
        return left.batch
    }

    fun redo(): BatchStep? {
        finish()
        if (!canRedo) return null
        past.addLast(step)
        step = future.removeLast()
        return step.batch
    }
}
