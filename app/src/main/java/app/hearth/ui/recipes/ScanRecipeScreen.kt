package app.hearth.ui.recipes

import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.DocumentScanner
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.hearth.AppContainer
import app.hearth.domain.RecipeSearch
import app.hearth.ui.common.HearthViewModel
import app.hearth.ui.common.LocalSession
import app.hearth.ui.common.Session
import app.hearth.ui.common.hearthViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.io.File

sealed interface ScanState {
    data object Idle : ScanState
    data object Working : ScanState
    data class Failed(val message: String) : ScanState
}

class ScanViewModel(private val c: AppContainer, private val s: Session) : HearthViewModel() {
    val state = MutableStateFlow<ScanState>(ScanState.Idle)
    val usesClaude: StateFlow<Boolean> = c.settings.claudeApiKey.map { it.isNotBlank() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    fun scan(uri: Uri, onRecognised: () -> Unit) {
        state.value = ScanState.Working
        viewModelScope.launch {
            try {
                val knownTags = RecipeSearch.allTags(c.recipes.recipes(s.householdId).first())
                c.scanDraft.value = c.scanner.scan(uri, knownTags)
                state.value = ScanState.Idle
                onRecognised()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                state.value = ScanState.Failed(e.message ?: "Couldn't read that photo")
            }
        }
    }
}

private fun newPhotoUri(context: Context): Uri {
    val dir = File(context.cacheDir, "photos").apply { mkdirs() }
    val file = File(dir, "recipe-${System.currentTimeMillis()}.jpg")
    return FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ScanRecipeScreen(onBack: () -> Unit, onRecognised: () -> Unit) {
    val session = LocalSession.current
    val vm = hearthViewModel { ScanViewModel(it, session) }
    val state by vm.state.collectAsStateWithLifecycle()
    val usesClaude by vm.usesClaude.collectAsStateWithLifecycle()
    val context = LocalContext.current

    var pendingUri by rememberSaveable { mutableStateOf<Uri?>(null) }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val uri = pendingUri
        if (ok && uri != null) vm.scan(uri, onRecognised)
    }
    val gallery = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) vm.scan(uri, onRecognised)
    }
    val working = state is ScanState.Working

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Scan a recipe") },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Back") } },
            )
        },
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
        ) {
            if (working) {
                CircularProgressIndicator(Modifier.size(56.dp))
                Text(
                    if (usesClaude) "Claude is reading your recipe…" else "Reading your recipe…",
                    style = MaterialTheme.typography.titleMedium,
                )
                return@Column
            }
            Icon(Icons.Outlined.DocumentScanner, null, Modifier.size(72.dp), tint = MaterialTheme.colorScheme.primary)
            Text(
                "Photograph a cookbook page, a recipe card or a handwritten note. " +
                    "Hearth reads the ingredients and steps and suggests tags; you check them before saving.",
                textAlign = TextAlign.Center,
            )
            Text(
                if (usesClaude) "Reading with Claude." else "Reading on this device. For better results, add a Claude API key on the Household tab.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            (state as? ScanState.Failed)?.let {
                Text(it.message, color = MaterialTheme.colorScheme.error, textAlign = TextAlign.Center)
            }
            Button(
                onClick = { newPhotoUri(context).also { pendingUri = it; camera.launch(it) } },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Icon(Icons.Outlined.PhotoCamera, null)
                Text("Take a photo", Modifier.padding(start = 8.dp))
            }
            FilledTonalButton(
                onClick = { gallery.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Icon(Icons.Outlined.PhotoLibrary, null)
                Text("Choose from gallery", Modifier.padding(start = 8.dp))
            }
        }
    }
}
