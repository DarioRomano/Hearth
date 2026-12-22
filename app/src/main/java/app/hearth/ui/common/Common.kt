package app.hearth.ui.common

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import app.hearth.AppContainer
import app.hearth.HearthApp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** Who is using the app, and in which household. */
data class Session(val uid: String, val displayName: String, val householdId: String)

val LocalSession = staticCompositionLocalOf<Session> { error("No session") }

/** A ViewModel built from the app's repositories. */
@Composable
inline fun <reified VM : ViewModel> hearthViewModel(
    key: String? = null,
    noinline create: (AppContainer) -> VM,
): VM {
    val container = (LocalContext.current.applicationContext as HearthApp).container
    return viewModel(key = key) { create(container) }
}

/** Base ViewModel that turns failures into a message for a snackbar. */
abstract class HearthViewModel : ViewModel() {
    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()
    /** Takes back what the message is about ("Removed milk"), offered as Undo. */
    var undo: (() -> Unit)? = null
        private set

    fun clearMessage() { _message.value = null; undo = null }
    protected fun say(text: String) { undo = null; _message.value = text }
    protected fun sayWithUndo(text: String, takeBack: () -> Unit) { undo = takeBack; _message.value = text }

    protected fun launchSafely(block: suspend () -> Unit): Job = viewModelScope.launch {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            _message.value = e.localizedMessage ?: "Something went wrong"
        }
    }
}

/** Shows a ViewModel's messages in [host]. */
@Composable
fun MessageEffect(vm: HearthViewModel, host: SnackbarHostState) {
    val message by vm.message.collectAsStateWithLifecycle()
    LaunchedEffect(message) {
        message?.let {
            val takeBack = vm.undo
            val result = host.showSnackbar(
                it, actionLabel = if (takeBack != null) "Undo" else null,
                duration = if (takeBack != null) SnackbarDuration.Long else SnackbarDuration.Short,
            )
            vm.clearMessage()
            if (result == SnackbarResult.ActionPerformed) takeBack?.invoke()
        }
    }
}

@Composable
fun EmptyState(icon: ImageVector, title: String, body: String, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier.fillMaxSize().padding(32.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(56.dp), tint = MaterialTheme.colorScheme.primary)
        Text(title, style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
        Text(
            body,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}

fun shareText(context: Context, subject: String, text: String) {
    val send = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_SUBJECT, subject)
        putExtra(Intent.EXTRA_TEXT, text)
    }
    context.startActivity(Intent.createChooser(send, subject))
}

fun relativeTime(millis: Long?, now: Long = System.currentTimeMillis()): String {
    if (millis == null || millis == 0L) return "just now"
    val minutes = (now - millis) / 60_000
    return when {
        minutes < 1 -> "just now"
        minutes < 60 -> "${minutes}m ago"
        minutes < 60 * 24 -> "${minutes / 60}h ago"
        minutes < 60 * 24 * 7 -> "${minutes / (60 * 24)}d ago"
        else -> {
            // "9 Dec" or "Dec 9", as the phone's language has it; the year only for another year.
            val then = java.time.Instant.ofEpochMilli(millis).atZone(java.time.ZoneId.systemDefault())
            val locale = java.util.Locale.getDefault()
            val thisYear = then.year == java.time.Instant.ofEpochMilli(now).atZone(java.time.ZoneId.systemDefault()).year
            then.format(java.time.format.DateTimeFormatter.ofPattern(
                android.text.format.DateFormat.getBestDateTimePattern(locale, if (thisYear) "dMMM" else "dMMMy"), locale))
        }
    }
}

/**
 * Asks before something that can't be undone. [question] holds the question while
 * it is open (null when closed); [onYes] runs on the confirming button.
 */
@Composable
fun ConfirmDialog(question: String?, yes: String, onDismiss: () -> Unit, onYes: () -> Unit, detail: String? = null) {
    if (question == null) return
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(question) },
        text = detail?.let { { Text(it) } },
        confirmButton = {
            androidx.compose.material3.TextButton(onClick = { onDismiss(); onYes() }) {
                Text(yes, color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = { androidx.compose.material3.TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
