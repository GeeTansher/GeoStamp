package app.geostamp.editor

import android.database.sqlite.SQLiteConstraintException
import android.graphics.Bitmap
import android.net.Uri
import android.os.SystemClock
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.geostamp.access.FeatureAccess
import app.geostamp.access.PlanLimits
import app.geostamp.access.PremiumFeature
import app.geostamp.access.premiumFeatures
import app.geostamp.photo.PhotoCrop
import app.geostamp.location.*
import app.geostamp.project.Project
import app.geostamp.project.ProjectPhoto
import app.geostamp.project.ProjectStore
import app.geostamp.project.ProjectSummary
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
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class EditorState(
    val photo: Uri? = null,
    val batch: List<Uri> = emptyList(),
    val progress: BatchProgress? = null,
    val batchResult: BatchResult? = null,
    val readingPhoto: Boolean = false,
    val draft: Draft = Draft(),
    val canUndo: Boolean = false,
    val canRedo: Boolean = false,
    val presets: List<String> = emptyList(),
    val favoritePresets: Set<String> = emptySet(),
    val places: List<Place> = emptyList(),
    val pending: PendingApply? = null,
    val projects: List<ProjectSummary> = emptyList(),
    val unlocked: Set<PremiumFeature> = PremiumFeature.entries.toSet(),
    val projectKept: Boolean = false,
    val missing: Set<Uri> = emptySet(),
    val attempt: Int = 0,
    val loadingMap: Boolean = false,
    val lookingUpAddress: Boolean = false,
    val updatingDesign: Boolean = false,
    val saving: Boolean = false,
    val edited: Boolean = false,
    val savedCopy: Uri? = null,
    val notice: SaveNotice? = null,
) {
    val details get() = draft.details
    val design get() = draft.design
    val canSwitchPhoto get() = !saving && !updatingDesign
    val busy get() = !canSwitchPhoto || readingPhoto
    val projectBytes get() = projects.sumOf { it.bytes }

    // Null means unlimited (Premium).
    val projectLimit get() = PlanLimits.FREE_PROJECTS.takeUnless { PremiumFeature.UNLIMITED_PROJECTS in unlocked }
    val placeLimit get() = PlanLimits.FREE_PLACES.takeUnless { PremiumFeature.UNLIMITED_PLACES in unlocked }
    val presetLimit get() = PlanLimits.FREE_PRESETS.takeUnless { PremiumFeature.UNLIMITED_PRESETS in unlocked }
}

// A saved item chosen on the home screen; it is applied to the next photo or photos the user picks.
sealed interface PendingApply {
    val name: String
    data class Location(override val name: String) : PendingApply
    data class Preset(override val name: String) : PendingApply
}

sealed interface EditorAction {
    data class SaveBatch(val folder: Uri? = null, val retry: Boolean = false) : EditorAction
    data object StopBatch : EditorAction
    data class SaveReport(val spec: PdfSpec, val document: Uri) : EditorAction
    data class ShowPhoto(val uri: Uri) : EditorAction
    data object GoHome : EditorAction
    data object ApplyToAll : EditorAction
    data object CopyStyleToAll : EditorAction
    data class UsePlace(val place: Place) : EditorAction
    data class DeletePlace(val place: Place) : EditorAction
    data class SavePlace(val name: String, val replacing: String? = null) : EditorAction
    data class AddPlace(val place: Place) : EditorAction
    data class EditPlace(val previous: Place, val place: Place) : EditorAction
    data class ToggleFavoritePlace(val place: Place) : EditorAction
    data class ToggleFavoritePreset(val name: String) : EditorAction
    data class QueueApply(val item: PendingApply) : EditorAction
    data object CancelQueued : EditorAction
    data class OpenProject(val id: String) : EditorAction
    data class DeleteProject(val id: String) : EditorAction
    data object PhotoUnavailable : EditorAction
    data class UseDevice(val point: Point) : EditorAction
    data object FillAddress : EditorAction
    data class Locked(val feature: PremiumFeature) : EditorAction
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
    PLACE_SAVED, PLACE_FAILED, PLACE_EXISTS, MAP_FAILED, MAP_LIMIT, STYLE_COPIED, APPLIED_ALL, SAVED_ITEM_APPLIED,
    BATCH_PREMIUM, REPORT, REPORT_INVALID, REPORT_FAILED,
    PROJECT_LIMIT, PROJECT_FAILED, PROJECT_UNREADABLE, MAPS_REFETCH,
    PLACE_LIMIT, PRESET_LIMIT, MAP_DAILY, STYLE_PREMIUM, FONT_PREMIUM, BATCH_CAPPED, ADDRESS_FILLED, ADDRESS_FAILED,
}

