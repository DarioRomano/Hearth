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
            Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(14.dp)) {
                StickerButton("Write", Icons.Outlined.Edit, onClick = onWrite, color = Color.White)
                StickerButton("Scan a recipe", Icons.Outlined.PhotoCamera, onClick = onScan)
            }
        },
    ) { padding ->
        if (hasRecipes == false) {
            PlayfulEmpty(
                R.drawable.doodle_pot,
                "Your recipe book is empty",
                "Snap a cookbook page or grandma's handwritten card and Hearth copies it out for you. Or type one in.",
                Modifier.padding(padding),
            )
            return@Scaffold
        }
        LazyColumn(
            Modifier.fillMaxSize().padding(padding).testTag("recipe-list"),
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
                    shape = RoundedCornerShape(50),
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
