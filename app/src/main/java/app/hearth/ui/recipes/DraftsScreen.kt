package app.hearth.ui.recipes

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.hearth.AppContainer
import app.hearth.R
import app.hearth.data.Draft
import app.hearth.data.InboxStatus
import app.hearth.data.remote.ApiException
import app.hearth.ui.common.HearthViewModel
import app.hearth.ui.common.LocalSession
import app.hearth.ui.common.Magnet
import app.hearth.ui.common.MessageEffect
import app.hearth.ui.common.PlayfulEmpty
import app.hearth.ui.common.RemoteImage
import app.hearth.ui.common.Session
import app.hearth.ui.common.hearthViewModel
import app.hearth.ui.common.magnetFill
import app.hearth.ui.common.sticker
import app.hearth.ui.theme.Ink
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn

class DraftsViewModel(private val c: AppContainer, s: Session) : HearthViewModel() {
    val drafts: StateFlow<List<Draft>?> = c.inbox.drafts(s.householdId)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    val status = MutableStateFlow<InboxStatus?>(null)

    /** Fetches the inbox's state, and again while something is being read. */
    suspend fun follow() {
        while (true) {
            // Without a connection the banner says so; what was shown stays.
            try { status.value = c.inbox.status() } catch (_: ApiException) { }
            if (status.value?.reading != true) return
            delay(4_000)
        }
    }

    fun readNow() = launchSafely { c.inbox.readNow(); follow() }
    fun discard(id: String) = launchSafely { c.inbox.discard(id) }
}

/** On the recipes page: how many wait to be checked. */
@Composable
internal fun DraftsWaiting(count: Int, onOpen: () -> Unit) {
    Box(
        Modifier.fillMaxWidth().padding(18.dp, 8.dp, 20.dp, 8.dp)
            .sticker(MaterialTheme.colorScheme.secondaryContainer, offset = 3.dp).clickable(onClick = onOpen).padding(14.dp),
    ) {
        Text(
            if (count == 1) "1 recipe from your scans is waiting to be checked" else "$count recipes from your scans are waiting to be checked",
            style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSecondaryContainer,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DraftsScreen(onBack: () -> Unit, onCheck: (String) -> Unit) {
    val session = LocalSession.current
    val vm = hearthViewModel { DraftsViewModel(it, session) }
    val drafts by vm.drafts.collectAsStateWithLifecycle()
    val status by vm.status.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    MessageEffect(vm, snackbar)
    LaunchedEffect(vm) { vm.follow() }
    var discarding by remember { mutableStateOf<Draft?>(null) }
    discarding?.let { d ->
        DiscardDialog(d.recipe.title, onDiscard = { discarding = null; vm.discard(d.id) }, onDismiss = { discarding = null })
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("From your scans") },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Back") } },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding), contentPadding = PaddingValues(bottom = 32.dp)) {
            status?.takeIf { it.mine }?.let { s -> item { InboxCard(s, onRead = { vm.readNow() }) } }
            if (drafts?.isEmpty() == true && status?.reading != true) {
                item {
                    PlayfulEmpty(
                        R.drawable.doodle_pot, "Nothing to check",
                        "Put scans of a cookbook in the folder, and their recipes are here in the morning.",
                    )
                }
            }
            items(drafts.orEmpty(), key = { it.id }) { d ->
                Row(
                    Modifier.fillMaxWidth().padding(18.dp, 8.dp, 20.dp, 8.dp)
                        .sticker(MaterialTheme.colorScheme.surfaceContainerLowest, offset = 3.dp).clickable { onCheck(d.id) },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.width(88.dp).height(104.dp).background(magnetFill(Magnet.of(d.id))), contentAlignment = Alignment.Center) {
                        val page = d.pictures.firstOrNull()
                        if (page != null) {
                            RemoteImage("$page?thumb=600x0", null, Modifier.matchParentSize())
                        } else {
                            Text(d.recipe.title.take(1).uppercase(), style = MaterialTheme.typography.displayMedium, color = Ink)
                        }
                    }
                    Column(Modifier.weight(1f).padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(d.recipe.title, style = MaterialTheme.typography.titleMedium)
                        Text(d.from, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    IconButton(onClick = { discarding = d }) { Icon(Icons.Outlined.Close, "Discard ${d.recipe.title}") }
                }
            }
        }
    }
}

@Composable
private fun InboxCard(s: InboxStatus, onRead: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(18.dp, 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val nightly = "Hearth reads up to ${s.perNight} pages a night with ${s.scanWith}, which costs a little per page."
        val text = when {
            s.scanWith.isBlank() -> "Hearth can read whole cookbooks from a folder on the NAS. It needs an Anthropic or a Gemini API key, set on its admin page."
            s.folder.isBlank() -> "Hearth can read whole cookbooks from a folder on the NAS. Set the folder on its admin page (recipe_inbox)."
            s.reading -> "Reading now. Recipes turn up here as they're found."
            s.waiting == 1 -> "1 file has pages waiting to be read. $nightly"
            s.waiting > 1 -> "${s.waiting} files have pages waiting to be read. $nightly"
            else -> "Put PDFs or photos of cookbook pages in ${s.folder}. $nightly"
        }
        Text(text, style = MaterialTheme.typography.bodyMedium)
        if (s.problem.isNotBlank()) Text(s.problem, color = MaterialTheme.colorScheme.error)
        if (s.waiting > 0 && !s.reading && s.scanWith.isNotBlank()) {
            Button(onClick = onRead) { Text("Read up to ${s.perNight} pages now") }
        }
    }
}

@Composable
internal fun DiscardDialog(title: String, onDiscard: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Discard \"$title\"?") },
        text = { Text("The scan stays in the folder, but Hearth won't read it again.") },
        confirmButton = { TextButton(onClick = onDiscard) { Text("Discard") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Keep") } },
    )
}

/** In the editor, above the recipe: the pages it was read from. */
@Composable
internal fun DraftPages(d: Draft, keepScan: Boolean, onKeepScan: (Boolean) -> Unit) {
    val links = LocalUriHandler.current
    Text("Read from ${d.from}. Compare it with the scan before saving.", style = MaterialTheme.typography.bodyMedium)
    d.pictures.forEachIndexed { i, url ->
        RemoteImage(
            url, "Scan, page ${i + 1} of ${d.pictures.size}. Tap to enlarge.",
            Modifier.fillMaxWidth().height(460.dp).clickable { links.openUri(url) }, contentScale = ContentScale.Fit,
        )
    }
    if (d.pictures.isEmpty() && d.pdf != null) TextButton(onClick = { links.openUri(d.pdf) }) { Text("Open the scanned pages") }
    if (d.pictures.isNotEmpty()) {
        Row(Modifier.fillMaxWidth().clickable { onKeepScan(!keepScan) }, verticalAlignment = Alignment.CenterVertically) {
            Checkbox(keepScan, onKeepScan)
            Text("Keep the first page as the recipe's photo")
        }
    }
}
