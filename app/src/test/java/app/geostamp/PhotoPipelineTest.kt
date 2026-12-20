package app.geostamp

import android.content.ContentProvider
import android.content.ContentValues
import android.content.pm.ProviderInfo
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.RectF
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import androidx.exifinterface.media.ExifInterface
import androidx.lifecycle.ViewModelProvider
import app.geostamp.editor.EditorViewModel
import app.geostamp.editor.StampDetails
import app.geostamp.photo.PhotoDecoder
import app.geostamp.photo.PhotoExporter
import app.geostamp.stamp.StampLayout
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.time.ZoneId
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowContentResolver

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PhotoPipelineTest {
    @get:Rule val folder = TemporaryFolder()
    private val resolver get() = RuntimeEnvironment.getApplication().contentResolver
    private val details = StampDetails.now(ZoneId.of("Asia/Kolkata")).copy(
        title = "नैनीताल, उत्तराखंड",
        note = "आज पहाड़ों पर सूरज बहुत खूबसूरत है। ".repeat(4),
        latitude = "29.39", longitude = "79.45",
    )

    @Test fun cancellingPickerAndRecreatingActivityKeepDraftTogether() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        try {
            val photo = folder.newFile("selected.jpg")
            photo.outputStream().use {
                Bitmap.createBitmap(128, 64, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.JPEG, 95, it)
            }
            val uri = Uri.fromFile(photo)
            val editor = ViewModelProvider(controller.get())[EditorViewModel::class.java]
            editor.select(uri)
            editor.edit(details)
            editor.select(null)
            controller.recreate()
            val restored = ViewModelProvider(controller.get())[EditorViewModel::class.java].state.value
            assertEquals(uri, restored.photo)
            assertEquals(details, restored.details)
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test fun previewAndExportRespectExifAndLeaveOriginalUnchanged() {
        val file = folder.newFile("input.jpg")
        val bitmap = Bitmap.createBitmap(3200, 1600, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(Color.WHITE)
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 95, it) }
        bitmap.recycle()
        ExifInterface(file).apply {
            setAttribute(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_ROTATE_90.toString())
            setLatLong(29.39, 79.45)
            saveAttributes()
        }
        val original = file.readBytes()
        val source = Uri.fromFile(file)
        val decoder = PhotoDecoder(resolver)
        val preview = decoder.preview(source)
        assertEquals(800, preview.width)
        assertEquals(1600, preview.height)
        val label = "GALLERY / MANUAL DETAILS"
        val layout = StampLayout(details.stamp(), label, 0.5f)
        layout.draw(Canvas(preview), RectF(0f, 0f, 800f, 1600f))

        val gallery = registerGallery()
        val exporter = PhotoExporter(resolver, decoder, label)
        runBlocking { exporter.save(source, details.stamp(), null) }
        assertEquals(listOf(1, 0), gallery.pending)
        assertArrayEquals(original, file.readBytes())
        assertNull(ExifInterface(gallery.output).latLong)
        val copy = BitmapFactory.decodeFile(gallery.output.path)
        assertEquals(1600, copy.width)
        assertEquals(3200, copy.height)
        assertEquals(Color.WHITE, copy.getPixel(5, 5))
        val card = layout.bounds(RectF(0f, 0f, 800f, 1600f))
        val x = card.left.toInt() + 10
        val y = card.centerY().toInt()
        assertTrue(Color.red(preview.getPixel(x, y)) < 100)
        assertTrue(Color.red(copy.getPixel(2 * x, 2 * y)) < 100)
        assertTrue(Color.red(copy.getPixel(2 * x - 40, 2 * y)) > 230)
    }

    @Test fun failedWriteRemovesPendingEntry() {
        val gallery = registerGallery()
        val source = folder.newFile("input.jpg")
        source.outputStream().use {
            Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.JPEG, 95, it)
        }
        gallery.rejectWrite = true
        val exporter = PhotoExporter(resolver, PhotoDecoder(resolver), "GALLERY / MANUAL DETAILS")
        assertThrows(IOException::class.java) {
            runBlocking { exporter.save(Uri.fromFile(source), details.stamp(), null) }
        }
        assertEquals(listOf(1), gallery.pending)
        assertTrue(gallery.deleted)
    }

    private fun registerGallery(): Gallery {
        val gallery = Gallery(folder.newFile("copy.jpg"))
        gallery.attachInfo(RuntimeEnvironment.getApplication(), ProviderInfo().apply {
            authority = MediaStore.AUTHORITY
        })
        ShadowContentResolver.registerProviderInternal(MediaStore.AUTHORITY, gallery)
        return gallery
    }

    @Test fun longTextFitsEachPhotoRatherThanTheSurroundingViewport() {
        for (aspect in listOf(0.5f, 1f, 1.5f, 6f)) {
            val photo = RectF(40f, 35f, 40f + 600f * aspect, 635f)
            val layout = StampLayout(details.stamp(), "GALLERY / MANUAL DETAILS", aspect)
            val card = layout.bounds(photo)
            assertTrue(photo.contains(card))
            assertTrue(card.height() > 0 && card.height() < photo.height() * 0.6f)
            val output = layout.bounds(RectF(0f, 0f, photo.width() * 3, photo.height() * 3))
            assertEquals((card.left - photo.left) * 3, output.left, 0.01f)
            assertEquals((card.top - photo.top) * 3, output.top, 0.01f)
        }
    }

    private class Gallery(val output: File) : ContentProvider() {
        val pending = mutableListOf<Int>()
        var deleted = false
        var rejectWrite = false
        override fun onCreate() = true
        override fun insert(uri: Uri, values: ContentValues?): Uri {
            pending.add(values!!.getAsInteger(MediaStore.Images.Media.IS_PENDING))
            return Uri.withAppendedPath(uri, "1")
        }
        override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
            if (rejectWrite) throw FileNotFoundException("Simulated unavailable storage")
            return ParcelFileDescriptor.open(output, ParcelFileDescriptor.MODE_READ_WRITE)
        }
        override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<out String>?): Int {
            pending.add(values!!.getAsInteger(MediaStore.Images.Media.IS_PENDING))
            return 1
        }
        override fun delete(uri: Uri, selection: String?, args: Array<out String>?): Int {
            deleted = true
            return 1
        }
        override fun getType(uri: Uri) = "image/jpeg"
        override fun query(uri: Uri, projection: Array<out String>?, selection: String?, args: Array<out String>?, order: String?) = null
    }
}
