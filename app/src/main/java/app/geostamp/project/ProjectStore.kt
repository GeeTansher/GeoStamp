package app.geostamp.project

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.core.graphics.scale
import app.geostamp.editor.BatchTimeSource
import app.geostamp.editor.CoordinateSource
import app.geostamp.editor.Draft
import app.geostamp.editor.PhotoSource
import app.geostamp.editor.StampDetails
import app.geostamp.location.LocationMedia
import app.geostamp.location.qrCode
import app.geostamp.photo.PhotoCrop
import app.geostamp.stamp.DesignJson
import app.geostamp.stamp.ImportedFont
import app.geostamp.stamp.StampDesign
import app.geostamp.stamp.writeAtomically
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.Collections
import java.util.UUID
import java.util.WeakHashMap
import org.json.JSONArray
import org.json.JSONObject

// One folder per project: project.json (compact, defaults left out), thumb.jpg, plus the few files a project owns:
// camera shots (our own cache files), the logo and a custom font (raw files, each stored once).
// Maps and QR codes are not stored: the QR is rebuilt from the coordinates and the map comes from the map cache.
class ProjectStore(filesDir: File, private val hooks: ProjectHooks) {
    private val root = File(filesDir, "projects")
    private val names: MutableMap<Any, String> = Collections.synchronizedMap(WeakHashMap())
    private val kept = mutableSetOf<Uri>()

    fun newId() = UUID.randomUUID().toString().replace("-", "").take(12)

    private fun folder(id: String): File {
        require(id.matches(Regex("[a-z0-9]{6,32}")))
        return File(root, id)
    }

    fun owns(uri: Uri) = uri.scheme == "file" && uri.path?.let { File(it).absoluteFile.startsWith(root.absoluteFile) } == true

    fun list(): List<ProjectSummary> = root.listFiles().orEmpty().mapNotNull { dir ->
        try {
            summary(dir.name, JSONObject(File(dir, FILE).readText()))
        } catch (_: Exception) {
            null
        }
    }.sortedByDescending { it.updated }

    fun delete(id: String) {
        folder(id).deleteRecursively()
    }

    fun save(id: String, project: Project, coverFrom: Uri?): ProjectSummary {
        val folder = folder(id)
        if (!folder.isDirectory && !folder.mkdirs()) throw IOException("Projects folder unavailable")
        val referenced = mutableSetOf(FILE, THUMB)
        val designs = mutableListOf<StampDesign>()
        val logos = mutableListOf<String>()
        val fonts = mutableListOf<String>()

        fun index(design: StampDesign) = designs.indexOf(design).takeIf { it >= 0 } ?: designs.size.also { designs += design }
        fun asset(list: MutableList<String>, name: String): Int {
            referenced += name
            return list.indexOf(name).takeIf { it >= 0 } ?: list.size.also { list += name }
        }

        val photos = JSONArray()
        project.photos.forEach { photo ->
            val entry = JSONObject()
            if (photo.uri.scheme == "file") {
                val name = ownedCopy(folder, photo.uri)
                referenced += name
                entry.put("f", name)
            } else {
                entry.put("u", photo.uri.toString())
                if (photo.uri.scheme == "content" && kept.add(photo.uri)) hooks.keepAccess(photo.uri)
            }
            photo.draft?.let { draft ->
                entry.put("d", details(draft.details)).put("g", index(draft.design))
                if (draft.crop != PhotoCrop.Full) {
                    val crop = draft.crop
                    entry.put("c", JSONArray(listOf(crop.left, crop.top, crop.right, crop.bottom).map { it.toDouble() }))
                }
                val flags = (if (draft.media?.map != null) MAP else 0) or (if (draft.media?.qr != null) QR else 0)
                if (flags != 0) entry.put("m", flags)
            }
            photos.put(entry)
        }
        val base = project.base?.let(::index)
        val designJson = JSONArray()
        // Index lookups above may add designs while photos are written, so the design list is built last.
        designs.forEach { design ->
            val json = DesignJson.write(design)
            design.logo?.let { json.put("lg", asset(logos, logoFile(folder, it))) }
            design.customFont?.let { json.put("ft", asset(fonts, fontFile(folder, it))) }
            designJson.put(json)
        }

        val title = project.photos.firstNotNullOfOrNull { it.draft?.details?.title?.takeIf(String::isNotBlank) }.orEmpty()
        val now = System.currentTimeMillis()
        val root = JSONObject().put("v", 1).put("t", now).put("designs", designJson).put("photos", photos)
        if (project.current != 0) root.put("cur", project.current)
        base?.let { root.put("base", it) }
        if (logos.isNotEmpty()) root.put("logos", JSONArray(logos))
        if (fonts.isNotEmpty()) root.put("fonts", JSONArray(fonts))

        coverFrom?.let { cover ->
            try {
                File(folder, THUMB).writeAtomically(thumbnail(hooks.thumbnail(cover)))
            } catch (_: Exception) {
                // The thumbnail is cosmetic; an unreadable cover must not stop the project from saving.
            }
        }
        File(folder, FILE).writeAtomically(root.toString())
        folder.listFiles().orEmpty().filter { it.name !in referenced }.forEach { it.delete() }
        return summary(id, root)
    }

