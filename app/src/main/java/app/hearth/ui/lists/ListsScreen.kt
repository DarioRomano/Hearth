package app.hearth.ui.lists

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ListAlt
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Group
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.ProductionQuantityLimits
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.hearth.AppContainer
import app.hearth.data.model.PantryItem
import app.hearth.data.model.ShoppingList
import app.hearth.ui.common.EmptyState
import app.hearth.ui.common.HearthViewModel
import app.hearth.ui.common.LocalSession
import app.hearth.ui.common.MessageEffect
import app.hearth.ui.common.Session
import app.hearth.ui.common.hearthViewModel
import app.hearth.ui.common.relativeTime
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

class ListsViewModel(private val c: AppContainer, private val s: Session) : HearthViewModel() {
    val lists: StateFlow<List<ShoppingList>?> = c.shopping.lists(s.householdId, s.uid)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    val ranOut: StateFlow<List<PantryItem>> = c.pantry.pantry(s.householdId).map { all -> all.filter { it.outOfStock } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    fun create(name: String, shared: Boolean, onCreated: (String) -> Unit) = launchSafely {
        onCreated(c.shopping.createList(s.householdId, s.uid, name, shared))
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ListsScreen(onOpenList: (String) -> Unit, onOpenPantry: () -> Unit) {
    val session = LocalSession.current
    val vm = hearthViewModel { ListsViewModel(it, session) }
    val lists by vm.lists.collectAsStateWithLifecycle()
    val ranOut by vm.ranOut.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    MessageEffect(vm, snackbar)
    var creating by rememberSaveable { mutableStateOf(false) }

    Scaffold(
        topBar = { TopAppBar(title = { Text("Shopping lists") }) },
        snackbarHost = { SnackbarHost(snackbar) },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = { creating = true },
                icon = { Icon(Icons.Outlined.Add, null) },
                text = { Text("New list") },
            )
        },
    ) { padding ->
        val current = lists
        if (current != null && current.isEmpty() && ranOut.isEmpty()) {
            EmptyState(
                Icons.AutoMirrored.Outlined.ListAlt,
                "No lists yet",
                "Make a list for the weekly shop. Lists you share are visible to everyone in your household.",
                Modifier.padding(padding),
            )
        } else {
            LazyColumn(
                Modifier.fillMaxSize().padding(padding),
                contentPadding = PaddingValues(16.dp, 8.dp, 16.dp, 96.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (ranOut.isNotEmpty()) {
                    item {
                        Card(
                            onClick = onOpenPantry,
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer),
                        ) {
                            ListItem(
                                headlineContent = { Text("${ranOut.size} ran out at home") },
                                supportingContent = {
                                    Text(ranOut.joinToString { it.name } + " — these show up on every list until bought.")
                                },
                                leadingContent = { Icon(Icons.Outlined.ProductionQuantityLimits, null) },
                                colors = androidx.compose.material3.ListItemDefaults.colors(
                                    containerColor = MaterialTheme.colorScheme.tertiaryContainer,
                                ),
                            )
                        }
                    }
                }
                items(current.orEmpty(), key = { it.id }) { list ->
                    Card(Modifier.fillMaxWidth().clickable { onOpenList(list.id) }) {
                        ListItem(
                            headlineContent = { Text(list.name, style = MaterialTheme.typography.titleMedium) },
                            supportingContent = {
                                Text((if (list.shared) "Shared" else "Private") + " · updated ${relativeTime(list.updatedAt)}")
                            },
                            leadingContent = {
                                Icon(
                                    if (list.shared) Icons.Outlined.Group else Icons.Outlined.Lock,
                                    contentDescription = if (list.shared) "Shared" else "Private",
                                )
                            },
                        )
                    }
                }
            }
        }
    }

    if (creating) {
        ListSettingsDialog(
            title = "New list",
            initialName = "",
            initialShared = true,
            confirmLabel = "Create",
            onConfirm = { name, shared ->
                creating = false
                vm.create(name, shared, onOpenList)
            },
            onDismiss = { creating = false },
        )
    }
}
