package app.geostamp.report

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.graphics.pdf.PdfDocument.PageInfo
import android.net.Uri
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import androidx.core.graphics.withSave
import androidx.core.graphics.withTranslation
import app.geostamp.R
import app.geostamp.editor.Draft
import app.geostamp.photo.PhotoDecoder
import app.geostamp.photo.drawStamp
import app.geostamp.photo.writeNewDocument
import app.geostamp.stamp.StampTypefaces
import app.geostamp.stamp.geoStampLogo
import java.io.OutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

sealed interface PdfSpec

enum class PhotoLayout(val perPage: Int) : PdfSpec {
    ONE(1), TWO(2);

    fun pageCount(photos: Int) = (photos + perPage - 1) / perPage
}

data class ReportSpec(val before: Int, val after: Int, val title: String, val notes: String) : PdfSpec {
    fun validFor(count: Int) = before in 0 until count && after in 0 until count && before != after &&
        title.length <= TITLE_LIMIT && notes.length <= NOTES_LIMIT

    companion object {
        const val TITLE_LIMIT = 48
        const val NOTES_LIMIT = 600
    }
}

internal data class ReportPhoto(val uri: Uri, val draft: Draft)
internal class InvalidReport : IllegalArgumentException()

class PhotoReport(private val app: Context, private val decoder: PhotoDecoder) {
    private val logo by lazy { app.resources.geoStampLogo() }
    private val typefaces by lazy { StampTypefaces.bundled(app.assets) }
    private val ink = 0xFF103A33.toInt()
    private val green = 0xFF10594D.toInt()
    private val muted = 0xFF48665F.toInt()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

    internal suspend fun save(target: Uri, spec: PdfSpec, photos: List<ReportPhoto>): Uri =
        withContext(Dispatchers.IO) {
            require(photos.none { it.uri == target })
            app.contentResolver.writeNewDocument(target) { output ->
                if (photos.isEmpty() || photos.any { !it.draft.details.canSave } ||
                    spec is ReportSpec && (photos.size != 2 || photos[0].uri == photos[1].uri)
                ) {
                    throw InvalidReport()
                }
                write(output, spec, photos)
            }
        }

    private suspend fun write(output: OutputStream, spec: PdfSpec, photos: List<ReportPhoto>) {
        val context = currentCoroutineContext()
        val pdf = PdfDocument()
        try {
            drawPages(spec, photos) { info, draw ->
                context.ensureActive()
                val page = pdf.startPage(info)
                try {
                    draw(page.canvas)
                } finally {
                    pdf.finishPage(page)
                }
            }
            context.ensureActive()
            pdf.writeTo(output)
        } finally {
            pdf.close()
        }
    }

    internal fun drawPages(
        spec: PdfSpec,
        photos: List<ReportPhoto>,
        page: (PageInfo, (Canvas) -> Unit) -> Unit,
    ) {
        when (spec) {
            is PhotoLayout -> drawPhotos(spec, photos, page)
            is ReportSpec -> drawComparison(spec, photos[0], photos[1], page)
        }
    }

    private fun drawPhotos(
        layout: PhotoLayout,
        photos: List<ReportPhoto>,
        page: (PageInfo, (Canvas) -> Unit) -> Unit,
    ) {
        for (start in photos.indices step layout.perPage) {
            val pair = layout == PhotoLayout.TWO && start + 1 < photos.size
            withStampedPhoto(photos[start]) { first ->
                // Portrait pairs sit side by side; landscape pairs stack. A lone photo gets the whole page.
                val wide = if (pair) first.width < first.height else first.width > first.height
                val width = if (wide) 842 else 595
                val height = if (wide) 595 else 842
                val info = PageInfo.Builder(width, height, start / layout.perPage + 1).create()
                page(info) { canvas ->
                    canvas.drawColor(Color.WHITE)
                    val area = RectF(18f, 18f, width - 18f, height - 18f)
                    if (pair) {
                        if (wide) area.right = width / 2f - 6f else area.bottom = height / 2f - 6f
                    }
                    drawFitted(canvas, first, area)
                    if (pair) {
                        if (wide) area.offset(area.width() + 12f, 0f) else area.offset(0f, area.height() + 12f)
                        withStampedPhoto(photos[start + 1]) { drawFitted(canvas, it, area) }
                    }
                }
            }
        }
    }

    private fun drawComparison(
        spec: ReportSpec,
        before: ReportPhoto,
        after: ReportPhoto,
        page: (PageInfo, (Canvas) -> Unit) -> Unit,
    ) {
        val notes = spec.notes.trim().takeIf { it.isNotEmpty() }?.let { layout(it, 539, 12f) }
        var line = 0
        var number = 1
        do {
            page(PageInfo.Builder(595, 842, number).create()) { canvas ->
                header(canvas, before.draft, spec.title, number)
                if (number == 1) {
                    card(canvas, before, R.string.before_label, 142f)
                    card(canvas, after, R.string.after_label, 368f)
                }
                if (notes != null) line = drawNotes(canvas, notes, line, if (number == 1) 606 else 150)
            }
            number++
        } while (notes != null && line < notes.lineCount)
    }

