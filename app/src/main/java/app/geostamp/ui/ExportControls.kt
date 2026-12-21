package app.geostamp.ui

import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.OpenDocumentTree
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import app.geostamp.R
import app.geostamp.editor.*

@Composable
internal fun ExportButton(
    state: EditorState,
    canSavePhoto: Boolean,
    onSave: () -> Unit,
    onAction: (EditorAction) -> Unit,
    thumbnail: @Composable (Uri) -> Preview,
) {
    val count = state.batch.size
    var menu by rememberSaveable { mutableStateOf(false) }
    val focus = LocalFocusManager.current
    Button(
        onClick = {
            focus.clearFocus()
            if (count == 0) onSave() else menu = true
        },
        contentPadding = PaddingValues(horizontal = 14.dp),
        enabled = !state.busy && !state.loadingMap && (count > 0 || canSavePhoto),
    ) {
        Text(stringResource(when {
            state.saving -> R.string.saving
            count > 0 -> R.string.export
            else -> R.string.save_copy
        }))
    }
    if (count == 0) return
    val result = state.batchResult
    var report by rememberSaveable { mutableStateOf<ReportMode?>(null) }
    var results by rememberSaveable(result) { mutableStateOf(result != null) }
    var retrying by rememberSaveable { mutableStateOf(false) }
    val folder = if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
        rememberLauncherForActivityResult(OpenDocumentTree()) { uri ->
            if (uri != null) onAction(EditorAction.SaveBatch(uri, retrying))
        }
    } else null
    fun saveBatch(retry: Boolean) {
        if (folder == null) onAction(EditorAction.SaveBatch(retry = retry))
        else {
            retrying = retry
            folder.launch(null)
        }
    }
    if (menu) {
        AlertDialog(
            onDismissRequest = { menu = false },
            title = { Text(stringResource(R.string.export)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    val source = state.batchSource
                    Text(if (source == null) stringResource(R.string.export_individual)
                        else stringResource(R.string.export_shared, state.batch.indexOf(source) + 1))
                    Button(onClick = { menu = false; saveBatch(false) }, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.save_all, count))
                    }
                    FilledTonalButton(
                        onClick = { menu = false; onSave() }, enabled = canSavePhoto, modifier = Modifier.fillMaxWidth(),
                    ) { Text(stringResource(R.string.save_this, state.batch.indexOf(state.photo) + 1)) }
                    OutlinedButton(onClick = { menu = false; report = ReportMode.ALL }, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.all_photos_pdf))
                    }
                    OutlinedButton(onClick = { menu = false; report = ReportMode.COMPARISON }, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.report_option))
                    }
                    if (result != null) {
                        TextButton(onClick = { menu = false; results = true }, modifier = Modifier.fillMaxWidth()) {
                            Text(stringResource(R.string.last_export, result.copies.size, count))
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { menu = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
    ReportDialog(report, state.batch, thumbnail, onDismiss = { report = null }) { spec, document ->
        report = null
        onAction(EditorAction.SaveReport(spec, document))
    }
    state.progress?.let { progress ->
        AlertDialog(
            onDismissRequest = {},
            title = { Text(stringResource(if (progress.stopping) R.string.finishing_photo else R.string.saving)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(stringResource(R.string.export_progress, progress.index + 1, progress.completed, count))
                    LinearProgressIndicator(progress = { progress.completed.toFloat() / count }, modifier = Modifier.fillMaxWidth())
                }
            },
            confirmButton = {
                TextButton(enabled = !progress.stopping && progress.completed + 1 < count,
                    onClick = { onAction(EditorAction.StopBatch) }) {
                    Text(stringResource(R.string.stop_batch))
                }
            },
        )
    }
    if (results && result != null) {
        BatchResults(state.batch, result, thumbnail, onRetry = { saveBatch(true) }, onEdit = {
            results = false
            onAction(EditorAction.ShowPhoto(it))
        }, onClose = { results = false })
    }
}

@Composable
private fun BatchResults(
    photos: List<Uri>,
    result: BatchResult,
    thumbnail: @Composable (Uri) -> Preview,
    onRetry: () -> Unit,
    onEdit: (Uri) -> Unit,
    onClose: () -> Unit,
) {
    val remaining = photos.size - result.copies.size
    val context = LocalContext.current
    val savedIndices = remember(result) { result.copies.keys.toSet() }
    var selected by rememberSaveable(result) { mutableStateOf(savedIndices) }
    Dialog(onDismissRequest = onClose) {
        Surface(shape = RoundedCornerShape(24.dp)) {
            Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.export_count, result.copies.size, photos.size),
                        Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                    if (savedIndices.isNotEmpty()) {
                        val all = selected == savedIndices
                        TextButton(onClick = { selected = if (all) emptySet() else savedIndices }) {
                            Text(stringResource(if (all) R.string.clear_all else R.string.select_all))
                        }
                    }
                }
                LazyColumn(Modifier.weight(1f, fill = false)) {
                    items(photos.size) { index ->
                        val saved = result.copies[index]
                        val checked = index in selected
                        val row = if (saved == null) Modifier else Modifier.toggleable(checked, role = Role.Checkbox) {
                            selected = if (it) selected + index else selected - index
                        }
                        Row(row.fillMaxWidth().padding(vertical = 6.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            val image = thumbnail(saved ?: photos[index])
                            Box(Modifier.size(48.dp).clip(RoundedCornerShape(10.dp))) {
                                if (image is Preview.Ready) Image(image.image.asImageBitmap(), null,
                                    Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                            }
                            Column(Modifier.weight(1f)) {
                                Text(stringResource(R.string.photo_number, index + 1), style = MaterialTheme.typography.titleSmall)
                                val label = when (result.failures[index]) {
                                    ExportIssue.DETAILS -> R.string.export_invalid
                                    ExportIssue.TOO_LARGE -> R.string.export_large
                                    ExportIssue.FAILED -> R.string.export_failed
                                    null -> if (saved != null) R.string.export_saved else R.string.export_pending
                                }
                                Text(stringResource(label), style = MaterialTheme.typography.bodySmall,
                                    color = if (index in result.failures) MaterialTheme.colorScheme.error
                                    else MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            if (saved == null) {
                                TextButton(onClick = { onEdit(photos[index]) }) { Text(stringResource(R.string.edit)) }
                            } else {
                                Checkbox(checked, onCheckedChange = null, modifier = Modifier.padding(horizontal = 12.dp))
                            }
                        }
                    }
                }
                if (remaining > 0) {
                    OutlinedButton(onClick = onRetry, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.retry_unsaved, remaining))
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    TextButton(onClick = onClose) { Text(stringResource(R.string.done)) }
                    if (savedIndices.isNotEmpty()) {
                        Button(enabled = selected.isNotEmpty(), onClick = { context.shareCopies(result.shareable(selected)) }) {
                            Text(stringResource(R.string.share_count, selected.size))
                        }
                    }
                }
            }
        }
    }
}
