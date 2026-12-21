package app.geostamp.ui

import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.geostamp.R
import app.geostamp.editor.EditorAction
import app.geostamp.editor.EditorState

@Composable
internal fun BatchBar(state: EditorState, onAction: (EditorAction) -> Unit, thumbnail: @Composable (Uri) -> Preview) {
    val focus = LocalFocusManager.current
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(12.dp)
    val photos = state.batch
    val current = photos.indexOf(state.photo)
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.batch_count, current + 1, photos.size),
            style = MaterialTheme.typography.labelLarge, color = colors.primary)
        PhotoStrip(photos, current, thumbnail, Modifier.weight(1f), state.canSwitchPhoto) { index ->
            onAction(EditorAction.ShowPhoto(photos[index]))
        }
        Row(
            Modifier.heightIn(min = 52.dp).clip(shape)
                .background(if (state.applyToAll) colors.primaryContainer else colors.surfaceVariant)
                .toggleable(state.applyToAll, enabled = !state.busy, role = Role.Checkbox) {
                    focus.clearFocus()
                    onAction(EditorAction.ApplyToAll(it))
                }.padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Checkbox(checked = state.applyToAll, onCheckedChange = null, enabled = !state.busy)
            Column {
                Text(stringResource(R.string.apply_to_all), style = MaterialTheme.typography.labelLarge)
                val source = photos.indexOf(state.batchSource ?: state.photo) + 1
                Text(stringResource(R.string.from_photo, source), style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
internal fun PhotoStrip(
    photos: List<Uri>,
    current: Int,
    thumbnail: @Composable (Uri) -> Preview,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onSelect: (Int) -> Unit,
) {
    val focus = LocalFocusManager.current
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(12.dp)
    key(photos) {
        val scroll = rememberLazyListState(initialFirstVisibleItemIndex = current)
        LaunchedEffect(current) {
            if (scroll.layoutInfo.visibleItemsInfo.none { it.index == current }) scroll.scrollToItem(current)
        }
        LazyRow(
            modifier = modifier.selectableGroup(), state = scroll, horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            itemsIndexed(photos, key = { _, uri -> uri }) { index, uri ->
                val selected = current == index
                val label = stringResource(R.string.batch_photo, index + 1, photos.size)
                Box(
                    Modifier.size(52.dp).clip(shape).background(colors.surfaceVariant)
                        .border(if (selected) 3.dp else 1.dp, if (selected) colors.primary else colors.outline, shape)
                        .semantics { contentDescription = label }
                        .selectable(selected, enabled = enabled, role = Role.RadioButton) {
                            focus.clearFocus()
                            onSelect(index)
                        }.padding(if (selected) 5.dp else 1.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    when (val image = thumbnail(uri)) {
                        is Preview.Ready -> Image(image.image.asImageBitmap(), null,
                            Modifier.fillMaxSize().clip(RoundedCornerShape(8.dp)), contentScale = ContentScale.Crop)
                        Preview.Loading -> CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                        Preview.Error -> Text((index + 1).toString(), color = colors.error)
                    }
                }
            }
        }
    }
}
