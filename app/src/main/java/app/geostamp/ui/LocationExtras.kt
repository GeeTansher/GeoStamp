package app.geostamp.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview as ComposePreview
import androidx.compose.ui.unit.dp
import app.geostamp.BuildConfig
import app.geostamp.R
import app.geostamp.editor.*

@Composable
fun LocationExtras(state: EditorState, onAction: (EditorAction) -> Unit) {
    val details = state.details
    val media = state.draft.media
    val point = details.point
    val links = LocalUriHandler.current
    val mapsAvailable = BuildConfig.MAP_ORIGIN.isNotEmpty()
    if (point != null) {
        Text(stringResource(when (details.coordinateSource) {
            CoordinateSource.MANUAL -> R.string.location_manual
            CoordinateSource.SAVED -> R.string.location_saved
            CoordinateSource.DEVICE -> R.string.location_device
            CoordinateSource.PHOTO -> R.string.location_photo
        }), style = MaterialTheme.typography.bodySmall)
        val existing = state.places.any { it.name.equals(details.title.trim(), ignoreCase = true) }
        if (details.title.isBlank()) {
            Text(stringResource(R.string.name_place), style = MaterialTheme.typography.bodySmall)
        } else {
            OutlinedButton(onClick = { onAction(EditorAction.SavePlace) }, enabled = !state.busy, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(if (existing) R.string.update_place else R.string.save_place, details.title.trim()))
            }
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
            TextButton(onClick = { links.openUri("https://www.geoapify.com/") }) { Text(stringResource(R.string.powered_by)) }
            TextButton(onClick = { links.openUri("https://www.openstreetmap.org/copyright") }) { Text(stringResource(R.string.map_credit)) }
        }
    }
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
