package app.geostamp.ui

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.geostamp.R
import app.geostamp.editor.BatchTimeSource
import app.geostamp.editor.CoordinateSource
import app.geostamp.editor.EditorAction
import app.geostamp.editor.EditorState
import app.geostamp.editor.PhotoSource
import app.geostamp.editor.StampDetails
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

@Composable
fun EditorControls(state: EditorState, onAction: (EditorAction) -> Unit, onPickLogo: () -> Unit, modifier: Modifier = Modifier) {
    val details = state.details
    val onEdit: (StampDetails) -> Unit = { onAction(EditorAction.Details(it)) }
    var tab by rememberSaveable { mutableIntStateOf(0) }
    val focus = LocalFocusManager.current
    val colors = MaterialTheme.colorScheme
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            listOf(R.string.details, R.string.date_time, R.string.location, R.string.style).forEachIndexed { index, label ->
                Surface(
                    modifier = Modifier.weight(1f).selectable(
                        selected = tab == index,
                        role = Role.Tab,
                        onClick = {
                            focus.clearFocus()
                            tab = index
                        },
                    ),
                    shape = RoundedCornerShape(18.dp),
                    color = if (tab == index) colors.primaryContainer else colors.surface,
                    contentColor = if (tab == index) colors.onPrimaryContainer else colors.onSurfaceVariant,
                ) {
                    Box(Modifier.heightIn(min = 48.dp), contentAlignment = Alignment.Center) {
                        Text(stringResource(label), textAlign = TextAlign.Center, style = MaterialTheme.typography.labelLarge)
                    }
                }
            }
        }
        key(tab) {
            Column(
                Modifier.verticalScroll(rememberScrollState()).padding(vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                when (tab) {
                    0 -> {
                        Text(stringResource(when {
                            state.batch.isNotEmpty() -> R.string.batch_individual
                            details.photoSource == PhotoSource.CAMERA -> R.string.photo_camera
                            details.photoSource == PhotoSource.CAMERA_EDITED -> R.string.photo_edited
                            else -> R.string.photo_gallery
                        }), style = MaterialTheme.typography.bodySmall)
                        OutlinedTextField(
                            value = details.title,
                            onValueChange = { if (it.length <= 64) onEdit(details.copy(title = it)) },
                            modifier = Modifier.fillMaxWidth(),
                            label = { Text(stringResource(R.string.title)) },
                            placeholder = { Text(stringResource(R.string.title_hint)) },
                            singleLine = true,
                            shape = RoundedCornerShape(16.dp),
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                        )
                        OutlinedTextField(
                            value = details.note,
                            onValueChange = { if (it.isValidNote()) onEdit(details.copy(note = it)) },
                            modifier = Modifier.fillMaxWidth(),
                            label = { Text(stringResource(R.string.note)) },
                            placeholder = { Text(stringResource(R.string.note_hint)) },
                            minLines = 2,
                            maxLines = 4,
                            supportingText = { Text("${details.note.length} / $NOTE_LIMIT") },
                            shape = RoundedCornerShape(16.dp),
                            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                        )
                    }
                    1 -> DateTimeControls(details, onEdit)
                    2 -> {
                        PlaceActions(state, onAction)
                        LocationControls(details, onEdit)
                        LocationExtras(state, onAction)
                    }
                    3 -> StyleControls(state, onAction, onPickLogo)
                }
                if (!details.validTime) {
                    Text(stringResource(R.string.invalid_time), color = colors.error)
                } else if (tab != 2 && !details.canSave) {
                    Text(stringResource(R.string.check_coordinates), color = colors.error)
                }
            }
        }
    }
}

@Composable
internal fun StampSwitch(label: Int, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(checked, role = Role.Switch, onValueChange = onChange),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(stringResource(label), Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = null)
    }
}

