package app.geostamp.ui

import android.content.res.Configuration
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview as ComposePreview
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import app.geostamp.R
import app.geostamp.editor.Draft
import app.geostamp.editor.EditorAction
import app.geostamp.editor.EditorState
import app.geostamp.editor.SaveNotice
import app.geostamp.editor.StampDetails
import app.geostamp.photo.PhotoDecoder
import app.geostamp.stamp.StampDesign
import java.time.LocalDateTime
import java.time.ZoneId

@Composable
fun EditorScreen(
    state: EditorState,
    decoder: PhotoDecoder,
    onPick: () -> Unit,
    onAction: (EditorAction) -> Unit,
    onSave: () -> Unit,
    onDismissNotice: () -> Unit,
) {
    val snackbar = remember { SnackbarHostState() }
    val context = LocalContext.current
    state.notice?.let { notice ->
        val message = stringResource(
            when (notice) {
                SaveNotice.GALLERY -> R.string.saved_gallery
                SaveNotice.DOCUMENT -> R.string.saved_document
                SaveNotice.REPORT -> R.string.report_saved
                SaveNotice.REPORT_INVALID -> R.string.report_invalid
                SaveNotice.REPORT_FAILED -> R.string.report_failed
                SaveNotice.TOO_LARGE -> R.string.too_large
                SaveNotice.FAILED -> R.string.save_failed
                SaveNotice.FONT_FAILED -> R.string.font_failed
                SaveNotice.PRESET_FAILED -> R.string.preset_failed
                SaveNotice.PRESET_SAVED -> R.string.preset_saved
                SaveNotice.PLACE_SAVED -> R.string.place_saved
                SaveNotice.PLACE_FAILED -> R.string.place_failed
                SaveNotice.MAP_FAILED -> R.string.map_failed
                SaveNotice.MAP_LIMIT -> R.string.map_limit
                SaveNotice.STYLE_COPIED -> R.string.style_copied
                SaveNotice.BATCH_PREMIUM -> R.string.batch_premium
            },
        )
        val saved = state.savedCopy
        if (notice == SaveNotice.REPORT && saved != null) {
            AlertDialog(
                onDismissRequest = onDismissNotice,
                title = { Text(message) },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { context.shareCopies(listOf(saved), pdf = true) }, modifier = Modifier.fillMaxWidth()) {
                            Text(stringResource(R.string.share_pdf))
                        }
                        OutlinedButton(onClick = { context.openReport(saved) }, modifier = Modifier.fillMaxWidth()) {
                            Text(stringResource(R.string.open_pdf))
                        }
                    }
                },
                confirmButton = { TextButton(onClick = onDismissNotice) { Text(stringResource(R.string.done)) } },
            )
        } else {
            val copy = saved?.takeIf { notice == SaveNotice.GALLERY || notice == SaveNotice.DOCUMENT }
            val share = if (copy != null) stringResource(R.string.share) else null
            LaunchedEffect(notice, copy) {
                val result = snackbar.showSnackbar(message, actionLabel = share, withDismissAction = copy != null,
                    duration = if (copy != null) SnackbarDuration.Long else SnackbarDuration.Short)
                onDismissNotice()
                if (result == SnackbarResult.ActionPerformed && copy != null) context.shareCopies(listOf(copy))
            }
        }
    }
    Surface(Modifier.fillMaxSize()) {
        Box(Modifier.safeDrawingPadding().imePadding(), contentAlignment = Alignment.TopCenter) {
            if (state.photo == null) {
                Welcome(onPick)
            } else {
                val preview = key(state.photo) { loadPreview(state.photo, decoder) }
                var logoUri by rememberSaveable(state.photo) { mutableStateOf<Uri?>(null) }
                val picker = rememberLauncherForActivityResult(PickVisualMedia()) { logoUri = it }
                Editor(state, if (state.readingPhoto) Preview.Loading else preview, onPick, {
                    picker.launch(PickVisualMediaRequest(PickVisualMedia.ImageOnly))
                }, onAction, onSave, thumbnail = { uri -> loadPreview(uri, decoder, thumbnail = true) })
                logoUri?.let { uri ->
                    val logo = key(uri) { loadPreview(uri, decoder) }
                    when (logo) {
                        Preview.Loading -> AlertDialog(
                            onDismissRequest = { logoUri = null },
                            text = { LinearProgressIndicator(Modifier.fillMaxWidth()) },
                            confirmButton = {
                                TextButton(onClick = { logoUri = null }) { Text(stringResource(R.string.cancel)) }
                            },
                        )
                        Preview.Error -> {
                            val message = stringResource(R.string.logo_failed)
                            LaunchedEffect(uri) {
                                snackbar.showSnackbar(message)
                                logoUri = null
                            }
                        }
                        is Preview.Ready -> CropDialog(logo.image, square = true, onCancel = { logoUri = null }) {
                            onAction(EditorAction.Design(state.design.copy(logo = it.logo(logo.image))))
                            logoUri = null
                        }
                    }
                }
            }
            SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter))
        }
    }
}

