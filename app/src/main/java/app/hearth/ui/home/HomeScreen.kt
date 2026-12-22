package app.hearth.ui.home

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.StickyNote2
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Group
import androidx.compose.material.icons.outlined.Pets
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.hearth.AppContainer
import app.hearth.data.Device
import app.hearth.data.HomeState
import app.hearth.ui.common.HearthViewModel
import app.hearth.ui.common.MessageEffect
import app.hearth.ui.common.OnPaper
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import app.hearth.ui.common.hearthViewModel
import app.hearth.ui.common.sticker
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn

class HomeViewModel(private val c: AppContainer) : HearthViewModel() {
    // Asked again every few seconds while the screen is open (and not otherwise).
    val home: StateFlow<HomeState?> = c.home.home().stateIn(viewModelScope, SharingStarted.WhileSubscribed(2_000), null)
    val busy = MutableStateFlow<String?>(null)
    val available = MutableStateFlow<List<Device>?>(null)

    fun tap(d: Device, change: Double? = null) = launchSafely {
        busy.value = d.id
        try { c.home.act(d, change) } finally { busy.value = null }
    }
    fun loadAvailable() = launchSafely { available.value = c.home.available() }
    fun add(d: Device) = launchSafely { c.home.add(d.entity); say("Added ${d.name}") }
    fun rename(d: Device, name: String, icon: String) = launchSafely { c.home.rename(d, name, icon) }
    fun remove(d: Device) = launchSafely {
        c.home.remove(d)
        sayWithUndo("Removed ${d.name}") {
            launchSafely {
                val again = c.home.add(d.entity)
                c.home.rename(d.copy(id = again), d.name, d.icon)
            }
        }
    }
}

