package app.hearth.ui.recipes

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Lightbulb
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.automirrored.outlined.MenuBook
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.hearth.AppContainer
import app.hearth.data.model.Recipe
import app.hearth.domain.RecipeSearch
import app.hearth.R
import app.hearth.ui.common.Magnet
import app.hearth.ui.common.magnetFill
import app.hearth.ui.common.MagnetChip
import app.hearth.ui.common.PlayfulEmpty
import app.hearth.ui.common.StickerButton
import app.hearth.ui.common.sticker
import app.hearth.ui.theme.Ink
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Color
import app.hearth.ui.common.HearthViewModel
import app.hearth.ui.common.LocalSession
import app.hearth.ui.common.Session
import app.hearth.ui.common.hearthViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class RecipesViewModel(private val c: AppContainer, s: Session) : HearthViewModel() {
    /** Recipes other households sent, waiting to be kept or turned down. */
    val waiting: StateFlow<List<app.hearth.data.model.SentRecipe>> = c.friends.waiting(s.householdId)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    fun keep(sent: app.hearth.data.model.SentRecipe) = launchSafely { c.friends.keep(sent.id); say("\"${sent.recipe.title}\" is in your recipe book") }
    fun turnDown(sent: app.hearth.data.model.SentRecipe) = launchSafely { c.friends.turnDown(sent.id); say("Turned down") }

    private val all = c.recipes.recipes(s.householdId)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    val query = MutableStateFlow("")
    val selectedTags = MutableStateFlow<Set<String>>(emptySet())

    val tags: StateFlow<List<String>> = all.map { RecipeSearch.allTags(it.orEmpty()) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    /** Thumbs and when each was last cooked, by recipe id. */
    val memory: StateFlow<Map<String, app.hearth.data.Memory>> = c.memory.all()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())
    val onlyFavourites = MutableStateFlow(false)
    val results: StateFlow<List<Recipe>?> = combine(all, query, selectedTags, onlyFavourites, memory) { recipes, q, t, fav, m ->
        recipes?.let { RecipeSearch.filter(it, q, t) }?.filter { !fav || m[it.id]?.favourite == true }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    val hasRecipes: StateFlow<Boolean?> = all.map { it?.isNotEmpty() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** Recipes read from the inbox, waiting to be checked. */
    val drafts: StateFlow<Int> = c.inbox.drafts(s.householdId).map { it.size }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0)

    fun toggleTag(tag: String) {
        selectedTags.value = selectedTags.value.let { if (tag in it) it - tag else it + tag }
    }

    /** True while a page is being read. */
    val importing = MutableStateFlow(false)
    val importError = MutableStateFlow<String?>(null)

    /** Reads a recipe page; the editor opens with it to check before saving. */
    fun importFrom(url: String, then: () -> Unit) {
        importing.value = true
        importError.value = null
        viewModelScope.launch {
            try {
                c.scanDraft.value = c.recipes.importFrom(url)
                then()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                importError.value = e.message ?: "Couldn't read that page."
            } finally {
                importing.value = false
            }
        }
    }

    /** What's in stock at home, to pick from. */
    val atHome: StateFlow<List<String>> = c.pantry.pantry(s.householdId).map { all -> all.filter { !it.outOfStock }.map { it.name } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val ideas = MutableStateFlow<List<app.hearth.data.RecipeRepository.UseUp>?>(null)
    fun useUp(have: List<String>) = launchSafely { ideas.value = c.recipes.useUp(have) }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun RecipesScreen(onOpen: (String) -> Unit, onWrite: () -> Unit, onScan: () -> Unit, onImported: () -> Unit = {}, onDrafts: () -> Unit = {}) {
    val session = LocalSession.current
    val vm = hearthViewModel { RecipesViewModel(it, session) }
    val results by vm.results.collectAsStateWithLifecycle()
    val tags by vm.tags.collectAsStateWithLifecycle()
    val selected by vm.selectedTags.collectAsStateWithLifecycle()
    val query by vm.query.collectAsStateWithLifecycle()
    val drafts by vm.drafts.collectAsStateWithLifecycle()
    val hasRecipes by vm.hasRecipes.collectAsStateWithLifecycle()
    val memory by vm.memory.collectAsStateWithLifecycle()
    val onlyFavourites by vm.onlyFavourites.collectAsStateWithLifecycle()
    val anyFavourites = onlyFavourites || memory.values.any { it.favourite }

    val waiting by vm.waiting.collectAsStateWithLifecycle()
    val snackbar = androidx.compose.runtime.remember { androidx.compose.material3.SnackbarHostState() }
    app.hearth.ui.common.MessageEffect(vm, snackbar)

    var tool by rememberSaveable { mutableStateOf<String?>(null) }
    when (tool) {
        "link" -> ImportDialog(vm, onDone = { tool = null; onImported() }, onDismiss = { tool = null })
        "use" -> UseItUpDialog(vm, onOpen = { tool = null; onOpen(it) }, onDismiss = { tool = null })
    }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Recipes") },
                actions = {
                    if (hasRecipes == true) {
                        androidx.compose.material3.IconButton(onClick = { vm.ideas.value = null; tool = "use" }) {
                            Icon(Icons.Outlined.Lightbulb, "Use it up: what can I make?")
                        }
                    }
                    androidx.compose.material3.IconButton(onClick = { tool = "link" }) { Icon(Icons.Outlined.Link, "Recipe from a link") }
                },
            )
        },
        snackbarHost = { androidx.compose.material3.SnackbarHost(snackbar) },
        floatingActionButton = {
            Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(14.dp)) {
                StickerButton("Write", Icons.Outlined.Edit, onClick = onWrite, color = Color.White)
                StickerButton("Scan a recipe", Icons.Outlined.PhotoCamera, onClick = onScan)
            }
        },
    ) { padding ->
        if (hasRecipes == false) {
            Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(bottom = 160.dp)) {
                SentToYou(waiting, vm::keep, vm::turnDown)
                if (drafts > 0) DraftsWaiting(drafts, onDrafts)
                PlayfulEmpty(
                    R.drawable.doodle_pot,
                    "Your recipe book is empty",
                    "Snap a cookbook page or grandma's handwritten card and Hearth copies it out for you. Or type one in.",
                )
            }
            return@Scaffold
        }
        LazyColumn(
            Modifier.fillMaxSize().padding(padding).testTag("recipe-list"),
            contentPadding = PaddingValues(bottom = 160.dp),
        ) {
            if (drafts > 0) item { DraftsWaiting(drafts, onDrafts) }
            item {
                OutlinedTextField(
                    value = query, onValueChange = { vm.query.value = it },
                    placeholder = { Text("Search recipes, ingredients, tags") },
                    leadingIcon = { Icon(Icons.Outlined.Search, null) },
                    trailingIcon = {
                        if (query.isNotEmpty()) IconButton(onClick = { vm.query.value = "" }) { Icon(Icons.Outlined.Close, "Clear search") }
                    },
                    singleLine = true,
                    shape = RoundedCornerShape(50),
                    modifier = Modifier.fillMaxWidth().padding(16.dp, 8.dp),
                )
            }
            if (waiting.isNotEmpty()) item { SentToYou(waiting, vm::keep, vm::turnDown) }
            if (tags.isNotEmpty() || anyFavourites) {
                item {
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (anyFavourites) item {
                            MagnetChip("Favourites", selected = onlyFavourites, onClick = { vm.onlyFavourites.value = !onlyFavourites })
                        }
                        items(tags) { tag ->
                            MagnetChip(tag, selected = tag in selected, onClick = { vm.toggleTag(tag) })
                        }
                    }
                }
            }
            val list = results.orEmpty()
            if (results != null && list.isEmpty()) {
                item {
                    Text(
                        "Nothing matches that. Maybe it's time to invent it?",
                        Modifier.padding(24.dp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            item { androidx.compose.foundation.layout.Spacer(Modifier.height(8.dp)) }
            items(list, key = { it.id }) { recipe ->
                Row(
                    Modifier.fillMaxWidth().padding(18.dp, 8.dp, 20.dp, 8.dp).height(androidx.compose.foundation.layout.IntrinsicSize.Min)
                        .sticker(MaterialTheme.colorScheme.surfaceContainerLowest, offset = 3.dp)
                        .clickable { onOpen(recipe.id) },
                ) {
                    Box(
                        Modifier.width(104.dp).heightIn(min = 120.dp).fillMaxHeight().background(magnetFill(Magnet.of(recipe.id))),
                        contentAlignment = Alignment.Center,
                    ) {
                        val url = recipe.photoUrl
                        if (url != null) {
                            app.hearth.ui.common.RemoteImage("$url?thumb=600x0", null, Modifier.matchParentSize())
                        } else {
                            Text(recipe.title.trim().take(1).uppercase().ifBlank { "?" }, style = MaterialTheme.typography.displayMedium, color = Ink)
                        }
                    }
                    Box(Modifier.width(2.dp).heightIn(min = 120.dp).fillMaxHeight().background(Ink))
                    Column(Modifier.weight(1f).padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(recipe.title.ifBlank { "Untitled" }, style = MaterialTheme.typography.titleMedium)
                        Text(
                            listOfNotNull(
                                "${recipe.ingredients.size} ingredients",
                                recipe.servings.ifBlank { null }?.let { "serves $it" },
                            ).joinToString(", "),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        memory[recipe.id]?.let { m ->
                            if (m.favourite) FavouriteLabel()
                            if (m.last.isNotEmpty()) {
                                Text(
                                    "Last made ${app.hearth.data.MemoryRepository.agoInWords(m.last)}",
                                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        if (recipe.tags.isNotEmpty()) {
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                recipe.tags.take(3).forEach { tag -> MagnetChip(tag, onClick = { vm.toggleTag(tag) }) }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ImportDialog(vm: RecipesViewModel, onDone: () -> Unit, onDismiss: () -> Unit) {
    var url by rememberSaveable { mutableStateOf("") }
    val busy by vm.importing.collectAsStateWithLifecycle()
    val error by vm.importError.collectAsStateWithLifecycle()
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Recipe from a link") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Paste the address of a recipe page. Most recipe sites work; you check it before it's saved.")
                OutlinedTextField(
                    url, { url = it }, singleLine = true, placeholder = { Text("https://…") },
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Uri),
                    modifier = Modifier.fillMaxWidth(),
                )
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            androidx.compose.material3.TextButton(enabled = url.isNotBlank() && !busy, onClick = { vm.importFrom(url, onDone) }) {
                Text(if (busy) "Reading the page…" else "Get the recipe")
            }
        },
        dismissButton = { androidx.compose.material3.TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun UseItUpDialog(vm: RecipesViewModel, onOpen: (String) -> Unit, onDismiss: () -> Unit) {
    var have by rememberSaveable { mutableStateOf("") }
    val atHome by vm.atHome.collectAsStateWithLifecycle()
    val ideas by vm.ideas.collectAsStateWithLifecycle()
    val words = have.split(',').map { it.trim() }.filter { it.isNotEmpty() }
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Use it up") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.heightIn(max = 480.dp)) {
                Text("What needs using? Hearth finds recipes in your book that use it.")
                OutlinedTextField(have, { have = it }, singleLine = true, placeholder = { Text("spinach, eggs, feta") }, modifier = Modifier.fillMaxWidth())
                if (atHome.isNotEmpty()) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        atHome.take(12).forEach { name ->
                            val on = words.any { it.equals(name, ignoreCase = true) }
                            androidx.compose.material3.FilterChip(
                                selected = on,
                                onClick = { have = (if (on) words.filterNot { it.equals(name, true) } else words + name).joinToString(", ") },
                                label = { Text(name) },
                            )
                        }
                    }
                }
                ideas?.let { list ->
                    if (list.isEmpty()) Text("Nothing in your book uses that yet.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    LazyColumn {
                        items(list.size) { i ->
                            val idea = list[i]
                            Column(Modifier.fillMaxWidth().clickable { onOpen(idea.id) }.padding(vertical = 6.dp)) {
                                Text(idea.title, style = MaterialTheme.typography.titleMedium)
                                Text(
                                    "Uses ${idea.uses.joinToString(", ")}" +
                                        if (idea.missing.isEmpty()) ". Nothing else needed!" else ". Also needs ${idea.missing.take(5).joinToString(", ")}",
                                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { androidx.compose.material3.TextButton(enabled = words.isNotEmpty(), onClick = { vm.useUp(words) }) { Text("Find") } },
        dismissButton = { androidx.compose.material3.TextButton(onClick = onDismiss) { Text("Close") } },
    )
}
