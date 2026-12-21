package app.geostamp

import android.content.ActivityNotFoundException
import android.content.ContextWrapper
import android.content.Intent
import android.net.Uri
import app.geostamp.editor.BatchResult
import app.geostamp.editor.ExportIssue
import app.geostamp.ui.openReport
import app.geostamp.ui.shareCopies
import app.geostamp.ui.shareIntent
import java.io.File
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowToast

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ShareExportsTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val copies = (1..3).map { Uri.parse("content://media/external/images/media/$it") }

    @Test fun chooserIncludesOnlySelectedSuccessfulCopiesInPhotoOrder() {
        val result = BatchResult(mapOf(0 to copies[0], 1 to copies[1], 3 to copies[2]), mapOf(2 to ExportIssue.FAILED))
        lateinit var chooser: Intent
        val context = object : ContextWrapper(app) {
            override fun startActivity(intent: Intent) { chooser = intent }
        }
        context.shareCopies(result.shareable(setOf(3, 2, 0, 4)))
        assertEquals(Intent.ACTION_CHOOSER, chooser.action)
        val send = requireNotNull(chooser.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java))
        val expected = listOf(copies.first(), copies.last())
        assertEquals(Intent.ACTION_SEND_MULTIPLE, send.action)
        assertEquals("image/jpeg", send.type)
        assertEquals(expected, send.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java))
        assertEquals(setOf(Intent.EXTRA_STREAM), send.extras!!.keySet())
        for (intent in listOf(send, chooser)) {
            val clip = requireNotNull(intent.clipData)
            assertEquals(expected, (0 until clip.itemCount).map { clip.getItemAt(it).uri })
            assertEquals(Intent.FLAG_GRANT_READ_URI_PERMISSION, intent.flags)
        }
        assertTrue(result.shareable(setOf(2, 4)).isEmpty())
    }

    @Test fun singlePhotoAndReportHaveExactTypesWithReadAccessOnly() {
        val pdf = Uri.parse("content://documents/report.pdf")
        for ((uri, mime) in listOf(copies.first() to "image/jpeg", pdf to "application/pdf")) {
            val send = shareIntent(listOf(uri), pdf = uri == pdf)
            assertEquals(Intent.ACTION_SEND, send.action)
            assertEquals(mime, send.type)
            assertEquals(uri, send.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java))
            assertEquals(uri, send.clipData!!.getItemAt(0).uri)
            assertEquals(Intent.FLAG_GRANT_READ_URI_PERMISSION, send.flags)
            assertNull(send.data)
            assertFalse(send.hasExtra(Intent.EXTRA_TEXT))
        }
        assertThrows(IllegalArgumentException::class.java) { shareIntent(emptyList()) }
        assertThrows(IllegalArgumentException::class.java) { shareIntent(listOf(Uri.fromFile(File(app.cacheDir, "camera.jpg")))) }
    }

    @Test fun missingViewerAndRevokedGrantsLeaveTheUserInTheEditor() {
        val context = object : ContextWrapper(app) {
            override fun startActivity(intent: Intent) {
                if (intent.action == Intent.ACTION_VIEW) throw ActivityNotFoundException()
                throw SecurityException()
            }
        }
        context.openReport(Uri.parse("content://documents/report.pdf"))
        context.shareCopies(copies)
        assertEquals(2, ShadowToast.shownToastCount())
        assertEquals(app.getString(R.string.open_export_failed), ShadowToast.getTextOfLatestToast())
    }
}
