package app.geostamp.ui

import android.graphics.Bitmap
import android.graphics.Paint
import android.graphics.RectF
import android.net.Uri
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import app.geostamp.R
import app.geostamp.editor.StampText
import app.geostamp.photo.PhotoDecoder
import app.geostamp.stamp.StampLayout
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

sealed interface Preview {
    data object Loading : Preview
    data object Error : Preview
    class Ready(val image: Bitmap) : Preview
}

@Composable
fun loadPreview(uri: Uri, decoder: PhotoDecoder): Preview {
    val preview by produceState<Preview>(Preview.Loading, uri) {
        value = try {
            withContext(Dispatchers.IO) { Preview.Ready(decoder.preview(uri)) }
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
fun PhotoPreview(image: Bitmap, text: StampText) {
    val source = stringResource(R.string.source_label)
    val description = stringResource(R.string.photo_preview_description)
    val layout = remember(image, source, text) {
        StampLayout(text, source, image.width.toFloat() / image.height)
    }
    val paint = remember { Paint(Paint.FILTER_BITMAP_FLAG) }
    Canvas(Modifier.fillMaxSize().semantics { contentDescription = description }) {
        val scale = minOf(size.width / image.width, size.height / image.height)
        val width = scale * image.width
        val height = scale * image.height
        val left = (size.width - width) / 2
        val top = (size.height - height) / 2
        val photo = RectF(left, top, left + width, top + height)
        drawIntoCanvas {
            it.nativeCanvas.drawBitmap(image, null, photo, paint)
            layout.draw(it.nativeCanvas, photo)
        }
    }
}
