package app.hearth.ui.calendar

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.hearth.AppContainer
import app.hearth.data.EventDraft
import app.hearth.data.Occurrence
import app.hearth.data.REPEATS
import app.hearth.ui.common.HearthViewModel
import app.hearth.ui.common.LocalSession
import app.hearth.ui.common.MessageEffect
import app.hearth.ui.common.Session
import app.hearth.ui.common.StickerButton
import app.hearth.ui.common.hearthViewModel
import app.hearth.ui.common.sticker
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.OffsetDateTime
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.format.TextStyle
import java.time.temporal.TemporalAdjusters
import java.util.Locale

@OptIn(ExperimentalCoroutinesApi::class)
class CalendarViewModel(private val c: AppContainer, private val s: Session) : HearthViewModel() {
    val month = MutableStateFlow(YearMonth.now())
    val selected = MutableStateFlow(LocalDate.now())

    /** Another month: the chosen day follows, so Add adds to the month you look at. */
    fun show(m: YearMonth) {
        month.value = m
        selected.value = if (m == YearMonth.now()) LocalDate.now() else m.atDay(1)
    }
    fun pick(d: LocalDate) { selected.value = d; month.value = YearMonth.from(d) }

    /** The six weeks the month's grid shows, Monday first. */
    fun gridStart(m: YearMonth): LocalDate = m.atDay(1).with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))

    // null: not there yet, which isn't the same as nothing on.
    val grid: StateFlow<List<Occurrence>?> = month.flatMapLatest { m -> c.calendar.calendar(gridStart(m), gridStart(m).plusDays(42)) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    val soon: StateFlow<List<Occurrence>?> = c.calendar.calendar(LocalDate.now(), LocalDate.now().plusDays(30))
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    val members: StateFlow<Map<String, String>> = c.households.household(s.householdId).map { it?.members.orEmpty() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())

    val editing = MutableStateFlow<EventDraft?>(null)
    private var titleWas = ""

    fun add(day: LocalDate) { titleWas = ""; editing.value = EventDraft(day = day) }
    fun open(o: Occurrence) {
        if (o.kind != "event") return
        launchSafely { c.calendar.load(o.event)?.let { titleWas = it.title; editing.value = it } }
    }
    fun save(d: EventDraft) = launchSafely {
        if (d.title.isBlank()) return@launchSafely
        c.calendar.save(s.householdId, s.uid, d, titleChanged = d.id != null && d.title.trim() != titleWas)
        editing.value = null
    }
    fun delete(d: EventDraft) = launchSafely { d.id?.let { c.calendar.delete(it) }; editing.value = null; say("Deleted ${d.title}") }
}

