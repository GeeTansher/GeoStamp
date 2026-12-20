package app.geostamp.stamp

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.text.StaticLayout
import android.text.TextPaint
import androidx.core.graphics.withTranslation
import app.geostamp.editor.StampText
import kotlin.math.min
import kotlin.math.roundToInt

// Measure once in reference units. Only the final canvas transform depends on output pixels.
class StampLayout(text: StampText, sourceLabel: String, aspect: Float) {
    private val width = 1080f * aspect.coerceIn(1f, 1.8f)
    private val height = width / aspect
    private val margin = 32f
    private val padding = 32f
    private val cardWidth = width - 2 * margin
    private val background = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xE00A302C.toInt() }
    private val lines = buildList {
        add(line(sourceLabel, 30f, bold = true, color = 0xFFE1FFAB.toInt()))
        if (text.title.isNotBlank()) add(line(text.title, 52f, bold = true))
        if (text.note.isNotBlank()) add(line(text.note, 38f))
        if (text.timestamp.isNotBlank()) add(line(text.timestamp, 34f))
        if (text.coordinates.isNotBlank()) add(line(text.coordinates, 34f))
    }
    private val gap = 9f
    private val cardHeight = 2 * padding + lines.sumOf { it.height } + gap * (lines.size - 1)

    fun bounds(photo: RectF): RectF {
        val unit = min(photo.width() / width, photo.height() / height)
        val scale = unit * min(1f, height * 0.58f / cardHeight)
        val left = photo.left + margin * unit
        val bottom = photo.bottom - margin * unit
        return RectF(left, bottom - cardHeight * scale, left + cardWidth * scale, bottom)
    }

    fun draw(canvas: Canvas, photo: RectF) {
        val rect = bounds(photo)
        val scale = rect.width() / cardWidth
        canvas.withTranslation(rect.left, rect.top) {
            scale(scale, scale)
            drawRoundRect(0f, 0f, cardWidth, cardHeight, 32f, 32f, background)
            translate(padding, padding)
            for (line in lines) {
                line.draw(this)
                translate(0f, line.height + gap)
            }
        }
    }

    private fun line(value: String, size: Float, bold: Boolean = false, color: Int = Color.WHITE): StaticLayout {
        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = size
            this.color = color
            typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        }
        val contentWidth = (cardWidth - 2 * padding).roundToInt()
        return StaticLayout.Builder.obtain(value, 0, value.length, paint, contentWidth).build()
    }
}
