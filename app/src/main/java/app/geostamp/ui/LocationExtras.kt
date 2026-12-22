package app.geostamp.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview as ComposePreview
import androidx.compose.ui.unit.dp
import app.geostamp.BuildConfig
import app.geostamp.R
import app.geostamp.editor.*
import app.geostamp.location.Place

@Composable
fun LocationExtras(state: EditorState, onAction: (EditorAction) -> Unit) {
    val details = state.details
    val media = state.draft.media
    val point = details.point
    val mapsAvailable = BuildConfig.MAP_ORIGIN.isNotEmpty()
    if (point != null) {
        Text(stringResource(when (details.coordinateSource) {
            CoordinateSource.MANUAL -> R.string.location_manual
            CoordinateSource.SAVED -> R.string.location_saved
            CoordinateSource.DEVICE -> R.string.location_device
            CoordinateSource.PHOTO -> R.string.location_photo
        }), style = MaterialTheme.typography.bodySmall)
        val naming = rememberSaveable { mutableStateOf(false) }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilledTonalButton(
                modifier = Modifier.weight(1f), enabled = !state.busy && !state.lookingUpAddress, contentPadding = PaddingValues(8.dp),
                onClick = { onAction(EditorAction.FillAddress) },
            ) { Text(stringResource(if (state.lookingUpAddress) R.string.finding_address else R.string.get_address)) }
            OutlinedButton(
                modifier = Modifier.weight(1f), enabled = !state.busy, contentPadding = PaddingValues(8.dp),
                onClick = { naming.value = true },
            ) { Text(stringResource(R.string.save_location)) }
        }
        if (state.lookingUpAddress) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (naming.value) {
            val applied = state.places.firstOrNull { it.name.equals(details.place, ignoreCase = true) }
            SavePlaceDialog(
                details.title.trim(), applied, state.places,
                { name, replacing -> onAction(EditorAction.SavePlace(name, replacing)) },
            ) { naming.value = false }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilledTonalButton(
                modifier = Modifier.weight(1f), enabled = mapsAvailable && !state.busy, contentPadding = PaddingValues(8.dp),
                onClick = { onAction(EditorAction.ToggleMap) },
            ) {
                Text(stringResource(when {
                    state.loadingMap -> R.string.cancel_map
                    media?.map != null -> R.string.remove_map
                    else -> R.string.add_map
                }))
            }
            OutlinedButton(
                modifier = Modifier.weight(1f), enabled = !state.busy, contentPadding = PaddingValues(8.dp),
                onClick = { onAction(EditorAction.ToggleQr) },
            ) {
                Text(stringResource(if (media?.qr == null) R.string.add_qr else R.string.remove_qr))
            }
        }
        Text(stringResource(if (mapsAvailable) R.string.map_privacy else R.string.map_unconfigured),
            style = MaterialTheme.typography.bodySmall)
        if (media?.map != null) {
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                MapCredit(R.string.powered_by, "https://www.geoapify.com/")
                MapCredit(R.string.map_credit, "https://www.openstreetmap.org/copyright")
            }
        }
    }
}

// Required map credits stay readable and tappable, but quiet.
@Composable
private fun MapCredit(label: Int, url: String) {
    val links = LocalUriHandler.current
    Box(Modifier.heightIn(min = 40.dp).clickable(role = Role.Button) { links.openUri(url) }, contentAlignment = Alignment.CenterStart) {
        Text(
            stringResource(label), style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant, textDecoration = TextDecoration.Underline,
        )
    }
}

// Duplicates are judged by the saved location name only. A name that already exists can only replace it;
// a new name adds a location, and the location this stamp started from can still be replaced.
@Composable
private fun SavePlaceDialog(
    initial: String,
    applied: Place?,
    places: List<Place>,
    onSave: (name: String, replacing: String?) -> Unit,
    onDismiss: () -> Unit,
) {
    var name by rememberSaveable { mutableStateOf(initial) }
    val clean = name.trim()
    val match = places.firstOrNull { it.name.equals(clean, ignoreCase = true) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.save_location)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = name, singleLine = true, modifier = Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.place_name)) },
                    onValueChange = { if (it.length <= Place.NAME_LIMIT) name = it },
                )
                Text(
                    when {
                        match != null -> stringResource(R.string.place_name_exists, match.name)
                        applied != null -> stringResource(R.string.place_applied_hint, applied.name)
                        else -> stringResource(R.string.place_name_hint)
                    },
                    style = MaterialTheme.typography.bodySmall,
                )
                if (match != null) {
                    Button(onClick = { onSave(match.name, match.name); onDismiss() }, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.replace_place, match.name), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                } else {
                    Button(
                        enabled = clean.isNotEmpty(), modifier = Modifier.fillMaxWidth(),
                        onClick = { onSave(clean, null); onDismiss() },
                    ) { Text(stringResource(R.string.add_place)) }
                    if (applied != null) {
                        OutlinedButton(onClick = { onSave(applied.name, applied.name); onDismiss() }, modifier = Modifier.fillMaxWidth()) {
                            Text(stringResource(R.string.replace_place, applied.name), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

@ComposePreview(widthDp = 360)
@Composable
private fun LocationPreview() {
    val details = StampDetails.now().copy(title = "Nainital", latitude = "29.39", longitude = "79.45", showCoordinates = true)
    val state = EditorState(draft = Draft(details))
    GeoStampTheme {
        Surface {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                PlaceActions(state) {}
                LocationControls(details) {}
                LocationExtras(state) {}
            }
        }
    }
}