/**
 * Home: the household's lights, heating and sensors (from Home Assistant, when
 * it's set up), and the way to notes, the cats and the household.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun HomeScreen(onNotes: () -> Unit, onCats: () -> Unit, onHousehold: () -> Unit) {
    val vm = hearthViewModel { HomeViewModel(it) }
    val home by vm.home.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    MessageEffect(vm, snackbar)
    var adding by rememberSaveable { mutableStateOf(false) }
    var editing by remember { mutableStateOf<Device?>(null) }

    Scaffold(topBar = { TopAppBar(title = { Text("Home") }) }, snackbarHost = { SnackbarHost(snackbar) }) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding), contentPadding = PaddingValues(16.dp, 0.dp, 16.dp, 120.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)) {
            val h = home
            // Notes, the cats and the household first: one tap, however many devices there are.
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    HubButton(Icons.AutoMirrored.Outlined.StickyNote2, "Notes", onNotes, Modifier.weight(1f))
                    HubButton(Icons.Outlined.Pets, "Haku & Milo", onCats, Modifier.weight(1f))
                    HubButton(Icons.Outlined.Group, "Household", onHousehold, Modifier.weight(1f))
                }
            }
            if (h?.enabled == true) {
                item {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Devices", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                        TextButton(onClick = { adding = true; vm.loadAvailable() }) { Icon(Icons.Outlined.Add, null); Text("Add") }
                    }
                }
                h.error?.let { item { Text(it, color = MaterialTheme.colorScheme.error) } }
                if (h.devices.isEmpty() && h.error == null) {
                    item { Text("Add the lights, sensors and switches your household uses.", color = MaterialTheme.colorScheme.onSurfaceVariant) }
                }
                item {
                    // Two tiles a row on a phone, more on a tablet, filling the width.
                    androidx.compose.foundation.layout.BoxWithConstraints {
                        val columns = maxOf(2, (maxWidth / 170.dp).toInt())
                        // A hair under the exact share, so pixel rounding never pushes the last tile onto the next row.
                        val width = (maxWidth - 10.dp * (columns - 1)) / columns - 1.dp
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp), maxItemsInEachRow = columns) {
                            h.devices.forEach { d ->
                                DeviceTile(d, busy == d.id, width, onTap = { vm.tap(d) }, onChange = { vm.tap(d, it) }, onEdit = { editing = d })
                            }
                        }
                    }
                }
            }
            if (h != null && !h.enabled) {
                item {
                    Text(
                        "Use Home Assistant? Its sensors and switches can show here too, so nobody needs its app. " +
                            "Whoever looks after the NAS sets it up once on Hearth's admin page (settings: ha_url and ha_token).",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
    if (adding) AddDevices(vm, have = home?.devices.orEmpty(), onDismiss = { adding = false })
    editing?.let { d -> EditDevice(d, onSave = { n, i -> vm.rename(d, n, i); editing = null }, onRemove = { vm.remove(d); editing = null }, onDismiss = { editing = null }) }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun DeviceTile(d: Device, busy: Boolean, width: androidx.compose.ui.unit.Dp, onTap: () -> Unit, onChange: (Double) -> Unit, onEdit: () -> Unit) {
    val on = d.on && d.available
    val paper = if (on) Color(0xFFFDEBA8) else MaterialTheme.colorScheme.surfaceContainerLowest
    Column(
        Modifier.width(width).heightIn(min = 120.dp)
            .sticker(paper, offset = 3.dp).alpha(if (d.available) 1f else 0.55f)
            .combinedClickable(
                enabled = !busy, onClickLabel = when (d.action) { "toggle" -> "Switch"; "run" -> "Run"; else -> null },
                onLongClickLabel = "Change", onClick = { if (!d.action.isNullOrEmpty()) onTap() }, onLongClick = onEdit,
            )
            .padding(10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterVertically),
    ) {
        // A tile that's on stays yellow in dark mode; its text has to stay dark.
        OnPaper(paper) {
        Text(d.icon, fontSize = 30.sp)
        Text(d.name, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, maxLines = 2)
        Text(if (d.action == "run") "Tap to run" else d.text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        d.target?.let { t ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(enabled = !busy, onClick = { onChange(-d.step) }) { Text("−", fontSize = 20.sp, modifier = Modifier.semantics { contentDescription = "${d.name} down" }) }
                Text((if (t % 1.0 == 0.0) "${t.toInt()}" else "$t") + " °C", fontWeight = FontWeight.Bold)
                IconButton(enabled = !busy, onClick = { onChange(d.step) }) { Text("+", fontSize = 20.sp, modifier = Modifier.semantics { contentDescription = "${d.name} up" }) }
            }
        }
        }
    }
}

@Composable
private fun HubButton(icon: ImageVector, title: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Column(
        modifier.sticker(MaterialTheme.colorScheme.surfaceContainerLowest, offset = 3.dp).clickable(onClickLabel = "Open $title", onClick = onClick)
            .padding(vertical = 12.dp, horizontal = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Icon(icon, null)
        Text(title, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, maxLines = 1)
    }
}

@Composable
private fun AddDevices(vm: HomeViewModel, have: List<Device>, onDismiss: () -> Unit) {
    val all by vm.available.collectAsStateWithLifecycle()
    var q by rememberSaveable { mutableStateOf("") }
    val added = remember { mutableStateOf(have.map { it.entity }.toSet()) }
    LaunchedEffect(have) { added.value = added.value + have.map { it.entity } }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add devices") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(q, { q = it }, singleLine = true, placeholder = { Text("Search: lamp, kitchen…") }, modifier = Modifier.fillMaxWidth())
                if (all == null) Text("Asking Home Assistant…")
                LazyColumn(Modifier.heightIn(max = 380.dp)) {
                    items(all.orEmpty().filter { q.isBlank() || (it.name + " " + it.entity).contains(q, ignoreCase = true) }) { d ->
                        val isAdded = d.entity in added.value
                        Row(Modifier.fillMaxWidth().clickable(enabled = !isAdded) { vm.add(d); added.value = added.value + d.entity }, verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(checked = isAdded, onCheckedChange = null)
                            Text(d.icon + "  " + d.name, Modifier.weight(1f))
                            Text(d.text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
                Text("Locks and alarm panels stay in Home Assistant. Garage doors and gates only show whether they're open.", style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Done") } },
    )
}

@Composable
private fun EditDevice(d: Device, onSave: (String, String) -> Unit, onRemove: () -> Unit, onDismiss: () -> Unit) {
    var name by rememberSaveable { mutableStateOf(d.name) }
    var icon by rememberSaveable { mutableStateOf(d.icon) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("${d.icon} ${d.name}") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(name, { name = it }, label = { Text("Name") }, singleLine = true)
                OutlinedTextField(icon, { icon = it.take(8) }, label = { Text("Emoji") }, singleLine = true)
                Text(d.entity, style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = { TextButton(onClick = { onSave(name, icon) }) { Text("Save") } },
        dismissButton = {
            Row {
                TextButton(onClick = onRemove) { Text("Remove", color = MaterialTheme.colorScheme.error) }
                TextButton(onClick = onDismiss) { Text("Cancel") }
            }
        },
    )
}
