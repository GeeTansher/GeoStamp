package app.geostamp.photo

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import androidx.exifinterface.media.ExifInterface
import java.io.IOException

class PhotoTooLarge : IOException()

class PhotoDecoder(private val resolver: ContentResolver) {
    fun preview(uri: Uri) = decode(uri, preview = true)

    fun original(uri: Uri) = decode(uri, preview = false)

    private fun decode(uri: Uri, preview: Boolean): Bitmap {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        open(uri).use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) throw IOException("Invalid photo")

        val exif = open(uri).use { ExifInterface(it) }
        val transform = Matrix().apply {
            if (exif.isFlipped) setScale(-1f, 1f)
            postRotate(exif.rotationDegrees.toFloat())
        }
        val options = BitmapFactory.Options().apply {
            inMutable = true
            inPreferredConfig = Bitmap.Config.ARGB_8888
            if (preview) {
                inSampleSize = 1
                val longest = maxOf(bounds.outWidth, bounds.outHeight)
                while (longest > 2048L * inSampleSize) inSampleSize *= 2
            }
        }
        // Rotating or mirroring temporarily needs a second full-size pixel buffer.
        val pixels = bounds.outWidth.toLong() * bounds.outHeight
        val bytesPerPixel = if (transform.isIdentity) 4 else 8
        if (!preview && pixels > Runtime.getRuntime().maxMemory() / 2 / bytesPerPixel) {
            throw PhotoTooLarge()
        }
        val bitmap = open(uri).use { BitmapFactory.decodeStream(it, null, options) }
            ?: throw IOException("Cannot decode photo")
        if (transform.isIdentity) return bitmap
        return try {
            Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, transform, true)
        } finally {
            bitmap.recycle()
        }
    }

    private fun open(uri: Uri) = resolver.openInputStream(uri) ?: throw IOException("No photo stream")
}
