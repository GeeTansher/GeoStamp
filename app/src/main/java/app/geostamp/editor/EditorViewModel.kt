package app.geostamp.editor

import android.net.Uri
import android.os.SystemClock
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.geostamp.photo.PhotoDecoder
import app.geostamp.location.*
import java.time.Instant
import java.time.ZoneId
import java.io.File
import app.geostamp.photo.PhotoExporter
import app.geostamp.photo.PhotoTooLarge
import app.geostamp.stamp.ImportedFont
import app.geostamp.stamp.PresetStore
import app.geostamp.stamp.StampDesign
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class EditorState(
    val photo: Uri? = null,
    val draft: Draft = Draft(),
    val canUndo: Boolean = false,
    val canRedo: Boolean = false,
    val presets: List<String> = emptyList(),
    val places: List<Place> = emptyList(),
    val loadingMap: Boolean = false,
    val updatingDesign: Boolean = false,
    val saving: Boolean = false,
    val notice: SaveNotice? = null,
) {
    val details get() = draft.details
    val design get() = draft.design
    val busy get() = saving || updatingDesign
}

sealed interface EditorAction {
    data class UsePlace(val place: Place) : EditorAction
    data class DeletePlace(val place: Place) : EditorAction
    data object SavePlace : EditorAction
    data class UseDevice(val point: Point) : EditorAction
    data object ToggleQr : EditorAction
    data object ToggleMap : EditorAction
    data class ImportFont(val uri: Uri) : EditorAction
    data class Details(val value: StampDetails) : EditorAction
    data class Design(val value: StampDesign, val continuous: Boolean = false) : EditorAction
    data class SavePreset(val name: String) : EditorAction
    data class LoadPreset(val name: String) : EditorAction
    data class DeletePreset(val name: String) : EditorAction
    data object Finish : EditorAction
    data object Undo : EditorAction
    data object Redo : EditorAction
}

enum class SaveNotice {
    GALLERY, DOCUMENT, TOO_LARGE, FAILED, LOGO_FAILED, FONT_FAILED, PRESET_FAILED, PRESET_SAVED,
    PLACE_SAVED, PLACE_FAILED, MAP_FAILED, MAP_LIMIT,
}

class EditorViewModel(
    private val savedState: SavedStateHandle,
    private val exporter: PhotoExporter,
    private val decoder: PhotoDecoder,
    private val presets: PresetStore,
    private val places: Places,
    private val maps: StaticMaps,
    private val loadFont: (Uri) -> ImportedFont,
) : ViewModel() {
    private val mutableState = MutableStateFlow(EditorState(
        photo = savedState["photo"],
        draft = Draft(savedState.get<Long>("captured")?.let { captureDetails(it) } ?: StampDetails.now()),
    ))
    val state = mutableState.asStateFlow()
    private var history = EditHistory(state.value.draft)
    private var mapJob: Job? = null

    init {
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

    fun captured(uri: Uri, time: Long) = openPhoto(uri, time)

    private fun captureDetails(time: Long): StampDetails {
        val at = Instant.ofEpochMilli(time).atZone(ZoneId.systemDefault())
        return StampDetails(at.toLocalDateTime().withSecond(0).withNano(0), at.zone, photoSource = PhotoSource.CAMERA)
    }

    private fun openPhoto(uri: Uri?, captured: Long?) {
        if (uri == null || state.value.busy || uri == state.value.photo) return
        val previous = state.value
        cancelMap()
        if (previous.details.photoSource != PhotoSource.GALLERY && previous.photo?.scheme == "file") {
            previous.photo.path?.let { path -> viewModelScope.launch(Dispatchers.IO) { File(path).delete() } }
        }
        savedState["photo"] = uri
        savedState["captured"] = captured
        val draft = when {
            captured != null -> Draft(captureDetails(captured), previous.design)
            previous.details.photoSource != PhotoSource.GALLERY -> Draft(design = previous.design)
            else -> previous.draft
        }
        history = EditHistory(draft)
        mutableState.update { it.copy(photo = uri, draft = draft, canUndo = false, canRedo = false, notice = null) }
    }

    fun action(event: EditorAction) {
        if (event == EditorAction.Finish) return history.finish()
        if (state.value.busy) return
        val draft = history.current
        when (event) {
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
            EditorAction.Finish -> return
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
                notice(SaveNotice.MAP_LIMIT)
            } catch (_: Exception) {
                notice(SaveNotice.MAP_FAILED)
            } finally {
                if (kotlinx.coroutines.currentCoroutineContext()[Job] == mapJob) {
                    mutableState.update { it.copy(loadingMap = false) }
                }
            }
        }
    }

    private fun publishDraft() {
        mutableState.update { it.copy(draft = history.current, canUndo = history.canUndo, canRedo = history.canRedo) }
    }

    fun selectLogo(uri: Uri?) {
        if (uri == null || state.value.busy) return
        val design = history.current.design
        designTask(failure = SaveNotice.LOGO_FAILED) { design.copy(logo = decoder.logo(uri)) }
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
        mutableState.update { it.copy(notice = null) }
    }

    fun save(document: Uri? = null) {
        val snapshot = state.value
        val photo = snapshot.photo ?: return
        if (snapshot.busy || snapshot.loadingMap || !snapshot.details.canSave) return
        mutableState.update { it.copy(saving = true, notice = null) }
        viewModelScope.launch {
            val notice = try {
                exporter.save(photo, snapshot.draft.stamp(), document, snapshot.design)
                if (document == null) SaveNotice.GALLERY else SaveNotice.DOCUMENT
            } catch (e: CancellationException) {
                throw e
            } catch (_: PhotoTooLarge) {
                SaveNotice.TOO_LARGE
            } catch (_: OutOfMemoryError) {
                SaveNotice.TOO_LARGE
            } catch (_: Exception) {
                SaveNotice.FAILED
            }
            mutableState.update { it.copy(saving = false, notice = notice) }
        }
    }
}
