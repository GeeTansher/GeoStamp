package app.geostamp

import android.content.ContentProvider
import android.content.ContentValues
import android.content.pm.ProviderInfo
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.os.Looper
import android.os.SystemClock
import android.provider.MediaStore
import android.view.MotionEvent
import android.view.View
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.exifinterface.media.ExifInterface
import androidx.lifecycle.ViewModelProvider
import app.geostamp.editor.EditorAction
import app.geostamp.editor.EditorViewModel
import app.geostamp.editor.ExportIssue
import app.geostamp.editor.SaveNotice
import app.geostamp.editor.StampDetails
import app.geostamp.location.LocationMedia
import app.geostamp.location.qrCode
import com.google.zxing.BinaryBitmap
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import app.geostamp.photo.PhotoDecoder
import app.geostamp.photo.PhotoCrop
import app.geostamp.photo.PhotoExporter
import app.geostamp.stamp.*
import app.geostamp.ui.CropCanvas
import app.geostamp.ui.PhotoPreview
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.time.ZoneId
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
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
import org.robolectric.shadows.ShadowContentResolver

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PhotoPipelineTest {
    @get:Rule val folder = TemporaryFolder()
    private val resolver get() = RuntimeEnvironment.getApplication().contentResolver
    private val defaultLogo by lazy { RuntimeEnvironment.getApplication().resources.geoStampLogo() }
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
            editor.action(EditorAction.Details(details))
            editor.action(EditorAction.Design(StampDesign(StampPosition(1f, 0f))))
            editor.select(null)
            controller.recreate()
            val restored = ViewModelProvider(controller.get())[EditorViewModel::class.java].state.value
            assertEquals(uri, restored.photo)
            assertEquals(details, restored.details)
            assertEquals(StampPosition(1f, 0f), restored.design.position)
            editor.action(EditorAction.Undo)
            assertEquals(StampPosition(), editor.state.value.design.position)
            editor.action(EditorAction.Redo)
            assertEquals(restored.design, editor.state.value.design)
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test fun savingAfterRotationUsesSelectedPhotoAndCropWithAnotherPhotosStamp() {
        fun photo(name: String, width: Int, color: Int): Uri {
            val file = folder.newFile(name)
            val image = Bitmap.createBitmap(width, 900, Bitmap.Config.ARGB_8888)
            image.eraseColor(color)
            file.outputStream().use { image.compress(Bitmap.CompressFormat.JPEG, 95, it) }
            image.recycle()
            return Uri.fromFile(file)
        }
        val first = photo("first.jpg", 1600, Color.WHITE)
        val second = photo("second.jpg", 600, Color.BLUE)
        val gallery = registerGallery()
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        try {
            val editor = ViewModelProvider(controller.get())[EditorViewModel::class.java]
            editor.selectBatch(listOf(first, second))
            editor.awaitReady()
            editor.action(EditorAction.Crop(PhotoCrop(0f, 0f, 0.75f, 1f)))
            editor.action(EditorAction.ShowPhoto(second))
            editor.awaitReady()
            editor.action(EditorAction.Details(details.copy(showCoordinates = true)))
            editor.action(EditorAction.ToggleQr)
            editor.action(EditorAction.ApplyToAll)
            editor.action(EditorAction.ShowPhoto(first))
            controller.recreate()
            val restored = ViewModelProvider(controller.get())[EditorViewModel::class.java]
            assertEquals(first, restored.state.value.photo)
            restored.save()
            restored.awaitReady()
            assertEquals(SaveNotice.GALLERY, restored.state.value.notice)
            assertEquals(listOf(1, 0), gallery.pending)
            val copy = BitmapFactory.decodeFile(gallery.output.path)
            assertEquals(1200, copy.width)
            assertEquals(900, copy.height)
            assertEquals(Color.WHITE, copy.getPixel(5, 5))
            assertEquals("https://www.google.com/maps/search/?api=1&query=29.39%2C79.45", readQr(copy, copy.pixels()))
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test fun stopAndRetryPublishEachSuccessfulCopyOnceAndKeepCropsPerPhoto() {
        fun write(file: File) {
            file.outputStream().use {
                Bitmap.createBitmap(480, 320, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.JPEG, 95, it)
            }
        }
        val first = folder.newFile("before.jpg").also(::write)
        val second = folder.newFile("after.jpg").also(::write)
        val third = folder.newFile("unavailable.jpg")
        val gallery = registerGallery()
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        try {
            val editor = ViewModelProvider(controller.get())[EditorViewModel::class.java]
            val photos = listOf(first, second, third).map { Uri.fromFile(it) }
            editor.selectBatch(photos)
            editor.awaitReady()
            editor.action(EditorAction.Crop(PhotoCrop(0f, 0f, 0.5f, 1f)))
            editor.action(EditorAction.ShowPhoto(photos[1]))
            editor.awaitReady()
            editor.action(EditorAction.ApplyToAll)
            editor.action(EditorAction.SaveBatch())
            assertEquals(0, editor.state.value.progress?.index)
            editor.action(EditorAction.StopBatch)
            editor.awaitReady()
            val stopped = requireNotNull(editor.state.value.batchResult)
            assertEquals(setOf(0), stopped.copies.keys)
            assertTrue(stopped.failures.isEmpty())
            assertEquals(240, BitmapFactory.decodeFile(gallery.output.path).width)

            editor.action(EditorAction.SaveBatch(retry = true))
            editor.awaitReady()
            val partial = requireNotNull(editor.state.value.batchResult)
            assertEquals(setOf(0, 1), partial.copies.keys)
            assertEquals(ExportIssue.FAILED, partial.failures[2])
            assertEquals(480, resolver.openInputStream(partial.copies.getValue(1))!!.use { BitmapFactory.decodeStream(it).width })
            write(third)
            editor.action(EditorAction.SaveBatch(retry = true))
            editor.awaitReady()
            val complete = requireNotNull(editor.state.value.batchResult)
            assertTrue(complete.failures.isEmpty())
            assertEquals(3, complete.copies.size)
            assertEquals(partial.copies, complete.copies.filterKeys { it < 2 })
            assertEquals(listOf(1, 0, 1, 0, 1, 0), gallery.pending)
            assertEquals(photos[1], editor.state.value.photo)
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test fun dragStartsOnStampAndTwoFingersScaleAndRotateTogether() {
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        try {
            val activity = controller.get()
            val position = mutableStateOf(StampPosition())
            val image = Bitmap.createBitmap(400, 400, Bitmap.Config.ARGB_8888)
            val text = details.stamp()
            activity.setContent {
                PhotoPreview(image, text, StampDesign(position.value), {
                    if (it is EditorAction.Design) position.value = it.value.position
                }, true)
            }
            shadowOf(Looper.getMainLooper()).idle()
            val view = activity.findViewById<View>(android.R.id.content)
            val cx = view.width / 2f
            val cy = view.height / 2f
            val half = minOf(cx, cy)
            assertTrue(half > 0f)
            val photo = RectF(cx - half, cy - half, cx + half, cy + half)
            val layout = StampLayout(text, defaultLogo, 1f, typefaces = StampTypefaces.bundled(activity.assets))
            val card = layout.bounds(photo)
            fun drag(x: Float, y: Float) {
                val time = SystemClock.uptimeMillis()
                fun send(action: Int, px: Float, py: Float, delay: Long) {
                    val event = MotionEvent.obtain(time, time + delay, action, px, py, 0)
                    view.dispatchTouchEvent(event)
                    event.recycle()
                }
                send(MotionEvent.ACTION_DOWN, x, y, 0)
                send(MotionEvent.ACTION_MOVE, cx, cy, 16)
                send(MotionEvent.ACTION_UP, cx, cy, 32)
                shadowOf(Looper.getMainLooper()).idle()
            }
            drag(cx, photo.top + 1f)
            assertEquals(StampPosition(), position.value)
            drag(card.centerX(), card.centerY())
            assertEquals(StampPosition(0.5f, 0.5f), position.value)
            val time = SystemClock.uptimeMillis() + 50
            val radius = half / 3
            fun touch(action: Int, count: Int, dx: Float, dy: Float, delay: Long) {
                val pointers = Array(count) { index ->
                    MotionEvent.PointerProperties().apply { id = index; toolType = MotionEvent.TOOL_TYPE_FINGER }
                }
                val points = Array(count) { index ->
                    MotionEvent.PointerCoords().apply {
                        x = cx + (if (index == 0) -dx else dx)
                        y = cy + (if (index == 0) -dy else dy)
                        pressure = 1f
                    }
                }
                val event = MotionEvent.obtain(time, time + delay, action, count, pointers, points,
                    0, 0, 1f, 1f, 0, 0, android.view.InputDevice.SOURCE_TOUCHSCREEN, 0)
                view.dispatchTouchEvent(event)
                event.recycle()
            }
            val second = 1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT
            touch(MotionEvent.ACTION_DOWN, 1, radius, 0f, 0)
            touch(MotionEvent.ACTION_POINTER_DOWN or second, 2, radius, 0f, 10)
            touch(MotionEvent.ACTION_MOVE, 2, 0f, radius / 2, 24)
            touch(MotionEvent.ACTION_POINTER_UP or second, 2, 0f, radius / 2, 32)
            touch(MotionEvent.ACTION_UP, 1, 0f, radius / 2, 48)
            assertEquals(0.5f, position.value.scale, 0.01f)
            assertEquals(90f, position.value.rotation, 0.1f)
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
        val thumbnail = decoder.thumbnail(source)
        assertTrue(thumbnail.height <= 192 && thumbnail.height == thumbnail.width * 2)
        val preview = decoder.preview(source)
        assertEquals(800, preview.width)
        assertEquals(1600, preview.height)
        val layout = StampLayout(details.stamp(), defaultLogo, 0.5f)
        val position = StampPosition(1f, 0f)
        layout.draw(Canvas(preview), RectF(0f, 0f, 800f, 1600f), position)

        val gallery = registerGallery()
        val exporter = PhotoExporter(resolver, decoder, defaultLogo)
        runBlocking { exporter.save(source, details.stamp(), null, StampDesign(position)) }
        assertEquals(listOf(1, 0), gallery.pending)
        assertArrayEquals(original, file.readBytes())
        assertNull(ExifInterface(gallery.output).latLong)
        val copy = BitmapFactory.decodeFile(gallery.output.path)
        assertEquals(1600, copy.width)
        assertEquals(3200, copy.height)
        assertEquals(Color.WHITE, copy.getPixel(5, 5))
        val card = layout.bounds(RectF(0f, 0f, 800f, 1600f), position)
        assertTrue(card.top < 80f && card.right > 720f)
        assertEquals(Color.WHITE, copy.getPixel(100, 3050))
        val x = card.left.toInt() + 10
        val y = card.centerY().toInt()
        assertTrue(Color.red(preview.getPixel(x, y)) < 100)
        assertTrue(Color.red(copy.getPixel(2 * x, 2 * y)) < 100)
        assertTrue(Color.red(copy.getPixel(2 * x - 40, 2 * y)) > 230)
    }

    @Test fun croppedExportUsesUprightOriginalPixelsAndLeavesTheSourceIntact() {
        val file = folder.newFile("rotated.jpg")
        val raw = Bitmap.createBitmap(2400, 1200, Bitmap.Config.ARGB_8888)
        raw.eraseColor(Color.BLUE)
        Canvas(raw).drawRect(600f, 600f, 2400f, 1200f, android.graphics.Paint().apply { color = Color.RED })
        file.outputStream().use { raw.compress(Bitmap.CompressFormat.JPEG, 95, it) }
        raw.recycle()
        ExifInterface(file).apply {
            setAttribute(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_ROTATE_90.toString())
            saveAttributes()
        }
        val original = file.readBytes()
        val source = Uri.fromFile(file)
        val decoder = PhotoDecoder(resolver)
        val crop = PhotoCrop(0f, 0.25f, 0.5f, 1f)
        val preview = decoder.preview(source)
        val selected = crop.pixels(preview.width, preview.height)
        val report = decoder.report(source, crop)
        assertEquals(300, report.width)
        assertEquals(900, report.height)
        assertTrue(Color.red(report.getPixel(10, 10)) > 240)
        report.recycle()
        val gallery = registerGallery()
        runBlocking { PhotoExporter(resolver, decoder, defaultLogo).save(source, details.stamp(), null, crop = crop) }
        val copy = BitmapFactory.decodeFile(gallery.output.path)
        assertEquals(600, copy.width)
        assertEquals(1800, copy.height)
        assertEquals(2 * selected.width(), copy.width)
        assertEquals(2 * selected.height(), copy.height)
        assertTrue(Color.red(copy.getPixel(550, 50)) > 240)
        assertTrue(Color.red(copy.getPixel(50, 50)) > 240)
        assertArrayEquals(original, file.readBytes())
    }

    @Test fun cropIsUndoableButDoesNotCarryOverToAnotherPhoto() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        try {
            val editor = ViewModelProvider(controller.get())[EditorViewModel::class.java]
            editor.select(Uri.parse("content://test/first"))
            val crop = PhotoCrop(0.1f, 0.2f, 0.9f, 1f)
            editor.action(EditorAction.Crop(crop))
            editor.action(EditorAction.Undo)
            assertEquals(PhotoCrop.Full, editor.state.value.draft.crop)
            editor.action(EditorAction.Redo)
            assertEquals(crop, editor.state.value.draft.crop)
            editor.select(Uri.parse("content://test/second"))
            assertEquals(PhotoCrop.Full, editor.state.value.draft.crop)
            assertFalse(editor.state.value.canUndo)
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test fun cropHandlesResizeAndMoveButKeepLogosSquare() {
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        // Drive this composition's frames independently of earlier Robolectric activities.
        val frames = BroadcastFrameClock()
        val scope = CoroutineScope(Dispatchers.Main.immediate + frames)
        val recomposer = Recomposer(scope.coroutineContext)
        scope.launch { recomposer.runRecomposeAndApplyChanges() }
        try {
            val activity = controller.get()
            val image = Bitmap.createBitmap(600, 600, Bitmap.Config.ARGB_8888)
            val selection = mutableStateOf(PhotoCrop.Full)
            val square = mutableStateOf(false)
            val main = shadowOf(Looper.getMainLooper())
            fun renderFrame() {
                Snapshot.sendApplyNotifications()
                main.idleFor(16, TimeUnit.MILLISECONDS)
                frames.sendFrame(SystemClock.elapsedRealtimeNanos())
                main.idle()
            }
            activity.setContent(parent = recomposer) {
                CropCanvas(image, square.value, selection.value, Modifier.fillMaxSize()) { selection.value = it }
            }
            val view = activity.findViewById<View>(android.R.id.content)
            renderFrame()
            val half = minOf(view.width, view.height) / 2f - 16f * activity.resources.displayMetrics.density
            val cx = view.width / 2f
            val cy = view.height / 2f
            fun drag(x: Float, y: Float, dx: Float, dy: Float) {
                val start = SystemClock.uptimeMillis()
                fun send(action: Int, time: Long, px: Float, py: Float) {
                    val event = MotionEvent.obtain(start, start + time, action, cx + px * half, cy + py * half, 0)
                    view.dispatchTouchEvent(event)
                    event.recycle()
                }
                send(MotionEvent.ACTION_DOWN, 0, x, y)
                send(MotionEvent.ACTION_MOVE, 20, x + dx, y + dy)
                send(MotionEvent.ACTION_UP, 40, x + dx, y + dy)
                renderFrame()
            }
            drag(-1f, -1f, 0.6f, 0.2f)
            assertEquals(0.30f, selection.value.left, 0.01f)
            assertEquals(0.10f, selection.value.top, 0.01f)
            selection.value = PhotoCrop.Full
            square.value = true
            renderFrame()
            drag(-1f, -1f, 0.6f, 0.2f)
            assertEquals(0.20f, selection.value.left, 0.01f)
            assertEquals(selection.value.left, selection.value.top, 0.01f)
            val width = 1f - selection.value.left
            assertTrue(width < 1f)
            drag(0f, 0f, -0.9f, -0.9f)
            assertEquals(0f, selection.value.left, 0.01f)
            assertEquals(width, selection.value.right, 0.01f)
        } finally {
            controller.pause().stop().destroy()
            scope.cancel()
        }
    }

    @Test fun customBadgeSurvivesRelaunchAndRotationInTheExport() {
        val logoFile = folder.newFile("logo.png")
        val logo = Bitmap.createBitmap(1200, 600, Bitmap.Config.ARGB_8888)
        logo.eraseColor(Color.MAGENTA)
        logoFile.outputStream().use { logo.compress(Bitmap.CompressFormat.PNG, 100, it) }
        val decoder = PhotoDecoder(resolver)
        val preview = decoder.preview(Uri.fromFile(logoFile))
        val sampled = PhotoCrop.square(preview.width, preview.height).logo(preview)
        assertTrue(sampled.width <= 384 && sampled.width == sampled.height)
        val style = StampStyle(StampTemplate.CARD, StampPalette.OCEAN, StampFont.SERIF, 1.1f, 0.65f, 1.5f, "Studio")
        val design = StampDesign(StampPosition(0.5f, 0.5f, 0.82f, 90f), style, sampled)
        val name = "Site / North"
        PresetStore(folder.root).save(name, design)
        assertTrue(logoFile.delete())
        val reopened = PresetStore(folder.root)
        assertEquals(listOf(name), reopened.names())
        val loaded = reopened.load(name)
        assertEquals(design.style, loaded.style)
        assertEquals(design.position, loaded.position)
        assertTrue(sampled.sameAs(loaded.logo))

        val source = folder.newFile("scene.jpg")
        val bitmap = Bitmap.createBitmap(1080, 1080, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(Color.WHITE)
        source.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 95, it) }
        val gallery = registerGallery()
        val exporter = PhotoExporter(resolver, decoder, defaultLogo)
        val text = details.copy(showCoordinates = true).stamp()
        runBlocking { exporter.save(Uri.fromFile(source), text, null, loaded) }
        val copy = BitmapFactory.decodeFile(gallery.output.path)
        val bounds = StampLayout(text, defaultLogo, 1f, style, loaded.logo)
            .bounds(RectF(0f, 0f, 1080f, 1080f), loaded.position)
        var logoPixels = 0
        for (x in 0 until copy.width step 3) for (y in 0 until copy.height step 3) {
            val pixel = copy.getPixel(x, y)
            if (Color.red(pixel) > 210 && Color.green(pixel) < 50 && Color.blue(pixel) > 210) {
                assertTrue(bounds.contains(x.toFloat(), y.toFloat()))
                assertTrue(x > bounds.centerX() && y > bounds.centerY())
                logoPixels++
            }
        }
        assertTrue(logoPixels > 20)
        reopened.save(name, StampDesign())
        assertNull(reopened.load(name).logo)
        reopened.delete(name)
        assertTrue(reopened.names().isEmpty())
    }

    @Test fun importedFontSurvivesPresetReloadWithoutTheOriginalUri() {
        val bytes = requireNotNull(javaClass.getResourceAsStream("/fonts/Arvo-Regular.ttf")).use { it.readBytes() }
        val font = ImportedFont.read(bytes.inputStream(), folder.root)
        val store = PresetStore(folder.root)
        store.save("Letterhead", StampDesign(customFont = font))
        val loaded = requireNotNull(store.load("Letterhead").customFont)
        assertArrayEquals(bytes, loaded.bytes)
        assertThrows(IllegalArgumentException::class.java) {
            ImportedFont.read("not a font".byteInputStream(), folder.root)
        }
    }

    @Test fun rotatedStampsFitAndEmptyCornersDoNotGrabTouches() {
        for (template in StampTemplate.entries) for (aspect in listOf(0.5f, 1f, 2f, 6f)) {
            val layout = StampLayout(details.copy(showCoordinates = true).stamp(), defaultLogo, aspect,
                StampStyle(template = template, textScale = 1.4f))
            val photo = RectF(32f, 44f, 32f + 900f * aspect, 944f)
            for (angle in listOf(-135f, -90f, 0f, 20f, 45f, 180f)) {
                val placed = layout.placement(photo, StampPosition(1f, 0f, 1.6f, angle))
                assertTrue(photo.contains(placed.bounds))
                assertTrue(placed.contains(placed.bounds.centerX(), placed.bounds.centerY(), 0f))
                if (angle == 45f) assertFalse(placed.contains(placed.bounds.left, placed.bounds.top, 0f))
            }
        }
    }

    @Test fun everyTemplateHasItsOwnLookAndTheNewOnesDrawWhatTheyPromise() {
        val photo = RectF(0f, 0f, 1080f, 1080f)
        val stamp = details.copy(showCoordinates = true, title = "Nainital", note = "Mall Road").stamp()
        fun layout(template: StampTemplate, badge: Boolean) =
            StampLayout(stamp, defaultLogo, 1f, StampStyle(template = template, showBadge = badge))
        fun render(template: StampTemplate, badge: Boolean = false): Bitmap {
            val output = Bitmap.createBitmap(1080, 1080, Bitmap.Config.ARGB_8888)
            layout(template, badge).draw(Canvas(output), photo)
            return output
        }
        fun count(bitmap: Bitmap, color: Int) = (0 until bitmap.height).sumOf { y ->
            (0 until bitmap.width).count { x -> bitmap.getPixel(x, y) == color }
        }
        val accent = StampPalette.INK.accent
        val renders = StampTemplate.entries.associateWith { render(it, badge = true) }
        for ((a, b) in StampTemplate.entries.flatMap { a -> StampTemplate.entries.filter { it > a }.map { a to it } }) {
            assertFalse("$a looks like $b", renders.getValue(a).sameAs(renders.getValue(b)))
        }
        // Accent colour appears only where a look asks for it (the badge is hidden here).
        assertEquals(0, count(render(StampTemplate.CARD), accent))
        assertTrue(count(render(StampTemplate.BAR), accent) > 200)
        assertTrue(count(render(StampTemplate.FRAME), accent) > 1000)
        // Text-only has no panel; square looks have sharp corners and the pill is rounded.
        fun alphaAt(template: StampTemplate, x: (RectF) -> Float, y: (RectF) -> Float): Int {
            val bounds = layout(template, false).bounds(photo)
            return Color.alpha(render(template).getPixel(x(bounds).toInt(), y(bounds).toInt()))
        }
        assertTrue(alphaAt(StampTemplate.CARD, { it.right - 8f }, { it.centerY() }) > 0)
        assertEquals(0, alphaAt(StampTemplate.TEXT, { it.right - 8f }, { it.centerY() }))
        assertTrue(alphaAt(StampTemplate.SIMPLE, { it.left + 2f }, { it.top + 2f }) > 0)
        assertEquals(0, alphaAt(StampTemplate.ROUND, { it.left + 2f }, { it.top + 2f }))
        val card = layout(StampTemplate.CARD, false).bounds(photo)
        assertTrue(layout(StampTemplate.BANNER, false).bounds(photo).width() > card.width())
        assertTrue(layout(StampTemplate.ROUND, false).bounds(photo).width() < card.width())
    }

    @Test fun everyPaletteKeepsItsTextAndAccentReadableOnItsBackground() {
        fun luminance(color: Int): Double {
            fun channel(value: Int): Double {
                val c = value / 255.0
                return if (c <= 0.03928) c / 12.92 else Math.pow((c + 0.055) / 1.055, 2.4)
            }
            return 0.2126 * channel(Color.red(color)) + 0.7152 * channel(Color.green(color)) + 0.0722 * channel(Color.blue(color))
        }
        fun contrast(a: Int, b: Int) = (maxOf(luminance(a), luminance(b)) + 0.05) / (minOf(luminance(a), luminance(b)) + 0.05)
        for (palette in StampPalette.entries) {
            assertTrue("$palette text", contrast(palette.text, palette.background) >= 7.0)
            assertTrue("$palette accent", contrast(palette.accent, palette.background) >= 4.5)
        }
    }

    @Test fun newLinesInTheNoteArePrintedAsTypedAndMakeTheStampTaller() {
        val visible = details.copy(showCoordinates = false, title = "Nainital")
        val photo = RectF(0f, 0f, 1080f, 1920f)
        fun height(note: String) = StampLayout(visible.copy(note = note).stamp(), defaultLogo, 1080f / 1920,
            StampStyle(showBadge = false)).bounds(photo).height()
        val lines = "Mall Road\nNainital\nUttarakhand"
        assertTrue(height(lines) > height("Mall Road"))
        assertEquals(height(lines), height(lines.replace("\n", "\r\n")), 0.01f)
    }

    @Test fun bundledFontsAreAllDistinctAndNeverFallBackToThePhonesFonts() {
        val bundled = StampTypefaces.bundled(RuntimeEnvironment.getApplication().assets)
        fun width(faces: StampTypefaces, font: StampFont) = Paint().apply {
            typeface = faces.face(font, false)
            textSize = 100f
        }.measureText("Nainital 29.39, 79.45 Wmi")
        assertEquals(StampFont.entries.size, StampFont.entries.map { width(bundled, it) }.toSet().size)
        // A fallback to the phone's own fonts would measure like the Platform faces.
        StampFont.entries.forEach {
            assertNotEquals(width(StampTypefaces.Platform, it), width(bundled, it), 0.01f)
            // Display and Hand come in a single weight, so bold is the same face.
            if (it.boldFile) assertNotEquals(bundled.face(it, false), bundled.face(it, true))
            else assertEquals(bundled.face(it, false), bundled.face(it, true))
        }
    }

    @Test fun mapGrowsWithWrappedDetailsAndFillsThePanelWithoutStretching() {
        val visible = details.copy(showCoordinates = true, title = "Nainital")
        val map = Bitmap.createBitmap(384, 384, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.CYAN) }
        val media = LocationMedia(requireNotNull(visible.point), map)
        val photo = RectF(0f, 0f, 1080f, 1920f)
        fun render(note: String): Float {
            val layout = StampLayout(visible.copy(note = note).stamp(media), defaultLogo, 1080f / 1920,
                StampStyle(showBadge = false))
            val bounds = layout.bounds(photo)
            val output = Bitmap.createBitmap(1080, 1920, Bitmap.Config.ARGB_8888)
            layout.draw(Canvas(output), photo)
            val x = bounds.left.toInt() + 3
            val top = bounds.top.toInt() + 3
            val bottom = bounds.bottom.toInt() - 3
            for (y in listOf(top, bottom)) {
                assertEquals(Color.CYAN, output.getPixel(x, y))
                assertTrue(Color.alpha(output.getPixel(bounds.centerX().toInt(), y)) > 0)
            }
            val side = (0 until output.width).count { output.getPixel(it, bounds.centerY().toInt()) == Color.CYAN }
            assertEquals(bounds.height(), side.toFloat(), 2f)
            return bounds.height()
        }
        val short = render("Mall Road")
        assertTrue(render("A long address near the lake, ".repeat(4)) > short)
    }

    @Test fun mapAndQrSplitTheFullHeightEvenWithWrappedDetails() {
        val visible = details.copy(showCoordinates = true)
        val point = requireNotNull(visible.point)
        val map = Bitmap.createBitmap(384, 384, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.CYAN) }
        val media = LocationMedia(point, map, point.qrCode())
        val photo = RectF(0f, 0f, 1080f, 1920f)
        for (note in listOf("Mall Road", visible.note)) {
            val layout = StampLayout(visible.copy(note = note).stamp(media), defaultLogo, 1080f / 1920,
                StampStyle(showBadge = false))
            val output = Bitmap.createBitmap(1080, 1920, Bitmap.Config.ARGB_8888)
            layout.draw(Canvas(output), photo)
            val bounds = layout.bounds(photo)
            val x = bounds.left.toInt() + 3
            val column = (0 until output.height).map { output.getPixel(x, it) }
            val mapRows = column.indices.filter { column[it] == Color.CYAN }
            val qrRows = column.indices.filter { column[it] == Color.WHITE }
            assertEquals(bounds.top, mapRows.first().toFloat(), 1f)
            assertEquals(bounds.bottom, qrRows.last() + 1f, 1f)
            assertTrue(mapRows.last() < qrRows.first())
            assertEquals(mapRows.size.toFloat(), qrRows.size.toFloat(), 1f)
        }
    }

    @Test fun hidingBadgeReclaimsSpaceAndKeepsCustomIconInPreset() {
        val icon = Bitmap.createBitmap(48, 48, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.MAGENTA) }
        val store = PresetStore(folder.root)
        store.save("Hidden", StampDesign(style = StampStyle(showBadge = false), logo = icon))
        val loaded = store.load("Hidden")
        assertFalse(loaded.style.showBadge)
        assertTrue(icon.sameAs(loaded.logo))
        val photo = RectF(0f, 0f, 1080f, 1920f)
        val text = details.stamp()
        val hidden = StampLayout(text, defaultLogo, 1080f / 1920, loaded.style, loaded.logo)
        val shown = StampLayout(text, defaultLogo, 1080f / 1920, loaded.style.copy(showBadge = true), loaded.logo)
        val top = shown.bounds(photo).top
        val body = hidden.bounds(photo).top
        assertTrue(body > top)
        val output = Bitmap.createBitmap(1080, 1920, Bitmap.Config.ARGB_8888)
        val x = shown.bounds(photo).right.toInt() - ((body - top) / 2).toInt()
        val y = ((body + top) / 2).toInt()
        hidden.draw(Canvas(output), photo)
        assertEquals(Color.TRANSPARENT, output.getPixel(x, y))
        shown.draw(Canvas(output), photo)
        assertEquals(Color.MAGENTA, output.getPixel(x, y))
        assertEquals(Color.TRANSPARENT, output.getPixel(x - 100, y))
    }

    @Test fun qrInExportedJpegScansToSelectedPointWithMapShown() {
        val visible = details.copy(showCoordinates = true, note = "Mall Road", longitude = "-79.45")
        val point = requireNotNull(visible.point)
        val map = Bitmap.createBitmap(384, 384, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.CYAN) }
        val text = visible.stamp(LocationMedia(point, map, point.qrCode()))
        val source = folder.newFile("scene.jpg")
        val bitmap = Bitmap.createBitmap(1440, 1920, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(Color.WHITE)
        source.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 95, it) }
        val gallery = registerGallery()
        val exporter = PhotoExporter(resolver, PhotoDecoder(resolver), defaultLogo)
        runBlocking { exporter.save(Uri.fromFile(source), text, null) }
        val result = BitmapFactory.decodeFile(gallery.output.path)
        val pixels = result.pixels()
        assertEquals("https://www.google.com/maps/search/?api=1&query=29.39%2C-79.45", readQr(result, pixels))
        assertTrue(pixels.count { Color.green(it) > 240 && Color.blue(it) > 240 && Color.red(it) < 20 } > 5000)
    }

    private fun Bitmap.pixels() = IntArray(width * height).also {
        getPixels(it, 0, width, 0, 0, width, height)
    }

    private fun readQr(result: Bitmap, pixels: IntArray): String {
        val scan = BinaryBitmap(HybridBinarizer(RGBLuminanceSource(result.width, result.height, pixels)))
        return QRCodeReader().decode(scan).text
    }

    @Test fun failedWriteRemovesPendingEntry() {
        val gallery = registerGallery()
        val source = folder.newFile("input.jpg")
        source.outputStream().use {
            Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.JPEG, 95, it)
        }
        gallery.rejectWrite = true
        val exporter = PhotoExporter(resolver, PhotoDecoder(resolver), defaultLogo)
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
            val layout = StampLayout(details.stamp(), defaultLogo, aspect)
            for (x in listOf(0f, 0.5f, 0.73f, 1f)) for (y in listOf(0f, 0.5f, 0.23f, 1f)) {
                val position = StampPosition(x, y)
                val card = layout.bounds(photo, position)
                assertTrue(photo.contains(card))
                assertTrue(card.height() > 0 && card.height() < photo.height() * 0.6f)
                val output = layout.bounds(RectF(0f, 0f, photo.width() * 3, photo.height() * 3), position)
                assertEquals((card.left - photo.left) * 3, output.left, 0.01f)
                assertEquals((card.top - photo.top) * 3, output.top, 0.01f)
                if (x == 0.5f) assertEquals(photo.centerX(), card.centerX(), 0.01f)
                if (y == 0.5f) assertEquals(photo.centerY(), card.centerY(), 0.01f)
            }
        }
    }

    private class Gallery(val output: File) : ContentProvider() {
        private var nextId = 0
        val pending = mutableListOf<Int>()
        var deleted = false
        var rejectWrite = false
        override fun onCreate() = true
        override fun insert(uri: Uri, values: ContentValues?): Uri {
            pending.add(values!!.getAsInteger(MediaStore.Images.Media.IS_PENDING))
            return Uri.withAppendedPath(uri, (++nextId).toString())
        }
        override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
            if (rejectWrite) throw FileNotFoundException("Simulated unavailable storage")
            val target = if (uri.lastPathSegment == "1") output else File(output.parentFile, "copy-${uri.lastPathSegment}.jpg")
            return ParcelFileDescriptor.open(target, ParcelFileDescriptor.MODE_READ_WRITE or ParcelFileDescriptor.MODE_CREATE)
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
