package app.hearth.ui.cats

import androidx.compose.ui.platform.testTag
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.hearth.AppContainer
import app.hearth.data.Game
import app.hearth.data.PetMood
import app.hearth.ui.common.Avatar
import app.hearth.ui.common.HearthViewModel
import app.hearth.ui.common.LocalSession
import app.hearth.ui.common.Magnet
import app.hearth.ui.common.MessageEffect
import app.hearth.ui.common.Session
import app.hearth.ui.common.StickyNote
import app.hearth.ui.common.hearthViewModel
import app.hearth.ui.common.sticker
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn

class CatsViewModel(private val c: AppContainer, private val s: Session) : HearthViewModel() {
    val game: StateFlow<Game?> = c.game.game().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    fun buy(item: app.hearth.data.ShopItem) = launchSafely {
        c.game.buy(item.id)
        say("Bought: ${item.name}")
    }

    fun wear(cat: String, item: app.hearth.data.ShopItem, on: Boolean) = launchSafely {
        c.game.wear(cat, if (on) item.id else "", item.kind)
        val who = if (cat == "haku") "Haku" else "Milo"
        if (on) say(if (item.kind == "outfit") "$who is wearing the ${item.name.lowercase()}" else "$who has a new favourite")
    }

    fun pet(cat: String) = launchSafely {
        val points = c.game.pet(cat)
        say(if (cat == "haku") "Haku has been bongoed${if (points > 0) ". +$points" else "."}" else "Milo is purring${if (points > 0) ". +$points" else "."}")
    }
}

