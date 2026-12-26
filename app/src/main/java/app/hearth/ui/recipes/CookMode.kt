package app.hearth.ui.recipes

import android.media.RingtoneManager
import android.os.VibrationEffect
import android.os.Vibrator
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Timer
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.hearth.data.Cooking
import app.hearth.data.model.Recipe
import app.hearth.ui.common.Magnet
import kotlinx.coroutines.delay

private class Timer(val id: Int, val label: String, val endsAt: Long) {
    var done by mutableStateOf(false)
}

/**
 * Cooking: one step at a time in large type, the screen kept on, and the
 * times in a step ("simmer for 20 minutes") one tap from a timer that rings.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CookMode(
    recipe: Recipe, factor: Double,
    /** What people noted the last times, shown before the first step. */
    notes: List<String>,
    onClose: () -> Unit,
    /** The last step is done, rather than cooking stopped halfway. */
    onDone: () -> Unit,
) {
    val steps = recipe.steps.filter { it.isNotBlank() }
    val ingredients = recipe.ingredients.map { it.copy(quantity = Cooking.scaleQuantity(it.quantity, factor)) }
    val first = if (ingredients.isNotEmpty()) -1 else 0
    var at by rememberSaveable { mutableStateOf(first) }
    val timers = remember { mutableStateListOf<Timer>() }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    val context = LocalContext.current
    val view = LocalView.current

    // The screen stays on while cooking.
    DisposableEffect(Unit) {
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = false }
    }
    // Timers count down and ring when they're done.
    LaunchedEffect(timers.size) {
        while (timers.any { !it.done }) {
            now = System.currentTimeMillis()
            timers.filter { !it.done && it.endsAt <= now }.forEach {
                it.done = true
                ring(context)
            }
            delay(500)
        }
    }

    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnClickOutside = false)) {
        Column(
            Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).safeDrawingPadding().padding(20.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        if (at < 0) "You need" else "Step ${at + 1} of ${steps.size}",
                        style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(recipe.title, style = MaterialTheme.typography.titleLarge)
                }
                IconButton(onClick = onClose) { Icon(Icons.Outlined.Close, "Stop cooking") }
            }
            Column(
                Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(vertical = 24.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
            ) {
                if (at == first && notes.isNotEmpty()) {
                    Column(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Magnet.Butter.soft).padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text("From last time", style = MaterialTheme.typography.titleMedium, color = app.hearth.ui.theme.Ink)
                        notes.forEach { Text("• $it", fontSize = 18.sp, color = app.hearth.ui.theme.Ink) }
                    }
                }
                if (at < 0) {
                    ingredients.forEach {
                        Text(listOf(it.quantity, it.name).filter { s -> s.isNotBlank() }.joinToString(" "), fontSize = 22.sp)
                    }
                } else {
                    val step = steps.getOrElse(at) { "" }
                    Text(step, fontSize = 28.sp, lineHeight = 38.sp)
                    val found = Cooking.timersIn(step)
                    if (found.isNotEmpty()) {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            found.forEach { t ->
                                AssistChip(
                                    onClick = { timers += Timer(timers.size + 1, t.label, System.currentTimeMillis() + t.seconds * 1000L) },
                                    label = { Text("Start ${t.label} timer") },
                                    leadingIcon = { Icon(Icons.Outlined.Timer, null) },
                                )
                            }
                        }
                    }
                }
                if (timers.isNotEmpty()) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        timers.toList().forEach { t ->
                            AssistChip(
                                onClick = { timers.remove(t) },
                                label = {
                                    Text(if (t.done) "${t.label}: done!" else "${t.label}: ${Cooking.clock((t.endsAt - now) / 1000)}")
                                },
                                colors = AssistChipDefaults.assistChipColors(
                                    containerColor = if (t.done) Color(0xFFF49AC1) else Color(0xFFD6EEDC),
                                    labelColor = app.hearth.ui.theme.Ink,
                                ),
                            )
                        }
                    }
                }
            }
            Row(Modifier.fillMaxWidth()) {
                OutlinedButton(onClick = { at = (at - 1).coerceAtLeast(first) }, enabled = at > first) { Text("Back") }
                Spacer(Modifier.weight(1f))
                if (at < steps.size - 1) Button(onClick = { at += 1 }) { Text("Next") }
                else Button(onClick = onDone) { Text("Done") }
            }
        }
    }
}

/** The phone's notification sound and a buzz. */
private fun ring(context: android.content.Context) {
    runCatching {
        RingtoneManager.getRingtone(context, RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION))?.play()
    }
    runCatching {
        context.getSystemService(Vibrator::class.java)?.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 300, 150, 300, 150, 300), -1))
    }
}
