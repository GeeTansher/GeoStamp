package app.geostamp.editor

import android.net.Uri
import app.geostamp.photo.PhotoTooLarge
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

enum class ExportIssue { DETAILS, TOO_LARGE, FAILED }

data class BatchProgress(val index: Int, val completed: Int, val stopping: Boolean = false)

data class BatchResult(
    val copies: Map<Int, Uri>,
    val failures: Map<Int, ExportIssue>,
) {
    fun shareable(indices: Collection<Int>) = copies.filterKeys { it in indices }.values.toList()
}

internal suspend fun BatchDrafts.export(
    previous: BatchResult?,
    shouldStop: () -> Boolean,
    progress: (BatchProgress) -> Unit,
    save: suspend (Uri, Draft) -> Uri,
): BatchResult {
    val copies = previous?.copies.orEmpty().toMutableMap()
    val failures = mutableMapOf<Int, ExportIssue>()
    for ((index, photo) in photos.withIndex()) {
        if (index in copies) continue
        currentCoroutineContext().ensureActive()
        // Stop at file boundaries so a published photo always has a matching result.
        if (shouldStop()) break
        progress(BatchProgress(index, copies.size + failures.size))
        try {
            val draft = resolve(photo)
            if (!draft.details.canSave) {
                failures[index] = ExportIssue.DETAILS
                continue
            }
            copies[index] = save(photo, draft)
        } catch (e: CancellationException) {
            throw e
        } catch (_: PhotoTooLarge) {
            failures[index] = ExportIssue.TOO_LARGE
        } catch (_: OutOfMemoryError) {
            failures[index] = ExportIssue.TOO_LARGE
        } catch (_: Exception) {
            failures[index] = ExportIssue.FAILED
        }
    }
    return BatchResult(copies.toSortedMap(), failures)
}