private val did = mapOf(
    "added" to "added", "bought" to "ticked off", "list" to "made the list", "note" to "wrote", "recipe" to "added the recipe",
    "scanned" to "scanned", "cooked" to "cooked", "flagged" to "noticed we ran out of", "restocked" to "restocked",
    "bongo" to "bongoed Haku", "cuddle" to "cuddled Milo", "tv_quiz" to "got a photo-quiz question right",
    "picked" to "picked for dinner:", "picked_everyday" to "picked for dinner:", "swapped" to "swapped in something lighter:",
    "balanced_week" to "planned a balanced week:", "fish_beans" to "got fish and beans into", "shopped" to "bought the cats",
)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun CatsScreen(onOpenHousehold: () -> Unit) {
    val session = LocalSession.current
    val vm = hearthViewModel { CatsViewModel(it, session) }
    val game by vm.game.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    MessageEffect(vm, snackbar)

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Haku & Milo") },
                actions = { IconButton(onClick = onOpenHousehold) { Icon(Icons.Outlined.Home, "Household") } },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        val g = game ?: return@Scaffold
        LazyColumn(
            Modifier.fillMaxSize().padding(padding).testTag("cats"),
            contentPadding = PaddingValues(18.dp, 8.dp, 20.dp, 120.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            g.pets["haku"]?.let { item { PetCard("haku", it, "Bongo Haku", g.wardrobe?.get("haku")) { vm.pet("haku") } } }
            g.pets["milo"]?.let { item { PetCard("milo", it, "Cuddle Milo", g.wardrobe?.get("milo")) { vm.pet("milo") } } }
            g.recap?.let { r -> item { RecapPanel(r) } }
            item { PawPanel(g.paws) }
            item { Heading("The cats' shop") }
            items(g.shop, key = { "shop-" + it.id }) { s -> ShopRow(s, g.paws.balance, vm::buy, vm::wear) }

            item { Heading("This week's quests") }
            items(g.quests, key = { it.id }) { q ->
                StickyNote(if (q.done) Magnet.Butter.soft else MaterialTheme.colorScheme.surfaceContainerLowest, tilt = if (q.done) -1f else 0.6f) {
                    Text(q.title, style = MaterialTheme.typography.titleMedium)
                    Text(q.desc, style = MaterialTheme.typography.bodyMedium)
                    LinearProgressIndicator(
                        progress = { q.progress.toFloat() / q.goal.coerceAtLeast(1) },
                        modifier = Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)),
                        color = Magnet.Butter.strong.copy(red = 0.85f),
                        trackColor = MaterialTheme.colorScheme.surfaceVariant,
                    )
                    Text(
                        "${q.progress} of ${q.goal}${if (q.perMember) " people" else ""}${if (q.done) ", done!" else ""}",
                        style = MaterialTheme.typography.labelLarge,
                    )
                    Text(
                        "Treat for ${q.pets.joinToString(" and ") { if (it == "haku") "Haku" else "Milo" }}: ${q.treat}",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            item { Heading("This week") }
            item {
                Column(
                    Modifier.fillMaxWidth().sticker(MaterialTheme.colorScheme.surfaceContainerLowest, offset = 3.dp).padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text("${g.questsDone} quests finished so far, ${g.totalPoints} points all told.", style = MaterialTheme.typography.bodySmall)
                    g.members.forEach { m ->
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Avatar(m.name.ifBlank { "?" }, m.id)
                            Column(Modifier.weight(1f)) {
                                Text(m.name + if (m.id == session.uid) " (you)" else "", fontWeight = FontWeight.Bold)
                                Text("Level ${m.level}, ${m.title}", style = MaterialTheme.typography.bodySmall)
                                LinearProgressIndicator(
                                    progress = { (m.xp - m.levelFrom).toFloat() / (m.levelTo - m.levelFrom).coerceAtLeast(1) },
                                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp).height(6.dp).clip(RoundedCornerShape(3.dp)),
                                    color = Magnet.Lilac.strong,
                                    trackColor = MaterialTheme.colorScheme.surfaceVariant,
                                )
                            }
                            Column(horizontalAlignment = Alignment.End) {
                                Text("${m.weekPoints}", style = MaterialTheme.typography.titleMedium)
                                Text(if (m.streak > 0) "${m.streak}-day streak" else "this week", style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                }
            }

            item { Heading("Toys") }
            item {
                Text(
                    "Every finished quest earns a treat. Haku has had ${g.pets["haku"]?.treats ?: 0}, Milo ${g.pets["milo"]?.treats ?: 0}.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            item {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    g.toys.forEach { t ->
                        val who = if (t.pet == "haku") "Haku" else "Milo"
                        Column(
                            Modifier.width(160.dp)
                                .sticker(if (t.unlocked) MaterialTheme.colorScheme.surfaceContainerLowest else MaterialTheme.colorScheme.surface, RoundedCornerShape(12.dp), offset = if (t.unlocked) 3.dp else 0.dp)
                                .padding(10.dp),
                        ) {
                            Text(t.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                            Text(
                                if (t.unlocked) t.desc else "For $who, after ${t.treats} ${if (t.treats == 1) "treat" else "treats"}.",
                                style = MaterialTheme.typography.bodySmall,
                                color = if (t.unlocked) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }

            item { Heading("Achievements") }
            items(g.achievements, key = { "a-" + it.id }) { a ->
                val names = if ("household" in a.by) "Everyone" else a.by.mapNotNull { id -> g.members.firstOrNull { it.id == id }?.name }.joinToString()
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Box(
                        Modifier.width(10.dp).height(40.dp).clip(RoundedCornerShape(5.dp))
                            .sticker(if (a.by.isNotEmpty()) Magnet.Butter.strong else MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(5.dp), offset = 0.dp),
                    )
                    Column(Modifier.weight(1f)) {
                        Text(a.title, fontWeight = FontWeight.Bold, color = if (a.by.isEmpty()) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface)
                        Text(a.desc + if (names.isNotBlank()) ". $names" else "", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }

            item { Heading("Lately") }
            items(g.feed.take(10)) { f ->
                Row(Modifier.fillMaxWidth()) {
                    val what = did[f.kind] ?: f.kind
                    val label = if (f.kind in setOf("bongo", "cuddle", "tv_quiz")) "" else " ${f.label}"
                    Text("${f.who} $what$label", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                    if (f.points > 0) Text("+${f.points}", fontWeight = FontWeight.Bold)
                    if (f.paws > 0) Text(" +${f.paws} paws", fontWeight = FontWeight.Bold, color = Color(0xFF4E8A5E))
                }
            }
        }
    }
}

@Composable
private fun Heading(text: String) {
    Text(text, style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(top = 10.dp))
}

@Composable
private fun PetCard(cat: String, mood: PetMood, verb: String, worn: app.hearth.data.Worn?, onPet: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().sticker(MaterialTheme.colorScheme.surfaceContainerLowest, offset = 3.dp).padding(14.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val pose = when {
            mood.mood == "asleep" -> Pose.Sleep
            cat == "haku" && mood.mood != "bongoed" -> Pose.Loaf
            else -> Pose.Sit
        }
        Box(Modifier.sticker(MaterialTheme.colorScheme.secondaryContainer, RoundedCornerShape(18.dp), offset = 0.dp).padding(6.dp)) {
            CatImage(cat, pose, 104.dp, outfit = worn?.outfit)
            worn?.toy?.takeIf { it.isNotBlank() }?.let { ToyImage(it, 34.dp, Modifier.align(Alignment.BottomEnd)) }
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(mood.name, style = MaterialTheme.typography.titleLarge)
            Text(mood.line, style = MaterialTheme.typography.bodyMedium)
            LinearProgressIndicator(
                progress = { mood.happiness / 100f },
                modifier = Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)),
                color = MaterialTheme.colorScheme.primary,
                trackColor = MaterialTheme.colorScheme.surfaceVariant,
            )
            Text(
                "Happiness ${mood.happiness}%, ${mood.treats} ${if (mood.treats == 1) "treat" else "treats"}" +
                    (mood.fan?.let { ". Favourite: $it" } ?: ""),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            OutlinedButton(onClick = onPet) { Text(verb) }
        }
    }
}

/** Paw points: what the cats have to spend, and how to earn more. */
@Composable
private fun PawPanel(p: app.hearth.data.Paws) {
    StickyNote(Color(0xFFD6EEDC), tilt = 0.6f) {
        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("${p.balance}", style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.ExtraBold)
            Text("paw points to spend" + if (p.week > 0) ", ${p.week} earned this week" else "", style = MaterialTheme.typography.titleSmall)
        }
        Text("Earned by planning healthy dinners together on the meal plan:", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold)
        listOf(
            "Pick an everyday dinner: 3, a now-and-then one: 1",
            "Swap in something lighter from a hint: 5",
            "A balanced week (5 dinners, at most 1 treat, 3 everyday): 15",
            "Fish and beans in the same week: 5. Cooking an everyday recipe: 3",
        ).forEach { Text("• $it", style = MaterialTheme.typography.bodySmall) }
    }
}

@Composable
private fun ShopRow(
    item: app.hearth.data.ShopItem, balance: Int,
    buy: (app.hearth.data.ShopItem) -> Unit, wear: (String, app.hearth.data.ShopItem, Boolean) -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().sticker(MaterialTheme.colorScheme.surfaceContainerLowest, offset = 2.dp).padding(10.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.width(70.dp), contentAlignment = Alignment.Center) {
            if (item.kind == "outfit") CatImage(item.wornBy ?: "milo", Pose.Sit, 70.dp, outfit = item.id)
            else ToyImage(item.id, 52.dp)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(item.name, style = MaterialTheme.typography.titleMedium)
            Text(item.desc, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (item.owned) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("haku" to "Haku", "milo" to "Milo").forEach { (cat, name) ->
                        val on = item.wornBy == cat
                        androidx.compose.material3.FilterChip(
                            selected = on, onClick = { wear(cat, item, !on) },
                            label = { Text(if (item.kind == "outfit") name else "$name's") },
                        )
                    }
                }
            } else {
                val short = item.price - balance
                androidx.compose.material3.Button(onClick = { buy(item) }, enabled = short <= 0) {
                    Text(if (short > 0) "${item.price} paws ($short to go)" else "Buy for ${item.price} paws")
                }
            }
        }
    }
}

/** Last week: dinners, cooking, shopping, points, and the week's star. */
@Composable
private fun RecapPanel(r: app.hearth.data.Recap) {
    StickyNote(Color(0xFFEBDFFB), tilt = -0.5f) {
        Text("Last week", style = MaterialTheme.typography.titleLarge)
        Text(r.week.replaceFirstChar { it.uppercase() }, style = MaterialTheme.typography.bodySmall)
        Text(
            "${r.dinners} dinners planned (${r.everyday} everyday, ${r.treats} ${if (r.treats == 1) "treat" else "treats"}), " +
                "${r.cooked} cooked, ${r.bought} bought. ${r.points} points and ${r.paws} paw points.",
            style = MaterialTheme.typography.bodyMedium,
        )
        r.star?.let { Text("$it was the week's star with ${r.starPoints} points.", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold) }
        r.healthiest?.let { Text("Healthiest pick: $it.", style = MaterialTheme.typography.bodySmall) }
    }
}
