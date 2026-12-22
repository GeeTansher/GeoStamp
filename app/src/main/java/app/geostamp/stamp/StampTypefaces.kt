package app.geostamp.stamp

import android.content.res.AssetManager
import android.graphics.Typeface

// Bundled faces make Sans, Serif and Mono look the same on every phone, whatever its system fonts are.
fun interface StampTypefaces {
    fun face(font: StampFont, bold: Boolean): Typeface

    companion object {
        val Platform = StampTypefaces { font, bold ->
            val family = when (font) {
                StampFont.SANS -> Typeface.SANS_SERIF
                StampFont.SERIF -> Typeface.SERIF
                StampFont.MONO -> Typeface.MONOSPACE
            }
            Typeface.create(family, if (bold) Typeface.BOLD else Typeface.NORMAL)
        }

        private val loaded = HashMap<String, Typeface?>()

        fun bundled(assets: AssetManager) = StampTypefaces { font, bold ->
            val path = "fonts/${font.asset}-${if (bold) "bold" else "regular"}.ttf"
            synchronized(loaded) {
                loaded.getOrPut(path) { runCatching { Typeface.createFromAsset(assets, path) }.getOrNull() }
            } ?: Platform.face(font, bold)
        }
    }
}
