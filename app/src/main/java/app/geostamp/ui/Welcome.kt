package app.geostamp.ui

import android.content.res.Configuration
import androidx.annotation.DrawableRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.geostamp.R
import app.geostamp.editor.EditorAction
import app.geostamp.editor.EditorState

@Composable
internal fun Welcome(
    state: EditorState, onPick: (PhotoRequest) -> Unit, onAction: (EditorAction) -> Unit, debugPlan: DebugPlan? = null,
) {
    var library by rememberSaveable { mutableStateOf<Library?>(null) }
    var help by rememberSaveable { mutableStateOf(false) }
    library?.let { LibraryDialog(it, state, onAction, onPick) { library = null } }
    if (help) HelpDialog({ help = false }, debugPlan)
    val actions: @Composable (Modifier) -> Unit = { modifier ->
        PhotoActions(state, onPick, onAction, { library = it }, modifier)
    }
    BoxWithConstraints(Modifier.fillMaxSize().padding(horizontal = 20.dp), contentAlignment = Alignment.Center) {
        val content = Modifier.verticalScroll(rememberScrollState()).padding(vertical = 16.dp)
        if (maxWidth >= 540.dp && maxWidth > maxHeight) {
            Row(
                Modifier.widthIn(max = 920.dp).fillMaxWidth().then(content),
                horizontalArrangement = Arrangement.spacedBy(24.dp),
            ) {
                WelcomeHeader({ help = true }, Modifier.weight(1f).heightIn(min = 260.dp))
                actions(Modifier.weight(1.1f).align(Alignment.CenterVertically))
            }
        } else {
            val headerHeight = if (maxHeight < 520.dp) 176.dp else (maxHeight * 0.4f).coerceAtMost(304.dp)
            Column(
                Modifier.widthIn(max = 460.dp).fillMaxWidth().then(content),
                verticalArrangement = Arrangement.spacedBy(24.dp),
            ) {
                WelcomeHeader({ help = true }, Modifier.fillMaxWidth().heightIn(min = headerHeight))
                actions(Modifier.fillMaxWidth())
            }
        }
    }
}

@Composable
private fun WelcomeHeader(onHelp: () -> Unit, modifier: Modifier) {
    Box(modifier.clip(RoundedCornerShape(20.dp)), contentAlignment = Alignment.BottomStart) {
        Image(
            painterResource(R.drawable.topography), contentDescription = null,
            modifier = Modifier.matchParentSize(), contentScale = ContentScale.Crop, alignment = BiasAlignment(0.4f, -1f),
        )
        IconButton(
            onClick = onHelp,
            modifier = Modifier.align(Alignment.TopEnd).padding(8.dp).size(48.dp)
                .background(Color.Black.copy(alpha = 0.35f), CircleShape),
        ) {
            Icon(painterResource(R.drawable.ic_help), stringResource(R.string.help), tint = Color.White)
        }
        val markerSpace = 88.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)
        Column(Modifier.padding(start = 22.dp, end = 22.dp, top = markerSpace, bottom = 22.dp)) {
            Text(
                stringResource(R.string.app_name), color = Color.White, style = MaterialTheme.typography.displaySmall,
                fontWeight = FontWeight.Bold, letterSpacing = (-1).sp,
            )
            Text(
                stringResource(R.string.tagline), Modifier.padding(top = 6.dp), color = Color(0xFFE3F0EB),
                style = MaterialTheme.typography.bodyMedium.copy(lineBreak = LineBreak.Heading),
            )
        }
    }
}

@Composable
private fun PhotoActions(
    state: EditorState,
    onPick: (PhotoRequest) -> Unit,
    onAction: (EditorAction) -> Unit,
    onLibrary: (Library) -> Unit,
    modifier: Modifier,
) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        val pending = state.pending
        if (pending != null) PendingBanner(pending) { onAction(EditorAction.CancelQueued) }
        else ContinueCard(state, onAction) { onLibrary(Library.PROJECTS) }
        SourceButton(R.drawable.ic_gallery, stringResource(R.string.gallery), primary = true) {
            onPick(PhotoRequest.GALLERY)
        }
        SourceButton(R.drawable.ic_camera, stringResource(R.string.take_photo)) {
            onPick(PhotoRequest.CAMERA)
        }
        SourceButton(R.drawable.ic_stack, stringResource(R.string.batch_photos), hint = stringResource(R.string.batch_hint)) {
            onPick(PhotoRequest.BATCH)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            LibraryButton(stringResource(R.string.locations_button, state.places.size), Modifier.weight(1f)) {
                onLibrary(Library.LOCATIONS)
            }
            LibraryButton(stringResource(R.string.presets_button, state.presets.size), Modifier.weight(1f)) {
                onLibrary(Library.PRESETS)
            }
        }
        Row(
            Modifier.align(Alignment.CenterHorizontally).padding(top = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            val color = MaterialTheme.colorScheme.onSurfaceVariant
            Icon(painterResource(R.drawable.ic_shield), null, Modifier.size(16.dp), tint = color)
            Text(stringResource(R.string.privacy), color = color, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun SourceButton(
    @DrawableRes icon: Int,
    label: String,
    primary: Boolean = false,
    hint: String? = null,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Button(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth().heightIn(min = 64.dp),
        shape = RoundedCornerShape(14.dp),
        colors = if (primary) ButtonDefaults.buttonColors() else
            ButtonDefaults.buttonColors(containerColor = colors.surfaceContainer, contentColor = colors.onSurface),
        border = if (primary) null else BorderStroke(1.dp, colors.outline.copy(alpha = 0.32f)),
        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 14.dp),
    ) {
        Icon(painterResource(icon), null, Modifier.size(24.dp))
        Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
            Text(label, style = MaterialTheme.typography.titleMedium)
            if (hint != null) {
                Text(hint, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            }
        }
        Icon(painterResource(R.drawable.ic_forward), null, Modifier.size(20.dp))
    }
}

@Preview(name = "Home", widthDp = 360, heightDp = 720)
@Preview(name = "Wide dark home", widthDp = 800, heightDp = 360, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun GeoStampHome() {
    GeoStampTheme {
        Surface(Modifier.fillMaxSize()) { Welcome(EditorState(), {}, {}) }
    }
}
