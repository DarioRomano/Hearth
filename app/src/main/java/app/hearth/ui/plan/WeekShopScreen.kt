package app.hearth.ui.plan

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.hearth.AppContainer
import app.hearth.data.Cooking
import app.hearth.data.ShopMeal
import app.hearth.data.WeekItem
import app.hearth.data.WeekShop
import app.hearth.data.model.ShoppingList
import app.hearth.ui.common.HearthViewModel
import app.hearth.ui.common.LocalSession
import app.hearth.ui.common.Session
import app.hearth.ui.common.hearthViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update

/** The choice of a list that isn't made yet. */
private const val NEW = ""

@OptIn(ExperimentalCoroutinesApi::class)
class WeekShopViewModel(private val c: AppContainer, private val s: Session, private val from: String) : HearthViewModel() {
    val lists: StateFlow<List<ShoppingList>?> = c.shopping.lists(s.householdId, s.uid)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    private val choice = MutableStateFlow<String?>(null)
    /** The list it goes on: the one chosen, or the one used last. Null until the lists are here. */
    val list: StateFlow<String?> = combine(choice, lists) { chosen, all -> chosen ?: all?.let { it.firstOrNull()?.id ?: NEW } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    val newName = MutableStateFlow("Shopping")
    val people = MutableStateFlow<Map<String, Int>>(emptyMap())
    val byHand = MutableStateFlow<Map<String, Boolean>>(emptyMap())
    /** While the amounts are being worked out again (or added), what's on screen isn't what would be added. */
    val busy = MutableStateFlow(true)
    private val adding = MutableStateFlow(false)
    val isAdding: StateFlow<Boolean> = adding

    val week: StateFlow<Result<WeekShop>?> = combine(list.filterNotNull(), people) { l, p -> l to p }
        .flatMapLatest { (l, p) ->
            busy.value = true
            c.plan.weekShop(from, l.ifEmpty { null }, p).onEach { busy.value = false }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    fun choose(listId: String) { choice.value = listId }
    fun shopFor(meal: ShopMeal, n: Int) = people.update { it + (meal.id to n) }
    fun tick(item: WeekItem, on: Boolean) = byHand.update { it + (item.key to on) }

    /** Remembers a staple the household always has, so it isn't on the list next time either. */
    fun keep(item: WeekItem) = launchSafely {
        c.pantry.addStaple(s.householdId, item.name)
        byHand.update { it - item.key }
    }

    fun add(items: List<WeekItem>, onAdded: (String) -> Unit) {
        if (adding.value) return
        adding.value = true
        launchSafely {
            var id = list.value ?: return@launchSafely
            var name = lists.value.orEmpty().firstOrNull { it.id == id }?.name
            if (id == NEW) {
                name = newName.value.trim().ifEmpty { "Shopping" }
                id = c.shopping.createList(s.householdId, s.uid, name, shared = true)
                choice.value = id // if adding fails, trying again uses the list just made
            }
            c.plan.shop(from, id, items)
            onAdded("The week's shopping is on ${name ?: "your list"}")
        }.invokeOnCompletion { adding.value = false }
    }
}

/** The week's shopping, to check before it goes on a list: for how many each dinner is, and what's really needed. */
@Composable
fun WeekShopScreen(from: String, onClose: () -> Unit, onAdded: (String) -> Unit) {
    val session = LocalSession.current
    // Each time it opens it starts afresh, but turning the phone keeps what was ticked.
    val opened = rememberSaveable { System.nanoTime() }
    val vm = hearthViewModel(key = "week-shop-$opened") { WeekShopViewModel(it, session, from) }
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnClickOutside = false)) {
        WeekShopContent(vm, onClose, onAdded)
    }
}

