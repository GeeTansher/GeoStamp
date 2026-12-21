package app.geostamp.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.CreateDocument
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import app.geostamp.R
import app.geostamp.report.PdfSpec
import app.geostamp.report.PhotoLayout
import app.geostamp.report.ReportSpec

internal enum class ReportMode { ALL, COMPARISON }

@Composable
internal fun ReportDialog(
    mode: ReportMode?,
    photos: List<Uri>,
    thumbnail: @Composable (Uri) -> Preview,
    onDismiss: () -> Unit,
    onSave: (PdfSpec, Uri) -> Unit,
) {
    var layout by rememberSaveable(photos) { mutableStateOf(PhotoLayout.ONE) }
    var before by rememberSaveable(photos) { mutableIntStateOf(0) }
    var after by rememberSaveable(photos) { mutableIntStateOf(1) }
    var title by rememberSaveable(photos) { mutableStateOf("") }
    var notes by rememberSaveable(photos) { mutableStateOf("") }
    if (mode == null) return
    val allPhotos = mode == ReportMode.ALL
    val picker = rememberLauncherForActivityResult(CreateDocument("application/pdf")) { document ->
        if (document != null) onSave(if (allPhotos) layout else ReportSpec(before, after, title, notes), document)
    }
    Dialog(onDismissRequest = onDismiss) {
        Surface(shape = RoundedCornerShape(24.dp)) {
            Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(if (allPhotos) R.string.all_photos_pdf else R.string.report_option),
                    style = MaterialTheme.typography.titleLarge)
                Column(
                    Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (allPhotos) {
                        LayoutOptions(photos.size, layout) { layout = it }
                    } else {
                        ReportPair(photos, thumbnail, before, after) { first, second ->
                            before = first
                            after = second
                        }
                        OutlinedTextField(
                            value = title, onValueChange = { if (it.length <= ReportSpec.TITLE_LIMIT) title = it },
                            modifier = Modifier.fillMaxWidth(), singleLine = true,
                            label = { Text(stringResource(R.string.report_title)) },
                        )
                        OutlinedTextField(
                            value = notes, onValueChange = { if (it.length <= ReportSpec.NOTES_LIMIT) notes = it },
                            modifier = Modifier.fillMaxWidth(), minLines = 3, maxLines = 5,
                            label = { Text(stringResource(R.string.job_notes)) },
                            supportingText = { Text("${notes.length} / ${ReportSpec.NOTES_LIMIT}") },
                        )
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
                    Button(onClick = {
                        val prefix = if (allPhotos) "GeoStamp_Photos" else "GeoStamp_Report"
                        picker.launch("${prefix}_${System.currentTimeMillis()}.pdf")
                    }) {
                        Text(stringResource(R.string.report_save))
                    }
                }
            }
        }
    }
}

@Composable
private fun LayoutOptions(count: Int, layout: PhotoLayout, onSelect: (PhotoLayout) -> Unit) {
    val colors = MaterialTheme.colorScheme
    Text(stringResource(R.string.all_photos_hint), style = MaterialTheme.typography.bodyMedium)
    Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        for (option in PhotoLayout.entries) {
            val selected = layout == option
            val pages = option.pageCount(count)
            Surface(
                modifier = Modifier.fillMaxWidth().selectable(selected, role = Role.RadioButton) { onSelect(option) },
                shape = RoundedCornerShape(14.dp),
                color = if (selected) colors.primaryContainer else colors.surfaceVariant,
            ) {
                Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    RadioButton(selected, onClick = null)
                    Column {
                        Text(stringResource(if (option == PhotoLayout.ONE) R.string.pdf_one else R.string.pdf_two),
                            style = MaterialTheme.typography.titleMedium)
                        Text(pluralStringResource(R.plurals.pdf_pages, pages, pages), style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
    }
}

@Composable
private fun ReportPair(
    photos: List<Uri>,
    thumbnail: @Composable (Uri) -> Preview,
    before: Int,
    after: Int,
    onChange: (Int, Int) -> Unit,
) {
    var editingBefore by rememberSaveable { mutableStateOf(true) }
    val colors = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(true, false).forEach { first ->
            val selected = editingBefore == first
            Surface(
                modifier = Modifier.weight(1f).selectable(selected, role = Role.Tab) { editingBefore = first },
                shape = RoundedCornerShape(14.dp),
                color = if (selected) colors.primaryContainer else colors.surfaceVariant,
            ) {
                Column(Modifier.padding(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(stringResource(if (first) R.string.before_label else R.string.after_label),
                        style = MaterialTheme.typography.titleMedium)
                    Text(stringResource(R.string.photo_number, (if (first) before else after) + 1),
                        style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
    PhotoStrip(photos, if (editingBefore) before else after, thumbnail, Modifier.fillMaxWidth()) { index ->
        when {
            index == (if (editingBefore) after else before) -> onChange(after, before)
            editingBefore -> onChange(index, after)
            else -> onChange(before, index)
        }
    }
    Text(stringResource(R.string.report_hint), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
    TextButton(onClick = { onChange(after, before) }, modifier = Modifier.fillMaxWidth()) {
        Text(stringResource(R.string.report_swap))
    }
}
