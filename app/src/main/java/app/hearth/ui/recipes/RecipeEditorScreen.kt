package app.hearth.ui.recipes

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.hearth.AppContainer
import app.hearth.data.Draft
import app.hearth.data.InboxRepository
import app.hearth.data.model.Ingredient
import app.hearth.data.model.Recipe
import app.hearth.domain.Names
import app.hearth.domain.RecipeSearch
import app.hearth.ui.common.HearthViewModel
import app.hearth.ui.common.LocalSession
import app.hearth.ui.common.MessageEffect
import app.hearth.ui.common.Session
import app.hearth.ui.common.hearthViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class RecipeEditorViewModel(
    private val c: AppContainer,
    private val s: Session,
    private val recipeId: String?,
    fromScan: Boolean,
    private val draftId: String? = null,
) : HearthViewModel() {
    var loaded by mutableStateOf(false); private set
    var title by mutableStateOf("")
    var description by mutableStateOf("")
    var servings by mutableStateOf("")
    var source by mutableStateOf("")
    /** The scanned photo, saved with a new recipe. */
    private var photo: ByteArray? = null
    val ingredients = mutableStateListOf<Ingredient>()
    val steps = mutableStateListOf<String>()
    val tags = mutableStateListOf<String>()
    var notice by mutableStateOf<String?>(null); private set
    private var base = Recipe()
    /** The draft being checked, when it came from the recipe inbox. */
    var draft by mutableStateOf<Draft?>(null); private set
    var keepScan by mutableStateOf(true)
    /** Someone else checked the draft or threw it away. */
    var gone by mutableStateOf(false); private set
    var saving by mutableStateOf(false); private set

    val knownTags: StateFlow<List<String>> = c.recipes.recipes(s.householdId).map { RecipeSearch.allTags(it) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    init {
        viewModelScope.launch {
            if (draftId != null) {
                draft = try {
                    c.inbox.draft(draftId)
                } catch (e: app.hearth.data.remote.ApiException) {
                    say(e.message ?: "Couldn't open the draft.")
                    return@launch
                }
                gone = draft == null
            }
            val start = when {
                draftId != null -> draft?.recipe
                fromScan -> c.scanDraft.value?.also { c.scanDraft.value = null }?.let { notice = it.notice; photo = it.photo; it.recipe }
                recipeId != null -> c.recipes.recipe(s.householdId, recipeId).first()
                else -> null
            } ?: Recipe(ingredients = listOf(Ingredient("", "")), steps = listOf(""))
            base = start
            title = start.title
            description = start.description
            servings = start.servings
            source = start.source
            ingredients += start.ingredients.ifEmpty { listOf(Ingredient("", "")) }
            steps += start.steps.ifEmpty { listOf("") }
            tags += start.tags.map(Names::tag).distinct()
            if (fromScan) notice = notice ?: "Read from your photo. Check it, then save."

            loaded = true
        }
    }

    fun addTag(raw: String) {
        raw.split(',').map(Names::tag).filter { it.isNotEmpty() && it !in tags }.forEach { tags += it }
    }

    /** Takes the draft off the pile. Gives the next one to check, or null when it was the last. */
    private suspend fun nextAfter(d: Draft): String? {
        val all = c.inbox.drafts(s.householdId).first()
        c.inbox.discard(d.id)
        return InboxRepository.next(all, d.id)?.id
    }

    fun discard(onChecked: (String?) -> Unit) = launchSafely { draft?.let { onChecked(nextAfter(it)) } }

    /** Saves a checked draft as a recipe, with its first page as the photo if wanted. */
    fun saveDraft(onChecked: (String?) -> Unit) = launchSafely {
        val d = draft ?: return@launchSafely
        if (title.isBlank()) { say("Give the recipe a title"); return@launchSafely }
        if (saving) return@launchSafely
        saving = true
        try {
            val page = if (keepScan) d.pictures.firstOrNull()?.let { c.pb.download(it) } else null
            store(page)
            // Saved is what counts: a draft that lingers can be thrown away.
            onChecked(try { nextAfter(d) } catch (e: app.hearth.data.remote.ApiException) { null })
        } finally {
            saving = false
        }
    }

    fun save(onSaved: (String) -> Unit) = launchSafely {
        if (title.isBlank()) { say("Give the recipe a title"); return@launchSafely }
        onSaved(store(photo))
    }

    private suspend fun store(photo: ByteArray?): String =
        c.recipes.save(
            s.householdId,
            s.uid,
            base.copy(
                id = recipeId.orEmpty(),
                title = title,
                description = description,
                servings = servings,
                source = source,
                ingredients = ingredients.toList(),
                steps = steps.toList(),
                tags = tags.toList(),
            ),
            photo,
        )
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun RecipeEditorScreen(
    recipeId: String?, fromScan: Boolean, onClose: () -> Unit, onSaved: (String) -> Unit,
    draftId: String? = null, onChecked: (String?) -> Unit = {},
) {
    val session = LocalSession.current
    val vm = hearthViewModel(key = "edit-${recipeId ?: draftId ?: "new"}-$fromScan") { RecipeEditorViewModel(it, session, recipeId, fromScan, draftId) }
    val knownTags by vm.knownTags.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    MessageEffect(vm, snackbar)
    var tagInput by remember { mutableStateOf("") }
    var discarding by remember { mutableStateOf(false) }
    if (discarding) {
        DiscardDialog(vm.title, onDiscard = { discarding = false; vm.discard(onChecked) }, onDismiss = { discarding = false })
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(if (draftId != null) "Check recipe" else if (recipeId == null) "New recipe" else "Edit recipe") },
                navigationIcon = { IconButton(onClick = onClose) { Icon(Icons.Outlined.Close, "Discard changes") } },
                actions = {
                    if (draftId != null) TextButton(onClick = { discarding = true }, enabled = vm.draft != null) { Text("Discard") }
                    TextButton(
                        onClick = { if (draftId != null) vm.saveDraft(onChecked) else vm.save(onSaved) },
                        enabled = vm.loaded && !vm.saving && !vm.gone,
                    ) { Text("Save") }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        if (!vm.loaded) return@Scaffold
        Column(
            Modifier.fillMaxSize().padding(padding).imePadding().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (vm.gone) Text("Someone already checked this one.")
            vm.draft?.let { DraftPages(it, vm.keepScan) { on -> vm.keepScan = on } }
            vm.notice?.let { notice ->
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)) {
                    Row(Modifier.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Icon(Icons.Outlined.AutoAwesome, null)
                        Text(notice, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
            OutlinedTextField(
                vm.title, { vm.title = it }, label = { Text("Title") }, singleLine = true,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                vm.description, { vm.description = it }, label = { Text("Description") },
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                modifier = Modifier.fillMaxWidth(), minLines = 2,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(vm.servings, { vm.servings = it }, label = { Text("Serves") }, singleLine = true, modifier = Modifier.weight(0.35f))
                OutlinedTextField(
                    vm.source, { vm.source = it }, label = { Text("Source") }, singleLine = true,
                    placeholder = { Text("Book, website or person") }, modifier = Modifier.weight(0.65f),
                )
            }

            Section("Tags")
            if (vm.tags.isNotEmpty()) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    vm.tags.toList().forEach { tag ->
                        InputChip(
                            selected = false,
                            onClick = { vm.tags.remove(tag) },
                            label = { Text(tag) },
                            trailingIcon = { Icon(Icons.Outlined.Close, "Remove $tag", Modifier.size(16.dp)) },
                        )
                    }
                }
            }
            OutlinedTextField(
                value = tagInput, onValueChange = { tagInput = it },
                label = { Text("Add tags, comma separated") }, singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { vm.addTag(tagInput); tagInput = "" }),
                trailingIcon = {
                    IconButton(onClick = { vm.addTag(tagInput); tagInput = "" }, enabled = tagInput.isNotBlank()) {
                        Icon(Icons.Outlined.Add, "Add tag")
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            )
            val suggestions = knownTags.filter { it !in vm.tags && it.startsWith(Names.tag(tagInput)) }.take(12)
            if (suggestions.isNotEmpty()) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    suggestions.forEach { tag ->
                        SuggestionChip(onClick = { vm.addTag(tag); tagInput = "" }, label = { Text(tag) })
                    }
                }
            }

            Section("Ingredients")
            vm.ingredients.forEachIndexed { i, ingredient ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        ingredient.quantity, { vm.ingredients[i] = ingredient.copy(quantity = it) },
                        placeholder = { Text("Amount") }, singleLine = true,
                        modifier = Modifier.weight(0.35f),
                    )
                    OutlinedTextField(
                        ingredient.name, { vm.ingredients[i] = ingredient.copy(name = it) },
                        placeholder = { Text("Ingredient") }, singleLine = true,
                        modifier = Modifier.weight(0.65f),
                    )
                    IconButton(onClick = { vm.ingredients.removeAt(i) }) { Icon(Icons.Outlined.Close, "Remove ingredient") }
                }
            }
            TextButton(onClick = { vm.ingredients += Ingredient("", "") }) {
                Icon(Icons.Outlined.Add, null); Text("Add ingredient")
            }

            Section("Method")
            vm.steps.forEachIndexed { i, step ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        step, { vm.steps[i] = it },
                        label = { Text("Step ${i + 1}") },
                        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(onClick = { vm.steps.removeAt(i) }) { Icon(Icons.Outlined.Close, "Remove step") }
                }
            }
            TextButton(onClick = { vm.steps += "" }) {
                Icon(Icons.Outlined.Add, null); Text("Add step")
            }
        }
    }
}

@Composable
private fun Section(text: String) {
    Text(text, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 8.dp))
}
