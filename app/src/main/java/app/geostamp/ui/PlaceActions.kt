package app.geostamp.ui

import android.Manifest.permission.ACCESS_COARSE_LOCATION
import android.Manifest.permission.ACCESS_FINE_LOCATION
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import app.geostamp.R
import app.geostamp.editor.EditorAction
import app.geostamp.editor.EditorState
import app.geostamp.editor.Point
import app.geostamp.location.AddressLookup
import app.geostamp.location.Place
import app.geostamp.location.currentPoint
import app.geostamp.location.hasPermission

// The activity provides the real address finder; previews and tests that don't provide one never find an address.
val LocalAddressLookup = staticCompositionLocalOf { AddressLookup { null } }

// The phone's current position, asked for on demand. `resetOn` cancels a search in progress when the form changes.
internal class DeviceFix(val locating: Boolean, val error: Int, val toggle: () -> Unit)

@Composable
internal fun rememberDeviceFix(vararg resetOn: Any?, denied: Int, failed: Int, onPoint: (Point) -> Unit): DeviceFix {
    val context = LocalContext.current
    var locating by remember(*resetOn) { mutableStateOf(false) }
    var error by remember(*resetOn) { mutableIntStateOf(0) }
    val latest by rememberUpdatedState(onPoint)
    val permission = rememberLauncherForActivityResult(RequestMultiplePermissions()) { permissions ->
        if (permissions.values.any { it }) locating = true else error = denied
    }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { locating = false }
    LaunchedEffect(locating) {
        if (locating) {
            val point = try { context.currentPoint() } catch (_: SecurityException) { null }
            if (point == null) error = failed else latest(point)
            locating = false
        }
    }
    return DeviceFix(locating, error) {
        error = 0
        if (locating) locating = false
        else if (context.hasPermission(ACCESS_COARSE_LOCATION)) locating = true
        else permission.launch(arrayOf(ACCESS_FINE_LOCATION, ACCESS_COARSE_LOCATION))
    }
}

@Composable
fun PlaceActions(state: EditorState, onAction: (EditorAction) -> Unit) {
    var open by rememberSaveable { mutableStateOf(false) }
    val fix = rememberDeviceFix(
        state.photo, state.details.latitude, state.details.longitude, state.details.showCoordinates,
        denied = R.string.location_denied, failed = R.string.location_failed,
    ) { onAction(EditorAction.UseDevice(it)) }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilledTonalButton(
            modifier = Modifier.weight(1f), enabled = !state.busy, contentPadding = PaddingValues(8.dp),
            onClick = fix.toggle,
        ) { Text(stringResource(if (fix.locating) R.string.cancel_location else R.string.use_location)) }
        OutlinedButton(
            onClick = { open = true }, modifier = Modifier.weight(1f),
            enabled = !state.busy, contentPadding = PaddingValues(8.dp),
        ) { Text(stringResource(R.string.saved_places, state.places.size)) }
    }
    if (fix.locating) LinearProgressIndicator(Modifier.fillMaxWidth())
    if (fix.error != 0) Text(stringResource(fix.error), color = MaterialTheme.colorScheme.error)
    if (open) PlacesDialog(state.places, onAction) { open = false }
}

@Composable
private fun PlacesDialog(places: List<Place>, onAction: (EditorAction) -> Unit, close: () -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    var deleting by remember { mutableStateOf<Place?>(null) }
    val matches = places.filter { it.name.contains(query, true) || it.address.contains(query, true) }
    AlertDialog(
        onDismissRequest = close,
        title = { Text(stringResource(R.string.saved_places, places.size)) },
        text = {
            Column {
                if (places.isEmpty()) Text(stringResource(R.string.no_places))
                else OutlinedTextField(
                    value = query, onValueChange = { query = it }, singleLine = true,
                    label = { Text(stringResource(R.string.search_places)) },
                )
                LazyColumn(Modifier.heightIn(max = 340.dp)) {
                    items(matches, key = { it.name }) { place ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            FavoriteButton(place.name, place.favorite) { onAction(EditorAction.ToggleFavoritePlace(place)) }
                            TextButton(onClick = { onAction(EditorAction.UsePlace(place)); close() }, modifier = Modifier.weight(1f)) {
                                Column(Modifier.fillMaxWidth()) {
                                    Text(place.name)
                                    Text(place.address.ifBlank { "${place.latitude}, ${place.longitude}" },
                                        maxLines = 2, style = MaterialTheme.typography.bodySmall)
                                }
                            }
                            TextButton(onClick = { deleting = place }) { Text(stringResource(R.string.delete)) }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = close) { Text(stringResource(R.string.cancel)) } },
    )
    deleting?.let { place ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text(stringResource(R.string.confirm_place_delete, place.name)) },
            confirmButton = {
                TextButton(onClick = { onAction(EditorAction.DeletePlace(place)); deleting = null }) {
                    Text(stringResource(R.string.delete))
                }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}
