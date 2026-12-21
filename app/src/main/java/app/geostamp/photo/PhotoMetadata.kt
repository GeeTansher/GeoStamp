package app.geostamp.photo

import android.content.ContentResolver
import android.net.Uri
import android.provider.MediaStore
import androidx.exifinterface.media.ExifInterface
import app.geostamp.editor.BatchTimeSource
import app.geostamp.editor.CoordinateSource
import app.geostamp.editor.StampDetails
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.ResolverStyle
import java.util.Locale

private val exifTime = DateTimeFormatter.ofPattern("uuuu:MM:dd HH:mm:ss", Locale.ROOT)
    .withResolverStyle(ResolverStyle.STRICT)

// Only read metadata the picker makes available. GPS stays hidden until the user opts in.
internal fun ContentResolver.photoDetails(uri: Uri): StampDetails {
    val exif = try {
        openInputStream(uri)?.use { ExifInterface(it) }
    } catch (_: Exception) {
        null
    }
    val taken = exif?.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL)?.let {
        runCatching { LocalDateTime.parse(it, exifTime) }.getOrNull()
    }
    val offset = exif?.getAttribute(ExifInterface.TAG_OFFSET_TIME_ORIGINAL)?.let {
        runCatching { ZoneOffset.of(it) }.getOrNull()
    }
    val zone = if (taken != null && offset != null) offset else ZoneId.systemDefault()
    val time = taken ?: dateTaken(uri)?.let { LocalDateTime.ofInstant(it, zone) }
    val gps = exif?.latLong?.takeIf { it[0] in -90.0..90.0 && it[1] in -180.0..180.0 }
    return StampDetails(
        dateTime = (time ?: LocalDateTime.now(zone)).withSecond(0).withNano(0),
        zone = zone,
        latitude = gps?.let { String.format(Locale.ROOT, "%.6f", it[0]) }.orEmpty(),
        longitude = gps?.let { String.format(Locale.ROOT, "%.6f", it[1]) }.orEmpty(),
        coordinateSource = if (gps == null) CoordinateSource.MANUAL else CoordinateSource.PHOTO,
        batchTimeSource = if (time == null) BatchTimeSource.IMPORT else BatchTimeSource.PHOTO,
    )
}

private fun ContentResolver.dateTaken(uri: Uri): Instant? {
    if (uri.scheme != ContentResolver.SCHEME_CONTENT) return null
    val column = MediaStore.Images.Media.DATE_TAKEN
    return try {
        query(uri, arrayOf(column), null, null, null)?.use { cursor ->
            val index = cursor.getColumnIndex(column)
            if (index < 0 || !cursor.moveToFirst()) return null
            cursor.getLong(index).takeIf { it > 0 }?.let(Instant::ofEpochMilli)
        }
    } catch (_: Exception) {
        null
    }
}
