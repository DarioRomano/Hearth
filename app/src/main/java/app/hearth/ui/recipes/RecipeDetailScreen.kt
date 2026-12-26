package app.hearth.ui.recipes

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.size
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.selection.selectable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.outlined.AddShoppingCart
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.hearth.AppContainer
import app.hearth.data.model.PantryItem
import app.hearth.data.model.Recipe
import app.hearth.data.model.ShoppingList
import app.hearth.domain.Names
import app.hearth.ui.common.HearthViewModel
import app.hearth.ui.common.LocalSession
import app.hearth.ui.common.MessageEffect
import app.hearth.ui.common.Session
import app.hearth.ui.common.hearthViewModel
import app.hearth.ui.common.shareText
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

class RecipeDetailViewModel(private val c: AppContainer, private val s: Session, private val recipeId: String) : HearthViewModel() {
    val recipe: StateFlow<Recipe?> = c.recipes.recipe(s.householdId, recipeId)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    val lists: StateFlow<List<ShoppingList>> = c.shopping.lists(s.householdId, s.uid)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val pantry: StateFlow<List<PantryItem>?> = c.pantry.pantry(s.householdId)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    val health: StateFlow<app.hearth.data.Health?> = kotlinx.coroutines.flow.combine(c.plan.health(), kotlinx.coroutines.flow.flowOf(recipeId)) { all, id -> all[id] }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** The household's own rating; "" lets Hearth work it out. */
    fun rate(level: String) = launchSafely {
        c.plan.setHealth(recipeId, level)
        say(if (level.isEmpty()) "Hearth rates it again" else "Rated ${app.hearth.data.LEVEL_NAMES[level]}")
    }

