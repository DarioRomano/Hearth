package app.hearth.ui.household

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.hearth.AppContainer
import app.hearth.data.model.Household
import app.hearth.ui.common.HearthViewModel
import app.hearth.ui.common.LocalSession
import app.hearth.ui.common.MessageEffect
import app.hearth.ui.common.Session
import app.hearth.ui.common.hearthViewModel
import app.hearth.ui.common.shareText
import app.hearth.ui.common.sticker
import androidx.compose.ui.draw.rotate
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn

class HouseholdViewModel(private val c: AppContainer, private val s: Session) : HearthViewModel() {
    val household: StateFlow<Household?> = c.households.household(s.householdId)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    /** Null until the server has answered. */
    val scanOnServer = MutableStateFlow<Boolean?>(null)
    val serverUrl: String = c.auth.serverUrl

    init {
        launchSafely { scanOnServer.value = c.auth.serverConfig().scanEnabled }
    }

    fun rename(name: String) = launchSafely { c.households.rename(s.householdId, name) }
    fun renameMe(name: String) = launchSafely { c.auth.rename(s.uid, name); say("Name changed") }
    fun newCode() = launchSafely { c.households.regenerateInviteCode(); say("New invite code made; the old one no longer works") }
    fun leave() = launchSafely { c.households.leave() }
    fun signOut() = c.auth.signOut()
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HouseholdScreen() {
    val session = LocalSession.current
    val vm = hearthViewModel { HouseholdViewModel(it, session) }
    val household by vm.household.collectAsStateWithLifecycle()
    val scanOnServer by vm.scanOnServer.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    MessageEffect(vm, snackbar)
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current

    var renaming by rememberSaveable { mutableStateOf(false) }
    var confirmLeave by rememberSaveable { mutableStateOf(false) }
    var renamingMe by rememberSaveable { mutableStateOf(false) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(household?.name ?: "Household") },
                actions = { IconButton(onClick = { renaming = true }) { Icon(Icons.Outlined.Edit, "Rename household") } },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).imePadding().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            val h = household
            androidx.compose.foundation.layout.Box(Modifier.fillMaxWidth().sticker(MaterialTheme.colorScheme.surfaceContainerLowest, offset = 3.dp)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Invite someone", style = MaterialTheme.typography.titleMedium)
                    Text("They sign up in Hearth, choose \"Join household\" and enter this code.", style = MaterialTheme.typography.bodyMedium)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        androidx.compose.foundation.layout.Box(Modifier.weight(1f)) {
                            Text(
                                h?.inviteCode.orEmpty(),
                                style = MaterialTheme.typography.headlineMedium,
                                letterSpacing = androidx.compose.ui.unit.TextUnit(3f, androidx.compose.ui.unit.TextUnitType.Sp),
                                modifier = Modifier.rotate(-2f)
                                    .sticker(app.hearth.ui.common.Magnet.Butter.strong, androidx.compose.foundation.shape.RoundedCornerShape(4.dp), offset = 3.dp)
                                    .padding(16.dp, 8.dp),
                            )
                        }
                        IconButton(onClick = { clipboard.setText(AnnotatedString(h?.inviteCode.orEmpty())) }) {
                            Icon(Icons.Outlined.ContentCopy, "Copy code")
                        }
                        IconButton(onClick = {
                            shareText(
                                context, "Join our household on Hearth",
                                "Join \"${h?.name}\" on Hearth: open the app, choose Join household and enter ${h?.inviteCode}",
                            )
                        }) { Icon(Icons.Outlined.Share, "Share code") }
                        IconButton(onClick = vm::newCode) { Icon(Icons.Outlined.Refresh, "Make a new code") }
                    }
                }
            }

            androidx.compose.foundation.layout.Box(Modifier.fillMaxWidth().sticker(MaterialTheme.colorScheme.surfaceContainerLowest, offset = 3.dp)) {
                Column(Modifier.padding(vertical = 8.dp)) {
                    Text("People", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(16.dp, 8.dp))
                    h?.members?.entries?.sortedBy { it.value.lowercase() }?.forEach { (uid, name) ->
                        ListItem(
                            headlineContent = { Text(name.ifBlank { "Member" } + if (uid == session.uid) " (you)" else "") },
                            leadingContent = { app.hearth.ui.common.Avatar(name.ifBlank { "?" }, uid) },
                            colors = androidx.compose.material3.ListItemDefaults.colors(containerColor = androidx.compose.ui.graphics.Color.Transparent),
                        )
                    }
                }
            }

            androidx.compose.foundation.layout.Box(Modifier.fillMaxWidth().sticker(MaterialTheme.colorScheme.surfaceContainerLowest, offset = 3.dp)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Recipe scanning", style = MaterialTheme.typography.titleMedium)
                    Text(
                        when (scanOnServer) {
                            true -> "Photos are read by Claude on your Hearth server, which handles handwriting and messy layouts well."
                            false -> "Photos are read on this phone. For more accurate reading and tagging, whoever runs the NAS " +
                                "can add an Anthropic API key on Hearth's admin page (Collections, settings)."
                            null -> "Checking the server…"
                        },
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }

            HorizontalDivider()
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "Signed in as ${session.displayName} on ${vm.serverUrl.removePrefix("http://")}",
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = { renamingMe = true }) { Text("Change name") }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = vm::signOut) { Text("Sign out") }
                TextButton(onClick = { confirmLeave = true }) { Text("Leave household", color = MaterialTheme.colorScheme.error) }
            }
        }
    }

    if (renaming) {
        var name by rememberSaveable { mutableStateOf(household?.name.orEmpty()) }
        AlertDialog(
            onDismissRequest = { renaming = false },
            title = { Text("Rename household") },
            text = { OutlinedTextField(name, { name = it }, singleLine = true) },
            confirmButton = { TextButton(onClick = { renaming = false; vm.rename(name) }, enabled = name.isNotBlank()) { Text("Save") } },
            dismissButton = { TextButton(onClick = { renaming = false }) { Text("Cancel") } },
        )
    }
    if (renamingMe) {
        var name by rememberSaveable { mutableStateOf(session.displayName) }
        AlertDialog(
            onDismissRequest = { renamingMe = false },
            title = { Text("Your name") },
            text = { OutlinedTextField(name, { name = it }, singleLine = true) },
            confirmButton = { TextButton(onClick = { renamingMe = false; vm.renameMe(name) }, enabled = name.isNotBlank()) { Text("Save") } },
            dismissButton = { TextButton(onClick = { renamingMe = false }) { Text("Cancel") } },
        )
    }
    if (confirmLeave) {
        AlertDialog(
            onDismissRequest = { confirmLeave = false },
            title = { Text("Leave ${household?.name}?") },
            text = { Text("You'll lose access to its lists, notes and recipes until someone invites you back.") },
            confirmButton = { TextButton(onClick = { confirmLeave = false; vm.leave() }) { Text("Leave") } },
            dismissButton = { TextButton(onClick = { confirmLeave = false }) { Text("Cancel") } },
        )
    }
}
