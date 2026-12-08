package app.hearth.ui.lists

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/** Create or edit a list: its name and whether the household can see it. */
@Composable
fun ListSettingsDialog(
    title: String,
    initialName: String,
    initialShared: Boolean,
    confirmLabel: String,
    onConfirm: (name: String, shared: Boolean) -> Unit,
    onDismiss: () -> Unit,
    canChangeSharing: Boolean = true,
) {
    var name by rememberSaveable { mutableStateOf(initialName) }
    var shared by rememberSaveable { mutableStateOf(initialShared) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = name, onValueChange = { name = it },
                    label = { Text("Name") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                )
                SharedSwitch(shared, enabled = canChangeSharing) { shared = it }
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(name, shared) }, enabled = name.isNotBlank()) { Text(confirmLabel) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
fun SharedSwitch(shared: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f)) {
            Text("Share with household", style = MaterialTheme.typography.bodyLarge)
            Text(
                when {
                    !enabled -> "Only the person who made it can change this"
                    shared -> "Everyone in the household can see and edit it"
                    else -> "Only you can see it"
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(checked = shared, onCheckedChange = onChange, enabled = enabled)
    }
}

/** Edit an item's name and quantity. */
@Composable
fun ItemDialog(
    initialName: String,
    initialQuantity: String,
    onConfirm: (name: String, quantity: String) -> Unit,
    onDismiss: () -> Unit,
) {
    var name by rememberSaveable { mutableStateOf(initialName) }
    var quantity by rememberSaveable { mutableStateOf(initialQuantity) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Edit item") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(name, { name = it }, label = { Text("Item") }, singleLine = true)
                OutlinedTextField(quantity, { quantity = it }, label = { Text("Quantity") }, singleLine = true)
            }
        },
        confirmButton = { TextButton(onClick = { onConfirm(name, quantity) }, enabled = name.isNotBlank()) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
