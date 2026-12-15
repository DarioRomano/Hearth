package app.hearth.ui.lists

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Share
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.ShoppingCart
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.hearth.AppContainer
import app.hearth.data.model.ListItem as Item
import app.hearth.data.model.PantryItem
import app.hearth.data.model.ShoppingList
import app.hearth.domain.IngredientParser
import app.hearth.ui.common.HearthViewModel
import app.hearth.ui.common.LocalSession
import app.hearth.ui.common.StickyNote
import androidx.compose.foundation.clickable
import app.hearth.ui.common.MessageEffect
import app.hearth.ui.common.Session
import app.hearth.ui.common.hearthViewModel
import app.hearth.ui.common.shareText
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class ListDetailViewModel(
    private val c: AppContainer,
    private val s: Session,
    private val listId: String,
) : HearthViewModel() {
    private val hid = s.householdId
    val list: StateFlow<ShoppingList?> = c.shopping.list(hid, listId)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    // What the phone keeps opens first (also without signal); changes made
    // offline show straight away and go to Hearth when it can be reached.
    val items: StateFlow<List<Item>> = kotlinx.coroutines.flow.combine(
        c.offline.items(listId, c.shopping.items(hid, listId)), c.offline.pending,
    ) { items, waiting -> c.offline.overlay(listId, items, waiting) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** What the household often buys and isn't on the list yet. */
    val quick = kotlinx.coroutines.flow.MutableStateFlow<List<String>>(emptyList())
    private var quickFor = ""
    fun refreshQuick(open: List<Item>) {
        val key = open.map { it.name }.sorted().joinToString("|")
        if (key == quickFor) return
        quickFor = key
        viewModelScope.launch { quick.value = runCatching { c.shopping.frequent(listId) }.getOrDefault(quick.value).take(10) }
    }
    val ranOut: StateFlow<List<PantryItem>> = c.pantry.pantry(hid).map { all -> all.filter { it.outOfStock } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** "2 l milk" becomes quantity "2 l", name "milk". A pasted list: one item per line. */
    fun add(text: String) = launchSafely {
        for (line in app.hearth.data.Cooking.pastedLines(text)) {
            val parsed = IngredientParser.parse(line)
            if (parsed.name.isNotBlank()) c.offline.add(listId, parsed.name, parsed.quantity)
        }
    }

    /** Ticks it off (or on); buying something that had run out puts it back in stock. */
    fun toggle(item: Item) = launchSafely { c.offline.setChecked(listId, item, !item.checked) }

    /** "milk, eggs and bread", said: three items. */
    fun addSpoken(said: String) = launchSafely {
        val parsed = app.hearth.data.Spoken.items(said).map { IngredientParser.parse(it) }.filter { it.name.isNotBlank() }
        parsed.forEach { c.offline.add(listId, it.name, it.quantity) }
        if (parsed.isNotEmpty()) say("Added ${parsed.joinToString(", ") { it.name }}")
    }

    /** Text shared from another app: one item per line. */
    val shared = c.sharedText
    fun addShared(text: String) = launchSafely {
        c.sharedText.value = null
        add(text.lines().flatMap { app.hearth.data.Spoken.items(it) }.joinToString("\n"))
    }

    /** A receipt being read, then checked. */
    val receipt = kotlinx.coroutines.flow.MutableStateFlow<app.hearth.data.Receipt?>(null)
    val readingReceipt = kotlinx.coroutines.flow.MutableStateFlow(false)
    fun readReceipt(uri: android.net.Uri) = launchSafely {
        readingReceipt.value = true
        try {
            val (jpeg, bitmap) = c.extras.photo(uri)
            val items = items.value.filter { !it.checked && !it.pending }.map { app.hearth.data.ReceiptMatch("item", it.id, it.name) }
            val staples = ranOut.value.map { app.hearth.data.ReceiptMatch("staple", it.id, it.name) }
            receipt.value = c.extras.readReceipt(jpeg, bitmap, listId, items, staples)
        } finally {
            readingReceipt.value = false
        }
    }
    /** Ticks off what was chosen on the receipt (also without signal). */
    fun applyReceipt(chosen: List<app.hearth.data.ReceiptMatch>) = launchSafely {
        receipt.value = null
        for (m in chosen) {
            if (m.kind == "item") items.value.find { it.id == m.id }?.let { c.offline.setChecked(listId, it, true) }
            else c.pantry.markRestocked(hid, m.id)
        }
        say("Ticked off ${chosen.size} ${if (chosen.size == 1) "thing" else "things"}")
    }

    fun atShop() = launchSafely { say(c.shopping.atShop(listId) ?: "Told the household you're at the shop") }

    fun boughtRanOut(item: PantryItem) = launchSafely { c.pantry.markRestocked(hid, item.id) }
    fun edit(item: Item, name: String, quantity: String) = launchSafely {
        if (item.pending) say("${item.name} is still on its way to Hearth. Edit it once you're back online.")
        else c.shopping.updateItem(hid, listId, item.id, name, quantity)
    }
    fun delete(item: Item) = remove(listOf(item))
    fun clearChecked() = remove(items.value.filter { it.checked })

    /** Takes things off the list, offering Undo; also works without signal. */
    private fun remove(gone: List<Item>) = launchSafely {
        if (gone.isEmpty()) return@launchSafely
        gone.forEach { c.offline.delete(listId, it) }
        sayWithUndo(if (gone.size == 1) "Removed ${gone[0].name}" else "Cleared ${gone.size} items") {
            launchSafely {
                for (it in gone) {
                    if (it.pending) c.offline.add(listId, it.name, it.quantity)
                    else if (!c.offline.cancelDelete(it.id)) c.shopping.restore(listId, it)
                }
            }
        }
    }
    fun update(name: String, shared: Boolean) = launchSafely {
        c.shopping.updateList(hid, listId, name, shared.takeIf { list.value?.ownerId == s.uid })
    }
    fun deleteList(onDone: () -> Unit) {
        c.runDetached { c.shopping.deleteList(hid, listId) }
        onDone()
    }
}

fun shareableList(name: String, items: List<Item>, ranOut: List<PantryItem>): String = buildString {
    appendLine(name)
    ranOut.forEach { appendLine("☐ ${it.name} (ran out)") }
    items.filter { !it.checked }.forEach { appendLine("☐ ${it.quantity} ${it.name}".replace("  ", " ")) }
    items.filter { it.checked }.forEach { appendLine("☑ ${it.quantity} ${it.name}".replace("  ", " ")) }
}.trim()

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ListDetailScreen(listId: String, onBack: () -> Unit, startVoice: Boolean = false) {
    val session = LocalSession.current
    val vm = hearthViewModel(key = "list-$listId") { ListDetailViewModel(it, session, listId) }
    val list by vm.list.collectAsStateWithLifecycle()
    val items by vm.items.collectAsStateWithLifecycle()
    val ranOut by vm.ranOut.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    MessageEffect(vm, snackbar)
    val context = LocalContext.current
    // Adding by voice: Android's own speech recognition, in the phone's language.
    val voice = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult(),
    ) { r ->
        r.data?.getStringArrayListExtra(android.speech.RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.let { vm.addSpoken(it) }
    }
    fun listen() = runCatching {
        voice.launch(
            android.content.Intent(android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE_MODEL, android.speech.RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                .putExtra(android.speech.RecognizerIntent.EXTRA_PROMPT, "What should go on the list?"),
        )
    }
    var listened by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(startVoice) { if (startVoice && !listened) { listened = true; listen() } }
    // A receipt: a photo, from the camera or the gallery.
    var receiptUri by rememberSaveable { mutableStateOf<android.net.Uri?>(null) }
    val camera = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.TakePicture()) { ok ->
        if (ok) receiptUri?.let(vm::readReceipt)
    }
    val gallery = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia()) { uri ->
        uri?.let(vm::readReceipt)
    }
    val receipt by vm.receipt.collectAsStateWithLifecycle()
    val reading by vm.readingReceipt.collectAsStateWithLifecycle()
    val shared by vm.shared.collectAsStateWithLifecycle()

    var newItem by rememberSaveable { mutableStateOf("") }
    var menuOpen by remember { mutableStateOf(false) }
    var askDelete by remember { mutableStateOf(false) }
    var editingList by rememberSaveable { mutableStateOf(false) }
    var editingItem by remember { mutableStateOf<Item?>(null) }

    val toBuy = items.filter { !it.checked }
    val inCart = items.filter { it.checked }
    val quick by vm.quick.collectAsStateWithLifecycle()
    LaunchedEffect(toBuy) { vm.refreshQuick(toBuy) }
    // The widget shows the list last opened here.
    LaunchedEffect(listId) { app.hearth.widget.ShoppingWidget.showList(context, listId) }
    val prefs = remember { context.getSharedPreferences("lists", android.content.Context.MODE_PRIVATE) }
    var byAisle by remember { mutableStateOf(prefs.getBoolean("by_aisle", true)) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(list?.name.orEmpty()) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Back") } },
                actions = {
                    if (list?.shared == true) {
                        IconButton(onClick = vm::atShop) { Icon(Icons.Outlined.ShoppingCart, "I'm at the shop") }
                    }
                    IconButton(onClick = {
                        shareText(context, list?.name ?: "Shopping list", shareableList(list?.name.orEmpty(), items, ranOut))
                    }) { Icon(Icons.Outlined.Share, "Share list") }
                    IconButton(onClick = { menuOpen = true }) { Icon(Icons.Outlined.MoreVert, "More") }
                    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                        DropdownMenuItem(text = { Text("Receipt: take a photo") }, onClick = {
                            menuOpen = false
                            val dir = java.io.File(context.cacheDir, "photos").apply { mkdirs() }
                            val uri = androidx.core.content.FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", java.io.File(dir, "receipt-${System.currentTimeMillis()}.jpg"))
                            receiptUri = uri
                            camera.launch(uri)
                        })
                        DropdownMenuItem(text = { Text("Receipt: from photos") }, onClick = {
                            menuOpen = false
                            gallery.launch(androidx.activity.result.PickVisualMediaRequest(androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia.ImageOnly))
                        })
                        DropdownMenuItem(text = { Text("Rename / sharing") }, onClick = { menuOpen = false; editingList = true })
                        DropdownMenuItem(
                            text = { Text(if (byAisle) "Show as added" else "Show by aisle") },
                            onClick = { menuOpen = false; byAisle = !byAisle; prefs.edit().putBoolean("by_aisle", byAisle).apply() },
                        )
                        DropdownMenuItem(
                            text = { Text("Clear ticked items") },
                            enabled = inCart.isNotEmpty(),
                            onClick = { menuOpen = false; vm.clearChecked() },
                        )
                        DropdownMenuItem(text = { Text("Delete list") }, onClick = { menuOpen = false; askDelete = true })
                    }
                    app.hearth.ui.common.ConfirmDialog(
                        if (askDelete) "Delete \"${list?.name.orEmpty()}\" and everything on it?" else null, "Delete",
                        onDismiss = { askDelete = false }, onYes = { vm.deleteList(onBack) },
                    )
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding), contentPadding = PaddingValues(bottom = 32.dp)) {
            item {
                Row(
                    Modifier.fillMaxWidth().padding(16.dp, 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    val submit = { if (newItem.isNotBlank()) { vm.add(newItem); newItem = "" } }
                    OutlinedTextField(
                        // A whole list pasted in is added at once, one item per line.
                        value = newItem, onValueChange = { v ->
                            if (v.contains('\n') && app.hearth.data.Cooking.pastedLines(v).size > 1) { vm.add(v); newItem = "" } else newItem = v
                        },
                        placeholder = { Text("Add item, e.g. \"2 l milk\"") },
                        singleLine = false, maxLines = 3,
                        keyboardOptions = KeyboardOptions(
                            capitalization = KeyboardCapitalization.Sentences,
                            imeAction = ImeAction.Done,
                        ),
                        keyboardActions = KeyboardActions(onDone = { submit() }),
                        modifier = Modifier.weight(1f),
                    )
                    if (newItem.isBlank()) {
                        IconButton(onClick = { listen() }) { Icon(Icons.Outlined.Mic, "Add by voice") }
                    }
                    FilledIconButton(onClick = submit, enabled = newItem.isNotBlank()) { Icon(Icons.Outlined.Add, "Add") }
                }
            }
            if (quick.isNotEmpty()) {
                item(key = "quick") {
                    androidx.compose.foundation.layout.FlowRow(
                        Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        quick.forEach { name ->
                            androidx.compose.material3.SuggestionChip(onClick = { vm.add(name) }, label = { Text("+ $name") })
                        }
                    }
                }
            }
            if (ranOut.isNotEmpty()) {
                item(key = "ran-out") {
                    StickyNote(MaterialTheme.colorScheme.tertiaryContainer, Modifier.padding(18.dp, 8.dp), tilt = -0.8f) {
                        Text("Ran out at home", style = MaterialTheme.typography.titleLarge)
                        Text("Tick when it's in the basket.", style = MaterialTheme.typography.bodyMedium)
                        ranOut.forEach { p ->
                            Row(
                                Modifier.fillMaxWidth().clickable { vm.boughtRanOut(p) },
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Checkbox(checked = false, onCheckedChange = { vm.boughtRanOut(p) })
                                Text(listOf(p.icon, p.name).filter { it.isNotBlank() }.joinToString(" "), style = MaterialTheme.typography.bodyLarge)
                            }
                        }
                    }
                }
            }
            if (toBuy.isNotEmpty()) section("To buy")
            if (byAisle) {
                app.hearth.data.Cooking.byAisle(toBuy) { it.aisle }.forEach { (aisle, inAisle) ->
                    item(key = "aisle-$aisle") {
                        Text(
                            aisle, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(start = 20.dp, top = 10.dp, bottom = 2.dp),
                        )
                    }
                    items(inAisle, key = { it.id }) { item ->
                        ItemRow(item, onToggle = { vm.toggle(item) }, onEdit = { editingItem = item }, onDelete = { vm.delete(item) })
                    }
                }
            } else {
                items(toBuy, key = { it.id }) { item ->
                    ItemRow(item, onToggle = { vm.toggle(item) }, onEdit = { editingItem = item }, onDelete = { vm.delete(item) })
                }
            }
            if (toBuy.isEmpty() && ranOut.isEmpty()) {
                item {
                    Text(
                        if (inCart.isEmpty()) "Nothing on here yet. Add the first thing above." else "All done. Off you go!",
                        Modifier.padding(24.dp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (inCart.isNotEmpty()) section("In the cart")
            items(inCart, key = { it.id }) { item ->
                ItemRow(item, onToggle = { vm.toggle(item) }, onEdit = { editingItem = item }, onDelete = { vm.delete(item) })
            }
        }
    }

    if (editingList) {
        ListSettingsDialog(
            title = "List settings",
            initialName = list?.name.orEmpty(),
            initialShared = list?.shared ?: true,
            confirmLabel = "Save",
            onConfirm = { name, shared -> editingList = false; vm.update(name, shared) },
            onDismiss = { editingList = false },
            canChangeSharing = list?.ownerId == session.uid,
        )
    }
    if (reading) {
        androidx.compose.material3.AlertDialog(onDismissRequest = {}, confirmButton = {}, title = { Text("Reading the receipt…") }, text = { Text("This takes a few seconds.") })
    }
    receipt?.let { r -> ReceiptDialog(r, onApply = vm::applyReceipt, onDismiss = { vm.receipt.value = null }) }
    shared?.let { text ->
        val lines = text.lines().flatMap { app.hearth.data.Spoken.items(it) }
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { vm.shared.value = null },
            title = { Text("Add to ${list?.name.orEmpty()}?") },
            text = { Text(lines.take(12).joinToString("\n") { "• $it" } + if (lines.size > 12) "\n…" else "") },
            confirmButton = { TextButton(onClick = { vm.addShared(text) }) { Text("Add ${lines.size}") } },
            dismissButton = { TextButton(onClick = { vm.shared.value = null }) { Text("Cancel") } },
        )
    }
    editingItem?.let { item ->
        ItemEditSheet(item, vm, onDismiss = { editingItem = null })
    }
}

@Composable
private fun ItemEditSheet(item: Item, vm: ListDetailViewModel, onDismiss: () -> Unit) {
    ItemDialog(
        initialName = item.name,
        initialQuantity = item.quantity,
        onConfirm = { name, qty -> onDismiss(); vm.edit(item, name, qty) },
        onDismiss = onDismiss,
    )
}

private fun LazyListScope.section(title: String) {
    item(key = "header-$title") {
        Text(
            title,
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(20.dp, 16.dp, 16.dp, 2.dp),
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ItemRow(item: Item, onToggle: () -> Unit, onEdit: () -> Unit, onDelete: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    ListItem(
        modifier = Modifier.combinedClickable(onClick = onToggle, onLongClick = { menu = true }),
        headlineContent = {
            Text(
                item.name,
                fontWeight = if (item.checked) null else androidx.compose.ui.text.font.FontWeight.SemiBold,
                textDecoration = if (item.checked) TextDecoration.LineThrough else null,
                color = if (item.checked) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
            )
        },
        supportingContent = {
            val parts = listOfNotNull(item.quantity.ifBlank { null }, item.recipeTitle?.let { "for $it" })
            if (parts.isNotEmpty()) Text(parts.joinToString(", "))
        },
        leadingContent = { Checkbox(checked = item.checked, onCheckedChange = { onToggle() }) },
        trailingContent = {
            IconButton(onClick = onDelete) { Icon(Icons.Outlined.Close, "Remove ${item.name}") }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                DropdownMenuItem(text = { Text("Edit") }, onClick = { menu = false; onEdit() })
            }
        },
    )
}

/** What the receipt shows was bought; ticked are those Hearth found on the list or the Ran out list. */
@Composable
private fun ReceiptDialog(r: app.hearth.data.Receipt, onApply: (List<app.hearth.data.ReceiptMatch>) -> Unit, onDismiss: () -> Unit) {
    val found = r.lines.filter { it.match != null }
    var chosen by remember(r) { mutableStateOf(found.indices.toSet()) }
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(listOf(r.shop.ifBlank { "Receipt" }, if (r.total > 0) "%.2f".format(r.total) else "").filter { it.isNotBlank() }.joinToString(" · ")) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    if (found.isEmpty()) "Nothing on it matches the list or what ran out."
                    else if (r.onPhone) "Read on the phone (add an AI key on the admin page for better reading). Check, then tick them off."
                    else "Found on the list or the Ran out list. Check, then tick them off.",
                    style = MaterialTheme.typography.bodySmall,
                )
                LazyColumn(Modifier.heightIn(max = 380.dp)) {
                    items(found.size) { i ->
                        val l = found[i]
                        Row(Modifier.fillMaxWidth().clickable { chosen = if (i in chosen) chosen - i else chosen + i }, verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(checked = i in chosen, onCheckedChange = null)
                            Column(Modifier.weight(1f)) {
                                Text(l.match!!.name)
                                Text(l.text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            if (l.price > 0) Text("%.2f".format(l.price), style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(enabled = chosen.isNotEmpty(), onClick = { onApply(chosen.map { found[it].match!! }) }) { Text("Tick off ${chosen.size}") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
