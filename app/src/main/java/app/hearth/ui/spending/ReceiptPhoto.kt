package app.hearth.ui.spending

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.hearth.AppContainer
import app.hearth.HearthApp
import app.hearth.data.Receipt
import app.hearth.data.ReceiptMatch
import app.hearth.data.Receipts
import app.hearth.data.model.ListItem
import java.io.File
import java.text.NumberFormat
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Currency
import java.util.Locale

fun money(amount: Double, currency: String, whole: Boolean = false): String = runCatching {
    NumberFormat.getCurrencyInstance().apply {
        this.currency = Currency.getInstance(currency)
        if (whole) maximumFractionDigits = 0
    }.format(amount)
}.getOrDefault("%.2f %s".format(amount, currency))

fun monthName(month: String, pattern: String = "LLLL"): String =
    runCatching { YearMonth.parse(month).format(DateTimeFormatter.ofPattern(pattern, Locale.getDefault())) }.getOrDefault(month)

/** "8 Dec" or "Dec 8", as the phone's language has it. */
fun shortDay(day: String): String = runCatching {
    LocalDate.parse(day).format(DateTimeFormatter.ofPattern(android.text.format.DateFormat.getBestDateTimePattern(Locale.getDefault(), "dMMM"), Locale.getDefault()))
}.getOrDefault(day)

/** Photographs a receipt, or picks a photo that was taken before. The rest happens by itself ([ReceiptDialogs] shows it). */
class ReceiptPhoto(val camera: () -> Unit, val gallery: () -> Unit)

@Composable
fun rememberReceiptPhoto(listId: String? = null): ReceiptPhoto {
    val context = LocalContext.current
    val c = (context.applicationContext as HearthApp).container
    fun add(uri: Uri) { c.receipts.add(listId) { c.extras.photo(uri) } }
    // Android may close the app while the camera is open.
    var taking by rememberSaveable { mutableStateOf<Uri?>(null) }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok -> if (ok) taking?.let(::add) }
    val gallery = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri -> uri?.let(::add) }
    val pick = { gallery.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
    return ReceiptPhoto(
        camera = {
            val dir = File(context.cacheDir, "photos").apply { mkdirs() }
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", File(dir, "receipt-${System.currentTimeMillis()}.jpg"))
            taking = uri
            try { camera.launch(uri) } catch (_: android.content.ActivityNotFoundException) { pick() }
        },
        gallery = pick,
    )
}

/** How reading a receipt goes, over whatever screen is open. */
@Composable
fun ReceiptDialogs() {
    val c = (LocalContext.current.applicationContext as HearthApp).container
    val state by c.receipts.state.collectAsStateWithLifecycle()
    // Put aside while it's being read; what comes of it shows again.
    var hidden by remember(state) { mutableStateOf(false) }
    val close = { c.receipts.seen() }
    when (val s = state) {
        Receipts.State.Idle -> {}
        Receipts.State.Reading -> if (!hidden) AlertDialog(
            onDismissRequest = { hidden = true },
            title = { Text("Reading the receipt…") },
            text = { Text("This takes a few seconds. It's saved by itself, so you can put the phone away.") },
            confirmButton = { TextButton(onClick = { hidden = true }) { Text("Hide") } },
        )
        is Receipts.State.Waiting -> AlertDialog(
            onDismissRequest = close,
            title = { Text("Photo kept") },
            text = { Text("${s.why} The receipt is added by itself later; there's nothing more to do.") },
            confirmButton = { TextButton(onClick = close) { Text("OK") } },
        )
        is Receipts.State.Failed -> AlertDialog(
            onDismissRequest = close,
            title = { Text("Receipt not added") },
            text = { Text(s.why) },
            confirmButton = { TextButton(onClick = close) { Text("OK") } },
        )
        is Receipts.State.Done -> ReceiptDone(s.receipt, onDone = close, onTick = { chosen -> close(); tick(c, chosen, s.listId) })
    }
}

/** Ticks off what was chosen on the receipt (also without signal). */
private fun tick(c: AppContainer, chosen: List<ReceiptMatch>, listId: String?) = c.runDetached {
    for (m in chosen) {
        val list = m.list.ifEmpty { listId.orEmpty() }
        if (m.kind == "item") c.offline.setChecked(list, ListItem(id = m.id, name = m.name, quantity = "", checked = false, addedBy = "", recipeTitle = null, createdAt = 0), true)
        else c.pantry.markRestocked("", m.id)
    }
}

@Composable
private fun ReceiptDone(r: Receipt, onDone: () -> Unit, onTick: (List<ReceiptMatch>) -> Unit) {
    val found = r.lines.orEmpty().filter { it.match != null }
    var chosen by remember(r) { mutableStateOf(found.indices.toSet()) }
    AlertDialog(
        onDismissRequest = onDone,
        title = { Text(listOf(r.shop.ifBlank { "Receipt" }, money(r.total, r.currency.ifEmpty { "EUR" })).joinToString(" · ")) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    when {
                        r.id.isEmpty() -> "Not saved: the Hearth on your NAS doesn't keep spending yet. Update it there."
                        r.already -> "This receipt was in Spending already, so it counts once."
                        else -> "Saved to Spending, ${monthName(r.date.take(7))}."
                    } + (if (r.estimated) " There was no total to read, so Hearth added up the lines." else "") +
                        (if (r.onPhone) " Read on the phone, so check the total." else ""),
                )
                if (found.isNotEmpty()) {
                    Text("These were on a list or had run out. Check, then tick them off.", style = MaterialTheme.typography.bodySmall)
                    LazyColumn(Modifier.heightIn(max = 340.dp)) {
                        items(found.size) { i ->
                            val l = found[i]
                            Row(Modifier.fillMaxWidth().clickable { chosen = if (i in chosen) chosen - i else chosen + i }, verticalAlignment = Alignment.CenterVertically) {
                                Checkbox(checked = i in chosen, onCheckedChange = { chosen = if (it) chosen + i else chosen - i })
                                Column(Modifier.weight(1f)) {
                                    Text(l.match!!.name)
                                    Text(l.text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                if (l.price > 0) Text(money(l.price, r.currency.ifEmpty { "EUR" }), style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            if (found.isEmpty()) TextButton(onClick = onDone) { Text("Done") }
            else TextButton(enabled = chosen.isNotEmpty(), onClick = { onTick(chosen.map { found[it].match!! }) }) { Text("Tick off ${chosen.size}") }
        },
        dismissButton = { if (found.isNotEmpty()) TextButton(onClick = onDone) { Text("Done") } },
    )
}
