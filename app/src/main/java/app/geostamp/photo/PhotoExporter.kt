package app.geostamp.photo

import android.content.ContentResolver
import android.content.ContentValues
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.RectF
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import app.geostamp.editor.StampText
import app.geostamp.stamp.StampLayout
import app.geostamp.stamp.StampDesign
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

class PhotoExporter(
    private val resolver: ContentResolver,
    private val decoder: PhotoDecoder,
    private val defaultLogo: Bitmap,
) {
    suspend fun save(
        source: Uri,
        stamp: StampText,
        document: Uri?,
        design: StampDesign = StampDesign(),
        crop: PhotoCrop = PhotoCrop.Full,
    ) = withContext(Dispatchers.IO) {
        require(document != source)
        val bitmap = decoder.original(source, crop)
        try {
            currentCoroutineContext().ensureActive()
            val width = bitmap.width.toFloat()
            val height = bitmap.height.toFloat()
            StampLayout(stamp, defaultLogo, width / height, design.style, design.logo, design.customFont)
                .draw(Canvas(bitmap), RectF(0f, 0f, width, height), design.position)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                publish(bitmap)
            } else {
                write(bitmap, requireNotNull(document))
                document
            }
        } finally {
            bitmap.recycle()
        }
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
            write(bitmap, target)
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

    private fun write(bitmap: Bitmap, target: Uri) {
        val output = resolver.openOutputStream(target) ?: throw IOException("No output stream")
        output.use {
            if (!bitmap.compress(Bitmap.CompressFormat.JPEG, 95, it)) throw IOException("JPEG failed")
        }
    }

    companion object {
        fun filename() = "GeoStamp_${System.currentTimeMillis()}.jpg"
    }
}
