package app.geostamp

import android.Manifest.permission.ACCESS_COARSE_LOCATION
import android.Manifest.permission.ACCESS_FINE_LOCATION
import android.graphics.Bitmap
import android.location.Location
import android.location.LocationManager
import android.net.Uri
import android.os.Looper
import android.os.SystemClock
import androidx.lifecycle.ViewModelProvider
import androidx.room.Room
import app.geostamp.editor.*
import app.geostamp.location.*
import java.io.ByteArrayOutputStream
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LocationTest {
    @get:Rule val folder = TemporaryFolder()
    private val context get() = RuntimeEnvironment.getApplication()
    private val details = StampDetails.now().copy(
        title = "Nainital", note = "Mall Road", latitude = "29.39", longitude = "79.45", showCoordinates = true,
    )

    @Test fun placeSurvivesDatabaseReopenAndCanBeUpdatedAndDeleted() = runBlocking(Dispatchers.IO) {
        val dbName = "saved-places-test.db"
        suspend fun withPlaces(block: suspend (Places) -> Unit) {
            val db = Room.databaseBuilder(context, PlacesDatabase::class.java, dbName).build()
            try {
                block(db.places())
            } finally {
                db.close()
            }
        }
        try {
            withPlaces { it.save(Place.from(details)) }
            withPlaces { dao ->
                val saved = dao.observe().first().single()
                val selected = saved.applyTo(StampDetails.now())
                assertEquals(details.point, selected.point)
                assertEquals(details.note, selected.note)
                assertEquals(CoordinateSource.SAVED, selected.coordinateSource)
                dao.save(saved.copy(name = "NAINITAL", address = "New address"))
                val updated = dao.observe().first().single()
                assertEquals("New address", updated.address)
                dao.delete(updated)
                assertTrue(dao.observe().first().isEmpty())
            }
        } finally {
            context.deleteDatabase(dbName)
        }
    }

    @Test fun currentLocationRequiresPermissionAndAcceptsOneFreshFix() = runBlocking {
        val app = context
        val locations = shadowOf(requireNotNull(app.getSystemService(LocationManager::class.java)))
        locations.setLocationEnabled(true)
        locations.setProviderEnabled(LocationManager.GPS_PROVIDER, true)
        shadowOf(app).denyPermissions(ACCESS_COARSE_LOCATION, ACCESS_FINE_LOCATION)
        assertNull(app.currentPoint())
        shadowOf(app).grantPermissions(ACCESS_COARSE_LOCATION, ACCESS_FINE_LOCATION)
        val point = async(start = CoroutineStart.UNDISPATCHED) { app.currentPoint() }
        locations.simulateLocation(Location(LocationManager.GPS_PROVIDER).apply {
            latitude = 29.39
            longitude = 79.45
            accuracy = 5f
            time = System.currentTimeMillis()
            elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos()
        })
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(Point("29.390000", "79.450000"), point.await())
    }

    @Test fun workerReceivesOnlyCoordinatesAndCacheNeverCrossesLocations() {
        val bytes = ByteArrayOutputStream().also {
            Bitmap.createBitmap(384, 384, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG, 100, it)
        }.toByteArray()
        val requests = mutableListOf<String>()
        fun maps() = StaticMaps(folder.root) { requests += it; bytes }
        val point = requireNotNull(details.point)
        maps().load(point)
        maps().load(point.copy(latitude = "29.3900"))
        assertEquals(1, requests.size)
        assertEquals("""{"lat":29.39,"lon":79.45}""", requests.first())
        maps().load(point.copy(longitude = "-79.45"))
        assertEquals(2, requests.size)
        assertThrows(IllegalArgumentException::class.java) { maps().load(Point("90", "0")) }
    }

    @Test fun placeNameIsChosenByTheUserNotTheStampTitle() {
        val untitled = details.copy(title = "")
        assertEquals("Home base", Place.from(untitled, " Home base ").name)
        assertEquals("Mall Road", Place.from(untitled, "Home base").address)
        assertEquals("Nainital", Place.from(details).name)
        assertThrows(IllegalArgumentException::class.java) { Place.from(untitled) }
        assertThrows(IllegalArgumentException::class.java) { Place.from(details, "x".repeat(Place.NAME_LIMIT + 1)) }
        assertThrows(IllegalArgumentException::class.java) { Place.from(details.copy(showCoordinates = false), "Hidden") }
    }

    @Test fun mapCacheDropsExpiredFilesAndKeepsOnlyTheNewest() {
        val bytes = ByteArrayOutputStream().also {
            Bitmap.createBitmap(384, 384, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG, 100, it)
        }.toByteArray()
        val cache = File(folder.root, "static-maps").apply { mkdirs() }
        val now = System.currentTimeMillis()
        fun cached(name: String, age: Long) = File(cache, "$name.png").apply {
            writeBytes(bytes)
            setLastModified(now - age)
        }
        val expired = cached("expired", 31L * 86400000)
        val recent = (1..70).map { cached("recent-$it", it * 1000L) }
        StaticMaps(folder.root) { bytes }.load(requireNotNull(details.point))
        assertFalse(expired.exists())
        assertEquals(64, cache.listFiles().orEmpty().size)
        assertTrue(recent.first().exists())
        assertFalse(recent.last().exists())
    }

    @Test fun changingOrHidingCoordinatesCannotExportStaleMedia() {
        val point = requireNotNull(details.point)
        val media = LocationMedia(point, Bitmap.createBitmap(384, 384, Bitmap.Config.ARGB_8888), point.qrCode())
        val draft = Draft(details, media = media)
        assertSame(media, draft.withDetails(details.copy(note = "Same site")).stamp().media)
        assertNull(draft.withDetails(details.copy(longitude = "0")).media)
        val hidden = draft.copy(details = details.copy(showCoordinates = false)).stamp()
        assertNull(hidden.media)
        assertTrue(hidden.coordinates.isEmpty())
        assertNull(hidden.coordinateSource)
    }

    @Test fun cameraStartsFreshAndEditedTimeAndLocationAreNeverPresentedAsOriginal() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        try {
            val editor = ViewModelProvider(controller.get())[EditorViewModel::class.java]
            editor.select(Uri.parse("content://test/gallery"))
            editor.action(EditorAction.UsePlace(Place.from(details)))
            editor.action(EditorAction.ToggleQr)
            assertNotNull(editor.state.value.draft.stamp().media?.qr)
            editor.captured(Uri.fromFile(folder.newFile("capture.jpg")), 1760700000000L)
            fun snapshot() = editor.state.value.draft.stamp()
            assertEquals(PhotoSource.CAMERA, snapshot().photoSource)
            assertNull(snapshot().media)
            assertTrue(snapshot().coordinates.isEmpty())
            editor.action(EditorAction.UseDevice(Point("0", "-10")))
            assertEquals(CoordinateSource.DEVICE, snapshot().coordinateSource)
            val current = editor.state.value.details
            editor.action(EditorAction.Details(current.copy(latitude = "1", dateTime = current.dateTime.plusDays(1))))
            assertEquals(CoordinateSource.MANUAL, snapshot().coordinateSource)
            assertEquals(PhotoSource.CAMERA_EDITED, snapshot().photoSource)
            editor.action(EditorAction.Undo)
            assertEquals(PhotoSource.CAMERA, snapshot().photoSource)
            editor.select(Uri.parse("content://test/other"))
            assertEquals(PhotoSource.GALLERY, snapshot().photoSource)
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test fun anAddressLineIsTidiedForTheStampNote() {
        assertEquals("Mall Road, Nainital, Uttarakhand 263001, India", tidyAddress("  Mall Road,  Nainital,\nUttarakhand 263001, India ", 160))
        assertEquals("Nainital, Uttarakhand", tidyAddress("5PQ8+X9 Nainital, Uttarakhand", 160))
        assertEquals("Nainital", tidyAddress("7JVW52GR+2V, Nainital", 160))
        assertEquals("5PQ8+X9", tidyAddress("5PQ8+X9", 160))
        val long = (1..30).joinToString(", ") { "Street number $it" }
        val cut = requireNotNull(tidyAddress(long, 160))
        assertTrue(cut.length <= 160)
        assertTrue(cut.endsWith("Street number ${cut.count { it == ',' } + 1}"))
        assertNull(tidyAddress("   ", 160))
    }

    @Test fun anAddressWithoutAFormattedLineIsBuiltFromItsParts() {
        val parts = android.location.Address(java.util.Locale.ENGLISH).apply {
            thoroughfare = "Mall Road"
            locality = "Nainital"
            adminArea = "Uttarakhand"
            postalCode = "263001"
            countryName = "India"
        }
        assertEquals("Mall Road, Nainital, Uttarakhand, 263001, India", parts.readable())
        parts.setAddressLine(0, "Mall Rd, Nainital 263001, India")
        assertEquals("Mall Rd, Nainital 263001, India", parts.readable())
    }
}
