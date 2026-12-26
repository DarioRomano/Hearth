package app.hearth.ui.recipes

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.hearth.data.model.Friend
import app.hearth.data.model.SentRecipe
import app.hearth.ui.common.Avatar
import app.hearth.ui.common.RemoteImage
import app.hearth.ui.common.sticker

/** What other households sent, until it's kept or turned down. */
@Composable
internal fun SentToYou(waiting: List<SentRecipe>, onKeep: (SentRecipe) -> Unit, onTurnDown: (SentRecipe) -> Unit, modifier: Modifier = Modifier) {
    if (waiting.isEmpty()) return
    var open by rememberSaveable { mutableStateOf<String?>(null) }
    Column(
        modifier.fillMaxWidth().padding(18.dp, 8.dp, 20.dp, 8.dp)
            .sticker(MaterialTheme.colorScheme.surfaceContainerLowest, offset = 3.dp).padding(vertical = 12.dp),
    ) {
        Text("Sent to you", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
        waiting.forEach { s ->
            Row(
                Modifier.fillMaxWidth().clickable { open = s.id }.padding(16.dp, 8.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                val url = s.recipe.photoUrl
                if (url != null) RemoteImage("$url?thumb=600x0", null, Modifier.size(48.dp).clip(RoundedCornerShape(10.dp)))
                else Avatar(s.recipe.title.trim().ifBlank { "?" }, s.id, size = 48.dp)
                Column(Modifier.weight(1f)) {
                    Text(s.recipe.title, style = MaterialTheme.typography.bodyLarge)
                    Text("from ${s.from}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
    waiting.firstOrNull { it.id == open }?.let { s ->
        Preview(s, onKeep = { open = null; onKeep(s) }, onTurnDown = { open = null; onTurnDown(s) }, onDismiss = { open = null })
    }
}

@Composable
private fun Preview(s: SentRecipe, onKeep: () -> Unit, onTurnDown: () -> Unit, onDismiss: () -> Unit) {
    val r = s.recipe
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(r.title) },
        text = {
            Column(Modifier.heightIn(max = 480.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("From ${s.from}" + if (r.servings.isNotBlank()) ". Serves ${r.servings}" else "", style = MaterialTheme.typography.bodySmall)
                r.photoUrl?.let {
                    RemoteImage("$it?thumb=600x0", "Photo of ${r.title}", Modifier.fillMaxWidth().height(160.dp).clip(RoundedCornerShape(10.dp)))
                }
                if (r.description.isNotBlank()) Text(r.description)
                r.ingredients.forEach { Text("• $it") }
                r.steps.forEachIndexed { i, step -> Text("${i + 1}. $step") }
            }
        },
        confirmButton = { TextButton(onClick = onKeep) { Text("Keep it") } },
        dismissButton = { TextButton(onClick = onTurnDown) { Text("No thanks") } },
    )
}

/** Picks who gets a copy of a recipe. */
@Composable
internal fun SendRecipeDialog(friends: List<Friend>, onSend: (Friend) -> Unit, onDismiss: () -> Unit) {
    var choice by rememberSaveable { mutableStateOf<String?>(null) }
    val to = friends.firstOrNull { it.id == choice } ?: friends.firstOrNull()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Send this recipe") },
        text = {
            if (to == null) {
                Text("You aren't connected with another household yet. It takes one code: go to Home, Household, Swap recipes.")
            } else {
                Column {
                    Text("They get a copy, with the photo. Changes you make later stay with you.", Modifier.padding(bottom = 8.dp))
                    friends.forEach { f ->
                        Row(
                            Modifier.fillMaxWidth().selectable(selected = to.id == f.id, onClick = { choice = f.id }, role = Role.RadioButton)
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(selected = to.id == f.id, onClick = null)
                            Text(if (f.people.isEmpty()) f.name else "${f.name} (${f.peopleLabel})", Modifier.padding(start = 12.dp))
                        }
                    }
                }
            }
        },
        confirmButton = { if (to != null) TextButton(onClick = { onSend(to) }) { Text("Send") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(if (to == null) "Close" else "Cancel") } },
    )
}