@Composable
private fun WeekShopContent(vm: WeekShopViewModel, onClose: () -> Unit, onAdded: (String) -> Unit) {
    val lists by vm.lists.collectAsStateWithLifecycle()
    val list by vm.list.collectAsStateWithLifecycle()
    val newName by vm.newName.collectAsStateWithLifecycle()
    val people by vm.people.collectAsStateWithLifecycle()
    val byHand by vm.byHand.collectAsStateWithLifecycle()
    val result by vm.week.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    val adding by vm.isAdding.collectAsStateWithLifecycle()
    val message by vm.message.collectAsStateWithLifecycle()
    val week = result?.getOrNull()
    val chosen = week?.items.orEmpty().filter { it.ticked(byHand) }

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).safeDrawingPadding()) {
        Row(Modifier.padding(16.dp, 8.dp, 4.dp, 0.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Shop for the week", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
            IconButton(onClick = onClose) { Icon(Icons.Outlined.Close, "Close") }
        }
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            lists?.forEach { l -> FilterChip(selected = list == l.id, onClick = { vm.choose(l.id) }, label = { Text(l.name) }) }
            if (lists != null) FilterChip(selected = list == NEW, onClick = { vm.choose(NEW) }, label = { Text("New list") })
        }
        if (list == NEW) {
            OutlinedTextField(
                newName, { vm.newName.value = it }, label = { Text("List name") }, singleLine = true,
                modifier = Modifier.fillMaxWidth().padding(16.dp, 4.dp),
            )
        }
        LazyColumn(
            Modifier.weight(1f).fillMaxWidth().testTag("week-shop"),
            contentPadding = PaddingValues(16.dp, 4.dp, 16.dp, 24.dp),
        ) {
            result?.exceptionOrNull()?.let { e -> item { Text(e.localizedMessage ?: "Something went wrong", color = MaterialTheme.colorScheme.error) } }
            if (week == null) {
                if (result == null) item { Text("Working it out…", color = MaterialTheme.colorScheme.onSurfaceVariant) }
                return@LazyColumn
            }
            heading("Who's eating")
            if (week.meals.isEmpty()) item { Text("No dinners from the recipe book are left this week.", color = MaterialTheme.colorScheme.onSurfaceVariant) }
            items(week.meals, key = { "meal-" + it.id }) { m -> Dinner(m, people[m.id] ?: m.people) { vm.shopFor(m, it) } }
            val byState = week.items.groupBy { it.state }
            val buy = byState["buy"].orEmpty()
            Cooking.byAisle(buy) { it.aisle }.forEach { (aisle, needs) -> needs(aisle, needs, byHand, vm) }
            if (week.meals.isNotEmpty() && buy.isEmpty()) item { Text("Nothing left to buy.", color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 14.dp)) }
            byState["home"]?.let { needs("You have this at home", it, byHand, vm) }
            byState["listed"]?.let { needs("Added to this list before", it, byHand, vm) }
        }
        message?.let {
            Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.weight(1f))
                TextButton(onClick = vm::clearMessage) { Text("OK") }
            }
        }
        Button(
            onClick = { vm.add(chosen, onAdded) }, enabled = chosen.isNotEmpty() && !busy && !adding,
            modifier = Modifier.fillMaxWidth().padding(16.dp, 8.dp, 16.dp, 12.dp),
        ) {
            Text(if (chosen.isEmpty()) "Tick what you need" else "Add ${chosen.size} ${if (chosen.size == 1) "thing" else "things"}")
        }
    }
}

private fun LazyListScope.heading(text: String) = item(key = "heading-$text") {
    Text(text, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 14.dp, bottom = 2.dp))
}

private fun LazyListScope.needs(title: String, needs: List<WeekItem>, byHand: Map<String, Boolean>, vm: WeekShopViewModel) {
    heading(title)
    items(needs, key = { it.key }) { Need(it, it.ticked(byHand), vm) }
}

/** One thing to buy or not, and the dinners it's for. */
@Composable
private fun Need(item: WeekItem, ticked: Boolean, vm: WeekShopViewModel) {
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant
    Row(verticalAlignment = Alignment.CenterVertically) {
        Row(
            Modifier.weight(1f).toggleable(ticked, role = Role.Checkbox) { vm.tick(item, it) }.padding(vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Checkbox(checked = ticked, onCheckedChange = null)
            Column(Modifier.weight(1f)) {
                Text(
                    listOf(item.name, item.quantity).filter { it.isNotBlank() }.joinToString("  "),
                    fontWeight = FontWeight.Bold, color = if (ticked) MaterialTheme.colorScheme.onSurface else quiet,
                )
                Text(item.recipes.joinToString(", "), style = MaterialTheme.typography.bodySmall, color = quiet)
            }
        }
        if (item.state == "buy" && !ticked) {
            TextButton(onClick = { vm.keep(item) }, Modifier.semantics { contentDescription = "Always have ${item.name} at home" }) { Text("Always have it") }
        }
    }
}

/** One dinner and how many it's for; unticked, it's left out. */
@Composable
private fun Dinner(m: ShopMeal, people: Int, change: (Int) -> Unit) {
    val day = dayName(m.date)
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant
    Row(verticalAlignment = Alignment.CenterVertically) {
        Row(
            Modifier.weight(1f).toggleable(people > 0, role = Role.Checkbox) { change(if (it) maxOf(1, m.home) else 0) }.padding(vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Checkbox(checked = people > 0, onCheckedChange = null)
            Column(Modifier.weight(1f)) {
                Text("$day  ${m.title}", fontWeight = FontWeight.Bold, color = if (people > 0) MaterialTheme.colorScheme.onSurface else quiet)
                val notes = listOfNotNull(
                    if (m.away.isEmpty()) null else if (m.home == 0) "Nobody home" else "${m.away.joinToString(", ")} away",
                    if (m.serves == 0 && people > 0) "Doesn't say how many it serves, so as written" else null,
                )
                if (notes.isNotEmpty()) Text(notes.joinToString(". "), style = MaterialTheme.typography.bodySmall, color = quiet)
            }
        }
        if (people > 0 && m.serves > 0) {
            IconButton(onClick = { change(people - 1) }, enabled = people > 1, modifier = Modifier.semantics { contentDescription = "Fewer people for ${m.title}" }) {
                Text("−", style = MaterialTheme.typography.titleLarge)
            }
            Text("$people", style = MaterialTheme.typography.titleMedium)
            IconButton(onClick = { change(minOf(40, people + 1)) }, modifier = Modifier.semantics { contentDescription = "More people for ${m.title}" }) {
                Text("+", style = MaterialTheme.typography.titleLarge)
            }
        }
    }
}
