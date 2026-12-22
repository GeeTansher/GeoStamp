package app.geostamp.project

import android.graphics.Bitmap
import android.net.Uri
import app.geostamp.editor.Draft
import app.geostamp.editor.Point
import app.geostamp.stamp.StampDesign
import java.io.File

// A photo of a project. The draft is null until the photo has been opened, so untouched photos cost nothing.
class ProjectPhoto(val uri: Uri, val draft: Draft?)

// Everything needed to resume editing. Photos are referenced, never copied (except camera shots, see ProjectStore).
class Project(
    val photos: List<ProjectPhoto>,
    val current: Int = 0,
    val base: StampDesign? = null,
    val mapsMissing: Boolean = false,
)

class ProjectSummary(
    val id: String,
    val photos: Int,
    val updated: Long,
    val title: String,
    val thumb: File?,
    val bytes: Long,
)

// What a project store needs from the app, kept out of the store so it stays testable.
interface ProjectHooks {
    fun thumbnail(uri: Uri): Bitmap

    // Ask Android to keep read access to a picked photo after the app restarts.
    fun keepAccess(uri: Uri) {}

    // Maps are never stored in a project; the cached one is reused while it is still there.
    fun cachedMap(point: Point): Bitmap? = null
}
