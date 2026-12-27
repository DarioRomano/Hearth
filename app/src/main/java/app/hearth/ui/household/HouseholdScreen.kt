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
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.compose.foundation.selection.selectable
import androidx.compose.ui.semantics.Role
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import app.hearth.AppContainer
import app.hearth.data.BackupStatus
import app.hearth.data.DsmStatus
import app.hearth.ui.auth.PasswordField
import app.hearth.data.fileSize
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
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class HouseholdViewModel(private val c: AppContainer, private val s: Session) : HearthViewModel() {
    /** The code just made for another household to connect with. */
    val friendCode = MutableStateFlow<String?>(null)
    private var friendCount = 0
    val household: StateFlow<Household?> = c.households.household(s.householdId)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    /** Null until the server has answered. */
    val scanOnServer = MutableStateFlow<Boolean?>(null)
    /** "Claude" or "Gemini": what reads photos on the server. */
    val scanWith = MutableStateFlow("Claude")
    /** The newest Hearth, when the NAS runs an older one. */
    val serverUpdate = MutableStateFlow<String?>(null)
    val serverLabel: String = c.auth.serverLabel
    /** Null when the server isn't on a Synology NAS, or hasn't answered. */
    val dsm = MutableStateFlow<DsmStatus?>(null)
    val dsmBusy = MutableStateFlow(false)
    /** [onNext] hears whether it's done; if not, DSM wants the 2-factor code. */
    fun connectDsm(username: String, password: String, code: String, onNext: (done: Boolean) -> Unit) = launchSafely {
        dsmBusy.value = true
        try {
            val done = c.auth.dsmLink(username, password, code)
            if (done) dsm.value = c.auth.dsmStatus()
            onNext(done)
        } finally {
            dsmBusy.value = false
        }
    }
    fun disconnectDsm() = launchSafely { c.auth.dsmUnlink(); dsm.value = c.auth.dsmStatus(); say("DSM account disconnected") }

    init {
        launchSafely {
            val cfg = c.auth.serverConfig()
            scanWith.value = cfg.scanWith
            scanOnServer.value = cfg.scanEnabled
            serverUpdate.value = cfg.serverUpdate
            if (cfg.dsmSignIn) dsm.value = c.auth.dsmStatus()
        }
    }

    val backups = MutableStateFlow<BackupStatus?>(null)
    /** Looks at the backups, again and again while one is being made. */
    fun watchBackups() {
        viewModelScope.launch {
            do {
                runCatching { backups.value = c.backups.status() }
                val running = backups.value?.running == true
                if (running) delay(2_000)
            } while (running)
        }
    }
    fun backUpNow() = launchSafely { backups.value = c.backups.now(); watchBackups() }

    fun rename(name: String) = launchSafely { c.households.rename(s.householdId, name) }
    fun renameMe(name: String) = launchSafely { c.auth.rename(s.uid, name); say("Name changed") }
    fun newCode() = launchSafely { c.households.regenerateInviteCode(); say("New invite code made; the old one no longer works") }
    fun leave() = launchSafely { c.households.leave() }
    val friends: StateFlow<List<app.hearth.data.model.Friend>?> = c.friends.friends()
        .onEach { now ->
            // Someone new connected: the code on show has been used.
            if (now.size > friendCount) friendCode.value = null
            friendCount = now.size
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    fun makeFriendCode() = launchSafely { friendCode.value = c.friends.makeCode() }
    fun connectFriend(code: String) = launchSafely { say("Connected to ${c.friends.connect(code).name}. You can send each other recipes now.") }
    fun disconnectFriend(f: app.hearth.data.model.Friend) = launchSafely { c.friends.disconnect(f.id); say("Disconnected from ${f.name}") }
    val user = c.auth.user
    fun setTheme(theme: String) = launchSafely { c.auth.setLook(s.uid, theme = theme) }
    fun setPets(show: Boolean) = launchSafely { c.auth.setLook(s.uid, hidePets = !show) }
    val tvConnected: StateFlow<Boolean?> = c.game.game().map { it?.tv }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    val tvKey = MutableStateFlow<String?>(null)
    val serverUrl2: String get() = c.game.serverUrl
    fun connectTv() = launchSafely { tvKey.value = c.game.dashboardToken() }
    /** True while the phone talks to the TV after scanning its code. */
    val pairing = MutableStateFlow(false)
    fun pairTv(scanned: String) = launchSafely {
        val link = app.hearth.data.TvLink.parse(scanned)
        if (link == null) {
            say("That isn't PiDash's code. In PiDash's settings on the TV, under Hearth, choose Connect with the Hearth app.")
            return@launchSafely
        }
        pairing.value = true
        try {
            val household = c.game.pairTv(link)
            say("The TV is connected to ${household.ifBlank { "your household" }}. Haku and Milo are on their way.")
        } finally {
            pairing.value = false
        }
    }
    fun scannerFailed(why: String?) = say("Couldn't open the scanner${why?.let { ": $it" } ?: ""}.")
    fun disconnectTv() = launchSafely { c.game.dashboardToken(off = true); tvKey.value = null; say("TV disconnected") }
    fun signOut() = c.auth.signOut()
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HouseholdScreen(onBack: () -> Unit = {}) {
    val session = LocalSession.current
    val vm = hearthViewModel { HouseholdViewModel(it, session) }
    val household by vm.household.collectAsStateWithLifecycle()
    val scanOnServer by vm.scanOnServer.collectAsStateWithLifecycle()
    val scanWith by vm.scanWith.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    MessageEffect(vm, snackbar)
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current

    var renaming by rememberSaveable { mutableStateOf(false) }
    var confirmLeave by rememberSaveable { mutableStateOf(false) }
    var askNewCode by remember { mutableStateOf(false) }
    var renamingMe by rememberSaveable { mutableStateOf(false) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(household?.name ?: "Household") },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Back") } },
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
                                color = app.hearth.ui.common.readableOn(app.hearth.ui.common.Magnet.Butter.strong),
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
                        IconButton(onClick = { askNewCode = true }) { Icon(Icons.Outlined.Refresh, "Make a new code") }
                        app.hearth.ui.common.ConfirmDialog(
                            if (askNewCode) "Make a new invite code?" else null, "Make a new code",
                            onDismiss = { askNewCode = false }, onYes = vm::newCode,
                            detail = "The old one stops working.",
                        )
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

            FriendsCard(vm)

            val serverUpdate by vm.serverUpdate.collectAsStateWithLifecycle()
            serverUpdate?.let { v ->
                Text(
                    "Hearth $v is out for the NAS. Whoever looks after it can update it in DSM's Package Center.",
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.fillMaxWidth().sticker(MaterialTheme.colorScheme.surfaceContainerLowest, offset = 3.dp).padding(16.dp),
                )
            }
            NewsCard()
            LookCard(vm)
            DsmCard(vm)
            UpdatesCard()
            TvCard(vm)
            BackupCard(vm)

            androidx.compose.foundation.layout.Box(Modifier.fillMaxWidth().sticker(MaterialTheme.colorScheme.surfaceContainerLowest, offset = 3.dp)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Recipe scanning", style = MaterialTheme.typography.titleMedium)
                    Text(
                        when (scanOnServer) {
                            true -> "Photos are read by $scanWith on your Hearth server, which handles handwriting and messy layouts well."
                            false -> "Photos are read on this phone. For more accurate reading and tagging, whoever runs the NAS " +
                                "can add an Anthropic or Gemini API key on Hearth's admin page (Collections, settings)."
                            null -> "Checking the server…"
                        },
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }

            HorizontalDivider()
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "Signed in as ${session.displayName} on ${vm.serverLabel}",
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

private val themes = listOf(
    Triple("fridge", "Fridge door", "Mint enamel, white paper and magnets"),
    Triple("ledger", "Ledger", "Calm and neutral, numbers first"),
    Triple("strawberry", "Strawberry milkshake", "Pink, bubbly and sweet"),
)

@Composable
private fun LookCard(vm: HouseholdViewModel) {
    val user by vm.user.collectAsStateWithLifecycle()
    androidx.compose.foundation.layout.Box(Modifier.fillMaxWidth().sticker(MaterialTheme.colorScheme.surfaceContainerLowest, offset = 3.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Look", style = MaterialTheme.typography.titleMedium)
            val current = user?.theme?.ifBlank { null } ?: "fridge"
            themes.forEach { (id, name, desc) ->
                Row(
                    Modifier.fillMaxWidth().selectable(selected = current == id, onClick = { vm.setTheme(id) }, role = Role.RadioButton)
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RadioButton(selected = current == id, onClick = null)
                    Column(Modifier.padding(start = 8.dp)) {
                        Text(name, style = MaterialTheme.typography.bodyLarge)
                        Text(desc, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Let Haku and Milo roam around", Modifier.weight(1f))
                Switch(checked = user?.hidePets != true, onCheckedChange = vm::setPets)
            }
        }
    }
}

/** Which DSM account signs in to this Hearth account. */
@Composable
private fun DsmCard(vm: HouseholdViewModel) {
    val status by vm.dsm.collectAsStateWithLifecycle()
    val busy by vm.dsmBusy.collectAsStateWithLifecycle()
    var open by rememberSaveable { mutableStateOf(false) }
    var askDisconnect by remember { mutableStateOf(false) }
    val s = status ?: return
    androidx.compose.foundation.layout.Box(Modifier.fillMaxWidth().sticker(MaterialTheme.colorScheme.surfaceContainerLowest, offset = 3.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Sign in with DSM", style = MaterialTheme.typography.titleMedium)
            if (s.username.isNotBlank()) {
                Text("You can sign in to Hearth with your DSM account ${s.username}, on the web and in the app.", style = MaterialTheme.typography.bodyMedium)
                if (s.canUnlink) OutlinedButton(onClick = { askDisconnect = true }) { Text("Disconnect") }
            } else {
                Text(
                    "Connect your Synology account once, and use its username and password to sign in to Hearth from then on. Your email keeps working too.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                OutlinedButton(onClick = { open = true }) { Text("Connect a DSM account") }
            }
        }
    }
    app.hearth.ui.common.ConfirmDialog(
        if (askDisconnect) "Disconnect your DSM account?" else null, "Disconnect",
        onDismiss = { askDisconnect = false }, onYes = vm::disconnectDsm,
        detail = "You can still sign in with your email and Hearth password.",
    )
    if (!open) return
    var username by rememberSaveable { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    var askCode by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = { open = false },
        title = { Text(if (askCode) "Verification code" else "Connect a DSM account") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (askCode) OutlinedTextField(
                    code, { code = it }, label = { Text("Code") }, singleLine = true,
                    supportingText = { Text("The 6 digits from Synology Secure SignIn or your authenticator app. Approving on the phone works only in DSM itself.") },
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.NumberPassword),
                ) else {
                    OutlinedTextField(
                        username, { username = it }, label = { Text("DSM username") }, singleLine = true,
                        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(autoCorrectEnabled = false),
                    )
                    PasswordField(password, { password = it }, "DSM password")
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = !busy && if (askCode) code.isNotBlank() else username.isNotBlank() && password.isNotEmpty(),
                onClick = {
                    vm.connectDsm(username, password, code) { done -> if (done) open = false else askCode = true }
                    code = ""
                },
            ) { Text(if (busy) "Checking…" else if (askCode) "Connect" else "Continue") }
        },
        dismissButton = { TextButton(onClick = { open = false }) { Text("Cancel") } },
    )
}

/** The app's version, and whether it may update itself at home (Android 12 and later). */
@Composable
private fun UpdatesCard() {
    val updater = (LocalContext.current.applicationContext as app.hearth.HearthApp).container.updater
    val auto by updater.auto.collectAsStateWithLifecycle()
    var allowed by remember { mutableStateOf(updater.allowed) }
    // Looked at again on coming back from Android's settings.
    androidx.lifecycle.compose.LifecycleResumeEffect(Unit) {
        allowed = updater.allowed
        onPauseOrDispose { }
    }
    androidx.compose.foundation.layout.Box(Modifier.fillMaxWidth().sticker(MaterialTheme.colorScheme.surfaceContainerLowest, offset = 3.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("App updates", style = MaterialTheme.typography.titleMedium)
            Text("This phone has Hearth ${updater.installedVersion}.", style = MaterialTheme.typography.bodyMedium)
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f).padding(end = 12.dp)) {
                        Text("Update by itself at home", style = MaterialTheme.typography.bodyLarge)
                        Text(
                            "On your home Wi-Fi, while you aren't using Hearth.",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(checked = auto, onCheckedChange = { on ->
                        updater.setAuto(on)
                        if (on && !allowed) updater.askToAllow()
                    })
                }
                if (auto && !allowed) {
                    Text("Android needs your OK once before Hearth can install its updates.", style = MaterialTheme.typography.bodySmall)
                    OutlinedButton(onClick = updater::askToAllow) { Text("Allow updates") }
                }
            }
        }
    }
}

/** The nightly backups, for the household the NAS belongs to. */
@Composable
private fun BackupCard(vm: HouseholdViewModel) {
    val status by vm.backups.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { vm.watchBackups() }
    val b = status?.takeIf { it.mine } ?: return
    androidx.compose.foundation.layout.Box(Modifier.fillMaxWidth().sticker(MaterialTheme.colorScheme.surfaceContainerLowest, offset = 3.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Backups", style = MaterialTheme.typography.titleMedium)
            if (!b.on) {
                Text(
                    "Off. To have everything copied to a folder on the NAS every night, set backup_folder on Hearth's admin page (Collections, settings).",
                    style = MaterialTheme.typography.bodyMedium,
                )
                return@Column
            }
            b.error?.let { Text("The last backup failed. $it", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error) }
            val last = b.lastAt?.let { android.text.format.DateUtils.getRelativeTimeSpanString(it, System.currentTimeMillis(), android.text.format.DateUtils.MINUTE_IN_MILLIS) }
            Text(
                if (last == null) "No backup yet. The first one is made within a few minutes."
                else "${if (b.error != null) "Last good backup" else "Last backup"}: $last (${fileSize(b.size)}).",
                style = MaterialTheme.typography.bodyMedium,
            )
            Text(
                "Every night at 03:00, everything in Hearth is copied to ${b.folder} on the NAS. The last 7 nights are kept, and one a week for about a month.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            OutlinedButton(enabled = !b.running, onClick = vm::backUpNow) { Text(if (b.running) "Backing up…" else "Back up now") }
        }
    }
}

@Composable
private fun TvCard(vm: HouseholdViewModel) {
    val connected by vm.tvConnected.collectAsStateWithLifecycle()
    val key by vm.tvKey.collectAsStateWithLifecycle()
    val clipboard = LocalClipboardManager.current
    androidx.compose.foundation.layout.Box(Modifier.fillMaxWidth().sticker(MaterialTheme.colorScheme.surfaceContainerLowest, offset = 3.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Show it on the TV", style = MaterialTheme.typography.titleMedium)
            Text(
                "PiDash can show your quests and how Haku and Milo are doing on the TV, and photo-quiz answers there count towards your quests.",
                style = MaterialTheme.typography.bodyMedium,
            )
            val context = LocalContext.current
            val pairing by vm.pairing.collectAsStateWithLifecycle()
            Button(
                enabled = !pairing,
                onClick = {
                    // Google Play services shows the camera; anything that goes wrong
                    // there comes back as a message, never as a closed app.
                    try {
                        val options = GmsBarcodeScannerOptions.Builder().setBarcodeFormats(Barcode.FORMAT_QR_CODE).build()
                        GmsBarcodeScanning.getClient(context, options).startScan()
                            .addOnSuccessListener { code -> vm.pairTv(code?.rawValue.orEmpty()) }
                            .addOnCanceledListener { }
                            .addOnFailureListener { e -> vm.scannerFailed(e.message) }
                    } catch (e: Exception) {
                        vm.scannerFailed(e.message)
                    }
                },
            ) { Text(if (pairing) "Connecting the TV…" else "Scan the code on the TV") }
            Text(
                "In PiDash's settings on the TV, under Hearth, choose Connect with the Hearth app, then scan the code it shows. " +
                    "The phone needs to be on the same Wi-Fi as the TV.",
                style = MaterialTheme.typography.bodySmall,
            )
            val k = key
            if (k != null) {
                Text("In PiDash's settings, under Hearth, enter the address ${vm.serverUrl2} and this key:", style = MaterialTheme.typography.bodyMedium)
                Text(k, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
                OutlinedButton(onClick = { clipboard.setText(AnnotatedString(k)) }) { Text("Copy key") }
                Text("The key is only shown now. Making a new one disconnects the old TV.", style = MaterialTheme.typography.bodySmall)
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = vm::connectTv) { Text(if (connected == true) "Make a new key" else "Show a key to type in") }
                    if (connected == true) TextButton(onClick = vm::disconnectTv) { Text("Disconnect") }
                }
            }
        }
    }
}
