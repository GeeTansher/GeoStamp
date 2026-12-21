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

class EditHistory(initial: Draft) {
    private val past = ArrayDeque<Draft>()
    private val future = ArrayDeque<Draft>()
    private var group: String? = null
    private var lastTime = 0L
    var current = initial
        private set
    val canUndo get() = past.isNotEmpty()
    val canRedo get() = future.isNotEmpty()

    fun record(next: Draft, key: String? = null, now: Long = 0) {
        if (current == next) return
        if (key == null || group != key || now - lastTime > 800L) {
            if (past.size == 30) past.removeFirst()
            past.addLast(current)
        }
        current = next
        group = key
        lastTime = now
        future.clear()
    }

    fun finish() { group = null }

    fun undo() {
        finish()
        if (!canUndo) return
        future.addLast(current)
        current = past.removeLast()
    }

    fun redo() {
        finish()
        if (!canRedo) return
        past.addLast(current)
        current = future.removeLast()
    }
}
