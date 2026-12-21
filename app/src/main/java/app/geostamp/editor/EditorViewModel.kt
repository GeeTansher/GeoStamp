package app.geostamp.editor

import android.net.Uri
import android.os.SystemClock
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.geostamp.access.FeatureAccess
import app.geostamp.access.PremiumFeature
import app.geostamp.photo.PhotoCrop
import app.geostamp.location.*
import java.time.Instant
import java.time.ZoneId
import java.io.File
import app.geostamp.photo.PhotoExporter
import app.geostamp.photo.PhotoTooLarge
import app.geostamp.report.InvalidReport
import app.geostamp.report.PdfSpec
import app.geostamp.report.PhotoLayout
import app.geostamp.report.PhotoReport
import app.geostamp.report.ReportPhoto
import app.geostamp.report.ReportSpec
import app.geostamp.stamp.ImportedFont
import app.geostamp.stamp.PresetStore
import app.geostamp.stamp.StampDesign
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.isActive
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class EditorState(
    val photo: Uri? = null,
    val batch: List<Uri> = emptyList(),
    val batchSource: Uri? = null,
    val progress: BatchProgress? = null,
    val batchResult: BatchResult? = null,
    val readingPhoto: Boolean = false,
    val draft: Draft = Draft(),
    val canUndo: Boolean = false,
    val canRedo: Boolean = false,
    val presets: List<String> = emptyList(),
    val places: List<Place> = emptyList(),
    val loadingMap: Boolean = false,
    val updatingDesign: Boolean = false,
    val saving: Boolean = false,
    val savedCopy: Uri? = null,
    val notice: SaveNotice? = null,
) {
    val details get() = draft.details
    val design get() = draft.design
    val applyToAll get() = batchSource != null
    val canSwitchPhoto get() = !saving && !updatingDesign
    val busy get() = !canSwitchPhoto || readingPhoto
}

sealed interface EditorAction {
    data class SaveBatch(val folder: Uri? = null, val retry: Boolean = false) : EditorAction
    data object StopBatch : EditorAction
    data class SaveReport(val spec: PdfSpec, val document: Uri) : EditorAction
    data class ShowPhoto(val uri: Uri) : EditorAction
    data class ApplyToAll(val enabled: Boolean) : EditorAction
    data object CopyStyleToAll : EditorAction
    data class UsePlace(val place: Place) : EditorAction
    data class DeletePlace(val place: Place) : EditorAction
    data object SavePlace : EditorAction
    data class UseDevice(val point: Point) : EditorAction
    data object ToggleQr : EditorAction
    data object ToggleMap : EditorAction
    data class ImportFont(val uri: Uri) : EditorAction
    data class Details(val value: StampDetails) : EditorAction
    data class Crop(val value: PhotoCrop) : EditorAction
    data class Design(val value: StampDesign, val continuous: Boolean = false) : EditorAction
    data class SavePreset(val name: String) : EditorAction
    data class LoadPreset(val name: String) : EditorAction
    data class DeletePreset(val name: String) : EditorAction
    data object Finish : EditorAction
    data object Undo : EditorAction
    data object Redo : EditorAction
}

enum class SaveNotice {
    GALLERY, DOCUMENT, TOO_LARGE, FAILED, FONT_FAILED, PRESET_FAILED, PRESET_SAVED,
    PLACE_SAVED, PLACE_FAILED, MAP_FAILED, MAP_LIMIT, STYLE_COPIED, BATCH_PREMIUM,
    REPORT, REPORT_INVALID, REPORT_FAILED,
}

