package app.geostamp.photo

import android.content.ContentResolver
import android.content.ContentValues
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.RectF
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import app.geostamp.editor.StampText
import app.geostamp.stamp.StampDesign
import app.geostamp.stamp.StampLayout
import app.geostamp.stamp.StampTypefaces
import java.io.IOException
import java.io.OutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

class PhotoExporter(
    private val resolver: ContentResolver,
    private val decoder: PhotoDecoder,
    private val defaultLogo: Bitmap,
    private val typefaces: StampTypefaces = StampTypefaces.Platform,
) {
    suspend fun save(
        source: Uri,
        stamp: StampText,
        document: Uri?,
        design: StampDesign = StampDesign(),
        crop: PhotoCrop = PhotoCrop.Full,
        folder: Uri? = null,
    ) = withContext(Dispatchers.IO) {
        require(document != source)
        val bitmap = decoder.original(source, crop)
        try {
            currentCoroutineContext().ensureActive()
            bitmap.drawStamp(stamp, design, defaultLogo, typefaces)
            currentCoroutineContext().ensureActive()
            if (folder == null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                publish(bitmap)
            } else {
                val target = document ?: createIn(requireNotNull(folder))
                require(target != source)
                resolver.writeNewDocument(target) { bitmap.writeJpeg(it) }
            }
        } finally {
            bitmap.recycle()
        }
    }

    private fun createIn(folder: Uri): Uri {
        val directory = DocumentsContract.buildDocumentUriUsingTree(folder, DocumentsContract.getTreeDocumentId(folder))
        return DocumentsContract.createDocument(resolver, directory, "image/jpeg", filename())
            ?: throw IOException("Could not create JPEG in selected folder")
    }

    @androidx.annotation.RequiresApi(Build.VERSION_CODES.Q)
    private suspend fun publish(bitmap: Bitmap): Uri {
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, filename())
            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/GeoStamp")
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        val target = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
            ?: throw IOException("Could not create gallery entry")
        var published = false
        try {
            val output = resolver.openOutputStream(target) ?: throw IOException("No output stream")
            output.use { bitmap.writeJpeg(it) }
            currentCoroutineContext().ensureActive()
            values.clear()
            values.put(MediaStore.Images.Media.IS_PENDING, 0)
            if (resolver.update(target, values, null, null) != 1) throw IOException("Could not publish")
            published = true
            return target
        } finally {
            if (!published) resolver.delete(target, null, null)
        }
    }

    private fun Bitmap.writeJpeg(output: OutputStream) {
        if (!compress(Bitmap.CompressFormat.JPEG, 95, output)) throw IOException("JPEG failed")
    }

    companion object {
        fun filename() = "GeoStamp_${System.currentTimeMillis()}.jpg"
    }
}

internal fun Bitmap.drawStamp(
    stamp: StampText, design: StampDesign, defaultLogo: Bitmap, typefaces: StampTypefaces = StampTypefaces.Platform,
) {
    val area = RectF(0f, 0f, width.toFloat(), height.toFloat())
    StampLayout(stamp, defaultLogo, area.width() / area.height(), design.style, design.logo, design.customFont, typefaces)
        .draw(Canvas(this), area, design.position)
}

// Only for newly created Storage Access Framework documents, never for a picked original.
internal suspend fun ContentResolver.writeNewDocument(target: Uri, write: suspend (OutputStream) -> Unit): Uri {
    var finished = false
    try {
        val output = openOutputStream(target) ?: throw IOException("No output stream")
        output.use { write(it) }
        currentCoroutineContext().ensureActive()
        finished = true
        return target
    } finally {
        if (!finished) runCatching { DocumentsContract.deleteDocument(this, target) }
    }
}
