package app.geostamp.photo

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.graphics.Rect
import android.graphics.RectF
import android.net.Uri
import androidx.exifinterface.media.ExifInterface
import java.io.IOException

class PhotoTooLarge : IOException()

class PhotoDecoder(private val resolver: ContentResolver) {
    fun preview(uri: Uri) = decode(uri, maxSide = 2048)

    fun thumbnail(uri: Uri) = decode(uri, maxSide = 192)

    internal fun report(uri: Uri, crop: PhotoCrop) = decode(uri, maxSide = 1600, crop = crop)

    fun original(uri: Uri, crop: PhotoCrop = PhotoCrop.Full) = decode(uri, maxSide = null, crop = crop)

    private fun decode(uri: Uri, maxSide: Int?, crop: PhotoCrop = PhotoCrop.Full): Bitmap {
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
            if (maxSide != null) {
                inSampleSize = 1
                val longest = maxOf(bounds.outWidth, bounds.outHeight)
                while (longest > maxSide.toLong() * inSampleSize) inSampleSize *= 2
            }
        }
        // Map the upright selection back to raw pixels so rotation and crop share one output buffer.
        fun sourceRegion(width: Int, height: Int): Rect {
            val region = Rect(0, 0, width, height)
            if (crop == PhotoCrop.Full) return region
            val upright = RectF(region).also { transform.mapRect(it) }
            val selected = RectF(crop.pixels(upright.width().toInt(), upright.height().toInt()))
            selected.offset(upright.left, upright.top)
            val inverse = Matrix()
            check(transform.invert(inverse))
            inverse.mapRect(selected)
            selected.round(region)
            return region
        }
        val region = sourceRegion(bounds.outWidth, bounds.outHeight)
        val pixels = bounds.outWidth.toLong() * bounds.outHeight
        val needsCopy = !transform.isIdentity || crop != PhotoCrop.Full
        val extra = if (needsCopy) region.width().toLong() * region.height() else 0L
        if (maxSide == null && pixels + extra > Runtime.getRuntime().maxMemory() / 8) {
            throw PhotoTooLarge()
        }
        val bitmap = open(uri).use { BitmapFactory.decodeStream(it, null, options) }
            ?: throw IOException("Cannot decode photo")
        if (!needsCopy) return bitmap
        return try {
            if (maxSide != null) region.set(sourceRegion(bitmap.width, bitmap.height))
            Bitmap.createBitmap(bitmap, region.left, region.top, region.width(), region.height(), transform, true)
        } finally {
            bitmap.recycle()
        }
    }

    private fun open(uri: Uri) = resolver.openInputStream(uri) ?: throw IOException("No photo stream")
}
