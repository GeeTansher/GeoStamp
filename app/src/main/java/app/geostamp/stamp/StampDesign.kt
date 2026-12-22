package app.geostamp.stamp

import android.graphics.Bitmap

enum class StampTemplate { CLASSIC, CARD, SIMPLE }
enum class StampFont(val asset: String) { SANS("poppins"), SERIF("ptserif"), MONO("spacemono") }
enum class StampPalette(val background: Int, val text: Int, val accent: Int) {
    INK(0xFF101314.toInt(), 0xFFFFFFFF.toInt(), 0xFFE1FFAB.toInt()),
    FOREST(0xFF083C32.toInt(), 0xFFFFFFFF.toInt(), 0xFFE1FFAB.toInt()),
    OCEAN(0xFF062D52.toInt(), 0xFFFFFFFF.toInt(), 0xFF9CEAFF.toInt()),
    PAPER(0xFFFFFAEF.toInt(), 0xFF142823.toInt(), 0xFF17594A.toInt()),
}

data class StampStyle(
    val template: StampTemplate = StampTemplate.CLASSIC,
    val palette: StampPalette = StampPalette.INK,
    val font: StampFont = StampFont.SANS,
    val textScale: Float = 1f,
    val opacity: Float = 0.8f,
    val logoScale: Float = 1f,
    val brand: String = "",
    val showBadge: Boolean = true,
) {
    init {
        require(textScale in TEXT_RANGE && opacity in OPACITY_RANGE && logoScale in LOGO_RANGE)
        require(brand.length <= BRAND_LIMIT && '\n' !in brand && '\r' !in brand)
    }

    companion object {
        val TEXT_RANGE = 0.8f..1.4f
        val OPACITY_RANGE = 0.4f..1f
        val LOGO_RANGE = 0.75f..2f
        const val BRAND_LIMIT = 24
    }
}

data class StampDesign(
    val position: StampPosition = StampPosition(),
    val style: StampStyle = StampStyle(),
    val logo: Bitmap? = null,
    val customFont: ImportedFont? = null,
)
