package app.geostamp.stamp

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.text.StaticLayout
import android.text.TextPaint
import androidx.core.graphics.withTranslation
import app.geostamp.editor.StampText
import kotlin.math.min

// Text, artwork and margins share the same reference units for preview and export.
class StampLayout(
    text: StampText,
    defaultLogo: Bitmap,
    aspect: Float,
    private val style: StampStyle = StampStyle(),
    logo: Bitmap? = null,
    private val customFont: ImportedFont? = null,
) {
    private val width = 1080f * aspect.coerceIn(1f, 1.8f)
    private val height = width / aspect
    private val margin = min(26f, height * 0.05f)
    private val classic = style.template == StampTemplate.CLASSIC
    private val simple = style.template == StampTemplate.SIMPLE
    private val media = text.media
    private val images = listOfNotNull(media?.map, media?.qr)
    private val targetWidth = width * if (images.isNotEmpty()) 0.90f else when (style.template) {
        StampTemplate.CLASSIC -> 0.90f
        StampTemplate.CARD -> 0.78f
        StampTemplate.SIMPLE -> 0.63f
    }
    private val panelWidth = targetWidth - if (classic || images.isNotEmpty()) 260f else 0f
    private val padding = if (classic) 20f else 28f
    private val contentWidth = (panelWidth - 2 * padding).toInt()
    private val badge = StampBadge(style, logo ?: defaultLogo, panelWidth)
    private val background = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = this@StampLayout.style.palette.background
        alpha = (255 * this@StampLayout.style.opacity).toInt()
    }
    private val lines = buildList {
        if (text.title.isNotBlank()) add(line(text.title, 46f, bold = true))
        if (text.note.isNotBlank()) add(line(text.note, 36f))
        if (text.coordinates.isNotBlank()) {
            if (classic) {
                add(line("Lat: ${text.latitude}\u00b0", 34f))
                add(line("Long: ${text.longitude}\u00b0", 34f))
            } else add(line(text.coordinates, 34f))
        }
        if (text.timestamp.isNotBlank()) add(line(if (classic) text.compactTime else text.timestamp, 34f))
    }
    private val gap = 7f
    private val textHeight = lines.sumOf { it.height } + gap * (lines.size - 1).coerceAtLeast(0)
    private val gutter = 10f
    // Measure text first, then fit whole square maps and QR codes without cropping or stretching.
    private val bodyHeight = maxOf(textHeight + 2 * padding, when {
        images.size == 2 -> 2 * 180f + gutter
        images.isNotEmpty() || classic -> 200f
        else -> 0f
    })
    private val imageSize = when {
        images.isNotEmpty() -> (bodyHeight - (images.size - 1) * gutter) / images.size
        classic -> 250f
        else -> 0f
    }
    private val panelLeft = if (imageSize > 0f) imageSize + gutter else 0f
    private val cardWidth = panelLeft + panelWidth
    private val cardHeight = bodyHeight + badge.height
    private val outline = Path().apply {
        val radius = if (simple) 0f else 22f
        addRoundRect(panelLeft, badge.height, cardWidth, cardHeight, radius, radius, Path.Direction.CW)
        badge.addTab(this, cardWidth)
    }

    fun placement(photo: RectF, position: StampPosition): StampPlacement {
        val unit = min(photo.width() / width, photo.height() / height)
        val area = RectF(photo).apply { inset(margin * unit, margin * unit) }
        val fit = unit * min(targetWidth / cardWidth, height * 0.58f / cardHeight)
        return StampPlacement(area, cardWidth, cardHeight, fit, position)
    }

    fun bounds(photo: RectF, position: StampPosition = StampPosition()) = placement(photo, position).bounds

    fun draw(canvas: Canvas, photo: RectF, position: StampPosition = StampPosition()) {
        placement(photo, position).draw(canvas) {
            drawPath(outline, background)
            badge.draw(this, cardWidth)
            withTranslation(0f, badge.height) {
                if (classic && images.isEmpty()) badge.drawTile(this, imageSize, bodyHeight)
                images.forEachIndexed { index, image ->
                    val top = index * (imageSize + gutter)
                    val rect = RectF(0f, top, imageSize, top + imageSize)
                    drawBitmap(image, null, rect, if (image === media?.qr) qrPaint else mapPaint)
                }
                translate(panelLeft + padding, (bodyHeight - textHeight) / 2)
                for (line in lines) {
                    line.draw(this)
                    translate(0f, line.height + gap)
                }
            }
        }
    }

    private val qrPaint = Paint().apply { isFilterBitmap = false }
    private val mapPaint = Paint(Paint.FILTER_BITMAP_FLAG)

    private fun line(value: String, size: Float, bold: Boolean = false): StaticLayout {
        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = size * this@StampLayout.style.textScale
            color = this@StampLayout.style.palette.text
            val family = customFont?.face ?: when (this@StampLayout.style.font) {
                StampFont.SANS -> Typeface.SANS_SERIF
                StampFont.SERIF -> Typeface.SERIF
                StampFont.MONO -> Typeface.MONOSPACE
            }
            typeface = Typeface.create(family, if (bold) Typeface.BOLD else Typeface.NORMAL)
        }
        return StaticLayout.Builder.obtain(value, 0, value.length, paint, contentWidth).build()
    }
}