class EditorViewModel(
    private val savedState: SavedStateHandle,
    private val exporter: PhotoExporter,
    private val presets: PresetStore,
    private val places: Places,
    private val projects: ProjectStore,
    private val maps: StaticMaps,
    private val mapQuota: MapQuota,
    private val addresses: AddressLookup,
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
    private var addressJob: Job? = null

    // The address this editor wrote into the note itself; only that text may be replaced without being asked.
    private var autoAddress: String? = null
    private var queued: Queued? = null

    // Projects are saved by a single writer thread, so a camera shot is always copied before its cache file is deleted.
    private val disk = Dispatchers.IO.limitedParallelism(1)
    private var projectId: String? = null
    private var projectBlocked = false
    private var coverUri: Uri? = null
    private var saveJob: Job? = null

    // What the user picked on the home screen, already loaded so a photo can be opened with it at once.
    private sealed interface Queued {
        class Location(val place: Place) : Queued
        class Style(val design: StampDesign) : Queued
    }

    init {
        refreshAccess()
        val project = savedState.get<String>("project")
        if (project != null) {
            mutableState.update { it.copy(readingPhoto = true) }
            openProject(project, restoring = true)
        } else {
            restoreWithoutProject()
        }
        viewModelScope.launch {
            val listing = withContext(Dispatchers.IO) { presets.listing() }
            mutableState.update { it.copy(presets = listing.names, favoritePresets = listing.favorites) }
        }
        viewModelScope.launch {
            places.observe().catch { notice(SaveNotice.PLACE_FAILED) }
                .collect { list -> mutableState.update { it.copy(places = list) } }
        }
        viewModelScope.launch {
            val saved = try {
                withContext(disk) { projects.list() }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                emptyList()
            }
            mutableState.update { current -> current.copy(projects = (current.projects + saved).distinctBy { it.id }.sortedByDescending { it.updated }) }
        }
    }

    // Without a saved project only the photo itself survives process death; a batch gets fresh drafts.
    private fun restoreWithoutProject() {
        val restored = state.value
        val batch = savedState.get<ArrayList<Uri>>("batch").orEmpty()
        if (restored.photo != null && restored.photo in batch && requestBatchAccess()) {
            batchDrafts = BatchDrafts(batch, restored.design, readPhotoDetails)
            showPhoto(restored.photo)
        }
    }

    private fun projectLimit() = if (access.allows(PremiumFeature.UNLIMITED_PROJECTS)) null else PlanLimits.FREE_PROJECTS

    // The UI shows locks and limits from this snapshot; call it whenever the user's plan may have changed.
    fun refreshAccess() {
        val granted = PremiumFeature.entries.filterTo(HashSet()) { access.allows(it) }
        mutableState.update { if (it.unlocked == granted) it else it.copy(unlocked = granted) }
    }

    // True when the design uses something the plan doesn't include. `current` is what the photo already had.
    private fun locked(design: StampDesign, current: StampDesign? = null): Boolean =
        (design.premiumFeatures() - (current?.premiumFeatures().orEmpty())).any { !access.allows(it) }

    private suspend fun placesFull() = !access.allows(PremiumFeature.UNLIMITED_PLACES) && places.count() >= PlanLimits.FREE_PLACES

    private fun presetsFull() = !access.allows(PremiumFeature.UNLIMITED_PRESETS) && state.value.presets.size >= PlanLimits.FREE_PRESETS

    // A stamp that was made with Premium looks (a saved project or preset) can still be opened, but not exported.
    private fun exportLocked(): Boolean = (batchDrafts?.designs() ?: setOf(history.current.design)).any { locked(it) }

    fun select(uri: Uri?) = openPhoto(uri, null)

    fun requestBatchAccess(): Boolean {
        if (access.allows(PremiumFeature.BATCH_PHOTOS)) return true
        notice(SaveNotice.BATCH_PREMIUM)
        return false
    }

    fun selectBatch(photos: List<Uri>) {
        val picked = photos.distinct()
        if (picked.size < 2) return select(picked.firstOrNull())
        if (!requestBatchAccess()) return
        val batch = picked.take(PlanLimits.MAX_BATCH)
        openPhoto(batch.first(), null, batch)
        if (batch.size < picked.size && state.value.batch == batch) notice(SaveNotice.BATCH_CAPPED)
    }

    fun captured(uri: Uri, time: Long) = openPhoto(uri, time)

    private fun captureDetails(time: Long): StampDetails {
        val at = Instant.ofEpochMilli(time).atZone(ZoneId.systemDefault())
        return StampDetails(at.toLocalDateTime().withSecond(0).withNano(0), at.zone, photoSource = PhotoSource.CAMERA)
    }

    private fun openPhoto(uri: Uri?, captured: Long?, batch: List<Uri> = emptyList()) {
        val previous = state.value
        if (uri == null || !previous.canSwitchPhoto) return
        if (previous.photo != null && previous.photo in previous.missing && batch.isEmpty()) return replaceMissing(uri, captured)
        if (uri == previous.photo && batch.isEmpty() && previous.batch.isEmpty()) return
        // Swapping one photo for another keeps the same project; anything involving a batch starts a new one.
        val sameProject = previous.photo != null && previous.batch.isEmpty() && batch.isEmpty()
        if (sameProject) flushProject() else endProject()
        if (previous.photo != uri && previous.photo !in batch) deleteCapture(previous)
        val chosen = queued
        queued = null
        val design = (chosen as? Queued.Style)?.design ?: previous.design
        batchDrafts = batch.takeIf { it.isNotEmpty() }?.let { photos ->
            BatchDrafts(photos, design, readPhotoDetails).also { drafts ->
                (chosen as? Queued.Location)?.let { drafts.applyPlace(it.place) }
            }
        }
        mutableState.update {
            it.copy(batchResult = null, savedCopy = null, edited = false, pending = null, missing = emptySet())
        }
        savedState["batch"] = ArrayList(batch)
        savedState["captured"] = captured
        val draft = when {
            batch.isNotEmpty() -> null
            captured != null -> Draft(captureDetails(captured), design)
            previous.batch.isNotEmpty() || previous.details.photoSource != PhotoSource.GALLERY -> Draft(design = design)
            else -> previous.draft.copy(crop = PhotoCrop.Full, design = design)
        }?.let { start ->
            if (chosen is Queued.Location) start.withDetails(chosen.place.applyTo(start.details)) else start
        }
        showPhoto(uri, draft)
        if (sameProject && projectId != null) saveProject()
        if (chosen != null) notice(SaveNotice.SAVED_ITEM_APPLIED)
    }

    // The old photo can't be opened (deleted, or access lost). The new one takes over its place with every saved detail.
    private fun replaceMissing(uri: Uri, captured: Long?) {
        val previous = state.value
        val old = previous.photo ?: return
        if (uri == old) {
            return mutableState.update { it.copy(missing = it.missing - old, attempt = it.attempt + 1) }
        }
        if (uri in previous.batch) return
        val batch = batchDrafts
        batch?.replace(old, uri)
        savedState["photo"] = uri
        savedState["captured"] = captured
        if (batch != null) savedState["batch"] = ArrayList(batch.photos)
        val kept = history.current
        val details = captured?.let { captureDetails(it) }?.let {
            kept.details.copy(dateTime = it.dateTime, zone = it.zone, photoSource = PhotoSource.CAMERA, batchTimeSource = null)
        } ?: kept.details.copy(photoSource = PhotoSource.GALLERY)
        val draft = kept.copy(details = details, crop = PhotoCrop.Full)
        history = EditHistory(draft)
        batch?.update(uri, draft)
        mutableState.update {
            it.copy(photo = uri, batch = batch?.photos.orEmpty(), draft = draft, missing = it.missing - old,
                canUndo = false, canRedo = false, readingPhoto = false, notice = null)
        }
        if (projectId != null) saveProject()
    }

    private fun queue(item: PendingApply) {
        when (item) {
            is PendingApply.Location -> {
                val place = state.value.places.firstOrNull { it.name == item.name } ?: return notice(SaveNotice.PLACE_FAILED)
                queued = Queued.Location(place)
                mutableState.update { it.copy(pending = item, notice = null) }
            }
            is PendingApply.Preset -> viewModelScope.launch {
                try {
                    val design = withContext(Dispatchers.IO) { presets.load(item.name) }
                    if (locked(design)) return@launch notice(SaveNotice.STYLE_PREMIUM)
                    queued = Queued.Style(design)
                    mutableState.update { it.copy(pending = item, notice = null) }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    notice(SaveNotice.PRESET_FAILED)
                }
            }
        }
    }

    // Camera captures live in the app cache; gallery photos and a project's own copies are never deleted here.
    private fun deleteCapture(previous: EditorState) {
        val photo = previous.photo ?: return
        if (previous.details.photoSource == PhotoSource.GALLERY || photo.scheme != "file" || projects.owns(photo)) return
        photo.path?.let { path -> viewModelScope.launch(disk) { File(path).delete() } }
    }

    private fun closePhoto() {
        val previous = state.value
        if (previous.photo == null || !previous.canSwitchPhoto) return
        endProject()
        deleteCapture(previous)
        detailsJob?.cancel()
        mapJob?.cancel()
        resetAddress()
        batchDrafts = null
        savedState.remove<Uri>("photo")
        savedState["batch"] = ArrayList<Uri>()
        savedState["captured"] = null
        history = EditHistory(Draft(design = previous.design))
        mutableState.update {
            EditorState(
                presets = it.presets, favoritePresets = it.favoritePresets, places = it.places,
                projects = it.projects, unlocked = it.unlocked, draft = history.current,
            )
        }
    }

    private fun showPhoto(uri: Uri, single: Draft? = null) {
        val batch = batchDrafts
        cancelMap()
        resetAddress()
        detailsJob?.cancel()
        savedState["photo"] = uri
        val draft = single ?: batch?.preview(uri)
        history = EditHistory(draft ?: Draft(design = state.value.design))
        mutableState.update {
            it.copy(photo = uri, batch = batch?.photos.orEmpty(),
                draft = history.current, readingPhoto = draft == null, canUndo = false, canRedo = false, notice = null)
        }
        if (draft != null || batch == null) return
        detailsJob = viewModelScope.launch {
            history = EditHistory(batch.resolve(uri))
            mutableState.update { it.copy(draft = history.current, readingPhoto = false) }
        }
    }

    // Saved at most once every second or so while editing, and straight away when the user leaves or the app stops.
    fun flushProject() {
        if (saveJob?.isActive == true) saveProject(immediate = true)
    }

    private fun endProject() {
        flushProject()
        projectId = null
        projectBlocked = false
        coverUri = null
        savedState.remove<String>("project")
        mutableState.update { it.copy(projectKept = false) }
    }

    private fun saveProject(immediate: Boolean = false) {
        val photo = state.value.photo ?: return
        if (projectBlocked) return
        val id = projectId ?: run {
            val limit = projectLimit()
            if (limit != null && state.value.projects.size >= limit) {
                projectBlocked = true
                mutableState.update { it.copy(projectKept = false, notice = SaveNotice.PROJECT_LIMIT) }
                return
            }
            projects.newId().also {
                projectId = it
                savedState["project"] = it
                mutableState.update { state -> state.copy(projectKept = true) }
            }
        }
        val project = snapshot(photo)
        val cover = project.photos.first().uri.takeIf { it != coverUri }
        saveJob?.cancel()
        saveJob = null
        if (immediate) {
            viewModelScope.launch { writeProject(id, project, cover) }
        } else {
            saveJob = viewModelScope.launch {
                delay(SAVE_DELAY_MS)
                writeProject(id, project, cover)
            }
        }
    }

    private fun snapshot(photo: Uri): Project {
        val batch = batchDrafts ?: return Project(listOf(ProjectPhoto(photo, history.current)))
        return Project(
            batch.photos.map { ProjectPhoto(it, batch.preview(it)) },
            batch.photos.indexOf(photo).coerceAtLeast(0),
            batch.design,
        )
    }

    private suspend fun writeProject(id: String, project: Project, cover: Uri?) {
        try {
            val saved = withContext(disk) { projects.save(id, project, cover) }
            if (projectId == id && cover != null) coverUri = cover
            mutableState.update {
                it.copy(
                    projects = listOf(saved) + it.projects.filter { other -> other.id != id },
                    projectKept = it.projectKept || projectId == id,
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            if (projectId == id) mutableState.update { it.copy(projectKept = false, notice = SaveNotice.PROJECT_FAILED) }
        }
    }

    private fun openProject(id: String, restoring: Boolean = false) {
        if (!restoring && (state.value.photo != null || !state.value.canSwitchPhoto)) return
        viewModelScope.launch {
            val project = try {
                withContext(disk) { projects.load(id) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
            val batch = project != null && project.photos.size > 1
            if (project == null || batch && !requestBatchAccess()) {
                if (restoring) {
                    savedState.remove<String>("project")
                    mutableState.update { it.copy(readingPhoto = false) }
                    restoreWithoutProject()
                } else if (project == null) {
                    notice(SaveNotice.PROJECT_UNREADABLE)
                }
                return@launch
            }
            val current = project.photos[project.current]
            val uris = project.photos.map { it.uri }
            detailsJob?.cancel()
            cancelMap()
            resetAddress()
            queued = null
            projectId = id
            projectBlocked = false
            coverUri = uris.first()
            savedState["project"] = id
            savedState["captured"] = null
            savedState["batch"] = ArrayList(if (batch) uris else emptyList())
            batchDrafts = if (batch) {
                BatchDrafts(uris, project.base ?: current.draft?.design ?: StampDesign(), readPhotoDetails).also { drafts ->
                    drafts.load(project.photos.mapNotNull { photo -> photo.draft?.let { photo.uri to it } }.toMap())
                }
            } else null
            mutableState.update {
                it.copy(missing = emptySet(), batchResult = null, savedCopy = null, pending = null, edited = false,
                    projectKept = true, attempt = 0)
            }
            showPhoto(current.uri, if (batch) null else current.draft)
            if (project.mapsMissing) notice(SaveNotice.MAPS_REFETCH)
        }
    }

    private fun deleteProject(id: String) {
        viewModelScope.launch {
            try {
                withContext(disk) { projects.delete(id) }
                mutableState.update { it.copy(projects = it.projects.filter { project -> project.id != id }) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                notice(SaveNotice.PROJECT_FAILED)
            }
        }
    }

    fun action(event: EditorAction) {
        if (event == EditorAction.Finish) return history.finish()
        if (event == EditorAction.StopBatch) {
            return mutableState.update { it.copy(progress = it.progress?.copy(stopping = true)) }
        }
        if (event == EditorAction.GoHome) return closePhoto()
        if (event is EditorAction.QueueApply) return queue(event.item)
        if (event is EditorAction.OpenProject) return openProject(event.id)
        if (event is EditorAction.DeleteProject) return deleteProject(event.id)
        if (event is EditorAction.Locked) {
            return notice(if (event.feature == PremiumFeature.CUSTOM_FONT) SaveNotice.FONT_PREMIUM else SaveNotice.STYLE_PREMIUM)
        }
        if (event == EditorAction.PhotoUnavailable) {
            val photo = state.value.photo ?: return
            return mutableState.update { it.copy(missing = it.missing + photo) }
        }
        if (event == EditorAction.CancelQueued) {
            queued = null
            return mutableState.update { it.copy(pending = null) }
        }
        if (!state.value.canSwitchPhoto) return
        if (state.value.readingPhoto && event !is EditorAction.ShowPhoto) return
        if (batchDrafts != null && !requestBatchAccess()) return
        val draft = history.current
        var lookup: Point? = null
        when (event) {
            is EditorAction.SaveBatch -> return saveBatch(event)
            is EditorAction.SaveReport -> return saveReport(event)
            is EditorAction.ShowPhoto -> {
                if (event.uri in state.value.batch && event.uri != state.value.photo) {
                    showPhoto(event.uri)
                    if (projectId != null) saveProject()
                }
                return
            }
            EditorAction.ApplyToAll -> return applyToBatch(SaveNotice.APPLIED_ALL) { it.applyAll(draft) }
            EditorAction.CopyStyleToAll -> return applyToBatch(SaveNotice.STYLE_COPIED) { it.applyDesign(draft.design) }
            is EditorAction.Crop -> history.record(draft.copy(crop = event.value))
            is EditorAction.UsePlace -> history.record(draft.withDetails(event.place.applyTo(draft.details)))
            is EditorAction.UseDevice -> {
                history.record(draft.withDetails(draft.details.copy(
                    latitude = event.point.latitude, longitude = event.point.longitude,
                    showCoordinates = true, coordinateSource = CoordinateSource.DEVICE,
                )))
                lookup = event.point
            }
            EditorAction.FillAddress -> return fillAddress(draft.details.point ?: return, replace = true)
            is EditorAction.DeletePlace -> return placeTask { places.delete(event.place) }
            is EditorAction.SavePlace -> return placeTask {
                val place = Place.from(draft.details, event.name)
                val updated = event.replacing?.let {
                    places.update(it, place.name, place.address, place.latitude, place.longitude)
                } ?: 0
                if (updated == 0) {
                    if (placesFull()) return@placeTask notice(SaveNotice.PLACE_LIMIT)
                    places.add(place)
                }
                notice(SaveNotice.PLACE_SAVED)
            }
            is EditorAction.ToggleFavoritePlace -> return placeTask {
                places.setFavorite(event.place.name, !event.place.favorite)
            }
            is EditorAction.ToggleFavoritePreset -> return presetTask {
                presets.setFavorite(event.name, event.name !in presets.favorites())
            }
            is EditorAction.AddPlace -> return placeTask {
                if (placesFull()) return@placeTask notice(SaveNotice.PLACE_LIMIT)
                places.add(event.place.trimmed().also { require(it.valid) })
                notice(SaveNotice.PLACE_SAVED)
            }
            is EditorAction.EditPlace -> return placeTask {
                val place = event.place.trimmed().also { require(it.valid) }
                if (places.update(event.previous.name, place.name, place.address, place.latitude, place.longitude) == 1) {
                    notice(SaveNotice.PLACE_SAVED)
                } else {
                    notice(SaveNotice.PLACE_FAILED)
                }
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
                if (locked(event.value, draft.design)) return notice(SaveNotice.STYLE_PREMIUM)
                val brand = draft.design.style.brand != event.value.style.brand
                when {
                    event.continuous -> history.record(draft.copy(design = event.value), "gesture")
                    brand -> history.record(draft.copy(design = event.value), "brand", SystemClock.elapsedRealtime())
                    else -> history.record(draft.copy(design = event.value))
                }
            }
            EditorAction.Undo -> history.undo()?.undo?.invoke()
            EditorAction.Redo -> history.redo()?.redo?.invoke()
            EditorAction.Finish, EditorAction.StopBatch -> return
            is EditorAction.SavePreset -> {
                if (event.name !in state.value.presets && presetsFull()) return notice(SaveNotice.PRESET_LIMIT)
                return designTask(success = SaveNotice.PRESET_SAVED) {
                    presets.save(event.name, draft.design)
                    null
                }
            }
            is EditorAction.LoadPreset -> return designTask { presets.load(event.name) }
            is EditorAction.DeletePreset -> return designTask {
                presets.delete(event.name)
                null
            }
        }
        if (draft.details.point != history.current.details.point) {
            cancelMap()
            cancelAddress()
        }
        publishDraft()
        lookup?.let { fillAddress(it, replace = false) }
    }

    private fun notice(value: SaveNotice) = mutableState.update { it.copy(notice = value) }

    private fun cancelAddress() {
        addressJob?.cancel()
        addressJob = null
        if (state.value.lookingUpAddress) mutableState.update { it.copy(lookingUpAddress = false) }
    }

    private fun resetAddress() {
        cancelAddress()
        autoAddress = null
    }

    // The note is replaced only when the user asked for it, it is empty, or it still holds the address found earlier,
    // so a caption typed by hand is never overwritten by a new location fix.
    private fun fillAddress(point: Point, replace: Boolean) {
        cancelAddress()
        mutableState.update { it.copy(lookingUpAddress = true, notice = null) }
        addressJob = viewModelScope.launch {
            val found = try {
                addresses.find(point)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
            mutableState.update { it.copy(lookingUpAddress = false) }
            val current = history.current
            if (current.details.point != point) return@launch
            if (found == null) return@launch notice(SaveNotice.ADDRESS_FAILED)
            val note = current.details.note
            if (replace || note.isBlank() || note == autoAddress) {
                history.record(current.withDetails(current.details.copy(note = found)))
                autoAddress = found
                publishDraft()
                notice(SaveNotice.ADDRESS_FILLED)
            }
        }
    }

    private fun placeTask(work: suspend () -> Unit) {
        viewModelScope.launch {
            try {
                work()
            } catch (e: CancellationException) {
                throw e
            } catch (_: SQLiteConstraintException) {
                notice(SaveNotice.PLACE_EXISTS)
            } catch (_: Exception) {
                notice(SaveNotice.PLACE_FAILED)
            }
        }
    }

    // One undo step restores every photo's stamp; crops are never part of a batch step.
    private fun applyToBatch(success: SaveNotice, change: (BatchDrafts) -> Unit) {
        val batch = batchDrafts ?: return
        val before = batch.snapshot()
        change(batch)
        val after = batch.snapshot()
        if (after != before) {
            history.mark(BatchStep(undo = { batch.restore(before) }, redo = { batch.restore(after) }))
            publishDraft()
        }
        notice(success)
    }

    // A map already on the device is free; only a new download counts towards the daily limit.
    private fun fetchMap(point: Point): Bitmap {
        maps.cached(point)?.let { return it }
        val limit = if (access.allows(PremiumFeature.MORE_MAPS)) PlanLimits.PREMIUM_MAPS_PER_DAY else PlanLimits.FREE_MAPS_PER_DAY
        if (mapQuota.used() >= limit) throw MapQuotaReached()
        return maps.load(point).also { mapQuota.record() }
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
                val image = withContext(Dispatchers.IO) { fetchMap(point) }
                val current = history.current
                if (current.details.point == point) {
                    val media = current.media ?: LocationMedia(point)
                    history.record(current.copy(media = media.copy(map = image)))
                    publishDraft()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: MapQuotaReached) {
                if (isActive) notice(SaveNotice.MAP_DAILY)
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
        mutableState.update {
            it.copy(draft = history.current, canUndo = history.canUndo, canRedo = history.canRedo, edited = true)
        }
        saveProject()
    }

    private fun presetTask(work: () -> Unit) {
        viewModelScope.launch {
            try {
                val listing = withContext(Dispatchers.IO) { work(); presets.listing() }
                mutableState.update { it.copy(presets = listing.names, favoritePresets = listing.favorites) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                notice(SaveNotice.PRESET_FAILED)
            }
        }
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
                val (design, listing) = withContext(Dispatchers.IO) { work() to presets.listing() }
                val blocked = design != null && locked(design, history.current.design)
                if (design != null && !blocked) {
                    history.record(history.current.copy(design = design))
                    publishDraft()
                }
                mutableState.update {
                    it.copy(presets = listing.names, favoritePresets = listing.favorites,
                        notice = if (blocked) SaveNotice.STYLE_PREMIUM else success)
                }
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
        if (exportLocked()) return notice(SaveNotice.STYLE_PREMIUM)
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
                val everything = result?.let { it.failures.isEmpty() && it.copies.size == batch.photos.size } == true
                mutableState.update {
                    it.copy(saving = false, progress = null, batchResult = result, edited = it.edited && !everything)
                }
            }
        }
    }

    private fun saveReport(request: EditorAction.SaveReport) {
        val batch = batchDrafts ?: return
        if (state.value.loadingMap) return
        if (exportLocked()) return notice(SaveNotice.STYLE_PREMIUM)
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
        if (exportLocked()) return notice(SaveNotice.STYLE_PREMIUM)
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
                mutableState.update {
                    it.copy(saving = false, notice = notice, savedCopy = output, edited = it.edited && output == null)
                }
            }
        }
    }

    private companion object {
        const val SAVE_DELAY_MS = 1200L
    }
}
