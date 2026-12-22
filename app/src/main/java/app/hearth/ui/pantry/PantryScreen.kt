package app.hearth.ui.pantry

import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.ui.unit.sp
import app.hearth.ui.common.sticker
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Kitchen
import androidx.compose.material.icons.outlined.ProductionQuantityLimits
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.hearth.AppContainer
import app.hearth.data.model.Household
import app.hearth.data.model.PantryItem
import app.hearth.ui.common.HearthViewModel
import app.hearth.ui.common.LocalSession
import app.hearth.ui.common.MessageEffect
import app.hearth.ui.common.Session
import app.hearth.ui.common.hearthViewModel
import app.hearth.ui.common.relativeTime
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn

class PantryViewModel(private val c: AppContainer, private val s: Session) : HearthViewModel() {
    val items: StateFlow<List<PantryItem>> = c.pantry.pantry(s.householdId)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val household: StateFlow<Household?> = c.households.household(s.householdId)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    fun flag(name: String) = launchSafely { c.pantry.flagRanOut(s.householdId, s.uid, name); say("$name goes on every list") }
    fun flag(item: PantryItem) = flag(item.name)
    fun addStaple(name: String) = launchSafely { c.pantry.addStaple(s.householdId, name) }
    fun restock(item: PantryItem) = launchSafely { c.pantry.markRestocked(s.householdId, item.id) }
    fun delete(item: PantryItem) = launchSafely {
        c.pantry.delete(s.householdId, item.id)
        sayWithUndo("Forgot ${item.name}") {
            launchSafely {
                val id = c.pantry.addStaple(s.householdId, item.name)
                if (item.icon.isNotBlank() && id.isNotBlank()) c.pantry.setIcon(id, item.icon)
            }
        }
    }
    fun setIcon(item: PantryItem, icon: String) = launchSafely { c.pantry.setIcon(item.id, icon) }

