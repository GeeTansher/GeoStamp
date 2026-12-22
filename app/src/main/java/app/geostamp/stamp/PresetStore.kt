package app.geostamp.stamp

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Base64
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import org.json.JSONObject

// One private file per preset. Store the sampled logo, never a temporary gallery URI or photo details.
class PresetStore(filesDir: File) {
    private val folder = File(filesDir, "stamp-presets")

    fun names() = folder.listFiles().orEmpty()
        .filter { it.extension == "json" }
        .map { Uri.decode(it.nameWithoutExtension) }
        .sortedWith(String.CASE_INSENSITIVE_ORDER)

    // Favourites are kept in one small side file so a preset file only ever holds its design.
    private val favoritesFile get() = File(folder, "favorites.list")

    fun favorites(): Set<String> = favoritesFile.takeIf { it.isFile }?.readLines().orEmpty()
        .filter { it.isNotBlank() }.map(Uri::decode).toSet()

    // Favourite presets first, each group in alphabetical order.
    fun listing(): PresetListing {
        val all = names()
        val starred = favorites().filter { it in all }.toSet()
        return PresetListing(all.sortedBy { it !in starred }, starred)
    }

    fun setFavorite(name: String, favorite: Boolean) {
        val next = favorites().let { if (favorite) it + name else it - name }
        write(favoritesFile, next.joinToString("\n") { Uri.encode(it) })
    }

    private fun file(name: String): File {
        require(name.isNotBlank() && name.length <= NAME_LIMIT)
        return File(folder, "${Uri.encode(name)}.json")
    }

    fun save(name: String, design: StampDesign) {
        val data = DesignJson.write(design).apply {
            put("version", 1)
            design.logo?.let {
                val buffer = ByteArrayOutputStream()
                check(it.compress(Bitmap.CompressFormat.PNG, 100, buffer))
                put("logo", Base64.encodeToString(buffer.toByteArray(), Base64.NO_WRAP))
            }
            design.customFont?.let { put("fontData", Base64.encodeToString(it.bytes, Base64.NO_WRAP)) }
        }
        write(file(name), data.toString())
    }

    private fun write(target: File, text: String) {
        if (!folder.isDirectory && !folder.mkdirs()) throw IOException("Presets folder unavailable")
        target.writeAtomically(text)
    }

    fun load(name: String): StampDesign {
        val data = JSONObject(file(name).readText())
        require(data.getInt("version") == 1)
        val logo = if (data.has("logo")) {
            val bytes = Base64.decode(data.getString("logo"), Base64.NO_WRAP)
            requireNotNull(BitmapFactory.decodeByteArray(bytes, 0, bytes.size))
        } else null
        val font = if (data.has("fontData")) {
            val bytes = Base64.decode(data.getString("fontData"), Base64.NO_WRAP)
            ImportedFont.read(bytes.inputStream(), folder)
        } else null
        return DesignJson.read(data, logo, font)
    }

    fun delete(name: String) {
        check(file(name).delete())
        if (name in favorites()) setFavorite(name, false)
    }

    companion object {
        const val NAME_LIMIT = 24
    }
}

class PresetListing(val names: List<String>, val favorites: Set<String>)