    fun load(id: String): Project {
        val folder = folder(id)
        val data = JSONObject(File(folder, FILE).readText())
        require(data.getInt("v") == 1)
        val logos = data.optJSONArray("logos")?.let { files ->
            List(files.length()) { index ->
                BitmapFactory.decodeFile(File(folder, files.getString(index)).path)?.also { names[it] = files.getString(index) }
            }
        }.orEmpty()
        val fonts = data.optJSONArray("fonts")?.let { files ->
            List(files.length()) { index ->
                runCatching { File(folder, files.getString(index)).inputStream().use { ImportedFont.read(it, folder) } }
                    .getOrNull()?.also { names[it] = files.getString(index) }
            }
        }.orEmpty()
        val designList = data.getJSONArray("designs")
        val designs = List(designList.length()) { index ->
            val json = designList.getJSONObject(index)
            DesignJson.read(json, logos.getOrNull(json.optInt("lg", -1)), fonts.getOrNull(json.optInt("ft", -1)))
        }
        var mapsMissing = false
        val entries = data.getJSONArray("photos")
        val photos = List(entries.length()) { index ->
            val entry = entries.getJSONObject(index)
            val uri = if (entry.has("f")) Uri.fromFile(File(folder, entry.getString("f"))) else Uri.parse(entry.getString("u"))
            val draft = if (entry.has("d")) {
                val details = details(entry.getJSONObject("d"))
                val flags = entry.optInt("m")
                val point = details.point
                val map = if (point != null && flags and MAP != 0) hooks.cachedMap(point) else null
                if (flags and MAP != 0 && map == null) mapsMissing = true
                val qr = if (point != null && flags and QR != 0) point.qrCode() else null
                val media = if (point != null && (map != null || qr != null)) LocationMedia(point, map, qr) else null
                val crop = entry.optJSONArray("c")?.let {
                    PhotoCrop(it.getDouble(0).toFloat(), it.getDouble(1).toFloat(), it.getDouble(2).toFloat(), it.getDouble(3).toFloat())
                } ?: PhotoCrop.Full
                Draft(details, designs[entry.getInt("g")], media, crop)
            } else null
            ProjectPhoto(uri, draft)
        }
        require(photos.isNotEmpty())
        return Project(photos, data.optInt("cur").coerceIn(photos.indices), data.optInt("base", -1).let(designs::getOrNull), mapsMissing)
    }

