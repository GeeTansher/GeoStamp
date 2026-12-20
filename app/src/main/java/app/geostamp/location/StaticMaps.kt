package app.geostamp.location

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import app.geostamp.editor.Point
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

class MapRateLimited : IOException()

class StaticMaps(cacheDir: File, private val download: (String) -> ByteArray) {
    private val folder = File(cacheDir, "static-maps")

    fun load(point: Point): Bitmap {
        val lat = point.latitude.toBigDecimal().stripTrailingZeros().toPlainString()
        val lon = point.longitude.toBigDecimal().stripTrailingZeros().toPlainString()
        require(lat.toDouble() in -85.05..85.05 && lon.toDouble() in -180.0..180.0)
        val params = """{"lat":$lat,"lon":$lon}"""
        val id = MessageDigest.getInstance("SHA-256").digest("v1:$params".toByteArray()).joinToString("") { "%02x".format(it) }
        val file = File(folder, "$id.png")
        if (file.isFile && System.currentTimeMillis() - file.lastModified() in 0..30L * 86400000) {
            BitmapFactory.decodeFile(file.path)?.takeIf { it.width == 384 && it.height == 384 }?.let { return it }
        }
        val bytes = download(params)
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth != 384 || bounds.outHeight != 384) throw IOException("Unexpected map size")
        val map = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: throw IOException("Invalid map")
        try {
            folder.mkdirs()
            file.writeBytes(bytes)
            folder.listFiles()?.sortedByDescending { it.lastModified() }?.drop(64)?.forEach { it.delete() }
        } catch (_: IOException) {
            file.delete()
        }
        return map
    }

    companion object {
        fun worker(cacheDir: File, origin: String) = StaticMaps(cacheDir) { params ->
            require(origin.startsWith("https://"))
            val url = URL("$origin/v1/map")
            val connection = url.openConnection() as HttpURLConnection
            try {
                connection.connectTimeout = 6000
                connection.readTimeout = 30000
                connection.instanceFollowRedirects = false
                connection.useCaches = false
                connection.requestMethod = "POST"
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", "application/json")
                val body = params.toByteArray()
                connection.setFixedLengthStreamingMode(body.size)
                connection.outputStream.use { it.write(body) }
                when (connection.responseCode) {
                    200 -> connection.inputStream.use { it.readBytes() }
                    429 -> throw MapRateLimited()
                    else -> throw IOException("Map unavailable")
                }
            } finally {
                connection.disconnect()
            }
        }
    }
}
