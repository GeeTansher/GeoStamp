package app.geostamp

import android.graphics.Bitmap
import android.net.Uri
import android.os.Looper
import androidx.core.graphics.createBitmap
import androidx.exifinterface.media.ExifInterface
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import app.geostamp.access.FeatureAccess
import app.geostamp.access.PremiumFeature
import app.geostamp.editor.*
import app.geostamp.location.Place
import app.geostamp.location.PlacesDatabase
import app.geostamp.location.StaticMaps
import app.geostamp.photo.PhotoCrop
import app.geostamp.photo.PhotoDecoder
import app.geostamp.photo.PhotoExporter
import app.geostamp.photo.photoDetails
import app.geostamp.report.PhotoLayout
import app.geostamp.report.PhotoReport
import app.geostamp.report.ReportSpec
import app.geostamp.stamp.*
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.time.LocalDateTime
import java.time.ZoneOffset
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class BatchEditorTest {
    @get:Rule val folder = TemporaryFolder()
    private val app get() = RuntimeEnvironment.getApplication()
    private val photos = (1..3).map { Uri.parse("content://test/$it") }
    private val design = StampDesign(StampPosition(0.5f, 0f, 0.8f, 15f), StampStyle(palette = StampPalette.OCEAN))
    private lateinit var editor: EditorViewModel
    private val state get() = editor.state.value
    private var batchGranted = true

    private fun details(uri: Uri): StampDetails {
        val day = photos.indexOf(uri) + 1
        return StampDetails(LocalDateTime.of(2025, 1, day, 8, 30), ZoneOffset.ofHours(day),
            title = "Site $day", latitude = "$day", longitude = "-$day", showCoordinates = true)
    }

    private fun openBatch(restored: SavedStateHandle? = null, read: (Uri) -> StampDetails = ::details) {
        val resolver = app.contentResolver
        val maps = StaticMaps(folder.root) {
            ByteArrayOutputStream().also {
                createBitmap(384, 384).compress(Bitmap.CompressFormat.PNG, 100, it)
            }.toByteArray()
        }
        editor = EditorViewModel(
            restored ?: SavedStateHandle(), PhotoExporter(resolver, PhotoDecoder(resolver), app.resources.geoStampLogo()),
            PresetStore(folder.root), PlacesDatabase.get(app).places(), maps,
            FeatureAccess { it == PremiumFeature.BATCH_PHOTOS && batchGranted }, PhotoReport(app, PhotoDecoder(resolver)), read,
        ) { error("No font requested") }
        if (restored == null) editor.selectBatch(photos + photos.first())
        editor.awaitReady()
    }

    @After fun closeEditor() {
        if (::editor.isInitialized) editor.viewModelScope.cancel()
    }

    private fun show(uri: Uri) {
        editor.action(EditorAction.ShowPhoto(uri))
        editor.awaitReady()
        assertEquals(uri, state.photo)
    }

    @Test fun freeAccessBlocksRestoreAndLatePickerResultsButNotSinglePhotoEditing() {
        batchGranted = false
        val saved = SavedStateHandle(mapOf("photo" to photos[1], "batch" to ArrayList(photos)))
        openBatch(saved) { error("A locked batch must not read metadata") }
        assertTrue(state.batch.isEmpty())
        assertEquals(SaveNotice.BATCH_PREMIUM, state.notice)
        assertFalse(editor.requestBatchAccess())
        editor.select(photos.last())
        editor.action(EditorAction.Details(state.details.copy(title = "Single photo")))
        batchGranted = true
        assertTrue(editor.requestBatchAccess())
        batchGranted = false
        editor.selectBatch(photos)
        assertEquals(SaveNotice.BATCH_PREMIUM, state.notice)
        assertEquals(photos.last(), state.photo)
        assertEquals("Single photo", state.details.title)
        assertTrue(state.batch.isEmpty())
    }

    @Test fun losingAccessStopsEditsAndSaveWithoutDestroyingLinkedDrafts() {
        openBatch()
        show(photos[1])
        editor.action(EditorAction.ApplyToAll(true))
        val original = state.draft
        batchGranted = false
        editor.action(EditorAction.Design(design))
        editor.action(EditorAction.ShowPhoto(photos.last()))
        assertEquals(photos[1], state.photo)
        assertEquals(original, state.draft)
        editor.dismissNotice()
        editor.save()
        assertFalse(state.saving)
        assertEquals(SaveNotice.BATCH_PREMIUM, state.notice)
        batchGranted = true
        show(photos.last())
        assertEquals(photos[1], state.batchSource)
        assertEquals(original, state.draft)
    }

    @Test fun linkingUsesSelectedPhotoAndKeepsEveryCropIndependentUntilAndAfterUnlink() {
        openBatch()
        val (first, second, third) = photos
        assertEquals(photos, state.batch)
        assertFalse(state.applyToAll)
        editor.action(EditorAction.Crop(PhotoCrop(0.1f, 0f, 1f, 1f)))
        editor.action(EditorAction.Details(state.details.copy(note = "First only")))
        val before = state.draft

        show(second)
        editor.action(EditorAction.UsePlace(Place("Lake", "North shore", "29.39", "79.45")))
        editor.action(EditorAction.Design(design))
        editor.action(EditorAction.Crop(PhotoCrop(0f, 0.2f, 1f, 0.8f)))
        editor.action(EditorAction.ToggleQr)
        editor.action(EditorAction.ToggleMap)
        editor.awaitReady()
        val source = state.draft
        assertNotNull(source.stamp().media?.map)
        assertNotNull(source.stamp().media?.qr)
        editor.action(EditorAction.ApplyToAll(true))
        show(first)
        assertEquals(source.copy(crop = before.crop), state.draft)
        val crop = PhotoCrop(0.25f, 0.1f, 0.8f, 1f)
        editor.action(EditorAction.Crop(crop))
        val edited = source.details.copy(title = "Shared edit")
        editor.action(EditorAction.Details(edited))
        editor.action(EditorAction.Undo)
        assertEquals(source.copy(crop = crop), state.draft)
        editor.action(EditorAction.Redo)
        show(third)
        assertEquals(second, state.batchSource)
        assertEquals(source.copy(details = edited, crop = PhotoCrop.Full), state.draft)
        show(second)
        assertEquals(source.copy(details = edited), state.draft)

        show(first)
        editor.action(EditorAction.ApplyToAll(false))
        assertEquals(before.copy(crop = crop), state.draft)
        show(third)
        assertEquals("Site 3", state.details.title)
        assertNull(state.draft.media)
        editor.action(EditorAction.ApplyToAll(true))
        show(first)
        assertEquals(third, state.batchSource)
        assertEquals("Site 3", state.details.title)
        assertEquals(crop, state.draft.crop)
    }

    @Test fun linkedPhotoCanBeCroppedBeforeItsOwnMetadataIsAvailable() {
        val (first, second) = photos
        val reads = mutableListOf<Uri>()
        openBatch { uri ->
            reads += uri
            if (uri == second) throw SecurityException("Metadata unavailable")
            StampDetails.now().copy(title = "Shared")
        }
        editor.action(EditorAction.ApplyToAll(true))
        show(second)
        assertEquals(listOf(first), reads)
        val crop = PhotoCrop(0.2f, 0.1f, 1f, 1f)
        editor.action(EditorAction.Crop(crop))
        editor.action(EditorAction.ApplyToAll(false))
        editor.awaitReady()
        assertEquals(listOf(first, second), reads)
        assertEquals(BatchTimeSource.IMPORT, state.details.batchTimeSource)
        assertTrue(state.details.title.isEmpty())
        assertEquals(crop, state.draft.crop)
        assertFalse(state.busy)
        show(first)
        assertEquals(PhotoCrop.Full, state.draft.crop)
    }

    @Test fun quickSwitchIgnoresOldMetadataAndSharedMapFollowsItsStamp() {
        openBatch()
        val (first, second, third) = photos
        editor.action(EditorAction.ShowPhoto(second))
        show(third)
        assertEquals("Site 3", state.details.title)
        editor.action(EditorAction.ToggleMap)
        editor.action(EditorAction.ApplyToAll(true))
        show(first)
        val sharedMap = state.draft.stamp().media?.map
        assertNotNull(sharedMap)
        editor.action(EditorAction.ApplyToAll(false))
        assertNull(state.draft.media)
        show(third)
        assertSame(sharedMap, state.draft.stamp().media?.map)
    }

    @Test fun lazyExportSkipsInvalidDetailsAndContinuesAfterAnUnavailablePhoto() = runBlocking {
        val reads = mutableListOf<Uri>()
        val batch = BatchDrafts(photos, design) { uri ->
            reads += uri
            if (uri == photos.first()) details(uri).copy(latitude = "91") else details(uri)
        }
        val progress = mutableListOf<BatchProgress>()
        val output = Uri.parse("content://copies/3")
        val result = batch.export(null, { false }, { progress += it }) { uri, draft ->
            if (uri == photos[1]) throw IOException("Storage unavailable")
            assertEquals(photos[2], uri)
            assertEquals(details(uri), draft.details)
            assertEquals(design, draft.design)
            output
        }
        assertEquals(photos, reads)
        assertEquals(listOf(0, 1, 2), progress.map { it.completed })
        assertEquals(mapOf(0 to ExportIssue.DETAILS, 1 to ExportIssue.FAILED), result.failures)
        assertEquals(mapOf(2 to output), result.copies)
    }

    @Test fun reportChecksThePairAndDestinationBeforeReadingOrWriting() {
        val reads = mutableListOf<Uri>()
        openBatch { reads += it; details(it) }
        val target = Uri.parse("content://reports/1")
        val pair = ReportSpec(1, 2, "Visit", "Job notes")
        for (spec in listOf(pair.copy(before = 2), pair.copy(after = photos.size), pair.copy(before = -1))) {
            editor.action(EditorAction.SaveReport(spec, target))
            assertEquals(SaveNotice.REPORT_INVALID, state.notice)
            editor.dismissNotice()
        }
        editor.action(EditorAction.SaveReport(pair, photos.first()))
        assertEquals(SaveNotice.REPORT_INVALID, state.notice)
        editor.dismissNotice()
        editor.action(EditorAction.SaveReport(PhotoLayout.ONE, photos.last()))
        assertEquals(SaveNotice.REPORT_INVALID, state.notice)
        batchGranted = false
        editor.action(EditorAction.SaveReport(pair, target))
        assertEquals(SaveNotice.BATCH_PREMIUM, state.notice)
        editor.dismissNotice()
        editor.action(EditorAction.SaveReport(PhotoLayout.TWO, target))
        assertEquals(SaveNotice.BATCH_PREMIUM, state.notice)
        editor.dismissNotice()
        editor.action(EditorAction.SaveBatch())
        assertEquals(SaveNotice.BATCH_PREMIUM, state.notice)
        assertEquals(listOf(photos.first()), reads)
        assertNull(state.savedCopy)
        assertFalse(state.busy)
    }

    @Test fun copyingStyleOnceIncludesUnvisitedPhotosWithoutLinkingTheirDetails() {
        openBatch()
        val (first, second, third) = photos
        editor.action(EditorAction.ToggleQr)
        editor.action(EditorAction.Crop(PhotoCrop(0f, 0f, 0.5f, 0.8f)))
        val original = state.draft
        show(second)
        editor.action(EditorAction.Design(design))
        editor.action(EditorAction.CopyStyleToAll)
        editor.action(EditorAction.Design(StampDesign()))
        show(first)
        assertEquals(original.copy(design = design), state.draft)
        show(third)
        assertEquals(design, state.design)
        assertEquals("Site 3", state.details.title)
        assertEquals(Point("3", "-3"), state.details.point)
        assertEquals(PhotoCrop.Full, state.draft.crop)
        assertFalse(state.applyToAll)
    }

    @Test fun cancellingKeepsBatchAndPickingOnePhotoClearsSharedLocationAndCrop() {
        openBatch()
        show(photos.last())
        editor.action(EditorAction.ApplyToAll(true))
        editor.action(EditorAction.Crop(PhotoCrop(0f, 0.5f, 1f, 1f)))
        val before = state.draft
        editor.selectBatch(emptyList())
        assertEquals(before, state.draft)
        assertEquals(photos.last(), state.batchSource)
        editor.selectBatch(listOf(photos.last(), photos.last()))
        assertTrue(state.batch.isEmpty())
        assertFalse(state.applyToAll)
        assertEquals(PhotoCrop.Full, state.draft.crop)
        assertNull(state.details.point)
        assertTrue(state.details.latitude.isEmpty())
    }

    @Test fun photoTimeAndGpsComeFromExifAndAreEditableWithoutExposingHiddenCoordinates() {
        val file = folder.newFile("location.jpg")
        file.outputStream().use { createBitmap(300, 600).compress(Bitmap.CompressFormat.JPEG, 95, it) }
        val uri = Uri.fromFile(file)
        val resolver = app.contentResolver
        val blank = resolver.photoDetails(uri)
        assertEquals(BatchTimeSource.IMPORT, blank.batchTimeSource)
        assertTrue(blank.latitude.isEmpty())
        ExifInterface(file).apply {
            setAttribute(ExifInterface.TAG_DATETIME_ORIGINAL, "2024:11:19 17:36:24")
            setAttribute(ExifInterface.TAG_OFFSET_TIME_ORIGINAL, "+05:30")
            setLatLong(-12.5, 77.25)
            saveAttributes()
        }
        val details = resolver.photoDetails(uri)
        assertEquals(LocalDateTime.of(2024, 11, 19, 17, 36), details.dateTime)
        assertEquals(ZoneOffset.of("+05:30"), details.zone)
        assertEquals("19 Nov 2024, 17:36  UTC+05:30", details.stamp().timestamp)
        assertEquals(BatchTimeSource.PHOTO, details.batchTimeSource)
        assertEquals(CoordinateSource.PHOTO, details.coordinateSource)
        assertTrue(details.stamp().coordinates.isEmpty())
        assertEquals(Point("-12.500000", "77.250000"), details.copy(showCoordinates = true).point)
        val changed = details.edited(details.copy(dateTime = details.dateTime.plusDays(1), latitude = "0"))
        assertNull(changed.batchTimeSource)
        assertEquals(CoordinateSource.MANUAL, changed.coordinateSource)
    }
}

internal fun EditorViewModel.awaitReady() {
    val main = shadowOf(Looper.getMainLooper())
    repeat(500) {
        main.idle()
        if (!state.value.busy && !state.value.loadingMap) return
        Thread.sleep(10)
    }
    fail("Editor never became ready")
}
