package app.geostamp.stamp

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import androidx.core.graphics.withTranslation
import app.geostamp.editor.StampText
import kotlin.math.min

// How the templates differ. Text, badge, maps and margins are shared, so preview and export always match.
private class Look(
    val width: Float,
    val radius: Float = 22f,
    val padding: Float = 28f,
    val tile: Boolean = false,
    val bar: Boolean = false,
    val frame: Boolean = false,
    val centered: Boolean = false,
    val oneLineDetails: Boolean = false,
    val bare: Boolean = false,
)

private fun StampTemplate.look() = when (this) {
    StampTemplate.CLASSIC -> Look(0.90f, padding = 20f, tile = true)
    StampTemplate.CARD -> Look(0.78f)
    StampTemplate.SIMPLE -> Look(0.63f, radius = 0f)
    StampTemplate.BAR -> Look(0.78f, bar = true)
    StampTemplate.FRAME -> Look(0.78f, frame = true)
    StampTemplate.BANNER -> Look(0.96f, radius = 0f, oneLineDetails = true)
    StampTemplate.ROUND -> Look(0.70f, radius = 34f, padding = 40f, centered = true)
    StampTemplate.TEXT -> Look(0.78f, padding = 10f, bare = true)
}

// The outline layout is only used by the text-only template, which has no panel behind the words.
private class StampLine(private val text: StaticLayout, private val outline: StaticLayout?) {
    val height get() = text.height

    fun draw(canvas: Canvas) {
        outline?.draw(canvas)
        text.draw(canvas)
    }
}

class StampLayout(
    text: StampText,
    defaultLogo: Bitmap,
    aspect: Float,
    private val style: StampStyle = StampStyle(),
    logo: Bitmap? = null,
    private val customFont: ImportedFont? = null,
    private val typefaces: StampTypefaces = StampTypefaces.Platform,
) {
    private val look = style.template.look()
    private val width = 1080f * aspect.coerceIn(1f, 1.8f)
    private val height = width / aspect
    private val margin = min(26f, height * 0.05f)
    private val media = text.media
    private val images = listOfNotNull(media?.map, media?.qr)
    private val targetWidth = width * if (images.isNotEmpty()) 0.90f else look.width
    private val panelWidth = targetWidth - if (look.tile || images.isNotEmpty()) 260f else 0f
    private val padding = look.padding
    private val barSpace = if (look.bar) BAR_WIDTH + BAR_GAP else 0f
    private val contentWidth = (panelWidth - 2 * padding - barSpace).toInt()
    private val badge = StampBadge(style, logo ?: defaultLogo, panelWidth)
    private val background = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = this@StampLayout.style.palette.background
        alpha = (255 * this@StampLayout.style.opacity).toInt()
    }
    private val accent = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = this@StampLayout.style.palette.accent }
    private val frameStroke = Paint(accent).apply {
        this.style = Paint.Style.STROKE
        strokeWidth = FRAME_WIDTH
    }
    private val lines = buildList {
        if (text.title.isNotBlank()) add(line(text.title, 46f, bold = true))
        if (text.note.isNotBlank()) add(line(text.note, 36f))
        if (look.oneLineDetails) {
            val details = listOf(text.coordinates, text.compactTime).filter { it.isNotBlank() }.joinToString("  \u2022  ")
            if (details.isNotBlank()) add(line(details, 34f))
        } else {
            if (text.coordinates.isNotBlank()) {
                if (look.tile) {
                    add(line("Lat: ${text.latitude}\u00b0", 34f))
                    add(line("Long: ${text.longitude}\u00b0", 34f))
                } else add(line(text.coordinates, 34f))
            }
            if (text.timestamp.isNotBlank()) add(line(if (look.tile) text.compactTime else text.timestamp, 34f))
        }
    }
    private val gap = 7f
    private val textHeight = lines.sumOf { it.height } + gap * (lines.size - 1).coerceAtLeast(0)
    private val gutter = 10f
    // Measure text first, then fit whole square maps and QR codes without cropping or stretching.
    private val bodyHeight = maxOf(textHeight + 2 * padding, when {
        images.size == 2 -> 2 * 180f + gutter
        images.isNotEmpty() || look.tile -> 200f
        else -> 0f
    })
    private val imageSize = when {
        images.isNotEmpty() -> (bodyHeight - (images.size - 1) * gutter) / images.size
        look.tile -> 250f
        else -> 0f
    }
    private val panelLeft = if (imageSize > 0f) imageSize + gutter else 0f
    private val cardWidth = panelLeft + panelWidth
    private val cardHeight = bodyHeight + badge.height
    private val card = Path().apply {
        if (!look.bare) addRoundRect(panelLeft, badge.height, cardWidth, cardHeight, look.radius, look.radius, Path.Direction.CW)
    }
    private val tab = Path().also { badge.addTab(it, cardWidth, joined = !look.bare) }
    private val outline = Path().apply {
        addPath(card)
        // Join the tab and card in one fill so translucent backgrounds never overlap twice.
        addPath(tab)
    }
    // The frame traces the card and tab as one shape, without a line where they overlap.
    private val frame = if (look.frame) Path().takeIf { it.op(card, tab, Path.Op.UNION) } else null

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
            frame?.let { drawPath(it, frameStroke) }
            badge.draw(this, cardWidth)
            withTranslation(0f, badge.height) {
                if (look.tile && images.isEmpty()) badge.drawTile(this, imageSize, bodyHeight)
                images.forEachIndexed { index, image ->
                    val top = index * (imageSize + gutter)
                    val rect = RectF(0f, top, imageSize, top + imageSize)
                    drawBitmap(image, null, rect, if (image === media?.qr) qrPaint else mapPaint)
                }
                val top = (bodyHeight - textHeight) / 2
                if (look.bar) {
                    val x = panelLeft + padding
                    drawRoundRect(x, top, x + BAR_WIDTH, top + textHeight, BAR_WIDTH / 2, BAR_WIDTH / 2, accent)
                }
                translate(panelLeft + padding + barSpace, top)
                for (line in lines) {
                    line.draw(this)
                    translate(0f, line.height + gap)
                }
            }
        }
    }

    private val qrPaint = Paint().apply { isFilterBitmap = false }
    private val mapPaint = Paint(Paint.FILTER_BITMAP_FLAG)

    private fun line(value: String, size: Float, bold: Boolean = false): StampLine {
        val fill = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = size * this@StampLayout.style.textScale
            color = this@StampLayout.style.palette.text
            typeface = customFont?.face?.let { Typeface.create(it, if (bold) Typeface.BOLD else Typeface.NORMAL) }
                ?: typefaces.face(this@StampLayout.style.font, bold)
        }
        val alignment = if (look.centered) Layout.Alignment.ALIGN_CENTER else Layout.Alignment.ALIGN_NORMAL
        fun measure(paint: TextPaint) = StaticLayout.Builder.obtain(value, 0, value.length, paint, contentWidth)
            .setAlignment(alignment).build()
        // Without a panel, a background-coloured outline keeps the words readable on any photo.
        val outline = if (look.bare) {
            measure(TextPaint(fill).apply {
                this.style = Paint.Style.STROKE
                strokeJoin = Paint.Join.ROUND
                strokeWidth = fill.textSize * 0.15f
                color = background.color
                alpha = background.alpha
            })
        } else null
        return StampLine(measure(fill), outline)
    }

    private companion object {
        const val BAR_WIDTH = 8f
        const val BAR_GAP = 18f
        const val FRAME_WIDTH = 5f
    }
}