@Composable
private fun Editor(
    state: EditorState,
    preview: Preview,
    onPick: () -> Unit,
    onPickLogo: () -> Unit,
    onAction: (EditorAction) -> Unit,
    onSave: () -> Unit,
    initiallyCollapsed: Boolean = false,
    thumbnail: @Composable (Uri) -> Preview = { Preview.Loading },
) {
    var collapsed by rememberSaveable { mutableStateOf(initiallyCollapsed) }
    var cropping by rememberSaveable(state.photo) { mutableStateOf(false) }
    val controls = rememberSaveableStateHolder()
    val focus = LocalFocusManager.current
    BackHandler(enabled = collapsed && !cropping) { collapsed = false }
    if (cropping && preview is Preview.Ready) {
        CropDialog(preview.image, initial = state.draft.crop, onCancel = { cropping = false }) {
            onAction(EditorAction.Crop(it))
            cropping = false
        }
    }
    Column(
        Modifier.widthIn(max = 1100.dp).fillMaxSize().padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) {
                TextButton(onClick = onPick, enabled = state.canSwitchPhoto) {
                    Text(stringResource(if (state.batch.isEmpty()) R.string.change_photo else R.string.change_batch))
                }
            }
            IconButton(onClick = { onAction(EditorAction.Undo) }, enabled = state.canUndo && !state.busy) {
                Icon(painterResource(R.drawable.ic_undo), stringResource(R.string.undo))
            }
            IconButton(onClick = { onAction(EditorAction.Redo) }, enabled = state.canRedo && !state.busy) {
                Icon(painterResource(R.drawable.ic_undo), stringResource(R.string.redo), Modifier.graphicsLayer { scaleX = -1f })
            }
            ExportButton(state, preview is Preview.Ready && state.details.canSave, onSave, onAction, thumbnail)
        }
        if (state.batch.isNotEmpty()) BatchBar(state, onAction, thumbnail)
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val photo: @Composable () -> Unit = {
                Column(
                    Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(16.dp)),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    when (preview) {
                        is Preview.Ready -> {
                            Box(Modifier.weight(1f)) {
                                PhotoPreview(preview.image, state.draft.stamp(), state.design, onAction, !state.busy, state.draft.crop)
                                if (state.updatingDesign || state.loadingMap) LinearProgressIndicator(Modifier.fillMaxWidth())
                            }
                            Row(
                                Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                TextButton(enabled = !state.busy, onClick = {
                                    focus.clearFocus()
                                    cropping = true
                                }) { Text(stringResource(R.string.crop)) }
                                PositionPicker(state.design.position, {
                                    onAction(EditorAction.Design(state.design.copy(position = it)))
                                }, !state.busy)
                                FilledTonalButton(onClick = {
                                    focus.clearFocus()
                                    collapsed = !collapsed
                                }, contentPadding = PaddingValues(horizontal = 12.dp)) {
                                    Text(stringResource(if (collapsed) R.string.show_tools else R.string.hide_tools))
                                }
                            }
                        }
                        Preview.Error -> Text(stringResource(R.string.load_failed), Modifier.padding(24.dp))
                        Preview.Loading -> Text(stringResource(R.string.loading))
                    }
                }
            }
            if (state.readingPhoto || collapsed && preview !is Preview.Error) {
                photo()
            } else if (maxWidth >= 640.dp && maxWidth > maxHeight) {
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    Box(Modifier.weight(1f)) { photo() }
                    controls.SaveableStateProvider("tools") {
                        EditorControls(state, onAction, onPickLogo, Modifier.weight(1f))
                    }
                }
            } else {
                val controlsHeight = (maxHeight * 0.55f).coerceAtMost(320.dp)
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Box(Modifier.weight(1f)) { photo() }
                    controls.SaveableStateProvider("tools") {
                        EditorControls(state, onAction, onPickLogo, Modifier.height(controlsHeight))
                    }
                }
            }
        }
    }
}

