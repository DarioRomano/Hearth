package app.hearth.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ListAlt
import androidx.compose.material.icons.automirrored.outlined.StickyNote2
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.automirrored.outlined.MenuBook
import androidx.compose.material.icons.outlined.ProductionQuantityLimits
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
import app.hearth.ui.recipes.RecipeDetailScreen
import app.hearth.ui.recipes.RecipeEditorScreen
import app.hearth.ui.recipes.RecipesScreen
import app.hearth.ui.recipes.ScanRecipeScreen

@Composable
fun HearthRoot(app: HearthApp) {
    if (app.container == null) {
        FirebaseSetupScreen()
        return
    }
    val vm = hearthViewModel { SessionViewModel(it.auth) }
    val state by vm.state.collectAsStateWithLifecycle()
    when (val s = state) {
        SessionState.Loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        SessionState.SignedOut -> AuthScreen()
        is SessionState.NeedsHousehold -> HouseholdSetupScreen(s.uid, s.displayName)
        is SessionState.Ready -> CompositionLocalProvider(LocalSession provides s.session) {
            MainScaffold(s.session)
        }
    }
}

private enum class Tab(val route: String, val label: String, val icon: ImageVector) {
    Lists("lists", "Lists", Icons.AutoMirrored.Outlined.ListAlt),
    Recipes("recipes", "Recipes", Icons.AutoMirrored.Outlined.MenuBook),
    RanOut("pantry", "Ran out", Icons.Outlined.ProductionQuantityLimits),
    Notes("notes", "Notes", Icons.AutoMirrored.Outlined.StickyNote2),
    Household("household", "Household", Icons.Outlined.Home),
}

@Composable
private fun MainScaffold(session: Session) {
    // A fresh navigation graph per household, so leaving one never shows another's screens.
    val nav = androidx.compose.runtime.key(session.householdId) { rememberNavController() }
    val backStack by nav.currentBackStackEntryAsState()
    val destination = backStack?.destination
    val onTabRoot = Tab.entries.any { tab -> destination?.route == tab.route }

    Scaffold(
        bottomBar = {
            if (onTabRoot) {
                NavigationBar {
                    Tab.entries.forEach { tab ->
                        NavigationBarItem(
                            selected = destination?.hierarchy?.any { it.route == tab.route } == true,
                            onClick = { nav.switchTab(tab.route) },
                            icon = { Icon(tab.icon, null) },
                            label = { Text(tab.label) },
                        )
                    }
                }
            }
        },
    ) { padding ->
        NavHost(nav, startDestination = Tab.Lists.route, modifier = Modifier.padding(bottom = padding.calculateBottomPadding())) {
            composable(Tab.Lists.route) {
                ListsScreen(onOpenList = { nav.navigate("list/$it") }, onOpenPantry = { nav.switchTab(Tab.RanOut.route) })
            }
            composable("list/{id}") { entry ->
                ListDetailScreen(entry.arguments?.getString("id").orEmpty(), onBack = { nav.popBackStack() })
            }
            composable(Tab.Recipes.route) {
                RecipesScreen(
                    onOpen = { nav.navigate("recipe/$it") },
                    onWrite = { nav.navigate("recipe-edit") },
                    onScan = { nav.navigate("scan") },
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
            composable(Tab.RanOut.route) { PantryScreen() }
            composable(Tab.Notes.route) {
                NotesScreen(onOpen = { id -> nav.navigate(if (id == null) "note" else "note?id=$id") })
            }
            composable(
                "note?id={id}",
                arguments = listOf(navArgument("id") { type = NavType.StringType; nullable = true; defaultValue = null }),
            ) { entry ->
                NoteEditorScreen(entry.arguments?.getString("id"), onBack = { nav.popBackStack() })
            }
            composable(Tab.Household.route) { HouseholdScreen() }
        }
    }
}

private fun NavHostController.switchTab(route: String) {
    navigate(route) {
        popUpTo(graph.findStartDestination().id) { saveState = true }
        launchSingleTop = true
        restoreState = true
    }
}

@Composable
private fun FirebaseSetupScreen() {
    Column(
        Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
    ) {
        Text("Almost there", style = MaterialTheme.typography.headlineMedium)
        Text(
            "This build has no Firebase configuration, so households can't sync yet. " +
                "Add app/google-services.json from your Firebase project and rebuild. See README.md for the steps.",
            style = MaterialTheme.typography.bodyLarge,
        )
    }
}
