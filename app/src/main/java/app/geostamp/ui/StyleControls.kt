package app.geostamp.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.OpenDocument
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview as ComposePreview
import androidx.compose.ui.unit.dp
import app.geostamp.R
import app.geostamp.access.PremiumFeature
import app.geostamp.access.free
import app.geostamp.editor.EditorAction
import app.geostamp.editor.EditorState
import app.geostamp.stamp.*
import kotlin.math.roundToInt

@Composable
fun StyleControls(state: EditorState, onAction: (EditorAction) -> Unit, onPickLogo: () -> Unit) {
    var section by rememberSaveable { mutableIntStateOf(0) }
    val design = state.design
    val style = design.style
    val position = design.position
    val fontPicker = rememberLauncherForActivityResult(OpenDocument()) { uri ->
        if (uri != null) onAction(EditorAction.ImportFont(uri))
    }
    fun change(style: StampStyle, continuous: Boolean = false) {
        onAction(EditorAction.Design(design.copy(style = style), continuous))
    }
    fun move(value: StampPosition, continuous: Boolean = false) {
        onAction(EditorAction.Design(design.copy(position = value), continuous))
    }
    val finish = { onAction(EditorAction.Finish) }
    val assets = LocalResources.current.assets
    val fontFamilies = remember(assets) {
        val faces = StampTypefaces.bundled(assets)
        StampFont.entries.map { FontFamily(faces.face(it, bold = false)) }
    }
    Choices(R.array.style_sections, section) { section = it }
    if (state.batch.isNotEmpty()) {
        OutlinedButton(
            onClick = { onAction(EditorAction.CopyStyleToAll) },
            enabled = !state.busy,
            modifier = Modifier.fillMaxWidth(),
        ) { Text(stringResource(R.string.copy_style_to_all)) }
    }
    when (section) {
        0 -> {
            val styles = PremiumFeature.ALL_STYLES in state.unlocked
            Choices(R.array.templates, style.template.ordinal, locked = { !styles && !StampTemplate.entries[it].free }) {
                change(style.copy(template = StampTemplate.entries[it]))
            }
            Choices(R.array.palettes, style.palette.ordinal, palettes = true, locked = { !styles && !StampPalette.entries[it].free }) {
                change(style.copy(palette = StampPalette.entries[it]))
            }
            Choices(R.array.fonts, if (design.customFont == null) style.font.ordinal else -1, families = fontFamilies, perRow = 3,
                locked = { !styles && !StampFont.entries[it].free }) {
                onAction(EditorAction.Design(design.copy(style = style.copy(font = StampFont.entries[it]), customFont = null)))
            }
            val ownFonts = PremiumFeature.CUSTOM_FONT in state.unlocked
            TextButton(onClick = {
                if (ownFonts) {
                    fontPicker.launch(arrayOf("font/ttf", "font/otf", "application/x-font-ttf", "application/x-font-opentype", "application/octet-stream"))
                } else {
                    onAction(EditorAction.Locked(PremiumFeature.CUSTOM_FONT))
                }
            }, enabled = !state.busy) {
                if (!ownFonts) {
                    LockIcon()
                    Spacer(Modifier.width(6.dp))
                }
                Text(stringResource(if (design.customFont == null) R.string.import_font else R.string.change_font))
            }
            Adjustment(R.string.text_size, style.textScale, StampStyle.TEXT_RANGE, finish) {
                change(style.copy(textScale = it), true)
            }
            Adjustment(R.string.opacity, style.opacity, StampStyle.OPACITY_RANGE, finish) {
                change(style.copy(opacity = it), true)
            }
        }
        1 -> {
            Text(stringResource(R.string.pinch_hint), style = MaterialTheme.typography.bodySmall)
            Adjustment(R.string.stamp_size, position.scale, StampPosition.SCALE_RANGE, finish) {
                move(position.copy(scale = it), true)
            }
            Adjustment(R.string.rotation, position.rotation, -180f..180f, finish, degrees = true) {
                move(position.copy(rotation = it.roundToInt().toFloat()), true)
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                TextButton(onClick = { move(position.transformed(1f, -90f)) }) { Text("-90\u00b0") }
                TextButton(onClick = { move(position.copy(scale = 1f, rotation = 0f)) }) { Text(stringResource(R.string.reset)) }
                TextButton(onClick = { move(position.transformed(1f, 90f)) }) { Text("+90\u00b0") }
            }
        }
        2 -> {
            val customised = design.logo != null || style.brand.isNotBlank() || !style.showBadge
            if (PremiumFeature.CUSTOM_BRANDING !in state.unlocked && !customised) {
                Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.secondaryContainer) {
                    Row(Modifier.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        LockIcon()
                        Text(stringResource(R.string.branding_premium), style = MaterialTheme.typography.bodyMedium)
                    }
                }
                return
            }
            StampSwitch(R.string.show_badge, style.showBadge) { change(style.copy(showBadge = it)) }
            if (!style.showBadge) return
            OutlinedTextField(
                value = style.brand, singleLine = true, modifier = Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.badge_name)) },
                onValueChange = {
                    if (it.length <= StampStyle.BRAND_LIMIT) change(style.copy(brand = it.replace("\n", "").replace("\r", "")))
                },
            )
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                FilledTonalButton(onClick = onPickLogo, enabled = !state.busy) {
                    Text(stringResource(if (design.logo == null) R.string.choose_logo else R.string.change_logo))
                }
                if (design.logo != null) {
                    TextButton(onClick = { onAction(EditorAction.Design(design.copy(logo = null))) }) {
                        Text(stringResource(R.string.remove_logo))
                    }
                }
            }
            Adjustment(R.string.logo_size, style.logoScale, StampStyle.LOGO_RANGE, finish) {
                change(style.copy(logoScale = it), true)
            }
        }
        3 -> PresetControls(state, onAction)
    }
}

