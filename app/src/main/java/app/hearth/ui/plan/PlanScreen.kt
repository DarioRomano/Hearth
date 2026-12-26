package app.hearth.ui.plan

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.ShoppingBasket
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.hearth.AppContainer
import app.hearth.data.Alternative
import app.hearth.data.Hint
import app.hearth.data.LEVEL_NAMES
import app.hearth.data.Plan
import app.hearth.data.PlanDay
import app.hearth.data.PlanMeal
import app.hearth.data.PlanRepository
import app.hearth.data.model.Household
import app.hearth.data.model.Recipe
import app.hearth.data.model.ShoppingList
import app.hearth.ui.common.Avatar
import app.hearth.ui.common.HearthViewModel
import app.hearth.ui.theme.LocalHearthStyle
import app.hearth.ui.common.LocalSession
import app.hearth.ui.common.Magnet
import app.hearth.ui.common.MessageEffect
import app.hearth.ui.common.Session
import app.hearth.ui.common.StickyNote
import app.hearth.ui.common.hearthViewModel
import app.hearth.ui.common.sticker
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

@OptIn(ExperimentalCoroutinesApi::class)
class PlanViewModel(private val c: AppContainer, private val s: Session, today: () -> LocalDate) : HearthViewModel() {
    val thisWeek: LocalDate = PlanRepository.mondayOf(today())
    val from = MutableStateFlow(thisWeek)
    val plan: StateFlow<Plan?> = from.flatMapLatest { c.plan.plan(it) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    val recipes: StateFlow<List<Recipe>> = c.recipes.recipes(s.householdId)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val household: StateFlow<Household?> = c.households.household(s.householdId)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    val lists: StateFlow<List<ShoppingList>> = c.shopping.lists(s.householdId, s.uid)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    fun move(weeks: Long) { from.value = from.value.plusWeeks(weeks) }
    fun showThisWeek() { from.value = thisWeek }

    fun suggest(day: String, title: String, recipe: Recipe? = null) = launchSafely {
        c.plan.suggest(s.householdId, s.uid, day, recipe?.title ?: title, recipe?.id)
    }

    fun vote(meal: PlanMeal) = launchSafely { c.plan.toggleVote(s.householdId, s.uid, meal) }
    fun pick(meal: PlanMeal, picked: Boolean = true) = launchSafely {
        val r = c.plan.pick(meal.id, picked)
        if (r.earned.isNotEmpty()) say(r.earned)
    }
    fun remove(meal: PlanMeal) = launchSafely { c.plan.remove(meal.id) }

    /** Puts a lighter recipe on the day of the meal it replaces (or on an open day), and picks it. */
    fun use(alt: Alternative, day: String, instead: String?) = launchSafely {
        val r = c.plan.swap(alt.recipe, instead, if (instead == null) day else null)
        say("${alt.title} is on for ${dayName(day)}" + if (r.earned.isNotEmpty()) ". ${r.earned}" else "")
    }

    fun shop(list: ShoppingList) = launchSafely {
        val n = c.plan.shop(from.value.toString(), list.id)
        say(if (n == 0) "Nothing from the recipe book on the plan yet" else "What $n ${if (n == 1) "recipe needs" else "recipes need"} is on ${list.name}")
    }
}

private val SHORT_DATE = DateTimeFormatter.ofPattern("d MMM")
private fun dayName(date: String) = LocalDate.parse(date).dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.getDefault())

private val Leaf = Color(0xFF7CC08F)
private val LeafSoft = Color(0xFFD6EEDC)

/** The colour of a rating, softer in the pastel theme. */
@Composable
private fun levelColor(level: String?): Color {
    val soft = LocalHearthStyle.current.flowers
    return when (level) {
        "everyday" -> if (soft) LeafSoft else Leaf
        "sometimes" -> if (soft) Magnet.Butter.soft else Magnet.Butter.strong
        "treat" -> if (soft) Magnet.Radish.soft else Magnet.Radish.strong
        else -> MaterialTheme.colorScheme.surfaceContainerHigh
    }
}