    private fun summary(id: String, data: JSONObject): ProjectSummary {
        val folder = folder(id)
        val entries = data.getJSONArray("photos")
        val title = (0 until entries.length()).firstNotNullOfOrNull {
            entries.getJSONObject(it).optJSONObject("d")?.optString("n")?.takeIf(String::isNotBlank)
        }.orEmpty()
        return ProjectSummary(
            id, entries.length(), data.getLong("t"), title,
            File(folder, THUMB).takeIf { it.isFile }, folder.listFiles().orEmpty().sumOf { it.length() },
        )
    }

    // A camera shot lives in the cache and is deleted when the editor moves on, so the project keeps its own copy.
    private fun ownedCopy(folder: File, uri: Uri): String {
        val source = File(requireNotNull(uri.path))
        if (source.absoluteFile.parentFile == folder.absoluteFile) return source.name
        val target = File(folder, source.name)
        if (!target.isFile) {
            val pending = File(folder, "${source.name}.tmp")
            source.copyTo(pending, overwrite = true)
            check(pending.renameTo(target))
        }
        return target.name
    }

    private fun logoFile(folder: File, logo: Bitmap): String {
        val name = names.getOrPut(logo) { "logo-${newId()}.png" }
        val file = File(folder, name)
        if (!file.isFile) {
            val buffer = ByteArrayOutputStream()
            check(logo.compress(Bitmap.CompressFormat.PNG, 100, buffer))
            file.writeAtomically(buffer.toByteArray())
        }
        return name
    }

    private fun fontFile(folder: File, font: ImportedFont): String {
        val name = names.getOrPut(font) { "font-${newId()}.ttf" }
        val file = File(folder, name)
        if (!file.isFile) file.writeAtomically(font.bytes)
        return name
    }

    private fun thumbnail(source: Bitmap): ByteArray {
        val scale = THUMB_SIDE.toFloat() / maxOf(source.width, source.height)
        val small = if (scale < 1f) {
            source.scale((source.width * scale).toInt().coerceAtLeast(1), (source.height * scale).toInt().coerceAtLeast(1))
        } else source
        val buffer = ByteArrayOutputStream()
        check(small.compress(Bitmap.CompressFormat.JPEG, 70, buffer))
        return buffer.toByteArray()
    }

    private fun details(d: StampDetails) = JSONObject().apply {
        put("t", d.dateTime.toString()).put("z", d.zone.id)
        if (d.title.isNotEmpty()) put("n", d.title)
        if (d.note.isNotEmpty()) put("o", d.note)
        if (d.latitude.isNotEmpty()) put("la", d.latitude)
        if (d.longitude.isNotEmpty()) put("lo", d.longitude)
        if (d.showCoordinates) put("sc", 1)
        if (d.photoSource != PhotoSource.GALLERY) put("ps", d.photoSource.name)
        if (d.coordinateSource != CoordinateSource.MANUAL) put("cs", d.coordinateSource.name)
        d.batchTimeSource?.let { put("bt", it.name) }
        d.place?.let { put("pl", it) }
    }

    private fun details(json: JSONObject) = StampDetails(
        dateTime = LocalDateTime.parse(json.getString("t")),
        zone = ZoneId.of(json.getString("z")),
        title = json.optString("n"),
        note = json.optString("o"),
        latitude = json.optString("la"),
        longitude = json.optString("lo"),
        showCoordinates = json.optInt("sc") == 1,
        photoSource = json.optString("ps").takeIf(String::isNotEmpty)?.let(PhotoSource::valueOf) ?: PhotoSource.GALLERY,
        coordinateSource = json.optString("cs").takeIf(String::isNotEmpty)?.let(CoordinateSource::valueOf) ?: CoordinateSource.MANUAL,
        batchTimeSource = json.optString("bt").takeIf(String::isNotEmpty)?.let(BatchTimeSource::valueOf),
        place = json.optString("pl").takeIf(String::isNotEmpty),
    )

    private companion object {
        const val FILE = "project.json"
        const val THUMB = "thumb.jpg"
        const val THUMB_SIDE = 128
        const val MAP = 1
        const val QR = 2
    }
}
