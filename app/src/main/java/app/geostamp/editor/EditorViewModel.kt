package app.geostamp.editor

import android.net.Uri
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.geostamp.photo.PhotoExporter
import app.geostamp.photo.PhotoTooLarge
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class EditorState(
    val photo: Uri? = null,
    val details: StampDetails = StampDetails.now(),
    val saving: Boolean = false,
    val notice: SaveNotice? = null,
)

enum class SaveNotice { GALLERY, DOCUMENT, TOO_LARGE, FAILED }

class EditorViewModel(
    private val savedState: SavedStateHandle,
    private val exporter: PhotoExporter,
) : ViewModel() {
    private val mutableState = MutableStateFlow(EditorState(photo = savedState["photo"]))
    val state = mutableState.asStateFlow()

    fun select(uri: Uri?) {
        if (uri == null || state.value.saving) return
        savedState["photo"] = uri
        mutableState.update { it.copy(photo = uri, notice = null) }
    }

    fun edit(details: StampDetails) {
        mutableState.update { it.copy(details = details) }
    }

    fun dismissNotice() {
        mutableState.update { it.copy(notice = null) }
    }

    fun save(document: Uri? = null) {
        val snapshot = state.value
        val photo = snapshot.photo ?: return
        if (snapshot.saving || !snapshot.details.canSave) return
        mutableState.update { it.copy(saving = true, notice = null) }
        viewModelScope.launch {
            val notice = try {
                exporter.save(photo, snapshot.details.stamp(), document)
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
