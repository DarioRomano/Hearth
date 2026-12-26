package app.hearth

import android.app.Application
import android.util.Log
import app.hearth.data.AuthRepository
import app.hearth.data.FriendsRepository
import app.hearth.data.GameRepository
import app.hearth.data.HouseholdRepository
import app.hearth.data.InboxRepository
import app.hearth.data.MemoryRepository
import app.hearth.data.News
import app.hearth.data.NewsDelivery
import app.hearth.data.NotesRepository
import app.hearth.data.PantryRepository
import app.hearth.data.PlanRepository
import app.hearth.data.RecipeRepository
import app.hearth.data.SessionPrefs
import app.hearth.data.ShoppingRepository
import app.hearth.data.BrowserQuickConnect
import app.hearth.data.AppUpdater
import app.hearth.data.BackupRepository
import app.hearth.data.CalendarRepository
import app.hearth.data.HomeUpdateWorker
import app.hearth.data.InUse
import app.hearth.data.HomeRepository
import app.hearth.data.ReceiptWorker
import app.hearth.data.Receipts
import app.hearth.data.ShoppingExtras
import app.hearth.data.SpendingRepository
import app.hearth.data.OfflineShopping
import app.hearth.widget.ShoppingWidget
import app.hearth.data.WebViewCookies
import app.hearth.data.remote.PocketBase
import app.hearth.data.remote.QuickConnect
import okhttp3.OkHttpClient
import app.hearth.recognition.RecipeScanner
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

class HearthApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        CrashLog.install(this)
        container = AppContainer(this)
        InUse.watch(this)
        HomeUpdateWorker.schedule(this)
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
    val friends = FriendsRepository(pb)
    val memory = MemoryRepository(pb)
    val inbox = InboxRepository(pb)
    val pantry = PantryRepository(pb)
    val game = GameRepository(pb)
    val plan = PlanRepository(pb)
    val calendar = CalendarRepository(pb)
    val home = HomeRepository(pb)
    val backups = BackupRepository(pb)
    val extras = ShoppingExtras(pb, app)
    val spending = SpendingRepository(pb)

    /** Text shared into Hearth from another app, waiting for a list to go on. */
    val sharedText = MutableStateFlow<String?>(null)

    /** Lists kept on the phone, and changes waiting for a connection (shopping without signal). */
    val offline = OfflineShopping(
        java.io.File(app.filesDir, "shopping"),
        object : OfflineShopping.Sender {
            override suspend fun setChecked(listId: String, itemId: String, checked: Boolean, name: String) {
                shopping.setChecked("", listId, itemId, checked)
                // Buying something that had run out puts it back in stock.
                if (checked) pantry.markBoughtByName("", name)
            }
            override suspend fun add(listId: String, name: String, quantity: String) = shopping.addItem("", listId, "", name, quantity)
            override suspend fun delete(listId: String, itemId: String) = shopping.deleteItem("", listId, itemId)
        },
        scope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
        changed = { listId -> ShoppingWidget.listChanged(app, listId) },
        log = { msg, e -> Log.w("Hearth", msg, e) },
    )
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

    /** Receipt photos, kept on the phone until Hearth has read them. */
    val receipts = Receipts(
        java.io.File(app.filesDir, "receipts"), appScope,
        read = { jpeg, listId -> extras.readReceipt(jpeg, listId) },
        later = { ReceiptWorker.schedule(app) },
    )

    /** The household's news as notifications, straight from the NAS. */
    val news = News(app, pb)

    init {
        // Photos taken without a connection go as soon as Hearth answers again.
        runDetached { pb.online.collect { if (it && pb.user.value != null) receipts.sendWaiting() } }
        // Notifications follow the switch and who is signed in.
        CoroutineScope(SupervisorJob() + Dispatchers.Main).launch {
            combine(news.mode, pb.user) { _, _ -> }.collect { NewsDelivery.apply(app, news) }
        }
        // Signing out forgets the shopping kept on the phone and what the widget shows.
        CoroutineScope(SupervisorJob() + Dispatchers.Main).launch {
            var signedIn = pb.user.value != null
            pb.user.collect { u ->
                if (signedIn && u == null) {
                    offline.clear()
                    receipts.clear()
                    ShoppingWidget.forget(app)
                    news.forget()
                }
                signedIn = u != null
            }
        }
    }

    /** The app's own updates, from Hearth's releases on GitHub. */
    val updater = AppUpdater(app)

    /** A screen to open, asked for from outside the app (the widget): "list/<id>", "pantry". */
    val openRoute = MutableStateFlow<String?>(null)

    /** A recognised recipe waiting for review in the editor. */
    val scanDraft = MutableStateFlow<RecipeScanner.Result?>(null)
}
