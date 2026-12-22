package app.geostamp.stamp

import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.text.TextPaint
import android.text.TextUtils
import androidx.core.graphics.withSave
import androidx.core.graphics.drawable.toBitmap
import app.geostamp.R

internal fun Resources.geoStampLogo() = getDrawable(R.drawable.ic_geostamp, null).toBitmap(384, 384)

internal class StampBadge(
    style: StampStyle,
    private val logo: Bitmap,
    maxWidth: Float,
) {
    private val icon = 42f * style.logoScale
    val height = if (style.showBadge) icon + 16f else 0f
    private val paint = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
        textSize = 30f
        typeface = Typeface.DEFAULT_BOLD
        color = style.palette.accent
    }
    private val label = TextUtils.ellipsize(
        style.brand.trim(), paint, maxWidth - icon - 36f, TextUtils.TruncateAt.END,
    ).toString()
    private val badgeWidth = icon + if (label.isEmpty()) 20f else paint.measureText(label) + 36f
    private val ink = Paint(Paint.ANTI_ALIAS_FLAG)
    private val pin = Path().apply {
        moveTo(0f, 0.48f)
        cubicTo(-0.16f, 0.27f, -0.37f, 0.12f, -0.37f, -0.1f)
        cubicTo(-0.37f, -0.58f, 0.37f, -0.58f, 0.37f, -0.1f)
        cubicTo(0.37f, 0.12f, 0.16f, 0.27f, 0f, 0.48f)
        addCircle(0f, -0.1f, 0.14f, Path.Direction.CW)
        fillType = Path.FillType.EVEN_ODD
    }

    fun addTab(outline: Path, right: Float, joined: Boolean = true) {
        if (height == 0f) return
        // Joined to a card, the tab reaches into it; on its own (text-only look) it is just a small pill.
        val bottom = if (joined) height + 38f else height
        outline.addRoundRect(right - badgeWidth, 0f, right, bottom, 16f, 16f, Path.Direction.CW)
    }

    fun draw(canvas: Canvas, right: Float) {
        if (height == 0f) return
        val cx = right - badgeWidth + 10f + icon / 2
        val cy = height / 2
        val fit = icon / maxOf(logo.width, logo.height)
        val w = logo.width * fit / 2
        val h = logo.height * fit / 2
        canvas.drawBitmap(logo, null, RectF(cx - w, cy - h, cx + w, cy + h), paint)
        if (label.isNotEmpty()) {
            canvas.drawText(label, cx + icon / 2 + 10f, cy - (paint.ascent() + paint.descent()) / 2, paint)
        }
    }

    fun drawTile(canvas: Canvas, width: Float, height: Float) {
        val cx = width / 2
        val cy = height / 2
        val size = minOf(width, height)
        ink.color = 0xFF123E39.toInt()
        canvas.drawRoundRect(0f, 0f, width, height, 22f, 22f, ink)
        ink.color = 0xFF20564B.toInt()
        canvas.drawCircle(cx, cy, size * 0.46f, ink)
        ink.color = 0xFF307362.toInt()
        canvas.drawCircle(cx, cy, size * 0.34f, ink)
        drawPin(canvas, cx, cy, size * 0.5f, 0xFFE1FFAB.toInt())
    }

    private fun drawPin(canvas: Canvas, x: Float, y: Float, size: Float, color: Int) {
        ink.color = color
        canvas.withSave {
            translate(x, y)
            scale(size, size)
            drawPath(pin, ink)
        }
    }
}
