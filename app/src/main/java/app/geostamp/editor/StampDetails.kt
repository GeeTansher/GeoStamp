package app.geostamp.editor

import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

data class StampDetails(
    val dateTime: LocalDateTime,
    val zone: ZoneId,
    val title: String = "",
    val note: String = "",
    val latitude: String = "",
    val longitude: String = "",
    val showCoordinates: Boolean = false,
) {
    val validLatitude get() = latitude.isCoordinate(90)
    val validLongitude get() = longitude.isCoordinate(180)
    val validTime get() = zone.rules.getValidOffsets(dateTime).isNotEmpty()
    val canSave get() = validTime && (!showCoordinates || validLatitude && validLongitude)

    fun stamp(): StampText {
        val offset = zone.rules.getValidOffsets(dateTime).firstOrNull()
        return StampText(
            title = title.trim(),
            note = note.trim(),
            timestamp = offset?.let {
                "${dateTime.format(timestampFormat)}  ${zone.id} (UTC${it.id.replace("Z", "+00:00")})"
            }.orEmpty(),
            coordinates = if (showCoordinates && validLatitude && validLongitude) {
                "${latitude.trim()}, ${longitude.trim()}"
            } else "",
        )
    }

    companion object {
        fun now(zone: ZoneId = ZoneId.systemDefault()) =
            StampDetails(LocalDateTime.now(zone).withSecond(0).withNano(0), zone)

        private val timestampFormat = DateTimeFormatter.ofPattern("dd MMM uuuu, HH:mm", Locale.ENGLISH)
        private val decimal = Regex("""[+-]?(?:[0-9]+(?:\.[0-9]*)?|\.[0-9]+)""")

        private fun String.isCoordinate(limit: Int): Boolean {
            val value = trim()
            return decimal.matches(value) && value.toBigDecimal().abs() <= limit.toBigDecimal()
        }
    }
}

data class StampText(
    val title: String,
    val note: String,
    val timestamp: String,
    val coordinates: String,
)
