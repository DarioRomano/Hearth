package app.hearth.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import app.hearth.CrashLog
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ListAlt
import androidx.compose.material.icons.automirrored.outlined.StickyNote2
import androidx.compose.material.icons.outlined.Pets
import androidx.compose.material.icons.automirrored.outlined.MenuBook
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Restaurant
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import kotlinx.coroutines.launch
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import app.hearth.HearthApp
import app.hearth.ui.auth.AuthScreen
import app.hearth.ui.cats.CatsScreen
import app.hearth.ui.cats.Pets
import app.hearth.ui.theme.HearthTheme
import androidx.compose.runtime.remember
import app.hearth.ui.common.LocalSession
import app.hearth.ui.common.Session
import app.hearth.ui.common.hearthViewModel
import app.hearth.ui.household.HouseholdScreen
import app.hearth.ui.household.HouseholdSetupScreen
import app.hearth.ui.lists.ListDetailScreen
import app.hearth.ui.lists.ListsScreen
import app.hearth.ui.notes.NoteEditorScreen
import app.hearth.ui.notes.NotesScreen
import app.hearth.ui.pantry.PantryScreen
import app.hearth.ui.plan.PlanScreen
import app.hearth.ui.recipes.DraftsScreen
import app.hearth.ui.recipes.RecipeDetailScreen
import app.hearth.ui.recipes.RecipeEditorScreen
import app.hearth.ui.recipes.RecipesScreen
import app.hearth.ui.recipes.ScanRecipeScreen

@Composable
fun HearthRoot(app: HearthApp) {
    val vm = hearthViewModel { SessionViewModel(it.auth) }
    val state by vm.state.collectAsStateWithLifecycle()
    val online by vm.online.collectAsStateWithLifecycle()
    val user by vm.user.collectAsStateWithLifecycle()
    HearthTheme(user?.theme) {
    LastCrash()
    when (val s = state) {
        SessionState.SignedOut -> AuthScreen()
        is SessionState.NeedsHousehold -> HouseholdSetupScreen(s.uid, s.displayName)
        is SessionState.Ready -> CompositionLocalProvider(LocalSession provides s.session) {
            MainScaffold(s.session, online, showPets = user?.hidePets != true)
        }
    }
    }
}

/** After the app closed by itself: says so, and lets the details be copied to send on. */
@Composable
private fun LastCrash() {
    val context = LocalContext.current
    var report by remember { mutableStateOf(CrashLog.last(context)) }
    val r = report ?: return
    val clipboard = LocalClipboardManager.current
    fun done() { CrashLog.clear(context); report = null }
    AlertDialog(
        onDismissRequest = { done() },
        title = { Text("Hearth closed unexpectedly") },
        text = {
            Column {
                Text("Copy the details and send them on, so it can be fixed.")
                Text(
                    r, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace,
                    modifier = Modifier.padding(top = 8.dp).heightIn(max = 320.dp).verticalScroll(rememberScrollState()),
                )
            }
        },
        confirmButton = { TextButton(onClick = { clipboard.setText(AnnotatedString(r)); done() }) { Text("Copy details") } },
        dismissButton = { TextButton(onClick = { done() }) { Text("Close") } },
    )
}

private enum class Tab(val route: String, val label: String, val icon: ImageVector) {
    Lists("lists", "Lists", Icons.AutoMirrored.Outlined.ListAlt),
    Recipes("recipes", "Recipes", Icons.AutoMirrored.Outlined.MenuBook),
    Plan("plan", "Meal plan", Icons.Outlined.Restaurant),
    Calendar("calendar", "Calendar", Icons.Outlined.CalendarMonth),
    // Home: Home Assistant's devices, and notes, the cats and the household.
    Home("home", "Home", Icons.Outlined.Home),
}

/** Screens opened from the Home tab that still show the tab bar. */
private val UNDER_HOME = setOf("notes", "cats")

