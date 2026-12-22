package app.geostamp.stamp

import android.os.Build
import android.system.Os
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

// Temp file plus rename, so a crash or a full disk never leaves a half-written file behind.
internal fun File.writeAtomically(bytes: ByteArray) {
    val folder = absoluteFile.parentFile ?: throw IOException("No folder")
    if (!folder.isDirectory && !folder.mkdirs()) throw IOException("Folder unavailable")
    val pending = File.createTempFile("write-", ".tmp", folder)
    try {
        pending.writeBytes(bytes)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Files.move(pending.toPath(), toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } else {
            Os.rename(pending.path, path)
        }
    } finally {
        pending.delete()
    }
}

internal fun File.writeAtomically(text: String) = writeAtomically(text.toByteArray())
