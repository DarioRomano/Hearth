package app.hearth.ui.recipes

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ThumbDown
import androidx.compose.material.icons.filled.ThumbUp
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.ThumbDown
import androidx.compose.material.icons.outlined.ThumbUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.hearth.data.Memory
import app.hearth.data.MemoryRepository
import app.hearth.data.PastCooking
import app.hearth.ui.common.ConfirmDialog
import app.hearth.ui.common.Magnet
import app.hearth.ui.theme.Ink
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/** The server's limit for a note. */
private const val NOTE_MAX = 1000

private fun dayLabel(day: String): String =
    runCatching { LocalDate.parse(day).format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)) }.getOrDefault(day)

/** The household gave it a thumbs up. */
@Composable
fun FavouriteLabel() {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        Icon(Icons.Outlined.ThumbUp, null, Modifier.size(14.dp))
        Text("Favourite", style = MaterialTheme.typography.labelMedium)
    }
}

/** Everyone's thumbs, and when it was last made. */
@Composable
internal fun MemoryRow(m: Memory, me: String, rate: (String) -> Unit) {
    val mine = m.verdictOf(me)
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf("up" to m.up.size, "down" to m.down.size).forEach { (v, count) ->
            val on = mine == v
            FilterChip(
                selected = on, onClick = { rate(if (on) "" else v) },
                label = { Text(if (count > 0) "$count" else if (v == "up") "Like" else "Dislike") },
                leadingIcon = { Thumb(v, on) },
                modifier = Modifier.semantics { contentDescription = if (v == "up") "I like it" else "Not for me" },
            )
        }
        Text(
            if (m.last.isEmpty()) "Not made yet"
            else "Last made ${MemoryRepository.agoInWords(m.last)}" + if (m.times > 1) ", ${m.times} times so far" else "",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun Thumb(verdict: String, on: Boolean) = Icon(
    when {
        verdict == "up" -> if (on) Icons.Filled.ThumbUp else Icons.Outlined.ThumbUp
        else -> if (on) Icons.Filled.ThumbDown else Icons.Outlined.ThumbDown
    },
    null, Modifier.size(18.dp),
)

/** What people noted for next time. The times without a note are there to open too. */
@Composable
internal fun CookingNotes(
    cookings: List<PastCooking>, members: Map<String, String>, me: String,
    setNote: (String, String) -> Unit, forget: (String) -> Unit,
) {
    var all by rememberSaveable { mutableStateOf(false) }
    var editing by remember { mutableStateOf<PastCooking?>(null) }
    var forgetting by remember { mutableStateOf<PastCooking?>(null) }
    val brief = cookings.filter { it.note.isNotBlank() }.take(3)
    val shown = if (all) cookings else brief
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (shown.isNotEmpty()) {
            Text(if (brief.isEmpty()) "When it was cooked" else "Notes for next time", style = MaterialTheme.typography.titleMedium)
        }
        shown.forEach { c ->
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(Magnet.Butter.soft).padding(start = 14.dp, top = 4.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
                    if (c.note.isNotBlank()) Text(c.note, style = MaterialTheme.typography.bodyLarge, color = Ink)
                    Text(
                        listOfNotNull(members[c.user], dayLabel(c.day)).joinToString(", "),
                        style = MaterialTheme.typography.bodySmall, color = Ink.copy(alpha = 0.75f),
                    )
                }
                if (c.user == me) {
                    IconButton(onClick = { editing = c }) {
                        Icon(Icons.Outlined.Edit, if (c.note.isBlank()) "Add a note" else "Change your note", tint = Ink)
                    }
                }
                if (all) IconButton(onClick = { forgetting = c }) { Icon(Icons.Outlined.Close, "Remove ${dayLabel(c.day)}", tint = Ink) }
            }
        }
        if (all || cookings.size > brief.size) {
            TextButton(onClick = { all = !all }) { Text(if (all) "Show less" else "Every time it was cooked") }
        }
    }
    editing?.let { c ->
        var text by remember(c.id) { mutableStateOf(c.note) }
        AlertDialog(
            onDismissRequest = { editing = null },
            title = { Text("Your note, ${dayLabel(c.day)}") },
            text = { NoteField(text) { text = it } },
            confirmButton = { TextButton(onClick = { setNote(c.id, text); editing = null }) { Text("Save") } },
            dismissButton = { TextButton(onClick = { editing = null }) { Text("Cancel") } },
        )
    }
    ConfirmDialog(
        forgetting?.let { "Forget that it was cooked on ${dayLabel(it.day)}?" }, "Forget",
        onDismiss = { forgetting = null }, onYes = { forgetting?.let { forget(it.id) } },
        detail = if (forgetting?.note.isNullOrBlank()) "It goes for everyone in the household." else "It goes for everyone in the household, with its note.",
    )
}

@Composable
private fun NoteField(text: String, onChange: (String) -> Unit) = OutlinedTextField(
    text, { onChange(it.take(NOTE_MAX)) }, label = { Text("A note for next time") },
    placeholder = { Text("Less salt next time") }, minLines = 2, modifier = Modifier.fillMaxWidth(),
)

/**
 * Asking how a dish was. [earned] is what cooking it was worth when that's
 * saved already ("I cooked this"); null after cooking mode, where saving is
 * what says it was cooked.
 */
data class HowWasIt(val earned: String?)

/** A thumb and a note for next time. Only what's changed is passed to [onSave]. */
@Composable
internal fun HowWasItDialog(
    asking: HowWasIt, verdict: String, note: String, onSave: (verdict: String?, note: String?) -> Unit, onDismiss: () -> Unit,
) {
    var newVerdict by rememberSaveable { mutableStateOf<String?>(null) }
    var newNote by rememberSaveable { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("How was it?") },
        text = {
            HowWasItBody(asking.earned, newVerdict ?: verdict, { newVerdict = it }, newNote ?: note, { newNote = it })
        },
        confirmButton = {
            TextButton(onClick = { onSave(newVerdict, newNote) }, enabled = asking.earned == null || newVerdict != null || newNote != null) {
                Text(if (asking.earned == null) "I cooked this" else "Save")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(if (asking.earned == null) "I didn't cook it" else "Skip") } },
    )
}

@Composable
internal fun HowWasItBody(earned: String?, verdict: String, onVerdict: (String) -> Unit, note: String, onNote: (String) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        earned?.let { Text(it) }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("up" to "I like it", "down" to "Not for me").forEach { (v, label) ->
                FilterChip(
                    selected = verdict == v, onClick = { onVerdict(if (verdict == v) "" else v) },
                    label = { Text(label) }, leadingIcon = { Thumb(v, verdict == v) },
                )
            }
        }
        NoteField(note, onNote)
    }
}
