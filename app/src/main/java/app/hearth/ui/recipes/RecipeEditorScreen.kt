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

    val knownTags: StateFlow<List<String>> = c.recipes.recipes(s.householdId).map { RecipeSearch.allTags(it) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    init {
        viewModelScope.launch {
            val start = when {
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

    fun save(onSaved: (String) -> Unit) = launchSafely {
        if (title.isBlank()) { say("Give the recipe a title"); return@launchSafely }
        val id = c.recipes.save(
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
        onSaved(id)
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun RecipeEditorScreen(recipeId: String?, fromScan: Boolean, onClose: () -> Unit, onSaved: (String) -> Unit) {
    val session = LocalSession.current
    val vm = hearthViewModel(key = "edit-${recipeId ?: "new"}-$fromScan") { RecipeEditorViewModel(it, session, recipeId, fromScan) }
    val knownTags by vm.knownTags.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    MessageEffect(vm, snackbar)
    var tagInput by remember { mutableStateOf("") }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(if (recipeId == null) "New recipe" else "Edit recipe") },
                navigationIcon = { IconButton(onClick = onClose) { Icon(Icons.Outlined.Close, "Discard changes") } },
                actions = { TextButton(onClick = { vm.save(onSaved) }, enabled = vm.loaded) { Text("Save") } },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        if (!vm.loaded) return@Scaffold
        Column(
            Modifier.fillMaxSize().padding(padding).imePadding().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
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