@Composable
private fun Choices(
    labels: Int, selected: Int, palettes: Boolean = false, families: List<FontFamily>? = null,
    perRow: Int = 4, locked: (Int) -> Boolean = { false }, onSelect: (Int) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val names = stringArrayResource(labels)
    // Rows of equal-width chips, so long lists wrap instead of squeezing every label.
    Column(Modifier.fillMaxWidth().selectableGroup(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        names.indices.chunked(perRow).forEach { row ->
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                for (index in row) {
                    val active = selected == index
                    val palette = if (palettes) StampPalette.entries[index] else null
                    Surface(
                        modifier = Modifier.weight(1f).fillMaxHeight().selectable(active, role = Role.RadioButton) { onSelect(index) },
                        shape = RoundedCornerShape(12.dp),
                        color = palette?.let { Color(it.background) } ?: if (active) colors.primary else colors.surfaceContainer,
                        contentColor = palette?.let { Color(it.text) } ?: if (active) colors.onPrimary else colors.onSurface,
                    ) {
                        Row(
                            Modifier.heightIn(min = 48.dp).padding(horizontal = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (locked(index)) LockIcon()
                            Text(if (palettes && active) "\u2713 ${names[index]}" else names[index], fontFamily = families?.getOrNull(index),
                                textAlign = TextAlign.Center, style = MaterialTheme.typography.labelLarge)
                        }
                    }
                }
                repeat(perRow - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun LockIcon() {
    Icon(painterResource(R.drawable.ic_lock), stringResource(R.string.premium), Modifier.size(14.dp))
}

@Composable
private fun Adjustment(
    title: Int, value: Float, range: ClosedFloatingPointRange<Float>, finish: () -> Unit,
    degrees: Boolean = false, change: (Float) -> Unit,
) {
    val label = stringResource(title)
    Column {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(label, style = MaterialTheme.typography.labelLarge)
            Text(if (degrees) "${value.roundToInt()}\u00b0" else "${(value * 100).roundToInt()}%")
        }
        val slider = rememberSliderState(value = value, trackRange = range)
        SideEffect { slider.value = value }
        Slider(slider, change, Modifier.semantics { contentDescription = label }, onValueChangeFinished = finish)
    }
}

@Composable
private fun PresetControls(state: EditorState, onAction: (EditorAction) -> Unit) {
    var name by rememberSaveable { mutableStateOf("") }
    var deleting by rememberSaveable { mutableStateOf<String?>(null) }
    val clean = name.trim()
    Text(stringResource(R.string.preset_hint), style = MaterialTheme.typography.bodySmall)
    state.presetLimit?.let {
        Text(stringResource(R.string.presets_free_plan, it, state.presets.size), style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
            value = name, singleLine = true, modifier = Modifier.weight(1f),
            label = { Text(stringResource(R.string.preset_name)) },
            onValueChange = { if (it.length <= PresetStore.NAME_LIMIT) name = it },
        )
        FilledTonalButton(
            enabled = clean.isNotEmpty() && !state.busy,
            onClick = { onAction(EditorAction.SavePreset(clean)) },
        ) { Text(stringResource(if (clean in state.presets) R.string.replace else R.string.save)) }
    }
    var query by rememberSaveable { mutableStateOf("") }
    if (state.presets.size > 5) {
        OutlinedTextField(
            value = query, onValueChange = { query = it }, singleLine = true, modifier = Modifier.fillMaxWidth(),
            label = { Text(stringResource(R.string.search_presets)) },
        )
    }
    state.presets.filter { it.contains(query, true) }.forEach { preset ->
        Row(verticalAlignment = Alignment.CenterVertically) {
            FavoriteButton(preset, preset in state.favoritePresets, !state.busy) {
                onAction(EditorAction.ToggleFavoritePreset(preset))
            }
            OutlinedButton(
                onClick = { onAction(EditorAction.LoadPreset(preset)) },
                modifier = Modifier.weight(1f), enabled = !state.busy,
            ) { Text(preset, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            TextButton(onClick = { deleting = preset }, enabled = !state.busy) { Text(stringResource(R.string.delete)) }
        }
    }
    deleting?.let { preset ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text(stringResource(R.string.confirm_delete, preset)) },
            confirmButton = {
                TextButton(onClick = { onAction(EditorAction.DeletePreset(preset)); deleting = null }) {
                    Text(stringResource(R.string.delete))
                }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

@ComposePreview(widthDp = 360)
@Composable
private fun StylePreview() {
    GeoStampTheme {
        Surface {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                StyleControls(EditorState(), {}, {})
            }
        }
    }
}
