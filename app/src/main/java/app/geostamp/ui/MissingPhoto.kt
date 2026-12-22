package app.geostamp.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import app.geostamp.R
import app.geostamp.editor.EditorAction
import app.geostamp.editor.EditorState

// The photo is gone, but the stamp isn't: show it on a sample picture until the user chooses a replacement.
@Composable
internal fun MissingPhoto(state: EditorState, onPick: () -> Unit, onAction: (EditorAction) -> Unit, modifier: Modifier) {
    val resources = LocalResources.current
    val sample = remember(resources) { resources.getDrawable(R.drawable.sample_hills, null).toBitmap(720, 840) }
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Surface(
            Modifier.fillMaxWidth().padding(8.dp), shape = MaterialTheme.shapes.medium,
            color = MaterialTheme.colorScheme.tertiaryContainer,
        ) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(stringResource(R.string.photo_missing_title), style = MaterialTheme.typography.titleSmall)
                Text(stringResource(R.string.photo_missing_body), style = MaterialTheme.typography.bodySmall)
                Button(onClick = onPick, enabled = state.canSwitchPhoto, modifier = Modifier.align(Alignment.End)) {
                    Text(stringResource(R.string.select_new_photo))
                }
            }
        }
        Box(Modifier.weight(1f)) {
            PhotoPreview(sample, state.draft.stamp(), state.design, onAction, !state.busy)
        }
    }
}