/** Days in order, with a multi-day event on each of its days. */
private fun byDay(list: List<Occurrence>): Map<LocalDate, List<Occurrence>> {
    val out = linkedMapOf<LocalDate, MutableList<Occurrence>>()
    for (o in list) {
        var d = LocalDate.parse(o.date)
        val last = o.until?.let(LocalDate::parse) ?: d
        while (!d.isAfter(last)) { out.getOrPut(d) { mutableListOf() } += o; d = d.plusDays(1) }
    }
    return out
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CalendarScreen(onOpenPlan: () -> Unit = {}) {
    val session = LocalSession.current
    val vm = hearthViewModel { CalendarViewModel(it, session) }
    val month by vm.month.collectAsStateWithLifecycle()
    val selected by vm.selected.collectAsStateWithLifecycle()
    val grid by vm.grid.collectAsStateWithLifecycle()
    val soon by vm.soon.collectAsStateWithLifecycle()
    val members by vm.members.collectAsStateWithLifecycle()
    val editing by vm.editing.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    MessageEffect(vm, snackbar)
    val open = { o: Occurrence -> if (o.kind == "dinner") onOpenPlan() else vm.open(o) }
    val days = remember(grid) { byDay(grid.orEmpty()) }
    val today = LocalDate.now()

    Scaffold(
        topBar = {
            TopAppBar(title = { Text("Calendar") }, actions = {
                if (selected != today || month != YearMonth.from(today)) TextButton(onClick = { vm.show(YearMonth.now()) }) { Text("Today") }
            })
        },
        snackbarHost = { SnackbarHost(snackbar) },
        floatingActionButton = { StickerButton("Add", Icons.Outlined.Add, onClick = { vm.add(selected) }) },
    ) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding), contentPadding = PaddingValues(16.dp, 0.dp, 16.dp, 120.dp)) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { vm.show(month.minusMonths(1)) }) { Icon(Icons.AutoMirrored.Outlined.KeyboardArrowLeft, "Previous month") }
                    Text(
                        month.month.getDisplayName(TextStyle.FULL, Locale.getDefault()) + " " + month.year,
                        style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f),
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    )
                    IconButton(onClick = { vm.show(month.plusMonths(1)) }) { Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, "Next month") }
                }
            }
            item {
                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Row {
                        DayOfWeek.entries.forEach {
                            Text(
                                it.getDisplayName(TextStyle.SHORT, Locale.getDefault()), Modifier.weight(1f),
                                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                            )
                        }
                    }
                    val start = vm.gridStart(month)
                    for (week in 0 until 6) {
                        Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                            for (i in 0 until 7) {
                                val d = start.plusDays((week * 7 + i).toLong())
                                val here = days[d].orEmpty()
                                val isSel = d == selected
                                Column(
                                    Modifier.weight(1f).aspectRatio(0.82f).clip(RoundedCornerShape(8.dp))
                                        .background(if (isSel) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerLowest)
                                        .border(if (d == today) 2.dp else 1.dp, if (d == today) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(8.dp))
                                        .clickable { vm.pick(d) }
                                        .clearAndSetSemantics {
                                            contentDescription = d.format(DateTimeFormatter.ofPattern("EEEE d MMMM", Locale.getDefault())) + ": " +
                                                here.joinToString(", ") { it.title }.ifEmpty { "nothing" }
                                            this.selected = isSel
                                            onClick { vm.pick(d); true }
                                        }
                                        .padding(3.dp),
                                ) {
                                    Text(
                                        "${d.dayOfMonth}", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold,
                                        color = if (d.month == month.month) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.outline,
                                    )
                                    Text(here.take(3).joinToString("") { it.icon }, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Clip)
                                }
                            }
                        }
                    }
                }
            }
            item {
                Row(Modifier.padding(top = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(dayLabel(selected, today), style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                    TextButton(onClick = { vm.add(selected) }) { Text("Add to this day") }
                }
            }
            val onDay = days[selected].orEmpty()
            if (grid != null && onDay.isEmpty()) item { Text("Nothing on this day.", color = MaterialTheme.colorScheme.onSurfaceVariant) }
            items(onDay) { Entry(it, open) }
            item { Text("Coming up", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(top = 24.dp, bottom = 4.dp)) }
            if (soon?.isEmpty() == true) item { Text("Nothing in the next 30 days. Add birthdays, bin days and trips.", color = MaterialTheme.colorScheme.onSurfaceVariant) }
            soon.orEmpty().groupBy { it.date }.forEach { (date, list) ->
                item(key = "soon-$date") {
                    Text(dayLabel(LocalDate.parse(date), today), style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 10.dp))
                }
                items(list) { Entry(it, open) }
            }
        }
    }
    editing?.let { d ->
        EventDialog(d, members, onSave = vm::save, onDelete = vm::delete, onDismiss = { vm.editing.value = null })
    }
}

private fun dayLabel(d: LocalDate, today: LocalDate): String = when (d) {
    today -> "Today"
    today.plusDays(1) -> "Tomorrow"
    else -> d.format(DateTimeFormatter.ofPattern("EEEE d MMMM", Locale.getDefault()))
}

private fun clock(iso: String?): String = iso?.let {
    runCatching { OffsetDateTime.parse(it).atZoneSameInstant(java.time.ZoneId.systemDefault()).toLocalTime().format(DateTimeFormatter.ofPattern("HH:mm")) }.getOrNull()
}.orEmpty()

