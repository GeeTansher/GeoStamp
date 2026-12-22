package app.geostamp.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.geostamp.R

// Debug builds only: pretend to be on the free plan so its limits can be tried before billing exists.
class DebugPlan(val free: Boolean, val onChange: (Boolean) -> Unit)

// A short, friendly tour for first-time users: what the app does, how, and what happens to their data.
@Composable
internal fun HelpDialog(close: () -> Unit, debugPlan: DebugPlan? = null) {
    AlertDialog(
        onDismissRequest = close,
        title = { Text(stringResource(R.string.help_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Text(stringResource(R.string.help_intro), style = MaterialTheme.typography.bodyLarge)
                HelpSection(R.string.help_steps_title) {
                    listOf(R.string.help_step_1, R.string.help_step_2, R.string.help_step_3, R.string.help_step_4)
                        .forEachIndexed { index, line -> Step(index + 1, stringResource(line)) }
                }
                HelpSection(R.string.help_more_title) {
                    listOf(
                        R.string.help_more_locations, R.string.help_more_presets, R.string.help_more_favourites,
                        R.string.help_more_projects, R.string.help_more_multiple,
                    ).forEach { Text("•  " + stringResource(it), style = MaterialTheme.typography.bodyMedium) }
                }
                HelpSection(R.string.help_privacy_title) {
                    Text(stringResource(R.string.help_privacy), style = MaterialTheme.typography.bodyMedium)
                }
                if (debugPlan != null) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text(stringResource(R.string.debug_free_plan), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                        Switch(debugPlan.free, debugPlan.onChange)
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = close) { Text(stringResource(R.string.got_it)) } },
    )
}

@Composable
private fun HelpSection(title: Int, content: @Composable ColumnScope.() -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            stringResource(title), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.primary,
        )
        content()
    }
}

@Composable
private fun Step(number: Int, text: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.Top) {
        Surface(shape = MaterialTheme.shapes.small, color = MaterialTheme.colorScheme.primaryContainer) {
            Text(
                number.toString(), Modifier.widthIn(min = 24.dp).padding(horizontal = 6.dp, vertical = 1.dp),
                style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onPrimaryContainer,
            )
        }
        Text(text, style = MaterialTheme.typography.bodyMedium)
    }
}