@Composable
internal fun LocationControls(details: StampDetails, onEdit: (StampDetails) -> Unit) {
    StampSwitch(R.string.show_coordinates, details.showCoordinates) {
        onEdit(details.copy(showCoordinates = it))
    }
    if (details.showCoordinates) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            CoordinateField(R.string.latitude, details.latitude, 90, details.validLatitude, Modifier.weight(1f)) {
                onEdit(details.copy(latitude = it))
            }
            CoordinateField(R.string.longitude, details.longitude, 180, details.validLongitude, Modifier.weight(1f)) {
                onEdit(details.copy(longitude = it))
            }
        }
    } else {
        val hint = if (details.coordinateSource == CoordinateSource.PHOTO) R.string.photo_gps_hint else R.string.hidden_hint
        Text(stringResource(hint), color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

internal const val NOTE_LIMIT = 160
private const val NOTE_LINES = 4

// Enter adds a new line that the stamp prints as typed, up to a few lines so it stays readable.
internal fun String.isValidNote() = length <= NOTE_LIMIT && count { it == '\n' } < NOTE_LINES

@Composable
internal fun CoordinateField(
    label: Int, value: String, limit: Int, valid: Boolean, modifier: Modifier, onChange: (String) -> Unit,
) {
    OutlinedTextField(
        value = value,
        onValueChange = { if (it.length <= 24) onChange(it) },
        modifier = modifier,
        label = { Text(stringResource(label)) },
        singleLine = true,
        isError = !valid && value.isNotEmpty(),
        supportingText = { if (!valid) Text(stringResource(R.string.coordinate_error, limit)) },
        shape = RoundedCornerShape(16.dp),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii, imeAction = ImeAction.Done),
    )
}

@Composable
private fun DateTimeControls(details: StampDetails, onEdit: (StampDetails) -> Unit) {
    val context = LocalContext.current
    val time = details.dateTime
    var showZones by rememberSaveable { mutableStateOf(false) }
    details.batchTimeSource?.let {
        Text(stringResource(if (it == BatchTimeSource.PHOTO) R.string.batch_photo_time else R.string.batch_default_time),
            style = MaterialTheme.typography.bodySmall)
    }
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        ValueCard(R.string.date, time.format(DateTimeFormatter.ofPattern("dd MMM uuuu", Locale.ENGLISH)), Modifier.weight(1.4f)) {
            DatePickerDialog(context, { _, year, month, day ->
                onEdit(details.copy(dateTime = LocalDateTime.of(LocalDate.of(year, month + 1, day), time.toLocalTime())))
            }, time.year, time.monthValue - 1, time.dayOfMonth).show()
        }
        ValueCard(R.string.time, time.toLocalTime().toString(), Modifier.weight(1f)) {
            TimePickerDialog(context, { _, hour, minute ->
                onEdit(details.copy(dateTime = LocalDateTime.of(time.toLocalDate(), LocalTime.of(hour, minute))))
            }, time.hour, time.minute, true).show()
        }
    }
    ValueCard(R.string.zone, details.zone.id, Modifier.fillMaxWidth()) { showZones = true }
    Text(stringResource(R.string.zone_hint), style = MaterialTheme.typography.bodySmall)
    if (showZones) {
        ZoneDialog(onDismiss = { showZones = false }) {
            onEdit(details.copy(zone = it))
            showZones = false
        }
    }
}

@Composable
private fun ValueCard(label: Int, value: String, modifier: Modifier, onClick: () -> Unit) {
    Surface(
        onClick = onClick, modifier = modifier, shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainer, contentColor = MaterialTheme.colorScheme.onSurface,
    ) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
            Text(stringResource(label), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
            Text(value, style = MaterialTheme.typography.titleMedium)
        }
    }
}

@Composable
private fun ZoneDialog(onDismiss: () -> Unit, onSelect: (ZoneId) -> Unit) {
    val zones = remember { (ZoneId.getAvailableZoneIds() + "UTC").sorted() }
    var query by rememberSaveable { mutableStateOf("") }
    val matches = zones.filter { it.contains(query.trim().replace(' ', '_'), ignoreCase = true) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.zone)) },
        text = {
            Column {
                OutlinedTextField(
                    value = query, onValueChange = { query = it }, singleLine = true,
                    label = { Text(stringResource(R.string.zone_search)) },
                )
                if (matches.isEmpty()) Text(stringResource(R.string.no_zone), Modifier.padding(12.dp))
                LazyColumn(Modifier.heightIn(max = 320.dp)) {
                    items(matches, key = { it }) { id ->
                        Text(id, Modifier.fillMaxWidth().clickable { onSelect(ZoneId.of(id)) }.padding(vertical = 16.dp))
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}
