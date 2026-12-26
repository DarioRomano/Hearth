package app.hearth.ui.spending

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.hearth.AppContainer
import app.hearth.R
import app.hearth.data.Dearer
import app.hearth.data.Receipt
import app.hearth.data.Spending
import app.hearth.ui.common.ConfirmDialog
import app.hearth.ui.common.HearthViewModel
import app.hearth.ui.common.MessageEffect
import app.hearth.ui.common.PlayfulEmpty
import app.hearth.ui.common.StickerButton
import app.hearth.ui.common.hearthViewModel
import app.hearth.ui.common.sticker
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import java.time.LocalDate
import java.time.YearMonth
import kotlin.math.abs

@OptIn(ExperimentalCoroutinesApi::class)
class SpendingViewModel(private val c: AppContainer) : HearthViewModel() {
    val month = MutableStateFlow(YearMonth.now().toString())
    val spending = month.flatMapLatest { c.spending.month(it) }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    val waiting = c.receipts.waiting

    fun correct(r: Receipt, shop: String, day: String, total: Double) = launchSafely { c.spending.correct(r.id, shop, day, total) }
    fun delete(r: Receipt) = launchSafely { c.spending.delete(r.id); say("Receipt removed") }
}

/** How the month compares with the one before, in words; empty when there's nothing to compare with. */
fun compared(s: Spending): String {
    if (s.before == 0.0) return ""
    val before = monthName(YearMonth.parse(s.month).minusMonths(1).toString())
    val than = if (s.soFar) "by this day in $before" else "in $before"
    val diff = s.total - s.before
    return if (abs(diff) < 1) "About the same as $than" else "${money(abs(diff), s.currency)} ${if (diff > 0) "more" else "less"} than $than"
}

