package app.hearth.ui.pantry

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

    fun flag(name: String) = launchSafely { c.pantry.flagRanOut(s.householdId, s.uid, name) }
    fun flag(item: PantryItem) = flag(item.name)
    fun addStaple(name: String) = launchSafely { c.pantry.addStaple(s.householdId, name) }
    fun restock(item: PantryItem) = launchSafely { c.pantry.markRestocked(s.householdId, item.id) }
    fun delete(item: PantryItem) = launchSafely { c.pantry.delete(s.householdId, item.id) }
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

    val ranOut = items.filter { it.outOfStock }.sortedByDescending { it.flaggedAt ?: 0 }
    val inStock = items.filter { !it.outOfStock }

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
                    TextButton(
                        onClick = { if (text.isNotBlank()) { vm.addStaple(text.trim()); text = "" } },
                        enabled = text.isNotBlank(),
                    ) { Text("Just add it as a staple we keep at home") }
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
            if (inStock.isEmpty()) {
                item {
                    Text(
                        "Things you flag are remembered here, so next time it's one tap.",
                        Modifier.padding(16.dp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            items(inStock, key = { "in-" + it.id }) { item ->
                ListItem(
                    headlineContent = { Text(item.name) },
                    trailingContent = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            app.hearth.ui.common.MagnetChip("Ran out", onClick = { vm.flag(item) })
                            IconButton(onClick = { vm.delete(item) }) { Icon(Icons.Outlined.Delete, "Forget ${item.name}") }
                        }
                    },
                )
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