@ComposePreview(showSystemUi = true)
@Composable
private fun GeoStampHome() {
    GeoStampTheme {
        Surface(Modifier.fillMaxSize()) { Welcome {} }
    }
}

@ComposePreview(name = "Compact", widthDp = 360, heightDp = 720)
@ComposePreview(name = "Wide dark", widthDp = 800, heightDp = 360, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun EditorPreview() {
    val resources = LocalResources.current
    val photo = remember(resources) { resources.getDrawable(R.drawable.sample_hills, null).toBitmap(720, 840) }
    val details = sampleDetails()
    GeoStampTheme {
        Surface {
            Editor(EditorState(draft = Draft(details)), Preview.Ready(photo), {}, {}, {}, {})
        }
    }
}

@ComposePreview(name = "Large preview", widthDp = 360, heightDp = 720)
@Composable
private fun LargePreview() {
    val resources = LocalResources.current
    val photo = remember(resources) { resources.getDrawable(R.drawable.sample_hills, null).toBitmap(720, 1260) }
    GeoStampTheme {
        Surface {
            Editor(EditorState(draft = Draft(sampleDetails())), Preview.Ready(photo), {}, {}, {}, {}, initiallyCollapsed = true)
        }
    }
}

@Composable
private fun sampleDetails() = StampDetails(
    dateTime = LocalDateTime.of(2026, 10, 18, 6, 42),
    zone = ZoneId.of("Asia/Kolkata"),
    title = stringResource(R.string.sample_place),
    note = stringResource(R.string.sample_note),
    showCoordinates = true,
    latitude = "29.39",
    longitude = "79.45",
)

@Composable
private fun Welcome(onPick: () -> Unit) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Column(Modifier.widthIn(max = 420.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Image(painterResource(R.drawable.ic_geostamp), null, Modifier.size(40.dp))
                Text(stringResource(R.string.app_name), style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold)
            }
            Text(stringResource(R.string.tagline), style = MaterialTheme.typography.bodyLarge)
            Surface(shape = RoundedCornerShape(24.dp)) {
                Box(Modifier.fillMaxWidth().aspectRatio(1.08f), contentAlignment = Alignment.TopStart) {
                    val resources = LocalResources.current
                    val image = remember(resources) { resources.getDrawable(R.drawable.sample_hills, null).toBitmap(1080, 1000) }
                    PhotoPreview(image, sampleDetails().stamp(), StampDesign(), {}, false)
                    Surface(
                        Modifier.padding(12.dp), shape = RoundedCornerShape(16.dp),
                        color = Color(0xEE082E29), contentColor = Color.White,
                    ) {
                        Text(stringResource(R.string.sample_preview_label), Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                            color = Color(0xFFE1FFAB), style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
            Button(onClick = onPick, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) {
                Text(stringResource(R.string.choose_photo), style = MaterialTheme.typography.titleMedium)
            }
            Text(
                stringResource(R.string.privacy), Modifier.fillMaxWidth(),
                textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}
