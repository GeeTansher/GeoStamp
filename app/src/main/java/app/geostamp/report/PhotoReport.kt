package app.geostamp.report

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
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
import app.geostamp.stamp.geoStampLogo
import java.io.OutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class ReportSpec(val before: Int, val after: Int, val title: String, val notes: String) {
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
    private val ink = 0xFF103A33.toInt()
    private val green = 0xFF10594D.toInt()
    private val muted = 0xFF48665F.toInt()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

    internal suspend fun save(target: Uri, spec: ReportSpec, before: ReportPhoto, after: ReportPhoto): Uri =
        withContext(Dispatchers.IO) {
            require(target != before.uri && target != after.uri)
            app.contentResolver.writeNewDocument(target) { output ->
                if (before.uri == after.uri || !before.draft.details.canSave || !after.draft.details.canSave) {
                    throw InvalidReport()
                }
                write(output, spec, before, after)
            }
        }

    private fun write(output: OutputStream, spec: ReportSpec, before: ReportPhoto, after: ReportPhoto) {
        val pdf = PdfDocument()
        try {
            drawPages(spec, before, after) { number, draw ->
                val page = pdf.startPage(PdfDocument.PageInfo.Builder(595, 842, number).create())
                try {
                    draw(page.canvas)
                } finally {
                    pdf.finishPage(page)
                }
            }
            pdf.writeTo(output)
        } finally {
            pdf.close()
        }
    }

    internal fun drawPages(
        spec: ReportSpec,
        before: ReportPhoto,
        after: ReportPhoto,
        page: (Int, (Canvas) -> Unit) -> Unit,
    ) {
        val notes = spec.notes.trim().takeIf { it.isNotEmpty() }?.let { layout(it, 539, 12f) }
        var line = 0
        var number = 1
        do {
            page(number) { canvas ->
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

    private fun card(canvas: Canvas, photo: ReportPhoto, label: Int, top: Float) {
        val draft = photo.draft
        val stamp = draft.stamp()
        val box = RectF(28f, top, 567f, top + 212f)
        canvas.drawRoundRect(box, 12f, 12f, paint.apply { color = 0xFFF0F5F1.toInt() })
        // Embed only the cropped, stamped pixels, not a clipped copy of the original.
        val image = decoder.report(photo.uri, draft.crop)
        try {
            image.drawStamp(stamp, draft.design, logo)
            val scale = minOf(265f / image.width, 188f / image.height)
            val w = image.width * scale / 2
            val h = image.height * scale / 2
            val area = RectF(172.5f - w, box.centerY() - h, 172.5f + w, box.centerY() + h)
            canvas.drawBitmap(image, null, area, paint)
        } finally {
            image.recycle()
        }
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
