package app.hearth.ui.household

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.hearth.data.model.Friend
import app.hearth.ui.common.Avatar
import app.hearth.ui.common.ConfirmDialog
import app.hearth.ui.common.shareText
import app.hearth.ui.common.sticker

/** Which other households we swap recipes with, and connecting one. */
@Composable
internal fun FriendsCard(vm: HouseholdViewModel) {
    val friends by vm.friends.collectAsStateWithLifecycle()
    val code by vm.friendCode.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    var entering by rememberSaveable { mutableStateOf(false) }
    var leaving by remember { mutableStateOf<Friend?>(null) }

    Box(Modifier.fillMaxWidth().sticker(MaterialTheme.colorScheme.surfaceContainerLowest, offset = 3.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Swap recipes with another household", style = MaterialTheme.typography.titleMedium)
            Text(
                "For family and friends who have their own household on this Hearth. You can send each other recipes; " +
                    "they don't see your recipe book, lists or anything else.",
                style = MaterialTheme.typography.bodyMedium,
            )
            friends.orEmpty().forEach { f ->
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Avatar(f.name, f.id)
                    Column(Modifier.weight(1f)) {
                        Text(f.name, style = MaterialTheme.typography.bodyLarge)
                        if (f.people.isNotEmpty()) {
                            Text(f.peopleLabel, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    TextButton(onClick = { leaving = f }) { Text("Disconnect") }
                }
            }
            code?.let { c ->
                Text("Give them this code. They enter it here, on their own Household page. It works once, for a week.",
                    style = MaterialTheme.typography.bodyMedium)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(c, style = MaterialTheme.typography.headlineSmall, modifier = Modifier.weight(1f))
                    IconButton(onClick = { clipboard.setText(AnnotatedString(c)) }) { Icon(Icons.Outlined.ContentCopy, "Copy the code") }
                    IconButton(onClick = {
                        shareText(context, "Swap recipes on Hearth",
                            "Let's swap recipes on Hearth: open Household, Swap recipes, choose Enter a code and type $c")
                    }) { Icon(Icons.Outlined.Share, "Share the code") }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (code == null) OutlinedButton(onClick = vm::makeFriendCode) { Text("Make a code") }
                OutlinedButton(onClick = { entering = true }) { Text("Enter a code") }
            }
        }
    }

    ConfirmDialog(
        leaving?.let { "Stop swapping recipes with ${it.name}?" }, "Disconnect",
        onDismiss = { leaving = null }, onYes = { leaving?.let { vm.disconnectFriend(it) } },
        detail = "Recipes you've kept stay; those still waiting are taken back.",
    )
    if (entering) {
        var typed by rememberSaveable { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { entering = false },
            title = { Text("The other household's code") },
            text = {
                OutlinedTextField(
                    typed, { typed = it }, singleLine = true, placeholder = { Text("ABCD-EFGH") },
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters, autoCorrectEnabled = false),
                )
            },
            confirmButton = {
                TextButton(onClick = { entering = false; vm.connectFriend(typed) }, enabled = typed.isNotBlank()) { Text("Connect") }
            },
            dismissButton = { TextButton(onClick = { entering = false }) { Text("Cancel") } },
        )
    }
}
