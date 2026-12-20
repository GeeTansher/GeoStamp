package app.geostamp.stamp

import kotlin.math.abs

// Fractions of the space left after subtracting the card and margins, not screen pixels.
data class StampPosition(
    val x: Float = 0f,
    val y: Float = 1f,
    val scale: Float = 1f,
    val rotation: Float = 0f,
) {
    init {
        require(x in 0f..1f && y in 0f..1f)
        require(scale in SCALE_RANGE && rotation in -180f..180f)
    }

    fun dragged(dx: Float, dy: Float, travelX: Float, travelY: Float, snapPx: Float): StampPosition {
        fun move(start: Float, delta: Float, travel: Float): Float {
            if (travel <= 0f) return start
            val value = (start + delta / travel).coerceIn(0f, 1f)
            val radius = (snapPx / travel).coerceAtMost(0.15f)
            return when {
                value <= radius -> 0f
                abs(value - 0.5f) <= radius -> 0.5f
                value >= 1f - radius -> 1f
                else -> value
            }
        }
        return copy(x = move(x, dx, travelX), y = move(y, dy, travelY))
    }

    fun transformed(zoom: Float, degrees: Float): StampPosition {
        val angle = (rotation + degrees) % 360f
        return copy(
            scale = (scale * zoom).coerceIn(SCALE_RANGE),
            rotation = when {
                angle > 180f -> angle - 360f
                angle < -180f -> angle + 360f
                else -> angle
            },
        )
    }

    companion object {
        val SCALE_RANGE = 0.35f..1.6f
    }
}
