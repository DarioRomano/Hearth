package app.hearth.ui.auth

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import app.hearth.R
import app.hearth.ui.common.Doodle
import app.hearth.ui.common.Magnet
import app.hearth.ui.common.sticker
import app.hearth.ui.theme.LocalHearthStyle
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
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
    val savedServer: String = auth.serverLabel

    fun signIn(server: String, email: String, password: String) = run { auth.signIn(server, email, password) }
    fun register(server: String, name: String, email: String, password: String) =
        run { auth.register(server, name, email, password) }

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
    var server by rememberSaveable { mutableStateOf(vm.savedServer) }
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
            // On the fridge door the name is written on paper; in the other looks, on the main colour.
            val paper = LocalHearthStyle.current.magnets
            Box(
                Modifier.fillMaxWidth().height(250.dp)
                    .sticker(if (paper) MaterialTheme.colorScheme.surfaceContainerLowest else MaterialTheme.colorScheme.primary, RoundedCornerShape(28.dp), offset = 5.dp),
            ) {
                Doodle(R.drawable.doodle_lemon, 70.dp, Modifier.offset(24.dp, 20.dp).rotate(-12f))
                Doodle(R.drawable.doodle_carrot, 84.dp, Modifier.align(Alignment.TopEnd).offset((-20).dp, 14.dp).rotate(14f))
                Doodle(R.drawable.doodle_egg, 46.dp, Modifier.align(Alignment.TopCenter).offset(y = 12.dp).rotate(18f))
                Doodle(R.drawable.doodle_pot, 72.dp, Modifier.align(Alignment.CenterEnd).offset((-16).dp, 30.dp).rotate(8f))
                Column(Modifier.align(Alignment.BottomStart).padding(22.dp)) {
                    Text("hearth", style = MaterialTheme.typography.displayLarge, color = if (paper) MaterialTheme.colorScheme.primary else Magnet.Butter.strong)
                    Text(
                        "Recipes, shopping lists and notes for everyone you cook and shop with.",
                        style = MaterialTheme.typography.bodyLarge, color = if (paper) MaterialTheme.colorScheme.onSurface else Color.White,
                    )
                }
            }
            OutlinedTextField(
                value = server, onValueChange = { server = it },
                label = { Text("Hearth server or QuickConnect ID") }, singleLine = true,
                placeholder = { Text("192.168.1.20:8090 or your QuickConnect ID") },
                supportingText = {
                    Text("Hearth's address on your NAS, or the NAS's QuickConnect ID, which works at home and away")
                },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Next),
                modifier = Modifier.fillMaxWidth(),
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
                supportingText = if (registering) ({ Text("At least 8 characters") }) else null,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
                modifier = Modifier.fillMaxWidth(),
            )
            val canSubmit = server.isNotBlank() && email.isNotBlank() && password.length >= 8 && (!registering || name.isNotBlank())
            Button(
                onClick = { if (registering) vm.register(server, name, email, password) else vm.signIn(server, email, password) },
                enabled = canSubmit && !busy,
                modifier = Modifier.fillMaxWidth(),
            ) {
                if (busy) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                else Text(if (registering) "Create account" else "Sign in")
            }
            if (!registering) {
                Text(
                    "Forgot your password? Whoever runs the NAS can set a new one in the Hearth admin page.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}