/** An amount as it's typed: "12,50" and "12.50" are the same. */
fun typedAmount(text: String): Double? {
    val t = text.filter { it.isDigit() || it in ".,-" }
    val decimal = t.lastIndexOfAny(charArrayOf(',', '.'))
    if (decimal < 0 || t.length - decimal - 1 > 2) return t.filter { it !in ".," }.toDoubleOrNull()
    return (t.take(decimal).filter { it !in ".," } + "." + t.drop(decimal + 1)).toDoubleOrNull()
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SpendingScreen(onBack: () -> Unit, startCamera: Boolean = false) {
    val vm = hearthViewModel { SpendingViewModel(it) }
    val month by vm.month.collectAsStateWithLifecycle()
    val loaded by vm.spending.collectAsStateWithLifecycle()
    val waiting by vm.waiting.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    MessageEffect(vm, snackbar)
    val receipt = rememberReceiptPhoto()
    var started by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(startCamera) { if (startCamera && !started) { started = true; receipt.camera() } }
    var open by remember { mutableStateOf<Receipt?>(null) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Spending") },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Back") } },
                actions = { IconButton(onClick = receipt.gallery) { Icon(Icons.Outlined.PhotoLibrary, "Use a photo you already took") } },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
        floatingActionButton = { StickerButton("Photograph a receipt", Icons.Outlined.PhotoCamera, onClick = receipt.camera) },
    ) { padding ->
        val s = loaded
        LazyColumn(
            Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(18.dp, 8.dp, 20.dp, 112.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            if (waiting > 0) item(key = "waiting") {
                Text(
                    "$waiting ${if (waiting == 1) "photo is" else "photos are"} waiting on this phone and will be added by themselves.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (s == null) return@LazyColumn
            if (s.unsupported) {
                item { Text("The Hearth on your NAS doesn't keep spending yet. Update it there, and this page fills up from the next receipt on.") }
                return@LazyColumn
            }
            if (s.first.isEmpty()) {
                item {
                    PlayfulEmpty(
                        R.drawable.doodle_basket, "No receipts yet",
                        "Take a picture of the receipt after shopping. Hearth reads the shop, the day and the prices, and adds it up here.",
                    )
                }
                return@LazyColumn
            }
            item(key = "month") {
                Paper {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(enabled = month > s.first, onClick = { vm.month.value = YearMonth.parse(month).minusMonths(1).toString() }) {
                            Icon(Icons.AutoMirrored.Outlined.KeyboardArrowLeft, "Month before")
                        }
                        Text(monthName(month, "LLLL yyyy"), style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center, modifier = Modifier.weight(1f))
                        IconButton(enabled = month < YearMonth.now().toString(), onClick = { vm.month.value = YearMonth.parse(month).plusMonths(1).toString() }) {
                            Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, "Month after")
                        }
                    }
                    Text(money(s.total, s.currency), style = MaterialTheme.typography.displaySmall)
                    compared(s).takeIf { it.isNotEmpty() }?.let { Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    if (s.other.isNotEmpty()) {
                        Text(
                            "Not counted: ${s.other.joinToString { money(it.total, it.currency) }} in another currency.",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (s.months.size > 1) MonthBars(s, onPick = { vm.month.value = it })
                }
            }
            item(key = "dearer") {
                Paper {
                    Text("Got more expensive", style = MaterialTheme.typography.titleLarge)
                    if (s.dearer.isEmpty()) {
                        Text(
                            "Nothing you bought in ${monthName(s.month)} costs more than before. Hearth compares things you buy again in the same shop.",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    s.dearer.forEach { DearerRow(it, s.currency) }
                }
            }
            item(key = "receipts") {
                Paper {
                    Text("Receipts", style = MaterialTheme.typography.titleLarge)
                    if (s.receipts.isEmpty()) Text("None in ${monthName(s.month)}.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    s.receipts.forEach { r ->
                        Row(Modifier.fillMaxWidth().clickable { open = r }.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(r.shop.ifBlank { "Receipt" }, fontWeight = FontWeight.SemiBold)
                                Text(shortDay(r.date), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Text(money(r.total, r.currency), fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
        }
    }
    open?.let { r -> ReceiptDetail(r, vm, onDismiss = { open = null }) }
}

@Composable
private fun Paper(content: @Composable ColumnScope.() -> Unit) = Column(
    Modifier.fillMaxWidth().sticker(MaterialTheme.colorScheme.surfaceContainerLowest, offset = 3.dp).padding(16.dp),
    verticalArrangement = Arrangement.spacedBy(6.dp), content = content,
)

/** What each month came to; the one that's shown stands out, the others are a tap away. */
@Composable
private fun MonthBars(s: Spending, onPick: (String) -> Unit) {
    val top = s.months.maxOf { it.total }.coerceAtLeast(1.0)
    Row(Modifier.fillMaxWidth().padding(top = 10.dp), verticalAlignment = Alignment.Bottom) {
        s.months.forEach { m ->
            val here = m.month == s.month
            Column(
                Modifier.weight(1f).clickable { onPick(m.month) }.semantics(mergeDescendants = true) {
                    selected = here
                    contentDescription = "${monthName(m.month)}: ${money(m.total, s.currency)}"
                },
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                val weight = if (here) FontWeight.Bold else FontWeight.Normal
                Text(money(m.total, s.currency, whole = true), style = MaterialTheme.typography.labelSmall, fontWeight = weight, maxLines = 1)
                Box(
                    Modifier.padding(top = 2.dp).width(28.dp).height((90 * (m.total / top).coerceAtLeast(0.0)).dp)
                        .background(MaterialTheme.colorScheme.primary.copy(alpha = if (here) 1f else 0.4f), RoundedCornerShape(topStart = 4.dp, topEnd = 4.dp)),
                )
                Text(monthName(m.month, "LLL"), style = MaterialTheme.typography.labelMedium, fontWeight = weight, modifier = Modifier.padding(top = 4.dp))
            }
        }
    }
}

@Composable
private fun DearerRow(d: Dearer, currency: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(d.icon)
        Column(Modifier.weight(1f)) {
            Text(d.name, fontWeight = FontWeight.SemiBold)
            Text("${d.text}, ${d.shop}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Column(horizontalAlignment = Alignment.End) {
            Text("${money(d.now, currency)}${if (d.unit == "kg") " a kilo" else ""}  +${d.percent}%", fontWeight = FontWeight.SemiBold)
            Text("${money(d.was, currency)} on ${shortDay(d.since)}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** What's on a receipt; the shop, day and total can be put right if they were misread. */
@Composable
private fun ReceiptDetail(r: Receipt, vm: SpendingViewModel, onDismiss: () -> Unit) {
    var editing by rememberSaveable { mutableStateOf(false) }
    var removing by remember { mutableStateOf(false) }
    ConfirmDialog(
        if (removing) "Remove this receipt?" else null, "Remove", detail = "${money(r.total, r.currency)} comes off the month.",
        onDismiss = { removing = false }, onYes = { vm.delete(r); onDismiss() },
    )
    if (removing) return
    if (editing) {
        var shop by rememberSaveable { mutableStateOf(r.shop) }
        var day by rememberSaveable { mutableStateOf(r.date) }
        var total by rememberSaveable { mutableStateOf("%.2f".format(r.total)) }
        val amount = typedAmount(total)
        val dayOk = runCatching { LocalDate.parse(day.trim()) }.isSuccess
        AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text("Correct the receipt") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(shop, { shop = it.take(100) }, label = { Text("Shop") }, singleLine = true)
                    OutlinedTextField(day, { day = it }, label = { Text("Day, like 2026-12-24") }, singleLine = true, isError = !dayOk)
                    OutlinedTextField(
                        total, { total = it }, label = { Text("Total (${r.currency})") }, singleLine = true, isError = amount == null,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    )
                }
            },
            confirmButton = {
                TextButton(enabled = amount != null && dayOk, onClick = { vm.correct(r, shop, day.trim(), amount!!); onDismiss() }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
        )
        return
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("${r.shop.ifBlank { "Receipt" }} · ${money(r.total, r.currency)}") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(listOf(shortDay(r.date), r.time).filter { it.isNotEmpty() }.joinToString(", "))
                LazyColumn(Modifier.heightIn(max = 360.dp)) {
                    val lines = r.lines.orEmpty()
                    items(lines.size) { i ->
                        val l = lines[i]
                        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                            Column(Modifier.weight(1f)) {
                                Text(l.name.ifBlank { l.text })
                                if (l.name.isNotBlank() && l.name != l.text) {
                                    Text(l.text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                            if (l.price != 0.0) Text(money(l.price, r.currency))
                        }
                    }
                }
                Row {
                    TextButton(onClick = { editing = true }) { Text("Correct it") }
                    TextButton(onClick = { removing = true }) { Text("Remove", color = MaterialTheme.colorScheme.error) }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}
