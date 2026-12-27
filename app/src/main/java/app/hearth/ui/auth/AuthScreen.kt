package app.hearth.ui.auth

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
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
import androidx.compose.material3.RadioButton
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.hearth.data.AuthRepository
import app.hearth.data.remote.DsmAnswer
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

    /** DSM asked for the 2-factor code. */
    val askCode = MutableStateFlow(false)
    /** The DSM account is fine, and is used here for the first time. */
    val firstTime = MutableStateFlow<DsmAnswer.FirstTime?>(null)

    /** Kept while DSM waits for the code, which it wants together with these; in memory only. */
    private var waiting: Triple<String, String, String>? = null

    fun dsmSignIn(server: String, username: String, password: String) = dsm(server, username, password, "")
    fun dsmCode(code: String) { waiting?.let { (server, username, password) -> dsm(server, username, password, code) } }

    private fun dsm(server: String, username: String, password: String, code: String) = run {
        when (val answer = auth.dsmSignIn(server, username, password, code)) {
            DsmAnswer.NeedsCode -> { waiting = Triple(server, username, password); askCode.value = true }
            is DsmAnswer.FirstTime -> { waiting = null; firstTime.value = answer }
            DsmAnswer.SignedIn -> startOver()
        }
    }
    fun dsmCreate(name: String) = run { firstTime.value?.let { auth.dsmCreate(it.ticket, name) } }
    fun dsmConnect(email: String, password: String) = run { firstTime.value?.let { auth.dsmConnect(it.ticket, email, password) } }
    fun startOver() { waiting = null; askCode.value = false; firstTime.value = null }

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

    var tab by rememberSaveable { mutableStateOf(0) }
    val withDsm = tab == 1
    val registering = tab == 2
    val askCode by vm.askCode.collectAsStateWithLifecycle()
    val firstTime by vm.firstTime.collectAsStateWithLifecycle()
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
            PrimaryTabRow(selectedTabIndex = tab) {
                Tab(selected = tab == 0, onClick = { tab = 0 }, text = { Text("Sign in") })
                Tab(selected = withDsm, onClick = { tab = 1 }, text = { Text("With DSM") })
                Tab(selected = registering, onClick = { tab = 2 }, text = { Text("Sign up") })
            }
            if (withDsm) {
                DsmSignIn(vm, server, busy, askCode, firstTime)
                return@Column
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

/** Signing in with a Synology account: the credentials, the 2-factor code, and the first time, whose it is in Hearth. */
@Composable
internal fun DsmSignIn(vm: AuthViewModel, server: String, busy: Boolean, askCode: Boolean, firstTime: DsmAnswer.FirstTime?) {
    var username by rememberSaveable { mutableStateOf("") }
    // Not saved with the screen: Android would write it to storage.
    var password by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    var isNew by rememberSaveable { mutableStateOf(false) }
    var name by rememberSaveable { mutableStateOf("") }
    var email by rememberSaveable { mutableStateOf("") }
    var hearthPassword by remember { mutableStateOf("") }

    when {
        firstTime != null -> {
            Text("Welcome, ${firstTime.username}", style = MaterialTheme.typography.titleLarge, modifier = Modifier.fillMaxWidth())
            Text(
                "It's the first time you use this DSM account here. Do you already have a Hearth account?",
                style = MaterialTheme.typography.bodyMedium, modifier = Modifier.fillMaxWidth(),
            )
            Column(Modifier.fillMaxWidth().selectableGroup()) {
                Choice(!isNew, "Yes, connect it", "You keep your household, lists and recipes") { isNew = false }
                Choice(
                    isNew, "No, I'm new",
                    if (firstTime.signupEnabled) "Then start a household, or join one with its code" else "Sign-ups are turned off on this server",
                    enabled = firstTime.signupEnabled,
                ) { isNew = true }
            }
            if (isNew) {
                OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), label = { Text("Your name") }, singleLine = true)
            } else {
                OutlinedTextField(
                    email, { email = it }, Modifier.fillMaxWidth(), label = { Text("Hearth email") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email, imeAction = ImeAction.Next),
                )
                PasswordField(hearthPassword, { hearthPassword = it }, "Hearth password", "Only this once. From then on, DSM is enough.")
            }
        }
        askCode -> OutlinedTextField(
            code, { code = it }, Modifier.fillMaxWidth(), label = { Text("Verification code") }, singleLine = true,
            supportingText = {
                Text("The 6 digits from Synology Secure SignIn or your authenticator app. Approving on the phone works only in DSM itself, not here.")
            },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword, imeAction = ImeAction.Done),
        )
        else -> {
            OutlinedTextField(
                username, { username = it }, Modifier.fillMaxWidth(), label = { Text("DSM username") }, singleLine = true,
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false,
                    keyboardType = KeyboardType.Text, imeAction = ImeAction.Next,
                ),
            )
            PasswordField(password, { password = it }, "DSM password", "Hearth passes it to DSM on your NAS, encrypted, and doesn't keep it.")
        }
    }
    Button(
        onClick = {
            when {
                firstTime == null && askCode -> { vm.dsmCode(code); code = "" }
                firstTime == null -> vm.dsmSignIn(server, username, password)
                isNew -> vm.dsmCreate(name)
                else -> vm.dsmConnect(email, hearthPassword)
            }
        },
        enabled = !busy && when {
            firstTime != null -> if (isNew) name.isNotBlank() else email.isNotBlank() && hearthPassword.isNotEmpty()
            askCode -> code.isNotBlank()
            else -> server.isNotBlank() && username.isNotBlank() && password.isNotEmpty()
        },
        modifier = Modifier.fillMaxWidth(),
    ) {
        if (busy) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
        else Text(
            when {
                firstTime != null -> if (isNew) "Create account" else "Connect and sign in"
                askCode -> "Sign in"
                else -> "Continue"
            },
        )
    }
    if (firstTime != null || askCode) {
        TextButton(onClick = { password = ""; code = ""; hearthPassword = ""; vm.startOver() }, enabled = !busy) { Text("Start over") }
    }
}

@Composable
private fun Choice(selected: Boolean, title: String, detail: String, enabled: Boolean = true, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().selectable(selected, enabled = enabled, role = Role.RadioButton, onClick = onClick).padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected, onClick = null, enabled = enabled)
        Column(Modifier.padding(start = 10.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
internal fun PasswordField(value: String, onChange: (String) -> Unit, label: String, help: String? = null) {
    OutlinedTextField(
        value, onChange, Modifier.fillMaxWidth(), label = { Text(label) }, singleLine = true,
        supportingText = help?.let { { Text(it) } },
        visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
    )
}
