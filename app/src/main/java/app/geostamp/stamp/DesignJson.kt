package app.geostamp.stamp

import android.graphics.Bitmap
import org.json.JSONObject

// The one on-disk shape of a stamp's position and style, shared by presets and projects.
// The bulky parts (logo bitmap, custom font) are stored by each store in the way that suits it.
internal object DesignJson {
    fun write(design: StampDesign): JSONObject = JSONObject().apply {
        with(design.position) {
            put("x", x).put("y", y).put("scale", scale).put("rotation", rotation)
        }
        with(design.style) {
            put("template", template.name).put("palette", palette.name).put("font", font.name)
            put("textScale", textScale).put("opacity", opacity).put("logoScale", logoScale).put("brand", brand)
            put("showBadge", showBadge)
        }
    }

    fun read(data: JSONObject, logo: Bitmap?, customFont: ImportedFont?): StampDesign {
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
            logo = logo,
            customFont = customFont,
        )
    }
}
