package app.geostamp.stamp

import android.graphics.Typeface
import android.os.Build
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream

class ImportedFont private constructor(val face: Typeface, internal val bytes: ByteArray) {
    companion object {
        private const val MAX_BYTES = 2 * 1024 * 1024

        fun read(input: InputStream, directory: File): ImportedFont {
            val buffer = ByteArrayOutputStream()
            val chunk = ByteArray(8192)
            while (true) {
                val count = input.read(chunk)
                if (count < 0) break
                require(buffer.size() + count <= MAX_BYTES)
                buffer.write(chunk, 0, count)
            }
            val bytes = buffer.toByteArray()
            require(bytes.size >= 12 && bytes.decodeToString(0, 4) in listOf("\u0000\u0001\u0000\u0000", "OTTO"))
            val file = File.createTempFile("type-", ".font", directory)
            try {
                file.writeBytes(bytes)
                val face = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    requireNotNull(Typeface.Builder(file).build())
                } else {
                    Typeface.createFromFile(file)
                }
                return ImportedFont(face, bytes)
            } finally {
                file.delete()
            }
        }
    }
}