    /** Null until the server has answered. */
    val memory: StateFlow<app.hearth.data.Memory?> = c.memory.all().map { it[recipeId] ?: app.hearth.data.Memory() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    val cookings: StateFlow<List<app.hearth.data.PastCooking>> = c.memory.cookings(recipeId)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val members: StateFlow<Map<String, String>> = c.households.household(s.householdId).map { it?.members.orEmpty() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())

    /** After cooking: how was it? */
    val asking = kotlinx.coroutines.flow.MutableStateFlow<HowWasIt?>(null)

    fun thumb(verdict: String) = launchSafely { c.memory.rate(recipeId, verdict) }
    fun setNote(cookingId: String, note: String) = launchSafely { c.memory.setNote(cookingId, note) }
    fun forget(cookingId: String) = launchSafely { c.memory.forget(cookingId) }

    /** "I cooked this" counts straight away; the thumb and note can follow. */
    fun cooked() = launchSafely { asking.value = HowWasIt(cookedMessage(c.memory.cooked(recipeId))) }

    fun saveCooked(verdict: String?, note: String?) = launchSafely {
        val points = c.memory.cooked(recipeId, verdict, note)
        asking.value = null
        say(if (points == null) "Saved for next time" else cookedMessage(points))
    }

    private fun cookedMessage(points: Int?) =
        if (points == null) "Already counted today. Enjoy it!" else "Cooked! +$points points, and Haku is eyeing the leftovers."

    /** Adds the chosen ingredients to [listId], or to a new list named [newListName]. */
    fun addToList(recipe: Recipe, indices: Set<Int>, listId: String?, newListName: String?, factor: Double = 1.0) = launchSafely {
        val chosen = recipe.ingredients.filterIndexed { i, _ -> i in indices }
            .map { it.copy(quantity = app.hearth.data.Cooking.scaleQuantity(it.quantity, factor)) }
        val target = listId ?: c.shopping.createList(s.householdId, s.uid, newListName ?: "Shopping", shared = true)
        val name = lists.value.firstOrNull { it.id == target }?.name ?: newListName ?: "the list"
        c.shopping.addIngredients(s.householdId, target, s.uid, chosen, recipe.title)
        say("Added ${chosen.size} ingredients to $name")
    }

    /** Households to send this to; null until the server has answered. */
    val friends: StateFlow<List<app.hearth.data.model.Friend>?> = c.friends.friends()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    fun send(to: app.hearth.data.model.Friend) = launchSafely { c.friends.send(recipeId, to.id); say("Sent to ${to.name}") }

    fun delete(onDone: () -> Unit) {
        c.runDetached { c.recipes.delete(s.householdId, recipeId) }
        onDone()
    }
}

fun shareableRecipe(r: Recipe): String = buildString {
    appendLine(r.title)
    if (r.description.isNotBlank()) appendLine().appendLine(r.description)
    if (r.servings.isNotBlank()) appendLine().appendLine("Serves ${r.servings}")
    appendLine().appendLine("Ingredients")
    r.ingredients.forEach { appendLine("• $it") }
    appendLine().appendLine("Method")
    r.steps.forEachIndexed { i, step -> appendLine("${i + 1}. $step") }
    if (r.tags.isNotEmpty()) appendLine().appendLine(r.tags.joinToString(" ") { "#" + it.replace(' ', '-') })
}.trim()

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun RecipeDetailScreen(recipeId: String, onBack: () -> Unit, onEdit: () -> Unit) {
    var serves by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf<Int?>(null) }
    var cooking by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf(false) }
    var askDelete by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    val session = LocalSession.current
    val vm = hearthViewModel(key = "recipe-$recipeId") { RecipeDetailViewModel(it, session, recipeId) }
    val recipe by vm.recipe.collectAsStateWithLifecycle()
    val lists by vm.lists.collectAsStateWithLifecycle()
    val pantry by vm.pantry.collectAsStateWithLifecycle()
    val health by vm.health.collectAsStateWithLifecycle()
    val memory by vm.memory.collectAsStateWithLifecycle()
    val cookings by vm.cookings.collectAsStateWithLifecycle()
    val members by vm.members.collectAsStateWithLifecycle()
    val asking by vm.asking.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    MessageEffect(vm, snackbar)
    val context = LocalContext.current

    // Staples the household has in stock are unticked by default: no need to buy them.
    val atHome = remember(pantry) { pantry.orEmpty().filter { !it.outOfStock }.map { Names.key(it.name) }.toSet() }
    val selected = remember { mutableStateListOf<Int>() }
    var initialised by remember { mutableStateOf(false) }
    LaunchedEffect(recipe, pantry) {
        val r = recipe ?: return@LaunchedEffect
        if (!initialised && pantry != null) {
            selected.clear()
            selected += r.ingredients.indices.filter { Names.key(r.ingredients[it].name) !in atHome }
            initialised = true
        }
    }
    var picking by rememberSaveable { mutableStateOf(false) }
    var sending by rememberSaveable { mutableStateOf(false) }
    val friends by vm.friends.collectAsStateWithLifecycle()

    Scaffold(
        topBar = {
            TopAppBar(
                title = {},
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Back") } },
                actions = {
                    if (recipe != null && friends != null) {
                        IconButton(onClick = { sending = true }) { Icon(Icons.AutoMirrored.Outlined.Send, "Send to another household") }
                    }
                    recipe?.let { r ->
                        IconButton(onClick = { shareText(context, r.title, shareableRecipe(r)) }) { Icon(Icons.Outlined.Share, "Share recipe") }
                    }
                    IconButton(onClick = onEdit) { Icon(Icons.Outlined.Edit, "Edit recipe") }
                    IconButton(onClick = { askDelete = true }) { Icon(Icons.Outlined.Delete, "Delete recipe") }
                },
            )
            app.hearth.ui.common.ConfirmDialog(
                if (askDelete) "Delete \"${recipe?.title.orEmpty()}\"?" else null, "Delete",
                onDismiss = { askDelete = false }, onYes = { vm.delete(onBack) },
                detail = "It goes for everyone in the household, with its photo.",
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
        floatingActionButton = {
            if (selected.isNotEmpty()) {
                app.hearth.ui.common.StickerButton("Add ${selected.size} to a list", Icons.Outlined.AddShoppingCart, onClick = { picking = true })
            }
        },
    ) { padding ->
        val r = recipe ?: return@Scaffold
        // Cooking for more (or fewer) than the recipe says: every quantity follows.
        val base = app.hearth.data.Cooking.servingsOf(r.servings)
        val people = serves ?: base
        val factor = if (base > 0 && people > 0) people.toDouble() / base else 1.0
        if (cooking) {
            CookMode(
                r, factor, notes = cookings.map { it.note }.filter { it.isNotBlank() }.take(3),
                onClose = { cooking = false },
                onDone = { cooking = false; vm.asking.value = HowWasIt(null) },
            )
        }
        asking?.let { a ->
            val today = java.time.LocalDate.now().toString()
            HowWasItDialog(
                a, verdict = memory?.verdictOf(session.uid).orEmpty(),
                note = cookings.firstOrNull { it.user == session.uid && it.day == today }?.note.orEmpty(),
                onSave = vm::saveCooked, onDismiss = { vm.asking.value = null },
            )
        }
        LazyColumn(Modifier.fillMaxSize().padding(padding), contentPadding = PaddingValues(bottom = 96.dp)) {
            r.photoUrl?.let { url ->
                item {
                    app.hearth.ui.common.RemoteImage(
                        url, "Photo of ${r.title}",
                        Modifier.fillMaxWidth().height(220.dp),
                    )
                }
            }
            item {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(r.title, style = MaterialTheme.typography.headlineMedium)
                    if (r.description.isNotBlank()) Text(r.description, style = MaterialTheme.typography.bodyLarge)
                    if (r.source.isNotBlank()) {
                        Text("From ${r.source}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (base > 0) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Serves", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.secondary)
                            IconButton(onClick = { serves = (people - 1).coerceAtLeast(1) }) { Text("−", style = MaterialTheme.typography.titleLarge) }
                            Text("$people", style = MaterialTheme.typography.titleMedium)
                            IconButton(onClick = { serves = (people + 1).coerceAtMost(40) }) { Text("+", style = MaterialTheme.typography.titleLarge) }
                            if (people != base) TextButton(onClick = { serves = null }) { Text("as written ($base)") }
                        }
                    } else if (r.servings.isNotBlank()) {
                        Text("Serves ${r.servings}", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.secondary)
                    }
                    if (r.tags.isNotEmpty()) {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            r.tags.forEach { app.hearth.ui.common.MagnetChip(it) }
                        }
                    }
                    memory?.let { MemoryRow(it, session.uid, vm::thumb) }
                    health?.let { h -> HealthRow(h, vm::rate) }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (r.steps.any { it.isNotBlank() }) {
                            androidx.compose.material3.Button(onClick = { cooking = true }) { Text("Start cooking") }
                        }
                        androidx.compose.material3.OutlinedButton(onClick = vm::cooked) { Text("I cooked this") }
                    }
                }
            }
            if (cookings.isNotEmpty()) item { CookingNotes(cookings, members, session.uid, vm::setNote, vm::forget) }
            item {
                Row(Modifier.fillMaxWidth().padding(16.dp, 8.dp, 8.dp, 0.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Ingredients", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                    TextButton(onClick = {
                        if (selected.size == r.ingredients.size) selected.clear()
                        else { selected.clear(); selected += r.ingredients.indices }
                    }) { Text(if (selected.size == r.ingredients.size) "Select none" else "Select all") }
                }
            }
            itemsIndexed(r.ingredients) { i, ingredient ->
                val home = Names.key(ingredient.name) in atHome
                ListItem(
                    modifier = Modifier.clickable { if (i in selected) selected.remove(i) else selected += i },
                    headlineContent = { Text(ingredient.name) },
                    supportingContent = {
                        val qty = app.hearth.data.Cooking.scaleQuantity(ingredient.quantity, factor)
                        val parts = listOfNotNull(qty.ifBlank { null }, if (home) "you have this at home" else null)
                        if (parts.isNotEmpty()) Text(parts.joinToString(", "))
                    },
                    leadingContent = {
                        Checkbox(checked = i in selected, onCheckedChange = { if (it) selected += i else selected.remove(i) })
                    },
                )
            }
            item {
                Text("Method", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(16.dp, 24.dp, 16.dp, 8.dp))
            }
            itemsIndexed(r.steps) { i, step ->
                Row(Modifier.padding(16.dp, 8.dp)) {
                    val dot = listOf(app.hearth.ui.common.Magnet.Butter, app.hearth.ui.common.Magnet.Lilac, app.hearth.ui.common.Magnet.Radish)[i % 3]
                    androidx.compose.foundation.layout.Box(
                        Modifier.size(34.dp).clip(androidx.compose.foundation.shape.CircleShape).background(dot.strong)
                            .border(2.dp, app.hearth.ui.theme.Ink, androidx.compose.foundation.shape.CircleShape),
                        contentAlignment = Alignment.Center,
                    ) { Text("${i + 1}", style = MaterialTheme.typography.titleMedium, color = app.hearth.ui.theme.Ink) }
                    androidx.compose.foundation.layout.Spacer(Modifier.width(14.dp))
                    Text(step, style = MaterialTheme.typography.bodyLarge)
                }
            }
        }
        if (sending) {
            SendRecipeDialog(friends.orEmpty(), onSend = { sending = false; vm.send(it) }, onDismiss = { sending = false })
        }
        if (picking) {
            ListPickerDialog(
                lists = lists,
                onPick = { listId, newName ->
                    picking = false
                    vm.addToList(r, selected.toSet(), listId, newName, factor)
                },
                onDismiss = { picking = false },
            )
        }
    }
}

