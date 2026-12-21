package app.geostamp.stamp

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.system.Os
import android.util.Base64
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import org.json.JSONObject

// One private file per preset. Store the sampled logo, never a temporary gallery URI or photo details.
class PresetStore(filesDir: File) {
    private val folder = File(filesDir, "stamp-presets")

    fun names() = folder.listFiles().orEmpty()
        .filter { it.extension == "json" }
        .map { Uri.decode(it.nameWithoutExtension) }
        .sortedWith(String.CASE_INSENSITIVE_ORDER)

    private fun file(name: String): File {
        require(name.isNotBlank() && name.length <= NAME_LIMIT)
        return File(folder, "${Uri.encode(name)}.json")
    }

    fun save(name: String, design: StampDesign) {
        val data = JSONObject().apply {
            put("version", 1)
            with(design.position) {
                put("x", x).put("y", y).put("scale", scale).put("rotation", rotation)
            }
            with(design.style) {
                put("template", template.name).put("palette", palette.name).put("font", font.name)
                put("textScale", textScale).put("opacity", opacity).put("logoScale", logoScale).put("brand", brand)
                put("showBadge", showBadge)
            }
            design.logo?.let {
                val buffer = ByteArrayOutputStream()
                check(it.compress(Bitmap.CompressFormat.PNG, 100, buffer))
                put("logo", Base64.encodeToString(buffer.toByteArray(), Base64.NO_WRAP))
            }
            design.customFont?.let { put("fontData", Base64.encodeToString(it.bytes, Base64.NO_WRAP)) }
        }
        val target = file(name)
        check(folder.isDirectory || folder.mkdirs())
        val pending = File.createTempFile("stamp-", ".tmp", folder)
        try {
            pending.writeText(data.toString())
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                Files.move(pending.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            } else {
                Os.rename(pending.path, target.path)
            }
        } finally {
            pending.delete()
        }
    }

    fun load(name: String): StampDesign {
        val data = JSONObject(file(name).readText())
        require(data.getInt("version") == 1)
        fun number(key: String) = data.getDouble(key).toFloat()
        return StampDesign(
            position = StampPosition(number("x"), number("y"), number("scale"), number("rotation")),
            style = StampStyle(
                template = StampTemplate.valueOf(data.getString("template")),
                palette = StampPalette.valueOf(data.getString("palette")),
                font = StampFont.valueOf(data.getString("font")),
                textScale = number("textScale"),
                opacity = number("opacity"),
                logoScale = number("logoScale"),
                brand = data.getString("brand"),
                showBadge = data.optBoolean("showBadge", true),
            ),
            logo = if (data.has("logo")) {
                val bytes = Base64.decode(data.getString("logo"), Base64.NO_WRAP)
                requireNotNull(BitmapFactory.decodeByteArray(bytes, 0, bytes.size))
            } else null,
            customFont = if (data.has("fontData")) {
                val bytes = Base64.decode(data.getString("fontData"), Base64.NO_WRAP)
                ImportedFont.read(bytes.inputStream(), folder)
            } else null,
        )
    }

    fun delete(name: String) {
        check(file(name).delete())
    }

    companion object {
        const val NAME_LIMIT = 24
    }
}
