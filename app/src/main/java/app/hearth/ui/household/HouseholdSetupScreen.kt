package app.hearth.ui.household

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.hearth.data.AuthRepository
import app.hearth.data.HouseholdRepository
import app.hearth.ui.common.HearthViewModel
import app.hearth.ui.common.MessageEffect
import app.hearth.ui.common.hearthViewModel
import kotlinx.coroutines.flow.MutableStateFlow

class HouseholdSetupViewModel(
    private val households: HouseholdRepository,
    private val auth: AuthRepository,
) : HearthViewModel() {
    val busy = MutableStateFlow(false)

    fun create(uid: String, displayName: String, name: String) = busyLaunch {
        households.create(name, uid, displayName)
    }

    fun join(uid: String, displayName: String, code: String) = busyLaunch {
        households.join(code, uid, displayName)
    }

    fun signOut() = auth.signOut()

    private fun busyLaunch(block: suspend () -> Unit) = launchSafely {
        busy.value = true
        try { block() } finally { busy.value = false }
    }
}

@Composable
fun HouseholdSetupScreen(uid: String, displayName: String) {
    val vm = hearthViewModel { HouseholdSetupViewModel(it.households, it.auth) }
    val busy by vm.busy.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    MessageEffect(vm, snackbar)
    var householdName by rememberSaveable { mutableStateOf("") }
    var code by rememberSaveable { mutableStateOf("") }

    Scaffold(snackbarHost = { SnackbarHost(snackbar) }) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).imePadding().verticalScroll(rememberScrollState()).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text("Welcome, ${displayName.ifBlank { "there" }}", style = MaterialTheme.typography.headlineMedium)
            Text(
                "Everything in Hearth belongs to a household: the people you cook and shop with.",
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Card {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("Start a household", style = MaterialTheme.typography.titleMedium)
                    OutlinedTextField(
                        value = householdName, onValueChange = { householdName = it },
                        label = { Text("Name, e.g. \"The Romanos\"") }, singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Button(
                        onClick = { vm.create(uid, displayName, householdName) },
                        enabled = householdName.isNotBlank() && !busy,
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("Create household") }
                }
            }
            Card {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("Join one", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "Ask someone in the household for the invite code on their Household tab.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    OutlinedTextField(
                        value = code, onValueChange = { code = it.uppercase().take(8) },
                        label = { Text("Invite code") }, singleLine = true,
                        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    FilledTonalButton(
                        onClick = { vm.join(uid, displayName, code) },
                        enabled = code.length >= 6 && !busy,
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("Join household") }
                }
            }
            TextButton(onClick = vm::signOut) { Text("Sign out") }
        }
    }
}