/** A rating: a dot and a word, never the colour alone. */
@Composable
fun LevelLabel(level: String, modifier: Modifier = Modifier) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        Box(Modifier.size(10.dp).clip(CircleShape).background(levelColor(level)).border(1.5.dp, MaterialTheme.colorScheme.outline, CircleShape))
        Text(LEVEL_NAMES[level] ?: level, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlanScreen(onOpenRecipe: (String) -> Unit, today: () -> LocalDate = { LocalDate.now() }) {
    val session = LocalSession.current
    val vm = hearthViewModel { PlanViewModel(it, session, today) }
    val plan by vm.plan.collectAsStateWithLifecycle()
    val from by vm.from.collectAsStateWithLifecycle()
    val recipes by vm.recipes.collectAsStateWithLifecycle()
    val household by vm.household.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    MessageEffect(vm, snackbar)
    var suggestingFor by rememberSaveable { mutableStateOf<String?>(null) }
    var shopping by rememberSaveable { mutableStateOf(false) }
    val todayIso = today().toString()

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Meal plan") },
                actions = {
                    IconButton(onClick = { vm.move(-1) }) { Icon(Icons.AutoMirrored.Outlined.KeyboardArrowLeft, "Week before") }
                    Text("${from.format(SHORT_DATE)} to ${from.plusDays(6).format(SHORT_DATE)}", style = MaterialTheme.typography.labelLarge)
                    IconButton(onClick = { vm.move(1) }) { Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, "Week after") }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        val p = plan
        LazyColumn(
            Modifier.fillMaxSize().padding(padding).testTag("plan"),
            contentPadding = PaddingValues(16.dp, 4.dp, 16.dp, 120.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            if (from != vm.thisWeek) item { OutlinedButton(onClick = vm::showThisWeek) { Text("Back to this week") } }
            item {
                Text(
                    "Suggest dinners, vote for the ones you fancy, and pick one for each day. Hearth keeps an eye on how the week adds up.",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (p == null) {
                item { Text("Loading the week…", color = MaterialTheme.colorScheme.onSurfaceVariant) }
                return@LazyColumn
            }
            item { Balance(p) }
            item { Goals(p.goals) }
            items(p.hints, key = { "hint-" + it.id }) { h ->
                HintNote(h, p, todayIso, onOpenRecipe, vm::use)
            }
            items(p.days, key = { it.date }) { d ->
                DayCard(
                    d, today = d.date == todayIso, past = d.date < todayIso, members = household?.members.orEmpty(), me = session.uid,
                    onOpenRecipe = onOpenRecipe, onSuggest = { suggestingFor = d.date },
                    onVote = vm::vote, onPick = { m, picked -> vm.pick(m, picked) }, onRemove = vm::remove,
                )
            }
            val open = p.days.filter { it.chosen.isEmpty() && it.date >= todayIso }
            if (p.ideas.isNotEmpty() && open.isNotEmpty()) item { Ideas(p, open) { day, alt -> vm.suggest(day, alt.title, recipes.firstOrNull { it.id == alt.recipe }) } }
            if (p.days.any { d -> d.chosenMeal?.recipe != null }) {
                item {
                    Button(onClick = { shopping = true }) {
                        Icon(Icons.Outlined.ShoppingBasket, null)
                        Spacer(Modifier.width(8.dp))
                        Text("Shop for the week")
                    }
                }
            }
        }
    }

    suggestingFor?.let { day ->
        SuggestDialog(day, recipes, onDismiss = { suggestingFor = null }) { title, recipe ->
            vm.suggest(day, title, recipe)
            suggestingFor = null
        }
    }
    if (shopping) {
        val lists by vm.lists.collectAsStateWithLifecycle()
        AlertDialog(
            onDismissRequest = { shopping = false },
            title = { Text("Shop for the week") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("What the week's recipes need goes on this list, merged with what's on it.")
                    if (lists.isEmpty()) Text("Make a list first, on the Lists tab.")
                    lists.forEach { l -> OutlinedButton(onClick = { vm.shop(l); shopping = false }, Modifier.fillMaxWidth()) { Text(l.name) } }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { shopping = false }) { Text("Cancel") } },
        )
    }
}

/** The week at a glance: a square per day, coloured by its dinner. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Balance(p: Plan) {
    val s = p.summary
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            p.days.forEach { d ->
                val m = d.chosenMeal
                val level = m?.health?.level
                val name = dayName(d.date)
                val desc = "$name: " + (m?.let { "${it.title}, ${LEVEL_NAMES[level] ?: "not rated"}" } ?: "nothing planned")
                Box(
                    Modifier.weight(1f).heightIn(min = 38.dp)
                        .clip(RoundedCornerShape(9.dp))
                        .background(if (m == null) Color.Transparent else levelColor(level))
                        .border(2.dp, if (m == null) MaterialTheme.colorScheme.outlineVariant else MaterialTheme.colorScheme.outline, RoundedCornerShape(9.dp))
                        .semantics { contentDescription = desc },
                    contentAlignment = Alignment.Center,
                ) {
                    val fill = if (m == null) Color.Transparent else levelColor(level)
                    Text(name.take(2), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, color = app.hearth.ui.common.readableOn(fill))
                }
            }
        }
        val parts = listOfNotNull(
            s.everyday.takeIf { it > 0 }?.let { "$it everyday" },
            s.sometimes.takeIf { it > 0 }?.let { "$it now and then" },
            s.treat.takeIf { it > 0 }?.let { "$it ${if (it == 1) "treat" else "treats"}" },
            s.unrated.takeIf { it > 0 }?.let { "$it not from the book" },
        )
        Text(
            if (s.planned == 0) "Nothing planned yet." else "${s.planned} of 7 days planned" + (if (parts.isEmpty()) "." else ": ${parts.joinToString(", ")}."),
            style = MaterialTheme.typography.bodyMedium,
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            listOf("everyday", "sometimes", "treat").forEach { LevelLabel(it) }
        }
    }
}

@Composable
private fun HintNote(h: Hint, p: Plan, todayIso: String, onOpenRecipe: (String) -> Unit, use: (Alternative, String, String?) -> Unit) {
    val insteadDay = p.days.firstOrNull { d -> d.meals.any { it.id == h.instead } }
    val insteadMeal = insteadDay?.meals?.firstOrNull { it.id == h.instead }
    val openDay = p.days.firstOrNull { it.chosen.isEmpty() && it.date >= todayIso }
    StickyNote(if (h.tone == "good") LeafSoft else Magnet.Butter.soft, tilt = -0.6f) {
        Text(h.text, style = MaterialTheme.typography.titleMedium)
        if (h.tips.isNotEmpty()) {
            Text(insteadMeal?.let { "To make ${it.title} lighter:" } ?: "Lighter:", style = MaterialTheme.typography.labelLarge)
            h.tips.forEach { Text("• $it", style = MaterialTheme.typography.bodyMedium) }
        }
        val target = insteadDay ?: openDay
        if (h.alternatives.isNotEmpty() && target != null) {
            Text(insteadMeal?.let { "Or instead of ${it.title}:" } ?: "From your book:", style = MaterialTheme.typography.labelLarge)
            h.alternatives.forEach { a ->
                Row(
                    Modifier.fillMaxWidth().sticker(MaterialTheme.colorScheme.surfaceContainerLowest, RoundedCornerShape(10.dp), offset = 2.dp).padding(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f).clickable { onOpenRecipe(a.recipe) }) {
                        Text(a.title, fontWeight = FontWeight.Bold)
                        LevelLabel(a.level)
                        Text(a.why, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    TextButton(onClick = { use(a, target.date, if (insteadDay != null) h.instead else null) }) { Text(if (insteadDay != null) "Swap it in" else "Add to ${dayName(target.date)}") }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DayCard(
    d: PlanDay, today: Boolean, past: Boolean, members: Map<String, String>, me: String,
    onOpenRecipe: (String) -> Unit, onSuggest: () -> Unit, onVote: (PlanMeal) -> Unit,
    onPick: (PlanMeal, Boolean) -> Unit, onRemove: (PlanMeal) -> Unit,
) {
    val date = LocalDate.parse(d.date)
    Column(
        Modifier.fillMaxWidth()
            .sticker(MaterialTheme.colorScheme.surfaceContainerLowest, shadow = if (today) Leaf else null, offset = 3.dp)
            .then(if (today && LocalHearthStyle.current.magnets) Modifier.border(2.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(6.dp)) else Modifier)
            .padding(14.dp)
            .alpha(if (past) 0.75f else 1f),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(date.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.getDefault()), style = MaterialTheme.typography.titleLarge)
            Text(date.format(SHORT_DATE), color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.weight(1f))
            if (today) {
                Text(
                    "Today", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, color = Color(0xFF2B1B24),
                    modifier = Modifier.clip(CircleShape).background(Leaf).padding(horizontal = 8.dp, vertical = 2.dp),
                )
            }
        }
        if (d.away.isNotEmpty()) {
            Text("✈️ ${d.away.joinToString(", ")} away", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (d.meals.isEmpty()) Text("No ideas yet.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        d.meals.forEach { m ->
            val leading = m.id == d.chosen && !m.picked
            Column(
                Modifier.fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(if (m.picked) levelColor("everyday").copy(alpha = 0.25f) else Color.Transparent)
                    .border(
                        if (m.picked) 2.dp else 1.5.dp,
                        if (m.picked || leading) MaterialTheme.colorScheme.outline else MaterialTheme.colorScheme.outlineVariant,
                        RoundedCornerShape(10.dp),
                    )
                    .padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.Center) {
                    Text(
                        m.title, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis,
                        modifier = if (m.recipe != null) Modifier.clickable { onOpenRecipe(m.recipe) } else Modifier,
                    )
                    m.health?.let { LevelLabel(it.level, Modifier.padding(top = 2.dp)) }
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    val mine = me in m.votes
                    FilterChip(
                        selected = mine, onClick = { onVote(m) },
                        label = { Text(if (m.votes.isEmpty()) "Vote" else "${m.votes.size}") },
                        leadingIcon = { Icon(if (mine) Icons.Filled.Favorite else Icons.Outlined.FavoriteBorder, null, Modifier.size(16.dp)) },
                        modifier = Modifier.semantics { contentDescription = if (mine) "Take back your vote for ${m.title}" else "Vote for ${m.title}" },
                    )
                    Row(Modifier.weight(1f)) {
                        m.votes.take(4).forEachIndexed { i, v ->
                            Box(Modifier.offset(x = (-6 * i).dp)) { Avatar(members[v].orEmpty(), v, 24.dp) }
                        }
                    }
                    if (m.picked) {
                        Button(onClick = { onPick(m, false) }, contentPadding = PaddingValues(horizontal = 12.dp)) {
                            Icon(Icons.Outlined.Check, null, Modifier.size(16.dp)); Spacer(Modifier.width(4.dp)); Text("Picked")
                        }
                    } else {
                        OutlinedButton(onClick = { onPick(m, true) }, contentPadding = PaddingValues(horizontal = 12.dp)) { Text("Pick") }
                    }
                    if (m.addedBy == me) IconButton(onClick = { onRemove(m) }) { Icon(Icons.Outlined.Close, "Remove ${m.title}") }
                }
            }
        }
        TextButton(onClick = onSuggest) { Icon(Icons.Outlined.Add, null); Spacer(Modifier.width(4.dp)); Text("Suggest a dinner") }
    }
}

/** Lighter recipes from the book for the open days. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Ideas(p: Plan, open: List<PlanDay>, add: (String, Alternative) -> Unit) {
    var target by rememberSaveable(p.from) { mutableStateOf(open.first().date) }
    if (open.none { it.date == target }) target = open.first().date
    Column(
        Modifier.fillMaxWidth().sticker(MaterialTheme.colorScheme.surfaceContainerLowest, offset = 3.dp).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text("Ideas for open days", style = MaterialTheme.typography.titleLarge)
        Text("A few favourites you haven't had lately, then everyday meals, longest ago first.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            open.forEach { d -> FilterChip(selected = d.date == target, onClick = { target = d.date }, label = { Text(dayName(d.date)) }) }
        }
        p.ideas.forEach { i ->
            Row(
                Modifier.fillMaxWidth().clickable { add(target, i) }.padding(vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Column(Modifier.weight(1f)) {
                    Text(i.title, fontWeight = FontWeight.Bold)
                    if (i.favourite) app.hearth.ui.recipes.FavouriteLabel()
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        LevelLabel(i.level)
                        Text(i.why, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
                    }
                }
                Icon(Icons.Outlined.Add, "Suggest ${i.title} for ${dayName(target)}")
            }
        }
    }
}

/** Suggest a dinner: a recipe from the book, or anything at all ("Leftovers"). */
@Composable
private fun SuggestDialog(day: String, recipes: List<Recipe>, onDismiss: () -> Unit, onSuggest: (String, Recipe?) -> Unit) {
    var text by rememberSaveable { mutableStateOf("") }
    val matches = remember(text, recipes) {
        val q = text.trim().lowercase()
        (if (q.isEmpty()) recipes else recipes.filter { q in it.title.lowercase() }).take(6)
    }
    val exact = recipes.firstOrNull { it.title.equals(text.trim(), ignoreCase = true) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Dinner on ${LocalDate.parse(day).dayOfWeek.getDisplayName(TextStyle.FULL, Locale.getDefault())}") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedTextField(
                    value = text, onValueChange = { text = it }, singleLine = true,
                    label = { Text("A recipe, or anything") },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { if (text.isNotBlank()) onSuggest(text, exact) }),
                    modifier = Modifier.fillMaxWidth(),
                )
                matches.forEach { r ->
                    Text(
                        r.title, fontWeight = FontWeight.Bold,
                        modifier = Modifier.fillMaxWidth().clickable { onSuggest(r.title, r) }.padding(vertical = 8.dp),
                    )
                }
            }
        },
        confirmButton = { TextButton(enabled = text.isNotBlank(), onClick = { onSuggest(text, exact) }) { Text("Suggest") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** Paw points for the cats: how the week's plan is doing on its bonuses. */
@Composable
private fun Goals(g: app.hearth.data.WeekGoals) {
    @Composable
    fun line(ok: Boolean, text: String) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Box(
                Modifier.size(16.dp).clip(RoundedCornerShape(4.dp)).background(if (ok) Leaf else Color.Transparent)
                    .border(2.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(4.dp)),
                contentAlignment = Alignment.Center,
            ) { if (ok) Icon(Icons.Outlined.Check, null, Modifier.size(12.dp)) }
            Text(text, style = MaterialTheme.typography.bodySmall)
        }
    }
    Column(
        Modifier.fillMaxWidth().sticker(MaterialTheme.colorScheme.surfaceContainerLowest, offset = 2.dp).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            "Balanced week: " + if (g.balanced) "+${g.balancedPaws} earned" else "+${g.balancedPaws} paw points",
            style = MaterialTheme.typography.titleSmall,
        )
        line(g.picked >= 5, "${minOf(g.picked, 5)} of 5 dinners picked")
        line(g.treats <= 1, "${g.treats} ${if (g.treats == 1) "treat" else "treats"} (1 at most)")
        line(g.everyday >= 3, "${minOf(g.everyday, 3)} of 3 everyday dinners")
        Spacer(Modifier.size(4.dp))
        Text(
            "Fish and beans: " + if (g.fishBeans) "+${g.fishBeansPaws} earned" else "+${g.fishBeansPaws} paw points",
            style = MaterialTheme.typography.titleSmall,
        )
        line(g.fish, "A fish dinner")
        line(g.beans, "Beans, lentils or chickpeas")
        Text(
            "Everyday dinners earn ${g.everydayPaws} paw points when picked, lighter swaps ${g.swapPaws}. Spend them in the cats' shop.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
