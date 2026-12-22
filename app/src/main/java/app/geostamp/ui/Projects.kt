package app.geostamp.ui

import android.graphics.BitmapFactory
import android.text.format.DateUtils
import android.text.format.Formatter
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.geostamp.R
import app.geostamp.editor.EditorAction
import app.geostamp.editor.EditorState
import app.geostamp.project.ProjectSummary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
private fun ProjectThumb(project: ProjectSummary, modifier: Modifier) {
    val image by produceState<ImageBitmap?>(null, project.thumb, project.updated) {
        value = project.thumb?.let { file ->
            withContext(Dispatchers.IO) { BitmapFactory.decodeFile(file.path)?.asImageBitmap() }
        }
    }
    Box(
        modifier.clip(RoundedCornerShape(10.dp)).background(MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment = Alignment.Center,
    ) {
        image?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
            ?: Icon(painterResource(R.drawable.ic_gallery), null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun projectMeta(project: ProjectSummary): String = stringResource(
    R.string.project_meta,
    pluralStringResource(R.plurals.project_photos, project.photos, project.photos),
    DateUtils.getRelativeTimeSpanString(project.updated, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS),
)

// The newest project, one tap away on the home screen.
@Composable
internal fun ContinueCard(state: EditorState, onAction: (EditorAction) -> Unit, onAll: () -> Unit) {
    val project = state.projects.firstOrNull() ?: return
    Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.primaryContainer) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { onAction(EditorAction.OpenProject(project.id)) },
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                ProjectThumb(project, Modifier.size(64.dp))
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.continue_editing), style = MaterialTheme.typography.labelLarge)
                    Text(
                        project.title.ifBlank { stringResource(R.string.untitled_project) },
                        style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                    Text(projectMeta(project), style = MaterialTheme.typography.bodySmall)
                }
                Icon(painterResource(R.drawable.ic_forward), null, Modifier.size(20.dp))
            }
            if (state.projects.size > 1) {
                TextButton(onClick = onAll, Modifier.align(Alignment.End)) {
                    Text(stringResource(R.string.projects_all, state.projects.size))
                }
            }
        }
    }
}

@Composable
internal fun ProjectsDialog(state: EditorState, onAction: (EditorAction) -> Unit, close: () -> Unit) {
    val context = LocalContext.current
    var deleting by remember { mutableStateOf<ProjectSummary?>(null) }
    AlertDialog(
        onDismissRequest = close,
        title = { Text(stringResource(R.string.projects_title, state.projects.size)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (state.projects.isEmpty()) Text(stringResource(R.string.no_projects), style = MaterialTheme.typography.bodyMedium)
                LazyColumn(Modifier.heightIn(max = 340.dp)) {
                    items(state.projects, key = { it.id }) { project ->
                        Column {
                            Row(
                                Modifier.fillMaxWidth().clickable {
                                    onAction(EditorAction.OpenProject(project.id))
                                    close()
                                }.padding(vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                ProjectThumb(project, Modifier.size(56.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        project.title.ifBlank { stringResource(R.string.untitled_project) },
                                        style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(projectMeta(project), style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                                TextButton(onClick = { onAction(EditorAction.OpenProject(project.id)); close() }) {
                                    Text(stringResource(R.string.open_project))
                                }
                                TextButton(onClick = { deleting = project }) { Text(stringResource(R.string.delete)) }
                            }
                            HorizontalDivider()
                        }
                    }
                }
                state.projectLimit?.let {
                    Text(stringResource(R.string.projects_free_plan, it, state.projects.size), style = MaterialTheme.typography.bodySmall)
                }
                Text(
                    stringResource(R.string.projects_storage, Formatter.formatShortFileSize(context, state.projectBytes)),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = { TextButton(onClick = close) { Text(stringResource(R.string.done)) } },
    )
    deleting?.let { project ->
        ConfirmDelete(stringResource(R.string.confirm_project_delete), { deleting = null }) {
            onAction(EditorAction.DeleteProject(project.id))
        }
    }
}
