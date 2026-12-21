package app.geostamp.editor

import android.net.Uri
import app.geostamp.photo.PhotoCrop
import app.geostamp.stamp.StampDesign

// The stamp can be linked, but the crop always belongs to the photo being viewed.
internal class BatchDrafts(val photos: List<Uri>, private var initialDesign: StampDesign) {
    private val stamps = mutableMapOf<Uri, Draft>()
    private val crops = mutableMapOf<Uri, PhotoCrop>()
    var source: Uri? = null
        private set

    fun preview(photo: Uri): Draft? =
        stamps[source ?: photo]?.copy(crop = crops[photo] ?: PhotoCrop.Full)

    fun initialize(photo: Uri, details: StampDetails): Draft {
        stamps.putIfAbsent(photo, Draft(details, initialDesign))
        return requireNotNull(preview(photo))
    }

    fun update(photo: Uri, draft: Draft) {
        stamps[source ?: photo] = draft.copy(crop = PhotoCrop.Full)
        crops[photo] = draft.crop
    }

    fun link(photo: Uri?) {
        require(photo == null || photo in stamps)
        source = photo
    }

    fun applyDesign(design: StampDesign) {
        initialDesign = design
        stamps.replaceAll { _, draft -> draft.copy(design = design) }
    }
}
