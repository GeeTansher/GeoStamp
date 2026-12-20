package app.geostamp.stamp

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.text.TextPaint
import android.text.TextUtils
import androidx.core.graphics.withSave
import androidx.core.graphics.withTranslation

internal class StampBadge(
    style: StampStyle,
    private val logo: Bitmap?,
    source: String,
    maxWidth: Float,
) {
    private val icon = 48f * style.logoScale
    val height = maxOf(66f, icon + 16f)
    private val paint = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
        textSize = 30f
        typeface = Typeface.DEFAULT_BOLD
        color = style.palette.accent
    }
    private val suffix = "  /  $source"
    private val brand = TextUtils.ellipsize(
        style.brand.trim().ifBlank { "GeoStamp" }, paint,
        maxWidth - icon - 48f - paint.measureText(suffix), TextUtils.TruncateAt.END,
    ).toString()
    private val label = brand + suffix
    private val badgeWidth = minOf(maxWidth, paint.measureText(label) + icon + 48f)
    private val ink = Paint(Paint.ANTI_ALIAS_FLAG)
    private val pin = Path().apply {
        moveTo(0f, 0.48f)
        cubicTo(-0.16f, 0.27f, -0.37f, 0.12f, -0.37f, -0.1f)
        cubicTo(-0.37f, -0.58f, 0.37f, -0.58f, 0.37f, -0.1f)
        cubicTo(0.37f, 0.12f, 0.16f, 0.27f, 0f, 0.48f)
        addCircle(0f, -0.1f, 0.14f, Path.Direction.CW)
        fillType = Path.FillType.EVEN_ODD
    }

    fun draw(canvas: Canvas, cardWidth: Float, background: Paint, right: Boolean) {
        canvas.withTranslation(if (right) cardWidth - badgeWidth else 0f, 0f) {
            drawRoundRect(0f, 0f, badgeWidth, this@StampBadge.height - 3f, 18f, 18f, background)
            val cx = 14f + icon / 2
            val cy = (this@StampBadge.height - 3f) / 2
            if (logo == null) {
                drawPin(this, cx, cy, icon, paint.color)
            } else {
                val fit = icon / maxOf(logo.width, logo.height)
                val w = logo.width * fit / 2
                val h = logo.height * fit / 2
                drawBitmap(logo, null, RectF(cx - w, cy - h, cx + w, cy + h), paint)
            }
            drawText(label, icon + 25f, cy - (paint.ascent() + paint.descent()) / 2, paint)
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