    /** A scanned barcode, waiting for its name to be checked. */
    val barcode = kotlinx.coroutines.flow.MutableStateFlow<app.hearth.data.Barcode?>(null)
    fun lookUp(code: String) = launchSafely {
        val b = c.extras.barcode(code)
        // Linked before: straight to Ran out.
        if (b.known) { c.extras.linkBarcode(b.code, b.name); say("${b.name} goes on every list") } else barcode.value = b
    }
    fun link(b: app.hearth.data.Barcode, name: String) = launchSafely {
        barcode.value = null
        c.extras.linkBarcode(b.code, name)
        say("${name.trim()} goes on every list. Next time its barcode is enough.")
    }
    fun scannerFailed(why: String?) = say("Couldn't open the scanner${why?.let { ": $it" } ?: ""}.")
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PantryScreen(onBack: (() -> Unit)? = null) {
    val session = LocalSession.current
    val vm = hearthViewModel { PantryViewModel(it, session) }
    val items by vm.items.collectAsStateWithLifecycle()
    val household by vm.household.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    MessageEffect(vm, snackbar)
    var text by rememberSaveable { mutableStateOf("") }
    val context = androidx.compose.ui.platform.LocalContext.current

    val ranOut = items.filter { it.outOfStock }.sortedByDescending { it.flaggedAt ?: 0 }
    // Typing what ran out also finds it among the staples.
    val typed = app.hearth.domain.Names.key(text)
    val inStock = items.filter { !it.outOfStock && (typed.isEmpty() || app.hearth.domain.Names.key(it.name).contains(typed)) }
    var editing by remember { mutableStateOf<PantryItem?>(null) }

    val barcode by vm.barcode.collectAsStateWithLifecycle()
    barcode?.let { b ->
        var name by rememberSaveable(b.code) { mutableStateOf(b.name) }
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { vm.barcode.value = null },
            title = { Text("What ran out?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(b.product?.takeIf { it.isNotBlank() }?.let { "It's $it. What do you call it on your lists?" } ?: "Hearth doesn't know this one yet. What is it?")
                    OutlinedTextField(name, { name = it }, singleLine = true, placeholder = { Text("oat milk") })
                    Text("Next time this barcode flags it straight away.", style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = { TextButton(enabled = name.isNotBlank(), onClick = { vm.link(b, name) }) { Text("Ran out") } },
            dismissButton = { TextButton(onClick = { vm.barcode.value = null }) { Text("Cancel") } },
        )
    }
    editing?.let { item ->
        StapleEditor(
            item,
            onIcon = { vm.setIcon(item, it); editing = null },
            onForget = { vm.delete(item); editing = null },
            onDismiss = { editing = null },
        )
    }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Ran out") },
                navigationIcon = {
                    if (onBack != null) IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Back") }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding), contentPadding = PaddingValues(bottom = 32.dp)) {
            item {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "Flag what ran out. It shows up on every shopping list until someone buys it.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        val submit = { if (text.isNotBlank()) { vm.flag(text.trim()); text = "" } }
                        OutlinedTextField(
                            value = text, onValueChange = { text = it },
                            placeholder = { Text("Uh oh, what ran out?") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(
                                capitalization = KeyboardCapitalization.Sentences,
                                imeAction = ImeAction.Done,
                            ),
                            keyboardActions = KeyboardActions(onDone = { submit() }),
                            modifier = Modifier.weight(1f),
                        )
                        Button(onClick = submit, enabled = text.isNotBlank()) { Text("Ran out") }
                    }
                    Row {
                        TextButton(onClick = {
                            // Google Play services shows the camera; a barcode on a pack flags that staple.
                            runCatching {
                                val options = com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions.Builder().setBarcodeFormats(
                                    com.google.mlkit.vision.barcode.common.Barcode.FORMAT_EAN_13, com.google.mlkit.vision.barcode.common.Barcode.FORMAT_EAN_8,
                                    com.google.mlkit.vision.barcode.common.Barcode.FORMAT_UPC_A, com.google.mlkit.vision.barcode.common.Barcode.FORMAT_UPC_E,
                                ).build()
                                com.google.mlkit.vision.codescanner.GmsBarcodeScanning.getClient(context, options).startScan()
                                    .addOnSuccessListener { code -> code?.rawValue?.let(vm::lookUp) }
                                    .addOnFailureListener { e -> vm.scannerFailed(e.message) }
                            }.onFailure { vm.scannerFailed(it.message) }
                        }) { Text("📷  Scan a barcode") }
                        TextButton(
                            onClick = { if (text.isNotBlank()) { vm.addStaple(text.trim()); text = "" } },
                            enabled = text.isNotBlank(),
                        ) { Text("Just add it as a staple") }
                    }
                }
            }
            item {
                app.hearth.ui.common.StickyNote(MaterialTheme.colorScheme.tertiaryContainer, Modifier.padding(18.dp, 8.dp), tilt = -1f) {
                    Text("Needs buying", style = MaterialTheme.typography.titleLarge)
                    if (ranOut.isEmpty()) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            app.hearth.ui.common.Doodle(app.hearth.R.drawable.doodle_egg, 48.dp)
                            Text("Nothing has run out. The cupboards are suspiciously well stocked.")
                        }
                    }
                    ranOut.forEach { item ->
                        val who = item.flaggedBy?.let { if (it == session.uid) "you" else household?.members?.get(it) }
                        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            if (item.icon.isNotBlank()) Text(item.icon, fontSize = 24.sp, modifier = Modifier.padding(end = 10.dp))
                            Column(Modifier.weight(1f)) {
                                Text(item.name, style = MaterialTheme.typography.titleMedium)
                                Text(
                                    listOfNotNull(who?.let { "Flagged by $it" }, relativeTime(item.flaggedAt)).joinToString(" "),
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            }
                            app.hearth.ui.common.StickerButton("Got it", null, onClick = { vm.restock(item) }, color = androidx.compose.ui.graphics.Color.White)
                        }
                    }
                }
            }
            item { Header("Staples at home") }
            item {
                Text(
                    if (inStock.isEmpty() && typed.isNotEmpty()) "No staple called \"${text.trim()}\" yet: Ran out adds it."
                    else if (inStock.isEmpty()) "Things you flag are remembered here, so next time it's one tap."
                    else "Tap one when it runs out; hold it to change its emoji.",
                    Modifier.padding(horizontal = 18.dp),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            item {
                androidx.compose.foundation.layout.FlowRow(
                    Modifier.fillMaxWidth().padding(14.dp, 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    inStock.forEach { item ->
                        StapleTile(item, onFlag = { vm.flag(item); text = "" }, onEdit = { editing = item })
                    }
                }
            }
        }
    }
}

@Composable
private fun Header(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleLarge,
        modifier = Modifier.fillMaxWidth().padding(18.dp, 20.dp, 16.dp, 4.dp),
    )
}

/** A staple as a tile: tap when it runs out, hold to change its emoji. */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun StapleTile(item: PantryItem, onFlag: () -> Unit, onEdit: () -> Unit) {
    Column(
        Modifier.width(98.dp).heightIn(min = 92.dp)
            .sticker(MaterialTheme.colorScheme.surfaceContainerLowest, offset = 3.dp)
            .combinedClickable(onClickLabel = "${item.name} ran out", onLongClickLabel = "Change its emoji", onClick = onFlag, onLongClick = onEdit)
            .padding(8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically),
    ) {
        Text(item.icon.ifBlank { "🛒" }, fontSize = 30.sp)
        Text(item.name, style = MaterialTheme.typography.labelLarge, textAlign = androidx.compose.ui.text.style.TextAlign.Center, maxLines = 2)
    }
}

/** The emoji to choose from (any other can be typed). */
private val STAPLE_EMOJI = listOf(
    "🥛", "🧀", "🥚", "🧈", "🍦", "🍞", "🥐", "🫓", "🍝", "🍚", "🌾", "🥣", "🍬", "🧂", "🫙", "🍯",
    "🫒", "🍶", "🥫", "🌶️", "☕", "🫖", "🧃", "🍷", "🍺", "💧", "🍎", "🍌", "🍋", "🍊", "🍓", "🥑",
    "🧅", "🧄", "🥔", "🥕", "🥦", "🥬", "🍄", "🌿", "🥩", "🍗", "🥓", "🐟", "🍫", "🍪", "🥜", "🧊",
    "🧻", "🧼", "🧽", "🧴", "🪥", "🔋", "💡", "🐱", "🐶", "🍼", "🎁", "🛒",
)

/** Picks a staple's emoji, or forgets the staple. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun StapleEditor(item: PantryItem, onIcon: (String) -> Unit, onForget: () -> Unit, onDismiss: () -> Unit) {
    var own by rememberSaveable { mutableStateOf("") }
    val ownOk = own.isNotBlank() && own.trim().codePointCount(0, own.trim().length) <= 4 && own.any { !it.isLetterOrDigit() }
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("${item.icon} ${item.name}") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    STAPLE_EMOJI.forEach { e ->
                        TextButton(onClick = { onIcon(e) }, modifier = Modifier.width(48.dp)) { Text(e, fontSize = 22.sp) }
                    }
                }
                OutlinedTextField(own, { own = it }, singleLine = true, placeholder = { Text("Or type any emoji") }, modifier = Modifier.fillMaxWidth())
            }
        },
        confirmButton = { TextButton(enabled = ownOk, onClick = { onIcon(own.trim()) }) { Text("Use it") } },
        dismissButton = {
            Row {
                TextButton(onClick = onForget) { Text("Forget it", color = MaterialTheme.colorScheme.error) }
                TextButton(onClick = onDismiss) { Text("Done") }
            }
        },
    )
}