@Composable
private fun MainScaffold(session: Session, online: Boolean, showPets: Boolean) {
    val container = (androidx.compose.ui.platform.LocalContext.current.applicationContext as HearthApp).container
    val game by remember { container.game.game() }.collectAsStateWithLifecycle(null)
    val waiting by remember(session.householdId) { container.friends.waiting(session.householdId) }.collectAsStateWithLifecycle(emptyList())
    val toys = game?.toys?.filter { it.unlocked }?.map { it.id }?.toSet().orEmpty()
    // A fresh navigation graph per household, so leaving one never shows another's screens.
    val nav = androidx.compose.runtime.key(session.householdId) { rememberNavController() }
    val backStack by nav.currentBackStackEntryAsState()
    val destination = backStack?.destination
    val onTabRoot = Tab.entries.any { tab -> destination?.route == tab.route } || destination?.route in UNDER_HOME

    Scaffold(
        bottomBar = {
            if (onTabRoot) {
                NavigationBar {
                    Tab.entries.forEach { tab ->
                        NavigationBarItem(
                            selected = destination?.hierarchy?.any { it.route == tab.route } == true ||
                                (tab == Tab.Home && destination?.route in UNDER_HOME),
                            onClick = {
                                // From Notes or the cats, Home goes back to Home itself.
                                if (tab == Tab.Home && destination?.route in UNDER_HOME) nav.popBackStack(Tab.Home.route, inclusive = false)
                                else nav.switchTab(tab.route)
                            },
                            icon = {
                                // Recipes another household sent, waiting to be looked at.
                                if (tab == Tab.Recipes && waiting.isNotEmpty()) {
                                    BadgedBox(badge = { Badge { Text("${waiting.size}") } }) { Icon(tab.icon, null) }
                                } else {
                                    Icon(tab.icon, null)
                                }
                            },
                            label = { Text(tab.label) },
                        )
                    }
                }
            }
        },
    ) { padding ->
      Column(Modifier.padding(bottom = padding.calculateBottomPadding())) {
        if (!online) OfflineBanner()
        UpdateBanner()
        Box(Modifier.weight(1f)) {
        // A screen asked for from the home-screen widget.
        val container = (androidx.compose.ui.platform.LocalContext.current.applicationContext as app.hearth.HearthApp).container
        val asked by container.openRoute.collectAsStateWithLifecycle()
        androidx.compose.runtime.LaunchedEffect(asked) {
            asked?.let { route ->
                container.openRoute.value = null
                nav.navigate(route) { launchSingleTop = true }
            }
        }
        NavHost(nav, startDestination = Tab.Lists.route, modifier = Modifier.fillMaxSize()) {
            composable(Tab.Lists.route) {
                ListsScreen(onOpenList = { nav.navigate("list/$it") }, onOpenPantry = { nav.navigate("pantry") }, onOpenSpending = { nav.navigate("spending") })
            }
            composable(
                "list/{id}?voice={voice}",
                arguments = listOf(navArgument("voice") { type = NavType.BoolType; defaultValue = false }),
            ) { entry ->
                ListDetailScreen(
                    entry.arguments?.getString("id").orEmpty(), onBack = { nav.popBackStack() },
                    startVoice = entry.arguments?.getBoolean("voice") == true,
                )
            }
            composable(Tab.Recipes.route) {
                RecipesScreen(
                    onOpen = { nav.navigate("recipe/$it") },
                    onWrite = { nav.navigate("recipe-edit") },
                    onScan = { nav.navigate("scan") },
                    onImported = { nav.navigate("recipe-edit?scan=true") },
                    onDrafts = { nav.navigate("drafts") },
                )
            }
            composable("drafts") {
                DraftsScreen(onBack = { nav.popBackStack() }, onCheck = { nav.navigate("draft/$it") })
            }
            composable("draft/{id}") { entry ->
                RecipeEditorScreen(
                    recipeId = null,
                    fromScan = false,
                    draftId = entry.arguments?.getString("id"),
                    onClose = { nav.popBackStack() },
                    onSaved = {},
                    // On to the next one; back leads to the list, not through those already checked.
                    onChecked = { next -> if (next == null) nav.popBackStack() else nav.navigate("draft/$next") { popUpTo("drafts") } },
                )
            }
            composable("recipe/{id}") { entry ->
                val id = entry.arguments?.getString("id").orEmpty()
                RecipeDetailScreen(id, onBack = { nav.popBackStack() }, onEdit = { nav.navigate("recipe-edit?id=$id") })
            }
            composable(
                "recipe-edit?id={id}&scan={scan}",
                arguments = listOf(
                    navArgument("id") { type = NavType.StringType; nullable = true; defaultValue = null },
                    navArgument("scan") { type = NavType.BoolType; defaultValue = false },
                ),
            ) { entry ->
                val id = entry.arguments?.getString("id")
                RecipeEditorScreen(
                    recipeId = id,
                    fromScan = entry.arguments?.getBoolean("scan") ?: false,
                    onClose = { nav.popBackStack() },
                    onSaved = { savedId ->
                        if (id != null) {
                            nav.popBackStack()
                        } else {
                            nav.navigate("recipe/$savedId") { popUpTo(Tab.Recipes.route) }
                        }
                    },
                )
            }
            composable("scan") {
                ScanRecipeScreen(
                    onBack = { nav.popBackStack() },
                    onRecognised = { nav.navigate("recipe-edit?scan=true") { popUpTo(Tab.Recipes.route) } },
                )
            }
            composable(Tab.Plan.route) { PlanScreen(onOpenRecipe = { nav.navigate("recipe/$it") }) }
            // Ran out is one tap from Lists (the sticky note, or the button at the top).
            composable("pantry") { PantryScreen(onBack = { nav.popBackStack() }) }
            composable(
                "spending?camera={camera}",
                arguments = listOf(navArgument("camera") { type = NavType.BoolType; defaultValue = false }),
            ) { entry ->
                app.hearth.ui.spending.SpendingScreen(onBack = { nav.popBackStack() }, startCamera = entry.arguments?.getBoolean("camera") == true)
            }
            composable(Tab.Calendar.route) { app.hearth.ui.calendar.CalendarScreen(onOpenPlan = { nav.switchTab(Tab.Plan.route) }) }
            composable(Tab.Home.route) {
                app.hearth.ui.home.HomeScreen(
                    onNotes = { nav.navigate("notes") }, onCats = { nav.navigate("cats") }, onHousehold = { nav.navigate("household") },
                )
            }
            composable("notes") {
                NotesScreen(onOpen = { id -> nav.navigate(if (id == null) "note" else "note?id=$id") })
            }
            composable(
                "note?id={id}",
                arguments = listOf(navArgument("id") { type = NavType.StringType; nullable = true; defaultValue = null }),
            ) { entry ->
                NoteEditorScreen(entry.arguments?.getString("id"), onBack = { nav.popBackStack() })
            }
            composable("cats") { CatsScreen(onOpenHousehold = { nav.navigate("household") }) }
            composable("household") { HouseholdScreen(onBack = { nav.popBackStack() }) }
        }
        // Wherever the photo was taken: how reading it went.
        app.hearth.ui.spending.ReceiptDialogs()
        if (showPets && onTabRoot) {
            Pets(
                onPet = { cat -> container.runDetached { container.game.pet(cat) } },
                toys = toys,
                wardrobe = game?.wardrobe,
                modifier = Modifier.padding(bottom = 2.dp),
            )
        }
        }
      }
    }
}

