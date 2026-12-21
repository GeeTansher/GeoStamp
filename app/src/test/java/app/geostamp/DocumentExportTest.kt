package app.geostamp

import android.content.pm.ProviderInfo
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.net.Uri
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.provider.DocumentsProvider
import androidx.core.graphics.createBitmap
import app.geostamp.editor.Draft
import app.geostamp.editor.StampDetails
import app.geostamp.photo.PhotoCrop
import app.geostamp.photo.PhotoDecoder
import app.geostamp.photo.PhotoExporter
import app.geostamp.report.InvalidReport
import app.geostamp.report.PhotoLayout
import app.geostamp.report.PhotoReport
import app.geostamp.report.ReportPhoto
import app.geostamp.report.ReportSpec
import app.geostamp.stamp.StampDesign
import app.geostamp.stamp.StampStyle
import app.geostamp.stamp.geoStampLogo
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowContentResolver

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DocumentExportTest {
    @get:Rule val folder = TemporaryFolder()
    private val app get() = RuntimeEnvironment.getApplication()
    private val decoder by lazy { PhotoDecoder(app.contentResolver) }
    private val authority = "app.geostamp.test.documents"
    private val files = Documents()
    private val details = StampDetails.now().copy(title = "Site A", latitude = "29.39", longitude = "79.45")

    @Before fun registerDocuments() {
        files.attachInfo(app, ProviderInfo().apply {
            authority = this@DocumentExportTest.authority
            exported = true
            grantUriPermissions = true
            readPermission = "android.permission.MANAGE_DOCUMENTS"
            writePermission = readPermission
        })
        ShadowContentResolver.registerProviderInternal(authority, files)
    }

    private fun source(name: String, color: Int): Uri {
        val file = folder.newFile(name)
        val image = createBitmap(1920, 960)
        image.eraseColor(color)
        Canvas(image).drawRect(0f, 0f, 960f, 960f, Paint().apply { this.color = Color.YELLOW })
        file.outputStream().use { image.compress(Bitmap.CompressFormat.JPEG, 95, it) }
        image.recycle()
        return Uri.fromFile(file)
    }

    @Test fun folderExportCreatesSeparateCopiesAndRemovesFailedDocuments() = runBlocking {
        val tree = DocumentsContract.buildTreeDocumentUri(authority, "root")
        val exporter = PhotoExporter(app.contentResolver, decoder, app.resources.geoStampLogo())
        val photo = source("input.jpg", Color.BLUE)
        suspend fun save() = exporter.save(photo, details.stamp(), null, folder = tree)
        val first = save()
        val second = save()
        assertNotEquals(first, second)
        val result = app.contentResolver.openInputStream(second)!!.use { BitmapFactory.decodeStream(it) }
        assertEquals(1920, result.width)
        files.reject = true
        assertThrows(IOException::class.java) { runBlocking { save() } }
        assertEquals(setOf("1", "2"), files.created.keys)
    }

    @Test fun invalidDetailsCannotLeaveAnEmptyReport() {
        val target = files.newPdf()
        val before = ReportPhoto(source("first.jpg", Color.RED), Draft(details.copy(showCoordinates = true, latitude = "100")))
        val after = ReportPhoto(source("second.jpg", Color.BLUE), Draft(details))
        assertThrows(InvalidReport::class.java) {
            runBlocking { PhotoReport(app, decoder).save(target, ReportSpec(0, 1, "", ""), listOf(before, after)) }
        }
        assertTrue(files.created.isEmpty())
    }

    private fun photoPages(layout: PhotoLayout, photos: List<ReportPhoto>): List<Bitmap> {
        val pages = mutableListOf<Bitmap>()
        PhotoReport(app, decoder).drawPages(layout, photos) { info, draw ->
            assertEquals(pages.size + 1, info.pageNumber)
            pages += createBitmap(info.pageWidth, info.pageHeight).also { draw(Canvas(it)) }
        }
        assertEquals(layout.pageCount(photos.size), pages.size)
        return pages
    }

    @Test fun onePerPagePreservesOrderUprightCropAndStampWithoutStretching() {
        val logo = createBitmap(64, 64).apply { eraseColor(Color.MAGENTA) }
        val first = ReportPhoto(source("wide.jpg", Color.RED), Draft(details))
        val second = ReportPhoto(source("tall.jpg", Color.GREEN),
            Draft(details, StampDesign(logo = logo), crop = PhotoCrop(0.75f, 0f, 1f, 1f)))
        val pages = photoPages(PhotoLayout.ONE, listOf(first, second))
        assertEquals(2, pages.size)
        val wide = pages.first()
        val tall = pages.last()
        assertTrue(wide.width > wide.height && tall.width < tall.height)
        assertEquals(Color.WHITE, wide.getPixel(wide.width / 2, 40))
        assertTrue(Color.red(wide.getPixel(620, 250)) > 240)
        assertEquals(Color.WHITE, tall.getPixel(50, tall.height / 2))
        assertTrue(Color.red(tall.getPixel(150, 250)) < 10)
        assertTrue(Color.green(tall.getPixel(150, 250)) > 240)
        assertTrue((600 until tall.height).any { y -> (300 until tall.width).any { x -> tall.getPixel(x, y) == Color.MAGENTA } })
    }

    @Test fun twoPerPageStacksWidePhotosPairsPortraitsAndUsesTheWholeLastPage() {
        val tall = Draft(details, crop = PhotoCrop(0.75f, 0f, 1f, 1f))
        val photos = listOf(
            ReportPhoto(source("1.jpg", Color.RED), Draft(details)),
            ReportPhoto(source("2.jpg", Color.GREEN), Draft(details)),
            ReportPhoto(source("3.jpg", Color.BLUE), tall),
            ReportPhoto(source("4.jpg", Color.MAGENTA), tall),
            ReportPhoto(source("5.jpg", Color.CYAN), Draft(details, crop = PhotoCrop(0.5f, 0f, 1f, 1f))),
        )
        val pages = photoPages(PhotoLayout.TWO, photos)
        assertEquals(3, pages.size)
        val (stacked, sideBySide, single) = pages
        assertTrue(Color.green(stacked.getPixel(430, 180)) < 10 && Color.red(stacked.getPixel(430, 180)) > 240)
        assertTrue(Color.green(stacked.getPixel(430, 610)) > 240 && Color.red(stacked.getPixel(430, 610)) < 10)
        assertTrue(Color.blue(sideBySide.getPixel(190, 245)) > 240 && Color.red(sideBySide.getPixel(190, 245)) < 10)
        assertTrue(Color.green(sideBySide.getPixel(630, 245)) < 10 && Color.red(sideBySide.getPixel(630, 245)) > 240)
        assertTrue(Color.red(single.getPixel(280, 270)) < 10 && Color.red(single.getPixel(280, 550)) < 10)
    }

    @Test fun invalidPhotoInTheMiddlePreventsAPartialPdf() {
        val target = files.newPdf()
        val photos = (1..3).map { i ->
            val stamp = if (i == 2) details.copy(showCoordinates = true, longitude = "181") else details
            ReportPhoto(source("$i.jpg", Color.BLUE), Draft(stamp))
        }
        assertThrows(InvalidReport::class.java) {
            runBlocking { PhotoReport(app, decoder).save(target, PhotoLayout.TWO, photos) }
        }
        assertTrue(files.created.isEmpty())
    }

    @Test fun reportUsesSelectedCropsAndBrandedBeforePhotoWithMultiPageNotes() {
        val logo = createBitmap(64, 64).apply { eraseColor(Color.MAGENTA) }
        val design = StampDesign(style = StampStyle(brand = "Field studio"), logo = logo)
        val before = ReportPhoto(source("before.jpg", Color.GREEN),
            Draft(details, design, crop = PhotoCrop(0.5f, 0f, 1f, 1f)))
        val after = ReportPhoto(source("after.jpg", Color.BLUE), Draft(details.copy(title = "Site B", showCoordinates = true)))
        val spec = ReportSpec(1, 0, "Site inspection", (1..28).joinToString("\n") { "Inspection $it" })
        val report = PhotoReport(app, decoder)
        val pages = mutableListOf<Bitmap>()
        report.drawPages(spec, listOf(before, after)) { _, draw ->
            pages += createBitmap(595, 842).also { draw(Canvas(it)) }
        }
        assertEquals(2, pages.size)
        for (page in pages) assertEquals(Color.MAGENTA, page.getPixel(44, 30))
        val first = pages.first()
        assertTrue(Color.green(first.getPixel(100, 200)) > 240)
        assertTrue(Color.red(first.getPixel(100, 200)) < 10)
        assertTrue(Color.red(first.getPixel(100, 450)) > 240)
        assertTrue(Color.blue(first.getPixel(260, 450)) > 240)
        assertTrue((176..380).any { y -> (28..160).any { x -> pages.last().getPixel(x, y) != Color.WHITE } })
    }

    @Test fun hiddenCoordinatesAndBrandDoNotAffectReportPixels() {
        val before = source("before.jpg", Color.GREEN)
        val after = ReportPhoto(source("after.jpg", Color.BLUE), Draft(details))
        val report = PhotoReport(app, decoder)
        fun render(draft: Draft): Bitmap {
            val page = createBitmap(595, 842)
            report.drawPages(ReportSpec(0, 1, "", ""), listOf(ReportPhoto(before, draft), after)) { _, draw -> draw(Canvas(page)) }
            return page
        }
        val hidden = StampDesign(style = StampStyle(showBadge = false))
        val blank = render(Draft(details.copy(latitude = "", longitude = ""), hidden))
        val hiddenBrand = hidden.copy(style = hidden.style.copy(brand = "Not shared"),
            logo = createBitmap(64, 64).apply { eraseColor(Color.MAGENTA) })
        assertTrue(blank.sameAs(render(Draft(details, hiddenBrand))))
        assertFalse(blank.sameAs(render(Draft(details.copy(showCoordinates = true), hiddenBrand))))
    }

    private inner class Documents : DocumentsProvider() {
        val created = mutableMapOf<String, File>()
        var reject = false
        fun newPdf() = DocumentsContract.buildDocumentUri(this@DocumentExportTest.authority,
            createDocument("root", "application/pdf", "report.pdf"))

        override fun onCreate() = true
        override fun isChildDocument(parentDocumentId: String, documentId: String) = parentDocumentId == "root"
        override fun createDocument(parentDocumentId: String, mimeType: String, displayName: String): String {
            val id = (created.size + 1).toString()
            created[id] = folder.newFile("output-$id")
            return id
        }
        override fun openDocument(documentId: String, mode: String, signal: CancellationSignal?): ParcelFileDescriptor {
            if (reject) throw FileNotFoundException()
            return ParcelFileDescriptor.open(created.getValue(documentId), ParcelFileDescriptor.parseMode(mode))
        }
        override fun deleteDocument(documentId: String) { created.remove(documentId)?.delete() }
        override fun queryRoots(projection: Array<out String>?) = error("Unexpected query")
        override fun queryDocument(documentId: String, projection: Array<out String>?) = error("Unexpected query")
        override fun queryChildDocuments(parentDocumentId: String, projection: Array<out String>?, sortOrder: String?) =
            error("Unexpected query")
    }
}
