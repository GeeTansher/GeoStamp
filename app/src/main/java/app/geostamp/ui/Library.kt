package app.geostamp.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.geostamp.R
import app.geostamp.editor.EditorAction
import app.geostamp.editor.EditorState
import app.geostamp.editor.PendingApply
import app.geostamp.editor.Point
import app.geostamp.editor.isCoordinate
import app.geostamp.location.Place
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

internal enum class Library { LOCATIONS, PRESETS, PROJECTS }

private val StarColor = Color(0xFFE0A100)

@Composable
internal fun FavoriteButton(name: String, favorite: Boolean, enabled: Boolean = true, onClick: () -> Unit) {
    IconButton(onClick = onClick, enabled = enabled) {
        Icon(
            painterResource(if (favorite) R.drawable.ic_star else R.drawable.ic_star_outline),
            contentDescription = stringResource(if (favorite) R.string.unfavorite else R.string.favorite, name),
            tint = if (favorite) StarColor else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

// Manage saved items from the home screen: favourites first, apply to new photos, edit or delete.
@Composable
internal fun LibraryDialog(
    open: Library,
    state: EditorState,
    onAction: (EditorAction) -> Unit,
    onPick: (PhotoRequest) -> Unit,
    close: () -> Unit,
) {
    var applying by remember { mutableStateOf<PendingApply?>(null) }
    when (open) {
        Library.LOCATIONS -> LocationsDialog(state.places, state.placeLimit, onAction, { applying = it }, close)
        Library.PRESETS -> PresetsDialog(state.presets, state.favoritePresets, state.presetLimit, onAction, { applying = it }, close)
        Library.PROJECTS -> ProjectsDialog(state, onAction, close)
    }
    applying?.let { item ->
        ApplySourceDialog(item, { applying = null }) { request ->
            onAction(EditorAction.QueueApply(item))
            applying = null
            close()
            onPick(request)
        }
    }
}

@Composable
private fun LocationsDialog(
    places: List<Place>,
    limit: Int?,
    onAction: (EditorAction) -> Unit,
    onApply: (PendingApply) -> Unit,
    close: () -> Unit,
) {
    var query by rememberSaveable { mutableStateOf("") }
    var adding by rememberSaveable { mutableStateOf(false) }
    var editing by remember { mutableStateOf<Place?>(null) }
    var deleting by remember { mutableStateOf<Place?>(null) }
    val matches = places.filter { it.name.contains(query, true) || it.address.contains(query, true) }
    AlertDialog(
        onDismissRequest = close,
        title = { Text(stringResource(R.string.locations_title, places.size)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledTonalButton(onClick = { adding = true }, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.add_location))
                }
                limit?.let {
                    Text(stringResource(R.string.places_free_plan, it, places.size), style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (places.isEmpty()) {
                    Text(stringResource(R.string.no_places_home), style = MaterialTheme.typography.bodyMedium)
                } else {
                    OutlinedTextField(
                        value = query, onValueChange = { query = it }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                        label = { Text(stringResource(R.string.search_places)) },
                    )
                    if (matches.isEmpty()) Text(stringResource(R.string.no_matches), style = MaterialTheme.typography.bodyMedium)
                    else Text(stringResource(R.string.tap_to_edit), style = MaterialTheme.typography.bodySmall)
                }
                LazyColumn(Modifier.heightIn(max = 320.dp)) {
                    items(matches, key = { it.name }) { place ->
                        Column {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                FavoriteButton(place.name, place.favorite) { onAction(EditorAction.ToggleFavoritePlace(place)) }
                                Column(Modifier.weight(1f).clickable { editing = place }.padding(vertical = 8.dp)) {
                                    Text(place.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    if (place.address.isNotBlank()) {
                                        Text(place.address, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
                                    }
                                    Text("${place.latitude}, ${place.longitude}", style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                                TextButton(onClick = { onApply(PendingApply.Location(place.name)) }) { Text(stringResource(R.string.apply)) }
                                TextButton(onClick = { deleting = place }) { Text(stringResource(R.string.delete)) }
                            }
                            HorizontalDivider()
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = close) { Text(stringResource(R.string.done)) } },
    )
    if (adding) PlaceFormDialog(null, places, onAction) { adding = false }
    editing?.let { place -> PlaceFormDialog(place, places, onAction) { editing = null } }
    deleting?.let { place ->
        ConfirmDelete(stringResource(R.string.confirm_place_delete, place.name), { deleting = null }) {
            onAction(EditorAction.DeletePlace(place))
        }
    }
}

@Composable
private fun PlaceFormDialog(initial: Place?, places: List<Place>, onAction: (EditorAction) -> Unit, close: () -> Unit) {
    var name by rememberSaveable { mutableStateOf(initial?.name.orEmpty()) }
    var address by rememberSaveable { mutableStateOf(initial?.address.orEmpty()) }
    var latitude by rememberSaveable { mutableStateOf(initial?.latitude.orEmpty()) }
    var longitude by rememberSaveable { mutableStateOf(initial?.longitude.orEmpty()) }
    // The text this dialog wrote itself; only that, or an empty field, is replaced without being asked.
    var autoAddress by rememberSaveable { mutableStateOf("") }
    var finding by remember { mutableStateOf(false) }
    var addressFailed by remember { mutableStateOf(false) }
    var search by remember { mutableStateOf<Job?>(null) }
    val addresses = LocalAddressLookup.current
    val scope = rememberCoroutineScope()
    val place = Place(name, address, latitude, longitude)
    val taken = places.any { it.name.equals(name.trim(), ignoreCase = true) && !it.name.equals(initial?.name, ignoreCase = true) }
    val point = if (latitude.isCoordinate(90) && longitude.isCoordinate(180)) Point(latitude.trim(), longitude.trim()) else null
    fun cancelSearch() {
        search?.cancel()
        finding = false
    }
    fun findAddress(target: Point, replace: Boolean) {
        search?.cancel()
        finding = true
        addressFailed = false
        search = scope.launch {
            val found = try {
                addresses.find(target)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
            finding = false
            when {
                found == null -> addressFailed = true
                replace || address.isBlank() || address == autoAddress -> {
                    address = found
                    autoAddress = found
                }
            }
        }
    }
    val fix = rememberDeviceFix(
        latitude, longitude, denied = R.string.place_location_denied, failed = R.string.place_location_failed,
    ) { found ->
        latitude = found.latitude
        longitude = found.longitude
        findAddress(found, replace = false)
    }
    AlertDialog(
        onDismissRequest = close,
        title = { Text(stringResource(if (initial == null) R.string.add_location else R.string.edit_location)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = name, singleLine = true, modifier = Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.place_name)) },
                    isError = taken,
                    supportingText = { if (taken) Text(stringResource(R.string.place_name_taken)) },
                    onValueChange = { if (it.length <= Place.NAME_LIMIT) name = it },
                )
                OutlinedTextField(
                    value = address, modifier = Modifier.fillMaxWidth(), minLines = 2, maxLines = 4,
                    label = { Text(stringResource(R.string.place_address)) },
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                    onValueChange = { if (it.isValidNote()) address = it },
                )
                FilledTonalButton(onClick = fix.toggle, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(if (fix.locating) R.string.cancel_location else R.string.use_location))
                }
                if (fix.locating) LinearProgressIndicator(Modifier.fillMaxWidth())
                if (fix.error != 0) Text(stringResource(fix.error), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    CoordinateField(R.string.latitude, latitude, 90, latitude.isCoordinate(90), Modifier.weight(1f)) {
                        latitude = it
                        cancelSearch()
                    }
                    CoordinateField(R.string.longitude, longitude, 180, longitude.isCoordinate(180), Modifier.weight(1f)) {
                        longitude = it
                        cancelSearch()
                    }
                }
                OutlinedButton(
                    onClick = { point?.let { findAddress(it, replace = true) } },
                    enabled = point != null && !finding, modifier = Modifier.fillMaxWidth(),
                ) { Text(stringResource(if (finding) R.string.finding_address else R.string.get_address)) }
                if (finding) LinearProgressIndicator(Modifier.fillMaxWidth())
                if (addressFailed) Text(stringResource(R.string.address_failed), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = {
            TextButton(
                enabled = place.valid && !taken,
                onClick = {
                    onAction(if (initial == null) EditorAction.AddPlace(place) else EditorAction.EditPlace(initial, place))
                    close()
                },
            ) { Text(stringResource(R.string.save)) }
        },
        dismissButton = { TextButton(onClick = close) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
private fun PresetsDialog(
    presets: List<String>,
    favorites: Set<String>,
    limit: Int?,
    onAction: (EditorAction) -> Unit,
    onApply: (PendingApply) -> Unit,
    close: () -> Unit,
) {
    var query by rememberSaveable { mutableStateOf("") }
    var deleting by remember { mutableStateOf<String?>(null) }
    val matches = presets.filter { it.contains(query, true) }
    AlertDialog(
        onDismissRequest = close,
        title = { Text(stringResource(R.string.presets_title, presets.size)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                limit?.let {
                    Text(stringResource(R.string.presets_free_plan, it, presets.size), style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (presets.isEmpty()) {
                    Text(stringResource(R.string.no_presets), style = MaterialTheme.typography.bodyMedium)
                } else {
                    OutlinedTextField(
                        value = query, onValueChange = { query = it }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                        label = { Text(stringResource(R.string.search_presets)) },
                    )
                    Text(
                        stringResource(if (matches.isEmpty()) R.string.no_matches else R.string.presets_manage_hint),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                LazyColumn(Modifier.heightIn(max = 340.dp)) {
                    items(matches, key = { it }) { preset ->
                        Column {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                FavoriteButton(preset, preset in favorites) { onAction(EditorAction.ToggleFavoritePreset(preset)) }
                                Text(preset, Modifier.weight(1f).padding(vertical = 8.dp), maxLines = 1, overflow = TextOverflow.Ellipsis,
                                    style = MaterialTheme.typography.titleSmall)
                            }
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                                TextButton(onClick = { onApply(PendingApply.Preset(preset)) }) { Text(stringResource(R.string.apply)) }
                                TextButton(onClick = { deleting = preset }) { Text(stringResource(R.string.delete)) }
                            }
                            HorizontalDivider()
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = close) { Text(stringResource(R.string.done)) } },
    )
    deleting?.let { preset ->
        ConfirmDelete(stringResource(R.string.confirm_delete, preset), { deleting = null }) {
            onAction(EditorAction.DeletePreset(preset))
        }
    }
}

// Applying starts from the photo picker, so the dialog only asks where the photos come from.
@Composable
private fun ApplySourceDialog(item: PendingApply, dismiss: () -> Unit, onSource: (PhotoRequest) -> Unit) {
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text(stringResource(R.string.apply_title, item.name), maxLines = 2, overflow = TextOverflow.Ellipsis) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.apply_choose), style = MaterialTheme.typography.bodyMedium)
                Button(onClick = { onSource(PhotoRequest.GALLERY) }, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.gallery))
                }
                OutlinedButton(onClick = { onSource(PhotoRequest.CAMERA) }, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.take_photo))
                }
                OutlinedButton(onClick = { onSource(PhotoRequest.BATCH) }, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.batch_photos))
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = dismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
internal fun ConfirmDelete(title: String, dismiss: () -> Unit, confirm: () -> Unit) {
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text(title) },
        confirmButton = { TextButton(onClick = { confirm(); dismiss() }) { Text(stringResource(R.string.delete)) } },
        dismissButton = { TextButton(onClick = dismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
internal fun LibraryButton(label: String, modifier: Modifier, onClick: () -> Unit) {
    OutlinedButton(
        onClick = onClick, modifier = modifier.heightIn(min = 52.dp), shape = RoundedCornerShape(14.dp),
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
    ) { Text(label, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelLarge) }
}

// Shown on the home screen after Apply, until the next photo is chosen or the user cancels.
@Composable
internal fun PendingBanner(item: PendingApply, onCancel: () -> Unit) {
    Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.secondaryContainer) {
        Row(Modifier.padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(
                    if (item is PendingApply.Location) R.string.pending_location else R.string.pending_preset, item.name,
                ),
                Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium,
            )
            TextButton(onClick = onCancel) { Text(stringResource(R.string.cancel)) }
        }
    }
}
