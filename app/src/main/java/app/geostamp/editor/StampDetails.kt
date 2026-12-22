package app.geostamp.editor

import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale
import app.geostamp.location.LocationMedia

enum class PhotoSource { GALLERY, CAMERA, CAMERA_EDITED }
enum class CoordinateSource { MANUAL, SAVED, DEVICE, PHOTO }
enum class BatchTimeSource { PHOTO, IMPORT }

data class StampDetails(
    val dateTime: LocalDateTime,
    val zone: ZoneId,
    val title: String = "",
    val note: String = "",
    val latitude: String = "",
    val longitude: String = "",
    val showCoordinates: Boolean = false,
    val photoSource: PhotoSource = PhotoSource.GALLERY,
    val coordinateSource: CoordinateSource = CoordinateSource.MANUAL,
    val batchTimeSource: BatchTimeSource? = null,
    val place: String? = null,
) {
    val validLatitude get() = latitude.isCoordinate(90)
    val validLongitude get() = longitude.isCoordinate(180)
    val validTime get() = zone.rules.getValidOffsets(dateTime).isNotEmpty()
    val canSave get() = validTime && (!showCoordinates || validLatitude && validLongitude)

    val point get() = if (showCoordinates && validLatitude && validLongitude) {
        Point(latitude.trim(), longitude.trim())
    } else null

    fun edited(next: StampDetails): StampDetails {
        val timeChanged = dateTime != next.dateTime || zone != next.zone
        val moved = latitude != next.latitude || longitude != next.longitude
        return next.copy(
            photoSource = if (timeChanged && photoSource == PhotoSource.CAMERA) PhotoSource.CAMERA_EDITED else photoSource,
            batchTimeSource = if (timeChanged) null else batchTimeSource,
            coordinateSource = if (moved) CoordinateSource.MANUAL else coordinateSource,
        )
    }

    fun stamp(media: LocationMedia? = null): StampText {
        val offset = zone.rules.getValidOffsets(dateTime).firstOrNull()
        val displayTime = dateTime.format(timestampFormat)
        val utc = offset?.let { "UTC${it.id.replace("Z", "+00:00")}" }
        val displayZone = if (zone is ZoneOffset) utc else utc?.let { "${zone.id} ($it)" }
        val point = point
        return StampText(
            title = title.trim(),
            note = note.replace("\r", "").trim(),
            timestamp = displayZone?.let { "$displayTime  $it" }.orEmpty(),
            compactTime = utc?.let { "$displayTime  $it" }.orEmpty(),
            latitude = point?.latitude.orEmpty(),
            longitude = point?.longitude.orEmpty(),
            photoSource = photoSource,
            coordinateSource = if (point == null) null else coordinateSource,
            media = media?.takeIf { it.point == point },
        )
    }

    companion object {
        fun now(zone: ZoneId = ZoneId.systemDefault()) =
            StampDetails(LocalDateTime.now(zone).withSecond(0).withNano(0), zone)

        private val timestampFormat = DateTimeFormatter.ofPattern("dd MMM uuuu, HH:mm", Locale.ENGLISH)
    }
}

private val decimal = Regex("""[+-]?(?:[0-9]+(?:\.[0-9]*)?|\.[0-9]+)""")

internal fun String.isCoordinate(limit: Int): Boolean {
    val value = trim()
    return decimal.matches(value) && value.toBigDecimal().abs() <= limit.toBigDecimal()
}

data class Point(val latitude: String, val longitude: String)

data class StampText(
    val title: String,
    val note: String,
    val timestamp: String,
    val compactTime: String,
    val latitude: String,
    val longitude: String,
    val photoSource: PhotoSource,
    val coordinateSource: CoordinateSource?,
    val media: LocationMedia?,
) {
    val coordinates get() = if (latitude.isEmpty() || longitude.isEmpty()) "" else "$latitude, $longitude"
}
