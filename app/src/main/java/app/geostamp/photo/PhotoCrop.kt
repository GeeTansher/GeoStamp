package app.geostamp.photo

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import androidx.core.graphics.createBitmap
import kotlin.math.roundToInt

// Fractions refer to the upright image, independent of the preview's sampling factor.
data class PhotoCrop(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    init {
        require(left >= 0f && left < right && right <= 1f && top >= 0f && top < bottom && bottom <= 1f)
    }

    fun pixels(width: Int, height: Int): Rect {
        val x = (left * width).roundToInt().coerceAtMost(width - 1)
        val y = (top * height).roundToInt().coerceAtMost(height - 1)
        return Rect(x, y, (right * width).roundToInt().coerceAtLeast(x + 1),
            (bottom * height).roundToInt().coerceAtLeast(y + 1))
    }

    fun logo(image: Bitmap): Bitmap {
        val source = pixels(image.width, image.height)
        val side = minOf(source.width(), source.height(), 384)
        val result = createBitmap(side, side)
        Canvas(result).drawBitmap(image, source, Rect(0, 0, side, side), Paint(Paint.FILTER_BITMAP_FLAG))
        return result
    }

    companion object {
        val Full = PhotoCrop(0f, 0f, 1f, 1f)

        fun square(width: Int, height: Int): PhotoCrop {
            val side = minOf(width, height)
            val x = (width - side) / (2f * width)
            val y = (height - side) / (2f * height)
            return PhotoCrop(x, y, 1f - x, 1f - y)
        }
    }
}
