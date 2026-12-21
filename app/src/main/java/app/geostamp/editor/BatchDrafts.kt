package app.geostamp.editor

import android.net.Uri
import app.geostamp.photo.PhotoCrop
import app.geostamp.stamp.StampDesign
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

// The stamp can be linked, but the crop always belongs to the photo being viewed.
internal class BatchDrafts(
    val photos: List<Uri>,
    private var initialDesign: StampDesign,
    private val readDetails: (Uri) -> StampDetails,
) {
    private val stamps = mutableMapOf<Uri, Draft>()
    private val crops = mutableMapOf<Uri, PhotoCrop>()
    var source: Uri? = null
        private set

    fun preview(photo: Uri): Draft? =
        stamps[source ?: photo]?.copy(crop = crops[photo] ?: PhotoCrop.Full)

    suspend fun resolve(photo: Uri): Draft {
        preview(photo)?.let { return it }
        val details = withContext(Dispatchers.IO) {
            try {
                readDetails(photo)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                StampDetails.now().copy(batchTimeSource = BatchTimeSource.IMPORT)
            }
        }
        stamps[photo] = Draft(details, initialDesign)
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