@Composable
private fun Entry(o: Occurrence, onOpen: (Occurrence) -> Unit) {
    val time = if (o.allDay) o.until?.let { "until " + LocalDate.parse(it).format(DateTimeFormatter.ofPattern("d MMM")) }.orEmpty()
        else clock(o.start) + (o.end?.let { "–" + clock(it) } ?: "")
    val who = if (o.away) "away: " + o.who.joinToString(", ").ifEmpty { "everyone" } else o.who.joinToString(", ")
    Row(
        Modifier.fillMaxWidth().clickable(onClickLabel = if (o.kind == "dinner") "Open the meal plan" else "Change") { onOpen(o) }.padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(o.icon, fontSize = 24.sp, modifier = Modifier.width(40.dp))
        Column(Modifier.weight(1f)) {
            Text(if (o.kind == "dinner") "Dinner: ${o.title}" else o.title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
            listOf(time, who).filter { it.isNotBlank() }.joinToString(" · ").takeIf { it.isNotBlank() }?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (o.remind) Text("🔔", fontSize = 14.sp)
    }
}

/** Adds or changes an event. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EventDialog(start: EventDraft, members: Map<String, String>, onSave: (EventDraft) -> Unit, onDelete: (EventDraft) -> Unit, onDismiss: () -> Unit) {
    // Survives turning the phone; and a tap beside the form doesn't throw it away.
    var d by rememberSaveable(start) { mutableStateOf(start) }
    var askDelete by rememberSaveable { mutableStateOf(false) }
    val context = LocalContext.current
    val dateText = { x: LocalDate -> x.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)) }
    fun pickDay(from: LocalDate, then: (LocalDate) -> Unit) =
        DatePickerDialog(context, { _, y, m, day -> then(LocalDate.of(y, m + 1, day)) }, from.year, from.monthValue - 1, from.dayOfMonth).show()
    fun pickTime(from: LocalTime, then: (LocalTime) -> Unit) =
        TimePickerDialog(context, { _, h, min -> then(LocalTime.of(h, min)) }, from.hour, from.minute, true).show()

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnClickOutside = false)) {
        Column(
            Modifier.fillMaxWidth(0.94f).sticker(MaterialTheme.colorScheme.surface, offset = 4.dp)
                .verticalScroll(rememberScrollState()).padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(if (d.id == null) "Add to the calendar" else "${d.icon} ${start.title}", style = MaterialTheme.typography.titleLarge)
            OutlinedTextField(d.title, { d = d.copy(title = it) }, label = { Text("What") }, singleLine = true,
                placeholder = { Text("Sam's birthday, bins out, dentist…") }, modifier = Modifier.fillMaxWidth())
            SwitchRow("All day", d.allDay) { d = d.copy(allDay = it) }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { pickDay(d.day) { v -> d = d.movedTo(v) } }) { Text(dateText(d.day)) }
                if (!d.allDay) {
                    OutlinedButton(onClick = { pickTime(d.time) { v -> d = d.copy(time = v) } }) { Text(d.time.toString()) }
                    OutlinedButton(onClick = { pickTime(d.endTime ?: d.time.plusHours(1)) { v -> d = d.copy(endTime = v) } }) {
                        Text(d.endTime?.let { "until $it" } ?: "until…")
                    }
                }
            }
            if (!d.allDay && d.lastDay != d.day) Text("Ends the next day.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (d.allDay) {
                TextButton(onClick = { pickDay(d.endDay ?: d.day) { v -> d = d.copy(endDay = v.takeIf { it.isAfter(d.day) }) } }) {
                    Text(d.endDay?.let { "Until ${dateText(it)}" } ?: "More than one day…")
                }
            }
            Text("Repeats", style = MaterialTheme.typography.labelLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                REPEATS.forEach { (v, label) -> FilterChip(selected = d.repeat == v, onClick = { d = d.copy(repeat = v) }, label = { Text(label) }) }
            }
            if (d.repeat.isNotEmpty()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { pickDay(d.until ?: d.day.plusMonths(3)) { v -> d = d.copy(until = v.takeIf { !it.isBefore(d.day) }) } }) {
                        Text(d.until?.let { "Last time on ${dateText(it)}" } ?: "Keeps going. Choose a last day…")
                    }
                    if (d.until != null) TextButton(onClick = { d = d.copy(until = null) }) { Text("Clear") }
                }
            }
            if (members.isNotEmpty()) {
                Text("For", style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    members.forEach { (uid, name) ->
                        FilterChip(selected = uid in d.who, onClick = { d = d.copy(who = if (uid in d.who) d.who - uid else d.who + uid) }, label = { Text(name) })
                    }
                }
            }
            SwitchRow("Away from home (shown on the meal plan)", d.away) { d = d.copy(away = it) }
            if (d.away && d.who.isEmpty()) Text("Nobody chosen: counts for everyone.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            SwitchRow("Remind us the evening before", d.remind) { d = d.copy(remind = it) }
            OutlinedTextField(d.note, { d = d.copy(note = it) }, label = { Text("Note") }, modifier = Modifier.fillMaxWidth())
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (d.id != null) TextButton(onClick = { askDelete = true }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
                Spacer(Modifier.weight(1f))
                TextButton(onClick = onDismiss) { Text("Cancel") }
                TextButton(enabled = d.title.isNotBlank(), onClick = { onSave(d) }) { Text(if (d.id == null) "Add" else "Save") }
            }
            Spacer(Modifier.height(4.dp))
        }
    }
    app.hearth.ui.common.ConfirmDialog(
        if (askDelete) "Delete \"${start.title}\"${if (start.repeat.isNotEmpty()) " and all its repeats" else ""}?" else null, "Delete",
        onDismiss = { askDelete = false }, onYes = { onDelete(d) },
    )
}

@Composable
private fun SwitchRow(label: String, on: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().clickable { onChange(!on) }, verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f))
        Switch(checked = on, onCheckedChange = onChange)
    }
}
