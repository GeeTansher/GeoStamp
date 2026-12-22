package app.geostamp

import android.graphics.Color
import android.net.Uri
import androidx.core.graphics.createBitmap
import app.geostamp.editor.*
import app.geostamp.location.LocationMedia
import app.geostamp.location.qrCode
import app.geostamp.photo.PhotoCrop
import app.geostamp.project.*
import app.geostamp.stamp.*
import java.io.File
import java.time.LocalDateTime
import java.time.ZoneId
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ProjectStoreTest {
    @get:Rule val folder = TemporaryFolder()
    private var cachedMap: android.graphics.Bitmap? = null
    private val store by lazy {
        ProjectStore(folder.root, object : ProjectHooks {
            override fun thumbnail(uri: Uri) = createBitmap(256, 128)
            override fun cachedMap(point: Point) = cachedMap
        })
    }
    private val point = Point("29.39", "79.45")
    private val a = Uri.parse("content://media/picker/0/a")
    private val b = Uri.parse("content://media/picker/0/b")
    private val details = StampDetails(
        LocalDateTime.of(2025, 3, 4, 9, 30), ZoneId.of("Asia/Kolkata"), title = "Camp", note = "Gate 2\nNear the lake",
        latitude = "29.39", longitude = "79.45", showCoordinates = true, photoSource = PhotoSource.CAMERA_EDITED,
        coordinateSource = CoordinateSource.SAVED, place = "Office",
    )
    private val logo = createBitmap(8, 8).apply { eraseColor(Color.RED) }
    private val design = StampDesign(
        StampPosition(0.2f, 0.7f, 0.9f, 12f),
        StampStyle(StampTemplate.CARD, StampPalette.PAPER, StampFont.SERIF, 1.2f, 0.6f, 1.5f, "Acme", false),
        logo,
    )
    private fun files(id: String) = File(folder.root, "projects/$id").listFiles().orEmpty().map { it.name }.sorted()

    @Test fun everythingEditedComesBackButMapsAndPhotosAreNotStoredAndTheFileStaysTiny() {
        val crop = PhotoCrop(0.1f, 0.2f, 0.9f, 0.8f)
        val media = LocationMedia(point, map = createBitmap(384, 384), qr = point.qrCode())
        val project = Project(listOf(ProjectPhoto(a, Draft(details, design, media, crop)), ProjectPhoto(b, null)), 1, design)
        val id = store.newId()
        val summary = store.save(id, project, a)
        assertEquals(2, summary.photos)
        assertEquals("Camp", summary.title)
        assertNotNull(summary.thumb)
        assertTrue(files(id).none { it.startsWith("photo") || it.contains("map") })
        assertTrue("project.json is ${File(folder.root, "projects/$id/project.json").length()} bytes",
            File(folder.root, "projects/$id/project.json").length() < 1500)

        cachedMap = createBitmap(384, 384)
        val loaded = store.load(id)
        assertEquals(1, loaded.current)
        assertEquals(listOf(a, b), loaded.photos.map { it.uri })
        assertNull(loaded.photos[1].draft)
        val draft = requireNotNull(loaded.photos[0].draft)
        assertEquals(details, draft.details)
        assertEquals(crop, draft.crop)
        assertEquals(design.position, draft.design.position)
        assertEquals(design.style, draft.design.style)
        assertTrue(requireNotNull(draft.design.logo).sameAs(logo))
        assertEquals(point, draft.media?.point)
        assertNotNull(draft.media?.map)
        assertNotNull(draft.media?.qr)
        assertFalse(loaded.mapsMissing)
        assertEquals(design.style, loaded.base?.style)

        cachedMap = null
        val withoutMap = store.load(id)
        assertTrue(withoutMap.mapsMissing)
        assertNull(withoutMap.photos[0].draft?.media?.map)
        assertNotNull(withoutMap.photos[0].draft?.media?.qr)
    }

    @Test fun sharedDesignsAndLogosAreWrittenOnceAndLeftoversAreCleanedUp() {
        val same = Draft(details, design)
        val id = store.newId()
        store.save(id, Project(listOf(a, b).map { ProjectPhoto(it, same) }), null)
        assertEquals(1, files(id).count { it.startsWith("logo-") })
        val first = files(id).single { it.startsWith("logo-") }
        store.save(id, Project(listOf(a, b).map { ProjectPhoto(it, same) }), null)
        assertEquals(listOf(first), files(id).filter { it.startsWith("logo-") })

        store.save(id, Project(listOf(ProjectPhoto(a, Draft(details, StampDesign())))), null)
        assertEquals(listOf("project.json"), files(id))
    }

    @Test fun aCameraShotIsCopiedIntoTheProjectAndOnlyThatIsDeletedWithIt() {
        val shot = folder.newFile("capture-7.jpg").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        val id = store.newId()
        store.save(id, Project(listOf(ProjectPhoto(Uri.fromFile(shot), Draft(details)))), null)
        val copy = File(folder.root, "projects/$id/capture-7.jpg")
        assertArrayEquals(byteArrayOf(1, 2, 3), copy.readBytes())
        assertTrue(store.owns(Uri.fromFile(copy)))
        assertFalse(store.owns(Uri.fromFile(shot)))
        assertFalse(store.owns(a))

        assertTrue(shot.delete())
        val loaded = store.load(id)
        assertEquals(Uri.fromFile(copy), loaded.photos.single().uri)
        store.save(id, Project(listOf(ProjectPhoto(Uri.fromFile(copy), Draft(details)))), null)
        assertTrue(copy.isFile)

        store.save(id, Project(listOf(ProjectPhoto(a, Draft(details)))), null)
        assertFalse(copy.exists())
        store.delete(id)
        assertTrue(store.list().isEmpty())
        assertFalse(File(folder.root, "projects/$id").exists())
    }

    @Test fun listingIsNewestFirstSkipsBrokenFoldersAndIdsCannotEscape() {
        val first = store.newId()
        val second = store.newId()
        store.save(first, Project(listOf(ProjectPhoto(a, null))), null)
        Thread.sleep(5)
        store.save(second, Project(listOf(ProjectPhoto(b, Draft(details)))), null)
        File(folder.root, "projects/broken").apply { mkdirs() }.resolve("project.json").writeText("{")
        assertEquals(listOf(second, first), store.list().map { it.id })
        assertThrows(Exception::class.java) { store.load("broken") }
        assertThrows(IllegalArgumentException::class.java) { store.load("../files") }
        assertThrows(IllegalArgumentException::class.java) { store.delete("..") }
    }
}
