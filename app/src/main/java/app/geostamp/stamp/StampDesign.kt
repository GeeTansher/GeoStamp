package app.geostamp.stamp

import android.graphics.Bitmap

// New entries are only ever appended: saved presets and projects store these by name and the Looks tab by position.
enum class StampTemplate { CLASSIC, CARD, SIMPLE, BAR, FRAME, BANNER, ROUND, TEXT }
enum class StampFont(val asset: String, val boldFile: Boolean = true) {
    SANS("poppins"), SERIF("ptserif"), MONO("spacemono"),
    DISPLAY("anton", boldFile = false), HAND("patrickhand", boldFile = false), SLAB("arvo"),
}
enum class StampPalette(val background: Int, val text: Int, val accent: Int) {
    INK(0xFF101314.toInt(), 0xFFFFFFFF.toInt(), 0xFFE1FFAB.toInt()),
    FOREST(0xFF083C32.toInt(), 0xFFFFFFFF.toInt(), 0xFFE1FFAB.toInt()),
    OCEAN(0xFF062D52.toInt(), 0xFFFFFFFF.toInt(), 0xFF9CEAFF.toInt()),
    PAPER(0xFFFFFAEF.toInt(), 0xFF142823.toInt(), 0xFF17594A.toInt()),
    MIDNIGHT(0xFF16163A.toInt(), 0xFFFFFFFF.toInt(), 0xFFB9B6FF.toInt()),
    WINE(0xFF4A0E22.toInt(), 0xFFFFFFFF.toInt(), 0xFFFFB4C6.toInt()),
    SUNSET(0xFF7A2A12.toInt(), 0xFFFFF4EA.toInt(), 0xFFFFC27A.toInt()),
    SLATE(0xFF263238.toInt(), 0xFFFFFFFF.toInt(), 0xFFFFD166.toInt()),
    GOLD(0xFF14110A.toInt(), 0xFFFFF1CC.toInt(), 0xFFF2B705.toInt()),
    MINT(0xFFE4F5EC.toInt(), 0xFF0E2A20.toInt(), 0xFF127A55.toInt()),
    SKY(0xFFE6F1FF.toInt(), 0xFF0B2545.toInt(), 0xFF1456B8.toInt()),
    ROSE(0xFFFFE9EE.toInt(), 0xFF3B0D1B.toInt(), 0xFFB0124F.toInt()),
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
