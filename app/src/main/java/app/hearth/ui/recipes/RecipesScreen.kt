package app.hearth.ui.recipes

import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.hearth.AppContainer
import app.hearth.data.model.Recipe
import app.hearth.domain.RecipeSearch
import app.hearth.ui.common.EmptyState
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

class RecipesViewModel(c: AppContainer, s: Session) : HearthViewModel() {
    private val all = c.recipes.recipes(s.householdId)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    val query = MutableStateFlow("")
    val selectedTags = MutableStateFlow<Set<String>>(emptySet())

    val tags: StateFlow<List<String>> = all.map { RecipeSearch.allTags(it.orEmpty()) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val results: StateFlow<List<Recipe>?> = combine(all, query, selectedTags) { recipes, q, t ->
        recipes?.let { RecipeSearch.filter(it, q, t) }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    val hasRecipes: StateFlow<Boolean?> = all.map { it?.isNotEmpty() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    fun toggleTag(tag: String) {
        selectedTags.value = selectedTags.value.let { if (tag in it) it - tag else it + tag }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun RecipesScreen(onOpen: (String) -> Unit, onWrite: () -> Unit, onScan: () -> Unit) {
    val session = LocalSession.current
    val vm = hearthViewModel { RecipesViewModel(it, session) }
    val results by vm.results.collectAsStateWithLifecycle()
    val tags by vm.tags.collectAsStateWithLifecycle()
    val selected by vm.selectedTags.collectAsStateWithLifecycle()
    val query by vm.query.collectAsStateWithLifecycle()
    val hasRecipes by vm.hasRecipes.collectAsStateWithLifecycle()

    Scaffold(
        topBar = { TopAppBar(title = { Text("Recipes") }) },
        floatingActionButton = {
            Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                SmallFloatingActionButton(onClick = onWrite) { Icon(Icons.Outlined.Edit, "Write a recipe") }
                ExtendedFloatingActionButton(
                    onClick = onScan,
                    icon = { Icon(Icons.Outlined.PhotoCamera, null) },
                    text = { Text("Scan recipe") },
                )
            }
        },
    ) { padding ->
        if (hasRecipes == false) {
            EmptyState(
                Icons.AutoMirrored.Outlined.MenuBook,
                "Your household cookbook",
                "Photograph a recipe from a book or card and Hearth will read and tag it. Or write one yourself.",
                Modifier.padding(padding),
            )
            return@Scaffold
        }
        LazyColumn(
            Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(bottom = 160.dp),
        ) {
            item {
                OutlinedTextField(
                    value = query, onValueChange = { vm.query.value = it },
                    placeholder = { Text("Search recipes, ingredients, tags") },
                    leadingIcon = { Icon(Icons.Outlined.Search, null) },
                    trailingIcon = {
                        if (query.isNotEmpty()) IconButton(onClick = { vm.query.value = "" }) { Icon(Icons.Outlined.Close, "Clear search") }
                    },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().padding(16.dp, 8.dp),
                )
            }
            if (tags.isNotEmpty()) {
                item {
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        items(tags) { tag ->
                            FilterChip(selected = tag in selected, onClick = { vm.toggleTag(tag) }, label = { Text(tag) })
                        }
                    }
                }
            }
            val list = results.orEmpty()
            if (results != null && list.isEmpty()) {
                item {
                    Text(
                        "No recipes match.",
                        Modifier.padding(24.dp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            items(list, key = { it.id }) { recipe ->
                Card(
                    onClick = { onOpen(recipe.id) },
                    modifier = Modifier.fillMaxWidth().padding(16.dp, 6.dp),
                ) {
                    recipe.photoUrl?.let { url ->
                        app.hearth.ui.common.RemoteImage(
                            "$url?thumb=600x0", null,
                            Modifier.fillMaxWidth().height(140.dp),
                        )
                    }
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(recipe.title.ifBlank { "Untitled" }, style = MaterialTheme.typography.titleMedium)
                        if (recipe.description.isNotBlank()) {
                            Text(
                                recipe.description,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Text(
                            listOfNotNull(
                                "${recipe.ingredients.size} ingredients",
                                recipe.servings.ifBlank { null }?.let { "serves $it" },
                            ).joinToString(", "),
                            style = MaterialTheme.typography.labelMedium,
                        )
                        if (recipe.tags.isNotEmpty()) {
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                recipe.tags.forEach { tag ->
                                    SuggestionChip(onClick = { vm.toggleTag(tag) }, label = { Text(tag) })
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
