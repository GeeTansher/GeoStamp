package app.geostamp

import android.graphics.Bitmap
import android.net.Uri
import android.os.Looper
import androidx.core.graphics.createBitmap
import androidx.exifinterface.media.ExifInterface
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.room.Room
import app.geostamp.access.FeatureAccess
import app.geostamp.access.PlanLimits
import app.geostamp.access.PremiumFeature
import app.geostamp.editor.*
import app.geostamp.location.AddressLookup
import app.geostamp.location.MapQuota
import app.geostamp.location.Place
import app.geostamp.location.Places
import app.geostamp.location.PlacesDatabase
import app.geostamp.location.StaticMaps
import app.geostamp.photo.PhotoCrop
import app.geostamp.photo.PhotoDecoder
import app.geostamp.photo.PhotoExporter
import app.geostamp.photo.photoDetails
import app.geostamp.project.ProjectHooks
import app.geostamp.project.ProjectStore
import app.geostamp.report.PhotoLayout
import app.geostamp.report.PhotoReport
import app.geostamp.report.ReportSpec
import app.geostamp.stamp.*
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.time.LocalDateTime
import java.time.ZoneOffset
import kotlinx.coroutines.CompletableDeferred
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
    private var mapDownloads = 0
    private var findAddress: suspend (Point) -> String? = { null }
    private var granted = setOf(
        PremiumFeature.ALL_STYLES, PremiumFeature.CUSTOM_FONT, PremiumFeature.CUSTOM_BRANDING,
        PremiumFeature.UNLIMITED_PLACES, PremiumFeature.UNLIMITED_PRESETS, PremiumFeature.MORE_MAPS,
    )
    private val projectStore by lazy {
        ProjectStore(folder.root, object : ProjectHooks {
            override fun thumbnail(uri: Uri) = createBitmap(48, 48)
        })
    }

    private fun details(uri: Uri): StampDetails {
        val day = photos.indexOf(uri) + 1
        return StampDetails(LocalDateTime.of(2025, 1, day, 8, 30), ZoneOffset.ofHours(day),
            title = "Site $day", latitude = "$day", longitude = "-$day", showCoordinates = true)
    }

    private fun openBatch(
        restored: SavedStateHandle? = null,
        places: Places = PlacesDatabase.get(app).places(),
        read: (Uri) -> StampDetails = ::details,
    ) {
        val resolver = app.contentResolver
        val maps = StaticMaps(folder.root) {
            mapDownloads++
            ByteArrayOutputStream().also {
                createBitmap(384, 384).compress(Bitmap.CompressFormat.PNG, 100, it)
            }.toByteArray()
        }
        editor = EditorViewModel(
            restored ?: SavedStateHandle(), PhotoExporter(resolver, PhotoDecoder(resolver), app.resources.geoStampLogo()),
            PresetStore(folder.root), places, projectStore, maps, MapQuota(File(folder.root, "map-quota.txt")),
            AddressLookup { findAddress(it) },
            FeatureAccess { if (it == PremiumFeature.BATCH_PHOTOS) batchGranted else it in granted },
            PhotoReport(app, PhotoDecoder(resolver)), read,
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

    @Test fun losingAccessStopsEditsAndSaveWithoutDestroyingAppliedDrafts() {
        openBatch()
        show(photos[1])
        editor.action(EditorAction.ApplyToAll)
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
        assertEquals(original, state.draft)
    }

    @Test fun applyToAllCopiesTheCurrentStampOnceAndKeepsEveryCropAndLaterEditIndependent() {
        openBatch()
        val (first, second, third) = photos
        assertEquals(photos, state.batch)
        val firstCrop = PhotoCrop(0.1f, 0f, 1f, 1f)
        editor.action(EditorAction.Crop(firstCrop))
        editor.action(EditorAction.Details(state.details.copy(note = "First only")))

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
        editor.action(EditorAction.ApplyToAll)
        assertEquals(SaveNotice.APPLIED_ALL, state.notice)
        assertEquals(source, state.draft)

        show(first)
        assertEquals(source.copy(crop = firstCrop), state.draft)
        editor.action(EditorAction.Details(source.details.copy(title = "Only first")))
        show(third)
        assertEquals(source.copy(crop = PhotoCrop.Full), state.draft)
        show(second)
        assertEquals(source, state.draft)
        show(first)
        assertEquals("Only first", state.details.title)
        assertEquals(firstCrop, state.draft.crop)
    }

    @Test fun applyToAllIsOneUndoableStepThatRestoresAndReappliesEveryPhoto() {
        openBatch()
        val (first, second, third) = photos
        show(second)
        editor.action(EditorAction.Details(state.details.copy(note = "Second note")))
        show(first)
        val own = state.draft
        editor.action(EditorAction.ApplyToAll)
        assertTrue(state.canUndo)
        editor.action(EditorAction.Undo)
        assertEquals(own, state.draft)
        show(second)
        assertEquals("Site 2", state.details.title)
        assertEquals("Second note", state.details.note)
        show(third)
        assertEquals("Site 3", state.details.title)

        show(first)
        editor.action(EditorAction.ApplyToAll)
        editor.action(EditorAction.Undo)
        editor.action(EditorAction.Redo)
        assertEquals(own, state.draft)
        show(third)
        assertEquals("Site 1", state.details.title)
        show(second)
        assertEquals("Site 1", state.details.title)
        assertEquals(PhotoCrop.Full, state.draft.crop)
    }

    @Test fun applyingAgainWithoutChangesAddsNoUndoStep() {
        openBatch()
        editor.action(EditorAction.ApplyToAll)
        editor.action(EditorAction.ApplyToAll)
        editor.action(EditorAction.Undo)
        assertFalse(state.canUndo)
        show(photos[2])
        assertEquals("Site 3", state.details.title)
    }

    @Test fun appliedPhotoCanBeCroppedBeforeAnotherPhotosMetadataIsAvailable() {
        val (first, second) = photos
        val reads = mutableListOf<Uri>()
        openBatch { uri ->
            reads += uri
            if (uri == second) throw SecurityException("Metadata unavailable")
            StampDetails.now().copy(title = "Shared")
        }
        editor.action(EditorAction.ApplyToAll)
        show(second)
        assertEquals(listOf(first), reads)
        assertEquals("Shared", state.details.title)
        val crop = PhotoCrop(0.2f, 0.1f, 1f, 1f)
        editor.action(EditorAction.Crop(crop))
        assertEquals(crop, state.draft.crop)
        assertFalse(state.busy)
        show(first)
        assertEquals(PhotoCrop.Full, state.draft.crop)
    }

    @Test fun quickSwitchIgnoresOldMetadataAndAppliedMapTravelsWithItsStamp() {
        openBatch()
        val (first, second, third) = photos
        editor.action(EditorAction.ShowPhoto(second))
        show(third)
        assertEquals("Site 3", state.details.title)
        editor.action(EditorAction.ToggleMap)
        editor.awaitReady()
        editor.action(EditorAction.ApplyToAll)
        show(first)
        val sharedMap = state.draft.stamp().media?.map
        assertNotNull(sharedMap)
        assertEquals("Site 3", state.details.title)
        show(second)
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
    }

    @Test fun cancellingKeepsBatchAndPickingOnePhotoStartsFreshDetailsAndCrop() {
        openBatch()
        show(photos.last())
        editor.action(EditorAction.ApplyToAll)
        editor.action(EditorAction.Crop(PhotoCrop(0f, 0.5f, 1f, 1f)))
        val before = state.draft
        editor.selectBatch(emptyList())
        assertEquals(before, state.draft)
        editor.selectBatch(listOf(photos.last(), photos.last()))
        assertTrue(state.batch.isEmpty())
        assertEquals(PhotoCrop.Full, state.draft.crop)
        assertNull(state.details.point)
        assertTrue(state.details.latitude.isEmpty())
    }

    @Test fun goingHomeClearsThePhotoBatchAndEditsButKeepsStyleAndSavedLists() {
        openBatch()
        editor.action(EditorAction.Design(design))
        editor.action(EditorAction.Details(state.details.copy(title = "Edited")))
        assertTrue(state.edited)
        batchGranted = false
        editor.action(EditorAction.GoHome)
        assertNull(state.photo)
        assertTrue(state.batch.isEmpty())
        assertFalse(state.edited)
        assertFalse(state.canUndo)
        assertEquals(design, state.design)
        batchGranted = true
        editor.select(photos[1])
        assertEquals(photos[1], state.photo)
        assertFalse(state.edited)
        assertEquals(design, state.design)
        assertNotEquals("Edited", state.details.title)
    }

    @Test fun savedLocationNeedsNoTitleAndAddingOrRenamingNeverOverwritesAnotherLocation() {
        val db = Room.inMemoryDatabaseBuilder(app, PlacesDatabase::class.java).build()
        try {
            openBatch(places = db.places())
            val names = { state.places.map { it.name } }
            editor.action(EditorAction.Details(state.details.copy(
                title = "", note = "Gate 2\nNear the lake", latitude = "29.39", longitude = "79.45", showCoordinates = true,
            )))
            editor.action(EditorAction.SavePlace("Office"))
            awaitUntil { names() == listOf("Office") }
            assertEquals("Gate 2\nNear the lake", state.places.single().address)

            editor.action(EditorAction.AddPlace(Place("OFFICE", "", "1", "1")))
            awaitUntil { state.notice == SaveNotice.PLACE_EXISTS }
            assertEquals(listOf("Office"), names())
            editor.dismissNotice()

            val depot = Place("Depot", "", "1", "1")
            editor.action(EditorAction.AddPlace(depot))
            awaitUntil { names() == listOf("Depot", "Office") }
            val yard = Place(" Yard ", "North\nside", "2", "2")
            editor.action(EditorAction.EditPlace(depot, yard))
            awaitUntil { names() == listOf("Office", "Yard") }
            assertEquals("North\nside", state.places.last().address)

            editor.dismissNotice()
            editor.action(EditorAction.EditPlace(state.places.last(), Place("office", "", "1", "1")))
            awaitUntil { state.notice == SaveNotice.PLACE_EXISTS }
            assertEquals(listOf("Office", "Yard"), names())

            editor.action(EditorAction.DeletePlace(state.places.first()))
            awaitUntil { names() == listOf("Yard") }
        } finally {
            editor.viewModelScope.cancel()
            db.close()
        }
    }

    @Test fun savingOverTheAppliedLocationReplacesItAndAnyOtherNameAddsOne() {
        val db = Room.inMemoryDatabaseBuilder(app, PlacesDatabase::class.java).build()
        try {
            openBatch(places = db.places())
            val names = { state.places.map { it.name } }
            editor.action(EditorAction.Details(state.details.copy(latitude = "29.39", longitude = "79.45", showCoordinates = true)))
            editor.action(EditorAction.SavePlace("Office"))
            awaitUntil { names() == listOf("Office") }

            editor.action(EditorAction.UsePlace(state.places.single()))
            assertEquals("Office", state.details.place)
            editor.action(EditorAction.Details(state.details.copy(latitude = "30")))
            assertEquals("Office", state.details.place)
            editor.action(EditorAction.SavePlace("Camp", replacing = "Office"))
            awaitUntil { names() == listOf("Camp") }
            assertEquals("30", state.places.single().latitude)

            editor.action(EditorAction.SavePlace("Depot"))
            editor.action(EditorAction.SavePlace("Fallback", replacing = "Gone"))
            awaitUntil { names() == listOf("Camp", "Depot", "Fallback") }
            editor.dismissNotice()
            editor.action(EditorAction.SavePlace("camp"))
            awaitUntil { state.notice == SaveNotice.PLACE_EXISTS }

            editor.action(EditorAction.ToggleFavoritePlace(state.places[1]))
            awaitUntil { names() == listOf("Depot", "Camp", "Fallback") }
            editor.action(EditorAction.ToggleFavoritePlace(state.places[0]))
            awaitUntil { names() == listOf("Camp", "Depot", "Fallback") }
        } finally {
            editor.viewModelScope.cancel()
            db.close()
        }
    }

    @Test fun aSavedLocationOrPresetPickedOnHomeIsAppliedToTheNextPhotosAndCanBeCancelled() {
        val db = Room.inMemoryDatabaseBuilder(app, PlacesDatabase::class.java).build()
        try {
            runBlocking { db.places().add(Place("Lake", "North shore", "29.39", "79.45")) }
            PresetStore(folder.root).save("Blue", design)
            openBatch(SavedStateHandle(), db.places())
            awaitUntil { state.places.isNotEmpty() && state.presets == listOf("Blue") }

            editor.action(EditorAction.QueueApply(PendingApply.Location("Lake")))
            assertEquals(PendingApply.Location("Lake"), state.pending)
            editor.action(EditorAction.CancelQueued)
            assertNull(state.pending)
            editor.select(photos[0])
            assertNull(state.notice)
            assertNotEquals("Lake", state.details.title)
            editor.action(EditorAction.GoHome)

            editor.action(EditorAction.QueueApply(PendingApply.Location("Lake")))
            editor.selectBatch(photos)
            editor.awaitReady()
            assertNull(state.pending)
            assertEquals(SaveNotice.SAVED_ITEM_APPLIED, state.notice)
            listOf(photos[0], photos[2]).forEach {
                show(it)
                assertEquals(Point("29.39", "79.45"), state.details.point)
                assertEquals("Lake", state.details.place)
            }
            editor.action(EditorAction.GoHome)

            editor.action(EditorAction.QueueApply(PendingApply.Preset("Blue")))
            awaitUntil { state.pending == PendingApply.Preset("Blue") }
            editor.select(photos[1])
            assertEquals(design, state.design)
            assertEquals(SaveNotice.SAVED_ITEM_APPLIED, state.notice)
        } finally {
            editor.viewModelScope.cancel()
            db.close()
        }
    }

    private fun saveProjectNow(count: Int) {
        editor.flushProject()
        awaitUntil { state.projects.size == count }
    }

    @Test fun editsAreSavedAsAProjectAndReopenWithEverythingAndEvenAfterProcessDeath() {
        openBatch()
        show(photos[1])
        val crop = PhotoCrop(0.1f, 0f, 1f, 1f)
        editor.action(EditorAction.Details(state.details.copy(title = "Saved me")))
        editor.action(EditorAction.Crop(crop))
        assertTrue(state.projectKept)
        saveProjectNow(1)
        val id = state.projects.single().id
        assertEquals(3, state.projects.single().photos)

        fun assertRestored() {
            awaitUntil { state.photo != null && !state.busy }
            assertEquals(photos, state.batch)
            assertEquals(photos[1], state.photo)
            assertEquals("Saved me", state.details.title)
            assertEquals(crop, state.draft.crop)
            assertFalse(state.edited)
            assertTrue(state.projectKept)
            show(photos[2])
            assertEquals("Site 3", state.details.title)
        }
        editor.action(EditorAction.GoHome)
        assertNull(state.photo)
        assertFalse(state.projectKept)
        editor.action(EditorAction.OpenProject(id))
        assertRestored()

        editor.viewModelScope.cancel()
        openBatch(SavedStateHandle(mapOf("project" to id)))
        assertRestored()
    }

    @Test fun theFreePlanKeepsTwoProjectsAndDeletingOneMakesRoom() {
        fun newProject(title: String) {
            editor.selectBatch(photos)
            editor.awaitReady()
            editor.action(EditorAction.Details(state.details.copy(title = title)))
        }
        openBatch()
        editor.action(EditorAction.Details(state.details.copy(title = "One")))
        saveProjectNow(1)
        editor.action(EditorAction.GoHome)
        newProject("Two")
        saveProjectNow(2)
        editor.action(EditorAction.GoHome)

        newProject("Three")
        assertEquals(SaveNotice.PROJECT_LIMIT, state.notice)
        assertFalse(state.projectKept)
        assertEquals(2, state.projectLimit)
        editor.flushProject()
        editor.action(EditorAction.GoHome)
        assertEquals(setOf("One", "Two"), state.projects.map { it.title }.toSet())

        val removed = state.projects.first()
        editor.action(EditorAction.DeleteProject(removed.id))
        awaitUntil { state.projects.size == 1 }
        assertFalse(File(folder.root, "projects/${removed.id}").exists())
        newProject("Four")
        assertTrue(state.projectKept)
        saveProjectNow(2)
    }

    @Test fun theFreePlanCapsLocationsAndPresetsButReplacingIsAlwaysAllowed() {
        val db = Room.inMemoryDatabaseBuilder(app, PlacesDatabase::class.java).build()
        try {
            granted = emptySet()
            openBatch(places = db.places())
            repeat(PlanLimits.FREE_PLACES) { index ->
                editor.action(EditorAction.AddPlace(Place("Spot $index", "", "1", "1")))
                awaitUntil { state.places.size == index + 1 }
            }
            editor.dismissNotice()
            editor.action(EditorAction.AddPlace(Place("One too many", "", "1", "1")))
            awaitUntil { state.notice == SaveNotice.PLACE_LIMIT }
            assertEquals(PlanLimits.FREE_PLACES, state.places.size)

            editor.dismissNotice()
            editor.action(EditorAction.Details(state.details.copy(latitude = "3", longitude = "4", showCoordinates = true)))
            editor.action(EditorAction.SavePlace("Renamed", replacing = "Spot 0"))
            awaitUntil { state.notice == SaveNotice.PLACE_SAVED }
            awaitUntil { state.places.any { it.name == "Renamed" } }
            assertEquals(PlanLimits.FREE_PLACES, state.places.size)
            editor.dismissNotice()
            editor.action(EditorAction.SavePlace("Brand new"))
            awaitUntil { state.notice == SaveNotice.PLACE_LIMIT }
            granted = setOf(PremiumFeature.UNLIMITED_PLACES)
            editor.action(EditorAction.SavePlace("Brand new"))
            awaitUntil { state.places.size == PlanLimits.FREE_PLACES + 1 }

            repeat(PlanLimits.FREE_PRESETS) { index ->
                editor.action(EditorAction.SavePreset("Look $index"))
                awaitUntil { state.presets.size == index + 1 && !state.updatingDesign }
            }
            editor.dismissNotice()
            editor.action(EditorAction.SavePreset("Look 4"))
            assertEquals(SaveNotice.PRESET_LIMIT, state.notice)
            editor.dismissNotice()
            editor.action(EditorAction.SavePreset("Look 0"))
            awaitUntil { state.notice == SaveNotice.PRESET_SAVED }
            assertEquals(PlanLimits.FREE_PRESETS, state.presets.size)
        } finally {
            editor.viewModelScope.cancel()
            db.close()
        }
    }

    @Test fun theFreePlanBlocksPremiumLooksAndTheirExportButKeepsTheFreeLooksOpen() {
        granted = emptySet()
        openBatch()
        val free = state.design.copy(style = StampStyle(StampTemplate.SIMPLE, StampPalette.PAPER))
        editor.action(EditorAction.Design(free))
        assertEquals(free, state.design)
        for (blocked in listOf(
            free.style.copy(palette = StampPalette.OCEAN), free.style.copy(template = StampTemplate.CARD),
            free.style.copy(template = StampTemplate.TEXT), free.style.copy(palette = StampPalette.GOLD),
            free.style.copy(font = StampFont.DISPLAY), free.style.copy(font = StampFont.SLAB),
            free.style.copy(brand = "Acme"), free.style.copy(showBadge = false),
        )) {
            editor.dismissNotice()
            editor.action(EditorAction.Design(free.copy(style = blocked)))
            assertEquals(SaveNotice.STYLE_PREMIUM, state.notice)
            assertEquals(free, state.design)
        }
        editor.dismissNotice()
        editor.action(EditorAction.Locked(PremiumFeature.CUSTOM_FONT))
        assertEquals(SaveNotice.FONT_PREMIUM, state.notice)
        assertEquals(free, state.design)

        granted = setOf(PremiumFeature.ALL_STYLES)
        editor.action(EditorAction.Design(design))
        assertEquals(design, state.design)
        granted = emptySet()
        editor.dismissNotice()
        editor.action(EditorAction.Design(design.copy(style = design.style.copy(textScale = 1.2f))))
        assertNull(state.notice)
        editor.action(EditorAction.SaveBatch())
        assertEquals(SaveNotice.STYLE_PREMIUM, state.notice)
        assertFalse(state.saving)
        editor.dismissNotice()
        editor.save()
        assertEquals(SaveNotice.STYLE_PREMIUM, state.notice)
    }

    @Test fun newMapsAreMeteredPerDayWhileMapsAlreadyOnThePhoneAreFree() {
        granted = emptySet()
        openBatch()
        fun addMap(latitude: Int) {
            editor.action(EditorAction.Details(state.details.copy(latitude = "$latitude", longitude = "10", showCoordinates = true)))
            editor.action(EditorAction.ToggleMap)
            editor.awaitReady()
        }
        for (latitude in 1..PlanLimits.FREE_MAPS_PER_DAY) {
            addMap(latitude)
            assertNotNull(state.draft.media?.map)
        }
        assertEquals(PlanLimits.FREE_MAPS_PER_DAY, mapDownloads)

        addMap(50)
        assertEquals(SaveNotice.MAP_DAILY, state.notice)
        assertNull(state.draft.media?.map)
        editor.dismissNotice()
        addMap(1)
        assertNotNull(state.draft.media?.map)
        assertEquals(PlanLimits.FREE_MAPS_PER_DAY, mapDownloads)

        granted = setOf(PremiumFeature.MORE_MAPS)
        addMap(50)
        assertNotNull(state.draft.media?.map)
        assertEquals(PlanLimits.FREE_MAPS_PER_DAY + 1, mapDownloads)
    }

    @Test fun aBatchIsCappedAtTheMaximumWithANotice() {
        openBatch(read = { details(photos.first()) })
        editor.action(EditorAction.GoHome)
        val many = (1..PlanLimits.MAX_BATCH + 5).map { Uri.parse("content://test/many/$it") }
        editor.selectBatch(many)
        editor.awaitReady()
        assertEquals(many.take(PlanLimits.MAX_BATCH), state.batch)
        assertEquals(SaveNotice.BATCH_CAPPED, state.notice)
    }

    @Test fun myLocationFillsAnEmptyNoteWithItsAddressButNeverOverwritesACaptionTheUserTyped() {
        openBatch()
        var address = "Mall Road, Nainital"
        findAddress = { address }
        editor.action(EditorAction.UseDevice(Point("29.391000", "79.456000")))
        awaitUntil { state.details.note.isNotEmpty() }
        assertEquals("Mall Road, Nainital", state.details.note)
        assertEquals(SaveNotice.ADDRESS_FILLED, state.notice)
        assertEquals(CoordinateSource.DEVICE, state.details.coordinateSource)
        assertFalse(state.lookingUpAddress)

        address = "Bhimtal Road, Bhimtal"
        editor.action(EditorAction.UseDevice(Point("29.345000", "79.563000")))
        awaitUntil { state.details.note == "Bhimtal Road, Bhimtal" }

        editor.action(EditorAction.Details(state.details.copy(note = "Site visit")))
        address = "Haldwani"
        editor.action(EditorAction.UseDevice(Point("29.220000", "79.513000")))
        awaitUntil { !state.lookingUpAddress }
        assertEquals("Site visit", state.details.note)
        assertNull(state.notice)
        assertEquals("29.220000", state.details.latitude)

        editor.action(EditorAction.FillAddress)
        awaitUntil { state.details.note == "Haldwani" }
        editor.action(EditorAction.Undo)
        assertEquals("Site visit", state.details.note)
    }

    @Test fun anAddressThatArrivesLateOrNotAtAllNeverTouchesTheStamp() {
        openBatch()
        val main = shadowOf(Looper.getMainLooper())
        val late = CompletableDeferred<String?>()
        findAddress = { late.await() }
        editor.action(EditorAction.UseDevice(Point("29.391000", "79.456000")))
        assertTrue(state.lookingUpAddress)
        editor.action(EditorAction.Details(state.details.copy(latitude = "12")))
        assertFalse(state.lookingUpAddress)
        late.complete("Stale address")
        main.idle()
        assertEquals("", state.details.note)

        val other = CompletableDeferred<String?>()
        findAddress = { other.await() }
        editor.action(EditorAction.UseDevice(Point("29.391000", "79.456000")))
        show(photos[1])
        assertFalse(state.lookingUpAddress)
        other.complete("Wrong photo")
        main.idle()
        assertEquals("", state.details.note)

        findAddress = { null }
        editor.action(EditorAction.UseDevice(Point("29.391000", "79.456000")))
        awaitUntil { state.notice == SaveNotice.ADDRESS_FAILED }
        assertEquals("", state.details.note)
        assertEquals("29.391000", state.details.latitude)
    }

    @Test fun aPhotoThatIsGoneIsReplacedKeepingItsDetailsItsPlaceAndItsProject() {
        openBatch()
        show(photos[1])
        editor.action(EditorAction.Details(state.details.copy(title = "Keep me")))
        saveProjectNow(1)
        val id = state.projects.single().id
        val saved = state.projects.single().updated
        Thread.sleep(5)
        editor.action(EditorAction.PhotoUnavailable)
        assertEquals(setOf(photos[1]), state.missing)
        val fresh = Uri.parse("content://test/new")
        editor.select(fresh)
        assertEquals(fresh, state.photo)
        assertEquals(listOf(photos[0], fresh, photos[2]), state.batch)
        assertEquals("Keep me", state.details.title)
        assertEquals(PhotoCrop.Full, state.draft.crop)
        assertTrue(state.missing.isEmpty())
        editor.flushProject()
        awaitUntil { state.projects.single().updated > saved }
        assertEquals(listOf(photos[0], fresh, photos[2]), projectStore.load(id).photos.map { it.uri })
        assertNull(state.notice)

        editor.action(EditorAction.PhotoUnavailable)
        editor.select(fresh)
        assertTrue(state.missing.isEmpty())
        assertEquals(1, state.attempt)
        assertEquals(fresh, state.photo)
    }

    @Test fun aCameraShotLivesOnInItsProjectAndTheEditorNeverDeletesTheProjectsCopy() {
        val shot = folder.newFile("capture-1.jpg").apply { writeBytes(byteArrayOf(9, 9)) }
        openBatch(SavedStateHandle())
        editor.captured(Uri.fromFile(shot), 1_700_000_000_000)
        editor.awaitReady()
        editor.action(EditorAction.Details(state.details.copy(title = "Selfie")))
        saveProjectNow(1)
        val id = state.projects.single().id
        val copy = File(folder.root, "projects/$id/capture-1.jpg")
        assertTrue(copy.isFile)

        editor.action(EditorAction.GoHome)
        awaitUntil { !shot.exists() }
        editor.action(EditorAction.OpenProject(id))
        awaitUntil { state.photo != null && !state.busy }
        assertEquals(Uri.fromFile(copy), state.photo)
        assertEquals(PhotoSource.CAMERA, state.details.photoSource)
        editor.action(EditorAction.GoHome)
        repeat(20) { shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(10) }
        assertTrue(copy.isFile)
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

internal fun awaitUntil(condition: () -> Boolean) {
    val main = shadowOf(Looper.getMainLooper())
    repeat(500) {
        main.idle()
        if (condition()) return
        Thread.sleep(10)
    }
    fail("Condition never became true")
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
