package app.geostamp.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.geostamp.R
import app.geostamp.stamp.StampPosition

@Composable
fun PositionPicker(position: StampPosition, onMove: (StampPosition) -> Unit, enabled: Boolean) {
    var open by rememberSaveable { mutableStateOf(false) }
    TextButton(onClick = { open = true }, enabled = enabled) {
        Text(stringResource(R.string.position_hint))
    }
    if (!open) return
    val labels = stringArrayResource(R.array.stamp_positions)
    val colors = MaterialTheme.colorScheme
    AlertDialog(
        onDismissRequest = { open = false },
        title = { Text(stringResource(R.string.position_title)) },
        text = {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).selectableGroup(),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                repeat(3) { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        repeat(3) { column ->
                            val target = position.copy(x = column / 2f, y = row / 2f)
                            val label = labels[row * 3 + column]
                            val selected = target == position
                            Box(
                                Modifier.weight(1f).height(48.dp)
                                    .background(if (selected) colors.primary else colors.surfaceVariant, RoundedCornerShape(12.dp))
                                    .semantics { contentDescription = label }
                                    .selectable(selected, role = Role.RadioButton) {
                                        onMove(target)
                                        open = false
                                    },
                                contentAlignment = Alignment.Center,
                            ) {
                                Box(Modifier.size(12.dp).background(if (selected) colors.onPrimary else colors.primary, CircleShape))
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                onMove(position.copy(x = 0f, y = 1f))
                open = false
            }) { Text(stringResource(R.string.reset_position)) }
        },
        dismissButton = { TextButton(onClick = { open = false }) { Text(stringResource(R.string.cancel)) } },
    )
}