class EditorViewModel(
    private val savedState: SavedStateHandle,
    private val exporter: PhotoExporter,
    private val presets: PresetStore,
    private val places: Places,
    private val maps: StaticMaps,
    private val access: FeatureAccess,
    private val reports: PhotoReport,
    private val readPhotoDetails: (Uri) -> StampDetails,
    private val loadFont: (Uri) -> ImportedFont,
) : ViewModel() {
    private val mutableState = MutableStateFlow(EditorState(
        photo = savedState["photo"],
        draft = Draft(savedState.get<Long>("captured")?.let { captureDetails(it) } ?: StampDetails.now()),
    ))
    val state = mutableState.asStateFlow()
    private var history = EditHistory(state.value.draft)
    private var batchDrafts: BatchDrafts? = null
    private var detailsJob: Job? = null
    private var mapJob: Job? = null

    init {
        val restored = state.value
        val batch = savedState.get<ArrayList<Uri>>("batch").orEmpty()
        if (restored.photo != null && restored.photo in batch && requestBatchAccess()) {
            batchDrafts = BatchDrafts(batch, restored.design, readPhotoDetails)
            showPhoto(restored.photo)
        }
        viewModelScope.launch {
            val names = withContext(Dispatchers.IO) { presets.names() }
            mutableState.update { it.copy(presets = names) }
        }
        viewModelScope.launch {
            places.observe().catch { notice(SaveNotice.PLACE_FAILED) }
                .collect { list -> mutableState.update { it.copy(places = list) } }
        }
    }

    fun select(uri: Uri?) = openPhoto(uri, null)

    fun requestBatchAccess(): Boolean {
        if (access.allows(PremiumFeature.BATCH_PHOTOS)) return true
        notice(SaveNotice.BATCH_PREMIUM)
        return false
    }

    fun selectBatch(photos: List<Uri>) {
        val batch = photos.distinct()
        if (batch.size < 2) return select(batch.firstOrNull())
        if (!requestBatchAccess()) return
        openPhoto(batch.first(), null, batch)
    }

    fun captured(uri: Uri, time: Long) = openPhoto(uri, time)

    private fun captureDetails(time: Long): StampDetails {
        val at = Instant.ofEpochMilli(time).atZone(ZoneId.systemDefault())
        return StampDetails(at.toLocalDateTime().withSecond(0).withNano(0), at.zone, photoSource = PhotoSource.CAMERA)
    }

    private fun openPhoto(uri: Uri?, captured: Long?, batch: List<Uri> = emptyList()) {
        val previous = state.value
        if (uri == null || !previous.canSwitchPhoto) return
        if (uri == previous.photo && batch.isEmpty() && previous.batch.isEmpty()) return
        if (previous.details.photoSource != PhotoSource.GALLERY && previous.photo?.scheme == "file" &&
            previous.photo != uri && previous.photo !in batch
        ) {
            previous.photo.path?.let { path -> viewModelScope.launch(Dispatchers.IO) { File(path).delete() } }
        }
        batchDrafts = batch.takeIf { it.isNotEmpty() }?.let { BatchDrafts(it, previous.design, readPhotoDetails) }
        mutableState.update { it.copy(batchResult = null, savedCopy = null) }
        savedState["batch"] = ArrayList(batch)
        savedState["captured"] = captured
        val draft = when {
            batch.isNotEmpty() -> null
            captured != null -> Draft(captureDetails(captured), previous.design)
            previous.batch.isNotEmpty() || previous.details.photoSource != PhotoSource.GALLERY -> Draft(design = previous.design)
            else -> previous.draft.copy(crop = PhotoCrop.Full)
        }
        showPhoto(uri, draft)
    }

    private fun showPhoto(uri: Uri, single: Draft? = null) {
        val batch = batchDrafts
        if (batch?.source == null) cancelMap()
        detailsJob?.cancel()
        savedState["photo"] = uri
        val draft = single ?: batch?.preview(uri)
        history = EditHistory(draft ?: Draft(design = state.value.design))
        mutableState.update {
            it.copy(photo = uri, batch = batch?.photos.orEmpty(), batchSource = batch?.source,
                draft = history.current, readingPhoto = draft == null, canUndo = false, canRedo = false, notice = null)
        }
        if (draft != null || batch == null) return
        detailsJob = viewModelScope.launch {
            history = EditHistory(batch.resolve(uri))
            mutableState.update { it.copy(draft = history.current, readingPhoto = false) }
        }
    }

    fun action(event: EditorAction) {
        if (event == EditorAction.Finish) return history.finish()
        if (event == EditorAction.StopBatch) {
            return mutableState.update { it.copy(progress = it.progress?.copy(stopping = true)) }
        }
        if (!state.value.canSwitchPhoto) return
        if (state.value.readingPhoto && event !is EditorAction.ShowPhoto) return
        if (batchDrafts != null && !requestBatchAccess()) return
        val draft = history.current
        when (event) {
            is EditorAction.SaveBatch -> return saveBatch(event)
            is EditorAction.SaveReport -> return saveReport(event)
            is EditorAction.ShowPhoto -> {
                if (event.uri in state.value.batch && event.uri != state.value.photo) showPhoto(event.uri)
                return
            }
            is EditorAction.ApplyToAll -> {
                val batch = batchDrafts ?: return
                val current = requireNotNull(state.value.photo)
                if (event.enabled == state.value.applyToAll) return
                val restoreOwnStamp = !event.enabled && current != batch.source
                batch.link(if (event.enabled) current else null)
                if (restoreOwnStamp) return showPhoto(current)
                history.finish()
                return mutableState.update { it.copy(batchSource = batch.source) }
            }
            EditorAction.CopyStyleToAll -> {
                val batch = batchDrafts ?: return
                if (state.value.applyToAll) return
                batch.applyDesign(draft.design)
                return notice(SaveNotice.STYLE_COPIED)
            }
            is EditorAction.Crop -> history.record(draft.copy(crop = event.value))
            is EditorAction.UsePlace -> history.record(draft.withDetails(event.place.applyTo(draft.details)))
            is EditorAction.UseDevice -> history.record(draft.withDetails(draft.details.copy(
                latitude = event.point.latitude, longitude = event.point.longitude,
                showCoordinates = true, coordinateSource = CoordinateSource.DEVICE,
            )))
            is EditorAction.DeletePlace -> return placeTask { places.delete(event.place) }
            EditorAction.SavePlace -> return placeTask {
                places.save(Place.from(draft.details))
                notice(SaveNotice.PLACE_SAVED)
            }
            EditorAction.ToggleQr -> {
                val point = draft.details.point ?: return
                val media = draft.media ?: LocationMedia(point)
                history.record(draft.copy(media = media.copy(qr = if (media.qr == null) point.qrCode() else null)))
            }
            EditorAction.ToggleMap -> return toggleMap(draft)
            is EditorAction.ImportFont -> return designTask(failure = SaveNotice.FONT_FAILED) {
                draft.design.copy(customFont = loadFont(event.uri))
            }
            is EditorAction.Details -> {
                val old = draft.details
                val key = when {
                    old.title != event.value.title -> "title"
                    old.note != event.value.note -> "note"
                    old.latitude != event.value.latitude -> "latitude"
                    old.longitude != event.value.longitude -> "longitude"
                    else -> null
                }
                history.record(draft.withDetails(old.edited(event.value)), key, SystemClock.elapsedRealtime())
            }
            is EditorAction.Design -> {
                val brand = draft.design.style.brand != event.value.style.brand
                when {
                    event.continuous -> history.record(draft.copy(design = event.value), "gesture")
                    brand -> history.record(draft.copy(design = event.value), "brand", SystemClock.elapsedRealtime())
                    else -> history.record(draft.copy(design = event.value))
                }
            }
            EditorAction.Undo -> history.undo()
            EditorAction.Redo -> history.redo()
            EditorAction.Finish, EditorAction.StopBatch -> return
            is EditorAction.SavePreset -> return designTask(success = SaveNotice.PRESET_SAVED) {
                presets.save(event.name, draft.design)
                null
            }
            is EditorAction.LoadPreset -> return designTask { presets.load(event.name) }
            is EditorAction.DeletePreset -> return designTask {
                presets.delete(event.name)
                null
            }
        }
        if (draft.details.point != history.current.details.point) cancelMap()
        publishDraft()
    }

    private fun notice(value: SaveNotice) = mutableState.update { it.copy(notice = value) }

    private fun placeTask(work: suspend () -> Unit) {
        viewModelScope.launch {
            try {
                work()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                notice(SaveNotice.PLACE_FAILED)
            }
        }
    }

    private fun cancelMap() {
        mapJob?.cancel()
        mutableState.update { it.copy(loadingMap = false) }
    }

    private fun toggleMap(draft: Draft) {
        if (state.value.loadingMap) return cancelMap()
        val point = draft.details.point ?: return
        if (draft.media?.map != null) {
            history.record(draft.copy(media = draft.media.copy(map = null)))
            publishDraft()
            return
        }
        mutableState.update { it.copy(loadingMap = true, notice = null) }
        mapJob = viewModelScope.launch {
            try {
                val image = withContext(Dispatchers.IO) { maps.load(point) }
                val current = history.current
                if (current.details.point == point) {
                    val media = current.media ?: LocationMedia(point)
                    history.record(current.copy(media = media.copy(map = image)))
                    publishDraft()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: MapRateLimited) {
                if (isActive) notice(SaveNotice.MAP_LIMIT)
            } catch (_: Exception) {
                if (isActive) notice(SaveNotice.MAP_FAILED)
            } finally {
                if (kotlinx.coroutines.currentCoroutineContext()[Job] == mapJob) {
                    mutableState.update { it.copy(loadingMap = false) }
                }
            }
        }
    }

    private fun publishDraft() {
        batchDrafts?.update(requireNotNull(state.value.photo), history.current)
        mutableState.update { it.copy(draft = history.current, canUndo = history.canUndo, canRedo = history.canRedo) }
    }

    private fun designTask(
        success: SaveNotice? = null,
        failure: SaveNotice = SaveNotice.PRESET_FAILED,
        work: () -> StampDesign?,
    ) {
        history.finish()
        mutableState.update { it.copy(updatingDesign = true, notice = null) }
        viewModelScope.launch {
            try {
                val (design, names) = withContext(Dispatchers.IO) { work() to presets.names() }
                design?.let {
                    history.record(history.current.copy(design = it))
                    publishDraft()
                }
                mutableState.update { it.copy(presets = names, notice = success) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                mutableState.update { it.copy(notice = failure) }
            } catch (_: OutOfMemoryError) {
                mutableState.update { it.copy(notice = failure) }
            } finally {
                mutableState.update { it.copy(updatingDesign = false) }
            }
        }
    }

    fun dismissNotice() {
        mutableState.update { it.copy(notice = null, savedCopy = null) }
    }

    private fun saveBatch(request: EditorAction.SaveBatch) {
        val batch = batchDrafts ?: return
        if (state.value.loadingMap) return
        val previous = if (request.retry) state.value.batchResult ?: return else null
        mutableState.update { it.copy(saving = true, batchResult = null, notice = null, savedCopy = null) }
        viewModelScope.launch {
            var result = previous
            try {
                result = batch.export(
                    previous,
                    shouldStop = { state.value.progress?.stopping == true || !requestBatchAccess() },
                    progress = { step -> mutableState.update { it.copy(progress = step) } },
                ) { photo, draft ->
                    exporter.save(photo, draft.stamp(), null, draft.design, draft.crop, folder = request.folder)
                }
            } finally {
                mutableState.update { it.copy(saving = false, progress = null, batchResult = result) }
            }
        }
    }

    private fun saveReport(request: EditorAction.SaveReport) {
        val batch = batchDrafts ?: return
        if (state.value.loadingMap) return
        if (request.document in batch.photos) return notice(SaveNotice.REPORT_INVALID)
        val selected = when (val spec = request.spec) {
            is PhotoLayout -> batch.photos
            is ReportSpec -> {
                if (!spec.validFor(batch.photos.size)) return notice(SaveNotice.REPORT_INVALID)
                listOf(batch.photos[spec.before], batch.photos[spec.after])
            }
        }
        saveCopy(SaveNotice.REPORT) {
            val photos = selected.map { uri -> ReportPhoto(uri, batch.resolve(uri)) }
            reports.save(request.document, request.spec, photos)
        }
    }

    fun save(document: Uri? = null) {
        val snapshot = state.value
        val photo = snapshot.photo ?: return
        if (snapshot.busy || snapshot.loadingMap || !snapshot.details.canSave) return
        if (batchDrafts != null && !requestBatchAccess()) return
        if (document in snapshot.batch || document == photo) return notice(SaveNotice.FAILED)
        saveCopy(if (document == null) SaveNotice.GALLERY else SaveNotice.DOCUMENT) {
            exporter.save(photo, snapshot.draft.stamp(), document, snapshot.design, snapshot.draft.crop)
        }
    }

    private fun saveCopy(success: SaveNotice, write: suspend () -> Uri) {
        mutableState.update { it.copy(saving = true, notice = null, savedCopy = null) }
        viewModelScope.launch {
            var output: Uri? = null
            var notice: SaveNotice? = null
            try {
                output = write()
                notice = success
            } catch (e: CancellationException) {
                throw e
            } catch (_: InvalidReport) {
                notice = SaveNotice.REPORT_INVALID
            } catch (_: PhotoTooLarge) {
                notice = SaveNotice.TOO_LARGE
            } catch (_: OutOfMemoryError) {
                notice = SaveNotice.TOO_LARGE
            } catch (_: Exception) {
                notice = if (success == SaveNotice.REPORT) SaveNotice.REPORT_FAILED else SaveNotice.FAILED
            } finally {
                mutableState.update { it.copy(saving = false, notice = notice, savedCopy = output) }
            }
        }
    }
}