/** A newer app is out: one tap downloads and installs it (Android asks to confirm). */
@Composable
private fun UpdateBanner() {
    val updater = (androidx.compose.ui.platform.LocalContext.current.applicationContext as app.hearth.HearthApp).container.updater
    val state by updater.state.collectAsStateWithLifecycle()
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    androidx.compose.runtime.LaunchedEffect(Unit) { updater.check() }
    val release = when (val s = state) {
        is app.hearth.data.AppUpdater.State.Available -> s.release.takeUnless { updater.putOff(it) }
        is app.hearth.data.AppUpdater.State.Downloading -> s.release
        is app.hearth.data.AppUpdater.State.Failed -> s.release
        else -> null
    } ?: return
    Surface(color = MaterialTheme.colorScheme.secondaryContainer, modifier = Modifier.fillMaxWidth()) {
        androidx.compose.foundation.layout.Row(
            Modifier.padding(start = 16.dp, end = 8.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
        ) {
            Text(
                when (val s = state) {
                    is app.hearth.data.AppUpdater.State.Downloading -> "Downloading Hearth ${release.version}… ${s.percent}%"
                    is app.hearth.data.AppUpdater.State.Failed -> s.why
                    else -> "Hearth ${release.version} is ready to install."
                },
                style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f),
            )
            if (state !is app.hearth.data.AppUpdater.State.Downloading) {
                androidx.compose.material3.TextButton(onClick = updater::later) { Text("Later") }
                androidx.compose.material3.TextButton(onClick = { scope.launch { updater.install(release) } }) {
                    Text(if (state is app.hearth.data.AppUpdater.State.Failed) "Try again" else "Update")
                }
            }
        }
    }
}

/** Shown while the Hearth server can't be reached; lists show what was last loaded. */
@Composable
private fun OfflineBanner() {
    Surface(color = MaterialTheme.colorScheme.errorContainer, modifier = Modifier.fillMaxWidth()) {
        Text(
            "Can't reach your Hearth server. Showing what was last loaded. Shopping changes are kept and sent when it's back; other changes need the connection.",
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.statusBarsPadding().padding(horizontal = 16.dp, vertical = 8.dp),
        )
    }
}

private fun NavHostController.switchTab(route: String) {
    navigate(route) {
        popUpTo(graph.findStartDestination().id) { saveState = true }
        launchSingleTop = true
        restoreState = true
    }
}
