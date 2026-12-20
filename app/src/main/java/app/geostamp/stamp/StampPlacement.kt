package app.geostamp.stamp

import android.graphics.Canvas
import android.graphics.RectF
import androidx.core.graphics.withSave
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

// Project the rotated footprint first so the same anchor fits at every angle.
class StampPlacement(
    area: RectF,
    private val width: Float,
    private val height: Float,
    unit: Float,
    private val position: StampPosition,
) {
    private val radians = Math.toRadians(position.rotation.toDouble())
    private val c = cos(radians).toFloat()
    private val s = sin(radians).toFloat()
    private val spanX = abs(c) * width + abs(s) * height
    private val spanY = abs(s) * width + abs(c) * height
    private val scale = minOf(unit * position.scale, area.width() / spanX, area.height() / spanY)
    val travelX = (area.width() - spanX * scale).coerceAtLeast(0f)
    val travelY = (area.height() - spanY * scale).coerceAtLeast(0f)
    val bounds = RectF(
        area.left + position.x * travelX,
        area.top + position.y * travelY,
        area.right - (1f - position.x) * travelX,
        area.bottom - (1f - position.y) * travelY,
    )

    fun contains(x: Float, y: Float, minTarget: Float): Boolean {
        val dx = x - bounds.centerX()
        val dy = y - bounds.centerY()
        return abs(dx * c + dy * s) * 2 <= maxOf(minTarget, width * scale) &&
            abs(dy * c - dx * s) * 2 <= maxOf(minTarget, height * scale)
    }

    fun draw(canvas: Canvas, content: Canvas.() -> Unit) {
        canvas.withSave {
            translate(bounds.centerX(), bounds.centerY())
            rotate(position.rotation)
            scale(this@StampPlacement.scale, this@StampPlacement.scale)
            translate(-this@StampPlacement.width / 2, -this@StampPlacement.height / 2)
            content()
        }
    }
}
