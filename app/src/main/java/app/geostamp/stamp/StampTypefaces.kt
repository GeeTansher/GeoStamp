package app.geostamp.stamp

import android.content.res.AssetManager
import android.graphics.Typeface

// Bundled faces make Sans, Serif and Mono look the same on every phone, whatever its system fonts are.
fun interface StampTypefaces {
    fun face(font: StampFont, bold: Boolean): Typeface

    companion object {
        val Platform = StampTypefaces { font, bold ->
            val style = if (bold) Typeface.BOLD else Typeface.NORMAL
            when (font) {
                StampFont.SANS, StampFont.DISPLAY -> Typeface.create(Typeface.SANS_SERIF, style)
                StampFont.SERIF, StampFont.SLAB -> Typeface.create(Typeface.SERIF, style)
                StampFont.MONO -> Typeface.create(Typeface.MONOSPACE, style)
                StampFont.HAND -> Typeface.create("cursive", style)
            }
        }

        private val loaded = HashMap<String, Typeface?>()

        fun bundled(assets: AssetManager) = StampTypefaces { font, bold ->
            // Single-weight fonts (Display, Hand) have one file; bold asks for the same face.
            val path = "fonts/${font.asset}-${if (bold && font.boldFile) "bold" else "regular"}.ttf"
            synchronized(loaded) {
                loaded.getOrPut(path) { runCatching { Typeface.createFromAsset(assets, path) }.getOrNull() }
            } ?: Platform.face(font, bold)
        }
    }
}
