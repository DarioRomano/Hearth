package app.hearth

import android.app.Application
import android.util.Log
import app.hearth.data.AuthRepository
import app.hearth.data.GameRepository
import app.hearth.data.HouseholdRepository
import app.hearth.data.NotesRepository
import app.hearth.data.PantryRepository
import app.hearth.data.PlanRepository
import app.hearth.data.RecipeRepository
import app.hearth.data.SessionPrefs
import app.hearth.data.ShoppingRepository
import app.hearth.data.BrowserQuickConnect
import app.hearth.data.WebViewCookies
import app.hearth.data.remote.PocketBase
import app.hearth.data.remote.QuickConnect
import okhttp3.OkHttpClient
import app.hearth.recognition.RecipeScanner
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

class HearthApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        CrashLog.install(this)
        container = AppContainer(this)
    }
}

/** Manual dependency injection: one instance of each repository for the app. */
class AppContainer(app: Application) {
    val pb = PocketBase(
        SessionPrefs(app),
        http = OkHttpClient.Builder().cookieJar(WebViewCookies()).build(),
        log = { msg, e -> Log.w("Hearth", msg, e) },
        quickConnect = { http -> QuickConnect(http, viaBrowser = BrowserQuickConnect(app)::resolve) },
    )
    val auth = AuthRepository(pb)
    val households = HouseholdRepository(pb)
    val shopping = ShoppingRepository(pb)
    val notes = NotesRepository(pb)
    val recipes = RecipeRepository(pb)
    val pantry = PantryRepository(pb)
    val game = GameRepository(pb)
    val plan = PlanRepository(pb)
    val scanner = RecipeScanner(app, pb, auth)

    /**
     * Outlives screens: deletes started as a screen closes must not be
     * cancelled with that screen's ViewModel.
     */
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    fun runDetached(block: suspend () -> Unit) {
        appScope.launch {
            try { block() } catch (e: Exception) { Log.w("Hearth", "Background operation failed", e) }
        }
    }

    /** A recognised recipe waiting for review in the editor. */
    val scanDraft = MutableStateFlow<RecipeScanner.Result?>(null)
}
