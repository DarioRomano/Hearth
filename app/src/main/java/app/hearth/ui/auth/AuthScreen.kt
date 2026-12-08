package app.hearth.ui.auth

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.SoupKitchen
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Tab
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
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.hearth.data.AuthRepository
import app.hearth.ui.common.HearthViewModel
import app.hearth.ui.common.MessageEffect
import app.hearth.ui.common.hearthViewModel
import kotlinx.coroutines.flow.MutableStateFlow

class AuthViewModel(private val auth: AuthRepository) : HearthViewModel() {
    val busy = MutableStateFlow(false)

    fun signIn(email: String, password: String) = run { auth.signIn(email, password) }
    fun register(name: String, email: String, password: String) = run { auth.register(name, email, password) }
    fun resetPassword(email: String) = launchSafely {
        if (email.isBlank()) { say("Enter your email first"); return@launchSafely }
        auth.sendPasswordReset(email)
        say("Password reset email sent")
    }

    private fun run(block: suspend () -> Unit) = launchSafely {
        busy.value = true
        try { block() } finally { busy.value = false }
    }
}

@Composable
fun AuthScreen() {
    val vm = hearthViewModel { AuthViewModel(it.auth) }
    val busy by vm.busy.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    MessageEffect(vm, snackbar)

    var registering by rememberSaveable { mutableStateOf(false) }
    var name by rememberSaveable { mutableStateOf("") }
    var email by rememberSaveable { mutableStateOf("") }
    var password by rememberSaveable { mutableStateOf("") }

    Scaffold(snackbarHost = { SnackbarHost(snackbar) }) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Icon(
                Icons.Outlined.SoupKitchen,
                contentDescription = null,
                modifier = Modifier.padding(top = 32.dp).size(72.dp),
                tint = MaterialTheme.colorScheme.primary,
            )
            Text("Hearth", style = MaterialTheme.typography.displaySmall)
            Text(
                "Recipes, shopping lists and notes for your whole household.",
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            PrimaryTabRow(selectedTabIndex = if (registering) 1 else 0) {
                Tab(selected = !registering, onClick = { registering = false }, text = { Text("Sign in") })
                Tab(selected = registering, onClick = { registering = true }, text = { Text("Create account") })
            }
            if (registering) {
                OutlinedTextField(
                    value = name, onValueChange = { name = it },
                    label = { Text("Your name") }, singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            OutlinedTextField(
                value = email, onValueChange = { email = it },
                label = { Text("Email") }, singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email, imeAction = ImeAction.Next),
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = password, onValueChange = { password = it },
                label = { Text("Password") }, singleLine = true,
                supportingText = if (registering) ({ Text("At least 6 characters") }) else null,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
                modifier = Modifier.fillMaxWidth(),
            )
            val canSubmit = email.isNotBlank() && password.length >= 6 && (!registering || name.isNotBlank())
            Button(
                onClick = { if (registering) vm.register(name, email, password) else vm.signIn(email, password) },
                enabled = canSubmit && !busy,
                modifier = Modifier.fillMaxWidth(),
            ) {
                if (busy) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                else Text(if (registering) "Create account" else "Sign in")
            }
            if (!registering) {
                TextButton(onClick = { vm.resetPassword(email) }) { Text("Forgot password?") }
            }
        }
    }
}
