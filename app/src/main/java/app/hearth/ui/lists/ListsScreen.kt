package app.hearth.ui.lists

import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Spacer
import androidx.compose.material3.TextButton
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
import androidx.compose.material.icons.outlined.PhotoCamera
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
import app.hearth.R
import app.hearth.ui.common.Magnet
import app.hearth.ui.common.magnetFill
import app.hearth.ui.common.PlayfulEmpty
import app.hearth.ui.common.StickerButton
import app.hearth.ui.common.StickyNote
import app.hearth.ui.common.sticker
import app.hearth.ui.theme.Ink
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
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
    // Kept on the phone too, so the lists open without signal.
    val lists: StateFlow<List<ShoppingList>?> = c.offline.lists(c.shopping.lists(s.householdId, s.uid))
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    val ranOut: StateFlow<List<PantryItem>> = c.pantry.pantry(s.householdId).map { all -> all.filter { it.outOfStock } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val spending = c.spending.month(java.time.YearMonth.now().toString())
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    fun create(name: String, shared: Boolean, onCreated: (String) -> Unit) = launchSafely {
        onCreated(c.shopping.createList(s.householdId, s.uid, name, shared))
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ListsScreen(onOpenList: (String) -> Unit, onOpenPantry: () -> Unit, onOpenSpending: () -> Unit) {
    val session = LocalSession.current
    val vm = hearthViewModel { ListsViewModel(it, session) }
    val lists by vm.lists.collectAsStateWithLifecycle()
    val ranOut by vm.ranOut.collectAsStateWithLifecycle()
    val spending by vm.spending.collectAsStateWithLifecycle()
    val receipt = app.hearth.ui.spending.rememberReceiptPhoto()
    val snackbar = remember { SnackbarHostState() }
    MessageEffect(vm, snackbar)
    var creating by rememberSaveable { mutableStateOf(false) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Shopping lists") },
                actions = {
                    TextButton(onClick = onOpenPantry) {
                        Icon(Icons.Outlined.ProductionQuantityLimits, null)
                        Spacer(Modifier.width(6.dp))
                        Text("Ran out")
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
        floatingActionButton = {
            StickerButton("New list", Icons.Outlined.Add, onClick = { creating = true })
        },
    ) { padding ->
        val current = lists
        if (current != null && current.isEmpty() && ranOut.isEmpty()) {
            PlayfulEmpty(
                R.drawable.doodle_basket,
                "No lists yet",
                "Start one for the weekly shop. Shared lists show up for everyone in the household, so whoever's at the shop can tick things off.",
                Modifier.padding(padding),
            )
        } else {
            LazyColumn(
                Modifier.fillMaxSize().padding(padding),
                contentPadding = PaddingValues(18.dp, 8.dp, 20.dp, 112.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                if (ranOut.isNotEmpty()) {
                    item {
                        StickyNote(MaterialTheme.colorScheme.tertiaryContainer, tilt = -1.2f, onClick = onOpenPantry) {
                            Text("${ranOut.size} ran out at home", style = MaterialTheme.typography.titleLarge)
                            Text(ranOut.joinToString { it.name }, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Bold)
                            Text("These go on every list until someone buys them.", style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
                items(current.orEmpty(), key = { it.id }) { list ->
                    Row(
                        Modifier.fillMaxWidth()
                            .sticker(MaterialTheme.colorScheme.surfaceContainerLowest, offset = 3.dp)
                            .clickable { onOpenList(list.id) }
                            .padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        Box(
                            Modifier.size(42.dp).clip(CircleShape).background(magnetFill(Magnet.of(list.id))).border(2.dp, Ink, CircleShape),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                if (list.shared) Icons.Outlined.Group else Icons.Outlined.Lock,
                                contentDescription = if (list.shared) "Shared" else "Private", tint = Ink,
                            )
                        }
                        Column(Modifier.weight(1f)) {
                            Text(list.name, style = MaterialTheme.typography.titleMedium)
                            Text(
                                (if (list.shared) "Shared" else "Private") + ", updated ${relativeTime(list.updatedAt)}",
                                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
                // After the shop: one tap to the camera, and what the month came to.
                item(key = "spending") {
                    Row(
                        Modifier.fillMaxWidth()
                            .sticker(MaterialTheme.colorScheme.surfaceContainerLowest, offset = 3.dp)
                            .clickable(onClickLabel = "Open spending", onClick = onOpenSpending)
                            .padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("Spending", style = MaterialTheme.typography.titleMedium)
                            val s = spending
                            Text(
                                if (s == null || s.first.isEmpty()) "Photograph the receipt after shopping"
                                else "${app.hearth.ui.spending.money(s.total, s.currency)} in ${app.hearth.ui.spending.monthName(s.month)}",
                                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        androidx.compose.material3.FilledIconButton(onClick = receipt.camera) {
                            Icon(Icons.Outlined.PhotoCamera, "Photograph a receipt")
                        }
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
