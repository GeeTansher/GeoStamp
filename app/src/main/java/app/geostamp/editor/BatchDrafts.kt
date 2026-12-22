package app.geostamp.editor

import android.net.Uri
import app.geostamp.photo.PhotoCrop
import app.geostamp.location.Place
import app.geostamp.stamp.StampDesign
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

// Every photo owns its stamp. Crops are stored separately because no batch operation may change them.
internal class BatchDrafts(
    photos: List<Uri>,
    private var initialDesign: StampDesign,
    private val readDetails: (Uri) -> StampDetails,
) {
    var photos = photos
        private set

    data class Snapshot(val stamps: Map<Uri, Draft>, val design: StampDesign)

    private val stamps = mutableMapOf<Uri, Draft>()
    private val crops = mutableMapOf<Uri, PhotoCrop>()

    val design get() = initialDesign

    fun preview(photo: Uri): Draft? = stamps[photo]?.copy(crop = crops[photo] ?: PhotoCrop.Full)

    // Edits saved earlier; photos without one are read from their metadata when first shown.
    fun load(saved: Map<Uri, Draft>) {
        saved.forEach { (photo, draft) -> update(photo, draft) }
    }

    // A photo that can no longer be opened is swapped for a new one, keeping its stamp and its place in the batch.
    fun replace(old: Uri, new: Uri) {
        photos = photos.map { if (it == old) new else it }
        stamps.remove(old)?.let { stamps[new] = it }
        crops.remove(old)
    }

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
        stamps[photo] = Draft(placed?.applyTo(details) ?: details, initialDesign)
        return requireNotNull(preview(photo))
    }

    fun update(photo: Uri, draft: Draft) {
        stamps[photo] = draft.copy(crop = PhotoCrop.Full)
        crops[photo] = draft.crop
    }

    fun snapshot() = Snapshot(stamps.toMap(), initialDesign)

    fun restore(snapshot: Snapshot) {
        stamps.clear()
        stamps.putAll(snapshot.stamps)
        initialDesign = snapshot.design
    }

    // Copies one photo's whole stamp, including location media, to every photo. Crops stay as they are.
    fun applyAll(draft: Draft) {
        val stamp = draft.copy(crop = PhotoCrop.Full)
        photos.forEach { stamps[it] = stamp }
        initialDesign = draft.design
    }

    fun applyDesign(design: StampDesign) {
        initialDesign = design
        stamps.replaceAll { _, draft -> draft.copy(design = design) }
    }

    // Every design an export would use, including the one given to photos that haven't been opened yet.
    fun designs(): Set<StampDesign> = stamps.values.mapTo(mutableSetOf(initialDesign)) { it.design }

    // A saved location chosen before the photos were opened: photos still to be read get it as they resolve.
    private var placed: Place? = null

    fun applyPlace(place: Place) {
        placed = place
        stamps.replaceAll { _, draft -> draft.withDetails(place.applyTo(draft.details)) }
    }
}
