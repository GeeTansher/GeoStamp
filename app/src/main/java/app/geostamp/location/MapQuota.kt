package app.geostamp.location

import app.geostamp.stamp.writeAtomically
import java.io.File
import java.io.IOException
import java.time.LocalDate

class MapQuotaReached : IOException()

// Counts the maps fetched from the network today ("2026-12-22 3"); maps reused from the cache are free.
class MapQuota(private val file: File, private val today: () -> LocalDate = LocalDate::now) {
    @Synchronized
    fun used(): Int {
        val parts = runCatching { file.readText().trim().split(' ') }.getOrNull() ?: return 0
        val count = parts.getOrNull(1)?.toIntOrNull() ?: return 0
        return if (parts[0] == today().toString()) count.coerceAtLeast(0) else 0
    }

    @Synchronized
    fun record() {
        runCatching { file.writeAtomically("${today()} ${used() + 1}") }
    }
}
