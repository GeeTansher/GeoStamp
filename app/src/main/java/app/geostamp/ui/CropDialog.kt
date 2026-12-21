package app.geostamp.ui

import android.graphics.Bitmap
import android.graphics.RectF
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview as ComposePreview
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.graphics.drawable.toBitmap
import app.geostamp.R
import app.geostamp.photo.PhotoCrop
import kotlin.math.roundToInt

private val cropSaver = listSaver<PhotoCrop, Float>(
    save = { listOf(it.left, it.top, it.right, it.bottom) },
    restore = { PhotoCrop(it[0], it[1], it[2], it[3]) },
)

@Composable
internal fun CropDialog(
    image: Bitmap,
    square: Boolean = false,
    initial: PhotoCrop = PhotoCrop.Full,
    onCancel: () -> Unit,
    onApply: (PhotoCrop) -> Unit,
) {
    Dialog(onDismissRequest = onCancel, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        CropEditor(image, square, initial, onCancel, onApply)
    }
}

@Composable
private fun CropEditor(
    image: Bitmap, square: Boolean, initial: PhotoCrop, onCancel: () -> Unit, onApply: (PhotoCrop) -> Unit,
) {
    val reset = if (square) PhotoCrop.square(image.width, image.height) else PhotoCrop.Full
    var crop by rememberSaveable(stateSaver = cropSaver) { mutableStateOf(if (square) reset else initial) }
    Surface(Modifier.fillMaxSize()) {
        Column(
            Modifier.safeDrawingPadding().padding(vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(stringResource(if (square) R.string.crop_logo else R.string.crop_photo),
                style = MaterialTheme.typography.titleLarge)
            Text(stringResource(R.string.crop_hint), Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                style = MaterialTheme.typography.bodySmall)
            CropCanvas(image, square, crop, Modifier.fillMaxWidth().weight(1f)) { crop = it }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = onCancel) { Text(stringResource(R.string.cancel)) }
                TextButton(onClick = { crop = reset }) { Text(stringResource(R.string.reset)) }
                Button(onClick = { onApply(crop) }) { Text(stringResource(R.string.apply_crop)) }
            }
        }
    }
}

@Composable
internal fun CropCanvas(
    image: Bitmap, square: Boolean, crop: PhotoCrop, modifier: Modifier, onChange: (PhotoCrop) -> Unit,
) {
    val bitmap = remember(image) { image.asImageBitmap() }
    val pixels = remember(image) { PhotoCrop.Full.pixels(image.width, image.height) }
    val selection by rememberUpdatedState(crop)
    val update by rememberUpdatedState(onChange)
    Canvas(modifier.padding(16.dp).pointerInput(image, square) {
        awaitEachGesture {
            val down = awaitFirstDown()
            val photo = pixels.fittedTo(size.width.toFloat(), size.height.toFloat())
            val start = selection.onPhoto(photo)
            val touch = down.position
            val corner = start.corners().minBy { (it - touch).getDistance() }
                .takeIf { (it - touch).getDistance() <= minOf(28.dp.toPx(), start.shortSide() * 0.40f) }
            if (corner == null && !start.contains(touch.x, touch.y)) return@awaitEachGesture
            down.consume()
            drag(down.id) { event ->
                val delta = event.position - touch
                val next = if (corner == null) {
                    RectF(start).apply {
                        offset(delta.x.coerceIn(photo.left - left, photo.right - right),
                            delta.y.coerceIn(photo.top - top, photo.bottom - bottom))
                    }
                } else {
                    start.resized(corner, delta, photo, square, 48.dp.toPx())
                }
                update(next.relativeTo(photo))
                event.consume()
            }
        }
    }) {
        val photo = pixels.fittedTo(size.width, size.height)
        drawImage(bitmap, dstOffset = IntOffset(photo.left.roundToInt(), photo.top.roundToInt()),
            dstSize = IntSize(photo.width().roundToInt().coerceAtLeast(1), photo.height().roundToInt().coerceAtLeast(1)))
        val box = crop.onPhoto(photo)
        val shade = Color.Black.copy(alpha = 0.6f)
        drawRect(shade, Offset(photo.left, photo.top), Size(photo.width(), box.top - photo.top))
        drawRect(shade, Offset(photo.left, box.bottom), Size(photo.width(), photo.bottom - box.bottom))
        drawRect(shade, Offset(photo.left, box.top), Size(box.left - photo.left, box.height()))
        drawRect(shade, Offset(box.right, box.top), Size(photo.right - box.right, box.height()))
        val grid = Color.White.copy(alpha = 0.65f)
        for (i in 1..2) {
            val x = box.left + box.width() * i / 3f
            val y = box.top + box.height() * i / 3f
            drawLine(grid, Offset(x, box.top), Offset(x, box.bottom), 1.dp.toPx())
            drawLine(grid, Offset(box.left, y), Offset(box.right, y), 1.dp.toPx())
        }
        drawRect(Color.White, Offset(box.left, box.top), Size(box.width(), box.height()), style = Stroke(2.dp.toPx()))
        for (corner in box.corners()) {
            drawCircle(Color.White, 9.dp.toPx(), corner)
            drawCircle(Color(0xFF114940), 6.dp.toPx(), corner)
        }
    }
}

private fun RectF.shortSide() = minOf(width(), height())

private fun RectF.corners() = listOf(Offset(left, top), Offset(right, top), Offset(left, bottom), Offset(right, bottom))

private fun PhotoCrop.onPhoto(photo: RectF) = RectF(
    photo.left + left * photo.width(), photo.top + top * photo.height(),
    minOf(photo.right, photo.left + right * photo.width()), minOf(photo.bottom, photo.top + bottom * photo.height()),
)

private fun RectF.relativeTo(photo: RectF) = PhotoCrop(
    ((left - photo.left) / photo.width()).coerceAtLeast(0f),
    ((top - photo.top) / photo.height()).coerceAtLeast(0f),
    ((right - photo.left) / photo.width()).coerceAtMost(1f),
    ((bottom - photo.top) / photo.height()).coerceAtMost(1f),
)

private fun RectF.resized(corner: Offset, delta: Offset, photo: RectF, square: Boolean, minimum: Float): RectF {
    val sx = if (corner.x == left) -1f else 1f
    val sy = if (corner.y == top) -1f else 1f
    val x = if (sx < 0) right else left
    val y = if (sy < 0) bottom else top
    val maxWidth = if (sx < 0) x - photo.left else photo.right - x
    val maxHeight = if (sy < 0) y - photo.top else photo.bottom - y
    val min = minOf(minimum, photo.shortSide() / 2, shortSide())
    val w = width() + sx * delta.x
    val h = height() + sy * delta.y
    val side = ((w + h) / 2).coerceIn(min, minOf(maxWidth, maxHeight))
    val dx = if (square) side else w.coerceIn(min, maxWidth)
    val dy = if (square) side else h.coerceIn(min, maxHeight)
    return RectF(x, y, x + sx * dx, y + sy * dy).apply { sort() }
}

@ComposePreview(widthDp = 360, heightDp = 720)
@Composable
private fun LogoCropPreview() {
    val resources = LocalResources.current
    val image = remember(resources) { resources.getDrawable(R.drawable.sample_hills, null).toBitmap(720, 960) }
    GeoStampTheme { CropEditor(image, true, PhotoCrop.Full, {}, {}) }
}
