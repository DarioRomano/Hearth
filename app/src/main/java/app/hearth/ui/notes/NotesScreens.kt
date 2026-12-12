package app.hearth.ui.notes

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.StickyNote2
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconToggleButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.hearth.AppContainer
import app.hearth.data.model.Note
import app.hearth.ui.common.EmptyState
import app.hearth.ui.common.HearthViewModel
import app.hearth.ui.common.LocalSession
import app.hearth.ui.common.MessageEffect
import app.hearth.ui.common.Session
import app.hearth.ui.common.hearthViewModel
import app.hearth.ui.common.relativeTime
import app.hearth.ui.common.shareText
import app.hearth.ui.lists.SharedSwitch
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn

class NotesViewModel(c: AppContainer, s: Session) : HearthViewModel() {
    val notes: StateFlow<List<Note>?> = c.notes.notes(s.householdId, s.uid)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NotesScreen(onOpen: (String?) -> Unit) {
    val session = LocalSession.current
    val vm = hearthViewModel { NotesViewModel(it, session) }
    val notes by vm.notes.collectAsStateWithLifecycle()

    Scaffold(
        topBar = { TopAppBar(title = { Text("Notes") }) },
        floatingActionButton = {
            app.hearth.ui.common.StickerButton("New note", Icons.Outlined.Add, onClick = { onOpen(null) })
        },
    ) { padding ->
        val current = notes
        if (current != null && current.isEmpty()) {
            app.hearth.ui.common.PlayfulEmpty(
                app.hearth.R.drawable.doodle_notepad,
                "The fridge door is bare",
                "Stick up a meal plan, the plumber's number, or what the kids refuse to eat this week.",
                Modifier.padding(padding),
            )
            return@Scaffold
        }
        LazyVerticalStaggeredGrid(
            columns = StaggeredGridCells.Adaptive(160.dp),
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(16.dp, 8.dp, 18.dp, 112.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalItemSpacing = 18.dp,
        ) {
            itemsIndexed(current.orEmpty(), key = { _, n -> n.id }) { index, note ->
                app.hearth.ui.common.StickyNote(
                    app.hearth.ui.common.Magnet.of(note.id).soft,
                    tilt = listOf(-1.5f, 1.2f, -0.5f, 1.8f)[index % 4],
                    onClick = { onOpen(note.id) },
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                note.title.ifBlank { "Untitled" },
                                style = MaterialTheme.typography.titleMedium,
                                modifier = Modifier.weight(1f),
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (note.pinned) Icon(Icons.Filled.PushPin, "Pinned", Modifier.size(16.dp))
                            if (!note.shared) Icon(Icons.Outlined.Lock, "Private", Modifier.size(16.dp))
                        }
                        if (note.body.isNotBlank()) {
                            Text(note.body, style = MaterialTheme.typography.bodyLarge, maxLines = 8, overflow = TextOverflow.Ellipsis)
                        }
                        Text(
                            relativeTime(note.updatedAt),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

class NoteEditorViewModel(private val c: AppContainer, private val s: Session, private var noteId: String?) : HearthViewModel() {
    suspend fun load(): Note? = noteId?.let { c.notes.note(s.householdId, it).first() }

    fun save(title: String, body: String, shared: Boolean, pinned: Boolean, onDone: () -> Unit) = launchSafely {
        if (title.isBlank() && body.isBlank()) { onDone(); return@launchSafely }
        noteId = c.notes.save(s.householdId, s.uid, noteId, title, body, shared, pinned)
        onDone()
    }

    fun delete(onDone: () -> Unit) {
        noteId?.let { id -> c.runDetached { c.notes.delete(s.householdId, id) } }
        onDone()
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NoteEditorScreen(noteId: String?, onBack: () -> Unit) {
    val session = LocalSession.current
    val vm = hearthViewModel(key = "note-${noteId ?: "new"}") { NoteEditorViewModel(it, session, noteId) }
    val snackbar = remember { SnackbarHostState() }
    var askDelete by remember { mutableStateOf(false) }
    MessageEffect(vm, snackbar)
    val context = LocalContext.current

    var loaded by rememberSaveable { mutableStateOf(noteId == null) }
    var title by rememberSaveable { mutableStateOf("") }
    var body by rememberSaveable { mutableStateOf("") }
    var shared by rememberSaveable { mutableStateOf(true) }
    var pinned by rememberSaveable { mutableStateOf(false) }
    var isOwner by rememberSaveable { mutableStateOf(true) }

    LaunchedEffect(noteId) {
        if (!loaded) {
            vm.load()?.let { title = it.title; body = it.body; shared = it.shared; pinned = it.pinned; isOwner = it.ownerId == session.uid }
            loaded = true
        }
    }

    val saveAndClose: () -> Unit = { vm.save(title, body, shared, pinned, onBack) }
    BackHandler(onBack = saveAndClose)

    Scaffold(
        topBar = {
            TopAppBar(
                title = {},
                navigationIcon = { IconButton(onClick = saveAndClose) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Save and go back") } },
                actions = {
                    IconToggleButton(checked = pinned, onCheckedChange = { pinned = it }) {
                        Icon(if (pinned) Icons.Filled.PushPin else Icons.Outlined.PushPin, if (pinned) "Unpin" else "Pin")
                    }
                    IconButton(onClick = { shareText(context, title.ifBlank { "Note" }, "$title\n\n$body".trim()) }) {
                        Icon(Icons.Outlined.Share, "Share note")
                    }
                    if (noteId != null) {
                        IconButton(onClick = { askDelete = true }) { Icon(Icons.Outlined.Delete, "Delete note") }
                        app.hearth.ui.common.ConfirmDialog(
                            if (askDelete) "Delete this note?" else null, "Delete",
                            onDismiss = { askDelete = false }, onYes = { vm.delete(onBack) },
                        )
                    }
                    TextButton(onClick = saveAndClose) { Text("Save") }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        if (!loaded) return@Scaffold
        val plain = TextFieldDefaults.colors(
            focusedContainerColor = Color.Transparent,
            unfocusedContainerColor = Color.Transparent,
            focusedIndicatorColor = Color.Transparent,
            unfocusedIndicatorColor = Color.Transparent,
        )
        Column(
            Modifier.fillMaxSize().padding(padding).imePadding().verticalScroll(rememberScrollState()),
        ) {
            Column(Modifier.padding(horizontal = 16.dp)) { SharedSwitch(shared, enabled = isOwner) { shared = it } }
            TextField(
                value = title, onValueChange = { title = it },
                placeholder = { Text("Title") },
                textStyle = MaterialTheme.typography.headlineSmall,
                colors = plain,
                modifier = Modifier.fillMaxWidth(),
            )
            TextField(
                value = body, onValueChange = { body = it },
                placeholder = { Text("Note") },
                colors = plain,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}