@Composable
private fun ListPickerDialog(
    lists: List<ShoppingList>,
    onPick: (listId: String?, newListName: String?) -> Unit,
    onDismiss: () -> Unit,
) {
    var choice by rememberSaveable { mutableStateOf(lists.firstOrNull()?.id ?: NEW) }
    var newName by rememberSaveable { mutableStateOf("Shopping") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add to which list?") },
        text = {
            Column {
                (lists.map { it.id to it.name } + (NEW to "New list")).forEach { (id, name) ->
                    Row(
                        Modifier.fillMaxWidth().selectable(selected = choice == id, onClick = { choice = id }, role = Role.RadioButton)
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = choice == id, onClick = null)
                        Text(name, Modifier.padding(start = 12.dp))
                    }
                }
                if (choice == NEW) {
                    OutlinedTextField(newName, { newName = it }, label = { Text("List name") }, singleLine = true)
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { if (choice == NEW) onPick(null, newName) else onPick(choice, null) },
                enabled = choice != NEW || newName.isNotBlank(),
            ) { Text("Add") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

private const val NEW = "__new__"

/** How healthy Hearth thinks the recipe is, and a way to set it by hand. */
@Composable
private fun HealthRow(h: app.hearth.data.Health, rate: (String) -> Unit) {
    var open by remember { androidx.compose.runtime.mutableStateOf(false) }
    val why = (h.good + h.watch).joinToString(", ")
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        app.hearth.ui.plan.LevelLabel(h.level)
        Text(
            if (h.manual) "set by your household" else why.ifBlank { "nothing stood out" },
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f),
        )
        androidx.compose.foundation.layout.Box {
            androidx.compose.material3.TextButton(onClick = { open = true }) { Text("How healthy?") }
            androidx.compose.material3.DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                (listOf("" to "Let Hearth decide") + app.hearth.data.LEVEL_NAMES.toList()).forEach { (level, name) ->
                    androidx.compose.material3.DropdownMenuItem(text = { Text(name) }, onClick = { open = false; rate(level) })
                }
            }
        }
    }
}
