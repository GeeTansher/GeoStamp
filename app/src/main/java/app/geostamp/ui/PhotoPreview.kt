package app.geostamp.ui

import android.graphics.Bitmap
import android.graphics.Paint
import android.graphics.RectF
import android.net.Uri
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateRotation
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.geostamp.R
import app.geostamp.editor.EditorAction
import app.geostamp.editor.StampText
import app.geostamp.photo.PhotoCrop
import app.geostamp.photo.PhotoDecoder
import app.geostamp.stamp.StampDesign
import app.geostamp.stamp.StampLayout
import app.geostamp.stamp.StampTypefaces
import app.geostamp.stamp.geoStampLogo
import kotlin.math.abs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

sealed interface Preview {
    data object Loading : Preview
    data object Error : Preview
    class Ready(val image: Bitmap) : Preview
}

@Composable
fun loadPreview(uri: Uri, decoder: PhotoDecoder, thumbnail: Boolean = false): Preview {
    val preview by produceState<Preview>(Preview.Loading, uri, thumbnail) {
        value = try {
            withContext(Dispatchers.IO) {
                Preview.Ready(if (thumbnail) decoder.thumbnail(uri) else decoder.preview(uri))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            Preview.Error
        } catch (_: OutOfMemoryError) {
            Preview.Error
        }
    }
    return preview
}

@Composable
fun PhotoPreview(
    image: Bitmap,
    text: StampText,
    design: StampDesign,
    onAction: (EditorAction) -> Unit,
    enabled: Boolean,
    crop: PhotoCrop = PhotoCrop.Full,
) {
    val resources = LocalResources.current
    val defaultLogo = remember(resources) { resources.geoStampLogo() }
    val typefaces = remember(resources) { StampTypefaces.bundled(resources.assets) }
    val description = stringResource(R.string.photo_preview_description)
    val source = remember(image, crop) { crop.pixels(image.width, image.height) }
    val layout = remember(source, defaultLogo, text, design.style, design.logo, design.customFont, typefaces) {
        StampLayout(
            text, defaultLogo, source.width().toFloat() / source.height(), design.style, design.logo, design.customFont, typefaces,
        )
    }
    val paint = remember { Paint(Paint.FILTER_BITMAP_FLAG) }
    val position = design.position
    val currentDesign by rememberUpdatedState(design)
    val dispatch by rememberUpdatedState(onAction)
    var dragging by remember(layout) { mutableStateOf(false) }
    val gestures = Modifier.pointerInput(layout, enabled) {
        if (!enabled) return@pointerInput
        val snap = 8.dp.toPx()
        val target = 48.dp.toPx()
        awaitEachGesture {
            val down = awaitFirstDown()
            val photo = source.fittedTo(size.width.toFloat(), size.height.toFloat())
            if (!photo.contains(down.position.x, down.position.y)) return@awaitEachGesture
            val original = currentDesign
            val start = original.position
            val hit = layout.placement(photo, start).contains(down.position.x, down.position.y, target)
            var pan = Offset.Zero
            var zoom = 1f
            var rotation = 0f
            var multi = false
            try {
                do {
                    val event = awaitPointerEvent()
                    if (event.changes.any { it.isConsumed }) break
                    val fingers = event.changes.count { it.pressed }
                    if (fingers == 0 || (multi && fingers < 2)) break
                    if (fingers >= 2) multi = true
                    if (!hit && !multi) continue
                    pan += event.calculatePan()
                    zoom = (zoom * event.calculateZoom()).coerceIn(0.1f, 5f)
                    rotation += event.calculateRotation()
                    if (dragging || pan.getDistance() >= viewConfiguration.touchSlop ||
                        abs(zoom - 1f) > 0.025f || abs(rotation) > 2f
                    ) {
                        dragging = true
                        val transformed = start.transformed(zoom, rotation)
                        val area = layout.placement(photo, transformed)
                        val moved = transformed.dragged(pan.x, pan.y, area.travelX, area.travelY, snap)
                        dispatch(EditorAction.Design(original.copy(position = moved), continuous = true))
                        event.changes.forEach { it.consume() }
                    }
                } while (true)
            } finally {
                if (dragging) dispatch(EditorAction.Finish)
                dragging = false
            }
        }
    }
    Canvas(Modifier.fillMaxSize().semantics { contentDescription = description }.then(gestures)) {
        val photo = source.fittedTo(size.width, size.height)
        drawIntoCanvas {
            it.nativeCanvas.drawBitmap(image, source, photo, paint)
            layout.draw(it.nativeCanvas, photo, position)
        }
        if (dragging) {
            val card = layout.bounds(photo, position)
            val accent = Color(0xFFE1FFAB)
            val stroke = 1.5.dp.toPx()
            if (position.x == 0.5f) {
                drawLine(accent, Offset(photo.centerX(), photo.top), Offset(photo.centerX(), photo.bottom), stroke)
            }
            if (position.y == 0.5f) {
                drawLine(accent, Offset(photo.left, photo.centerY()), Offset(photo.right, photo.centerY()), stroke)
            }
            drawRect(accent, Offset(card.left, card.top), Size(card.width(), card.height()), style = Stroke(stroke))
        }
    }
}

internal fun android.graphics.Rect.fittedTo(viewWidth: Float, viewHeight: Float): RectF {
    val scale = minOf(viewWidth / width(), viewHeight / height())
    val left = (viewWidth - scale * width()) / 2
    val top = (viewHeight - scale * height()) / 2
    return RectF(left, top, viewWidth - left, viewHeight - top)
}