    private fun header(canvas: Canvas, draft: Draft, title: String, page: Int) {
        canvas.drawColor(Color.WHITE)
        canvas.drawRect(0f, 0f, 595f, 68f, paint.apply { color = ink })
        val style = draft.design.style
        if (style.showBadge) {
            canvas.drawBitmap(draft.design.logo ?: logo, null, RectF(28f, 15f, 66f, 53f), paint)
            val brand = style.brand.trim().ifEmpty { if (draft.design.logo == null) app.getString(R.string.app_name) else "" }
            layout(brand, 355, 18f, Color.WHITE, true, 1).at(canvas, 78f, 23f)
        }
        layout(app.getString(R.string.report_kind), 130, 12f, 0xFFE1FFAB.toInt(), true, 1)
            .at(canvas, if (style.showBadge) 443f else 28f, 26f)
        val heading = title.trim().ifEmpty { app.getString(R.string.report_heading) }
        layout(heading, 539, 20f, ink, true, 2).at(canvas, 28f, 82f)
        canvas.drawRect(28f, 801f, 567f, 802f, paint.apply { color = 0xFFDBE8E2.toInt() })
        layout(app.getString(R.string.report_page, page), 539, 10f, muted).at(canvas, 28f, 811f)
    }

    private inline fun withStampedPhoto(photo: ReportPhoto, draw: (Bitmap) -> Unit) {
        // Embed only the cropped, stamped pixels, not a clipped copy of the original.
        val draft = photo.draft
        val image = decoder.report(photo.uri, draft.crop)
        try {
            image.drawStamp(draft.stamp(), draft.design, logo, typefaces)
            draw(image)
        } finally {
            image.recycle()
        }
    }

    private fun drawFitted(canvas: Canvas, image: Bitmap, area: RectF) {
        val scale = minOf(area.width() / image.width, area.height() / image.height)
        val w = image.width * scale / 2
        val h = image.height * scale / 2
        val x = area.centerX()
        val y = area.centerY()
        canvas.drawBitmap(image, null, RectF(x - w, y - h, x + w, y + h), paint)
    }

    private fun card(canvas: Canvas, photo: ReportPhoto, label: Int, top: Float) {
        val stamp = photo.draft.stamp()
        val box = RectF(28f, top, 567f, top + 212f)
        canvas.drawRoundRect(box, 12f, 12f, paint.apply { color = 0xFFF0F5F1.toInt() })
        withStampedPhoto(photo) { drawFitted(canvas, it, RectF(40f, top + 12f, 305f, box.bottom - 12f)) }
        var y = top + 14f
        fun caption(value: String, size: Float, color: Int, bold: Boolean, lines: Int) {
            if (value.isEmpty()) return
            val text = layout(value, 230, size, color, bold, lines)
            text.at(canvas, 321f, y)
            y += text.height + 6
        }
        caption(app.getString(label), 12f, green, true, 1)
        caption(stamp.title, 15f, ink, true, 3)
        caption(stamp.compactTime, 11f, ink, false, 2)
        caption(stamp.coordinates, 11f, green, false, 2)
        caption(stamp.note, 10f, muted, false, ((box.bottom - y - 8) / 14).toInt().coerceAtLeast(1))
    }

    private fun drawNotes(canvas: Canvas, notes: StaticLayout, first: Int, top: Int): Int {
        layout(app.getString(R.string.job_notes), 539, 13f, green, true).at(canvas, 28f, top.toFloat())
        val y = top + 24
        val start = notes.getLineTop(first)
        var end = first + 1
        while (end < notes.lineCount && y + notes.getLineBottom(end) - start < 791) end++
        canvas.withSave {
            clipRect(28, y, 567, y + notes.getLineTop(end) - start)
            notes.at(this, 28f, (y - start).toFloat())
        }
        return end
    }

    private fun layout(
        text: String,
        width: Int,
        size: Float,
        color: Int = ink,
        bold: Boolean = false,
        lines: Int = Int.MAX_VALUE,
    ): StaticLayout {
        val font = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = size
            this.color = color
            if (bold) typeface = Typeface.DEFAULT_BOLD
        }
        return StaticLayout.Builder.obtain(text, 0, text.length, font, width)
            .setIncludePad(false).setMaxLines(lines).setEllipsize(TextUtils.TruncateAt.END).build()
    }

    private fun StaticLayout.at(canvas: Canvas, x: Float, y: Float) {
        canvas.withTranslation(x, y) { draw(this) }
    }
}
