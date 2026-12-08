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
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn

class HouseholdViewModel(private val c: AppContainer, private val s: Session) : HearthViewModel() {
    val household: StateFlow<Household?> = c.households.household(s.householdId)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    val claudeKey: StateFlow<String?> = c.settings.claudeApiKey
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    fun rename(name: String) = launchSafely { c.households.rename(s.householdId, name) }
    fun newCode() = launchSafely { household.value?.let { c.households.regenerateInviteCode(it); say("New invite code made; the old one no longer works") } }
    fun saveKey(key: String) = launchSafely {
        c.settings.setClaudeApiKey(key)
        say(if (key.isBlank()) "Claude key removed" else "Claude key saved on this phone")
    }
    fun leave() = launchSafely { c.households.leave(s.householdId, s.uid) }
    fun signOut() = c.auth.signOut()
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HouseholdScreen() {
    val session = LocalSession.current
    val vm = hearthViewModel { HouseholdViewModel(it, session) }
    val household by vm.household.collectAsStateWithLifecycle()
    val savedKey by vm.claudeKey.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    MessageEffect(vm, snackbar)
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current

    var renaming by rememberSaveable { mutableStateOf(false) }
    var confirmLeave by rememberSaveable { mutableStateOf(false) }
    var keyInput by rememberSaveable { mutableStateOf("") }
    var showKey by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(savedKey) { savedKey?.let { keyInput = it } }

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
            Card {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Invite someone", style = MaterialTheme.typography.titleMedium)
                    Text("They sign up in Hearth, choose \"Join household\" and enter this code.", style = MaterialTheme.typography.bodyMedium)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            h?.inviteCode.orEmpty(),
                            style = MaterialTheme.typography.headlineMedium,
                            fontFamily = FontFamily.Monospace,
                            modifier = Modifier.weight(1f),
                        )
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

            Card {
                Column(Modifier.padding(vertical = 8.dp)) {
                    Text("Members", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(16.dp, 8.dp))
                    h?.members?.entries?.sortedBy { it.value.lowercase() }?.forEach { (uid, name) ->
                        ListItem(
                            headlineContent = { Text(name.ifBlank { "Member" } + if (uid == session.uid) " (you)" else "") },
                            leadingContent = { Icon(Icons.Outlined.Person, null) },
                        )
                    }
                }
            }

            Card {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Recipe scanning with Claude", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "With a Claude API key, photographed recipes are read and tagged by Claude, which handles " +
                            "handwriting and tricky layouts far better than on-device reading. The key is kept on this " +
                            "phone only; photos you scan are sent to Anthropic's API. Get a key at console.anthropic.com.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    OutlinedTextField(
                        value = keyInput, onValueChange = { keyInput = it.trim() },
                        label = { Text("Claude API key") }, singleLine = true,
                        visualTransformation = if (showKey) VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = {
                            IconButton(onClick = { showKey = !showKey }) {
                                Icon(if (showKey) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility, if (showKey) "Hide key" else "Show key")
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { vm.saveKey(keyInput) }, enabled = keyInput != savedKey) { Text("Save key") }
                        if (!savedKey.isNullOrBlank()) {
                            OutlinedButton(onClick = { keyInput = ""; vm.saveKey("") }) { Text("Remove") }
                        }
                    }
                }
            }

            HorizontalDivider()
            Text("Signed in as ${session.displayName}", style = MaterialTheme.typography.bodyMedium)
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
