package app.hearth

import android.app.Application
import app.hearth.data.AuthRepository
import app.hearth.data.HouseholdRepository
import app.hearth.data.NotesRepository
import app.hearth.data.PantryRepository
import app.hearth.data.RecipeRepository
import app.hearth.data.SettingsStore
import app.hearth.data.ShoppingRepository
import app.hearth.recognition.RecipeScanner
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.launch

class HearthApp : Application() {
    /** Null when the build has no google-services.json; the UI then shows setup steps. */
    var container: AppContainer? = null
        private set

    override fun onCreate() {
        super.onCreate()
        if (BuildConfig.HAS_FIREBASE_CONFIG && FirebaseApp.initializeApp(this) != null) {
            container = AppContainer(this)
        }
    }
}

/** Manual dependency injection: one instance of each repository for the app. */
class AppContainer(app: Application) {
    private val db = FirebaseFirestore.getInstance()
    val auth = AuthRepository(FirebaseAuth.getInstance(), db)
    val households = HouseholdRepository(db)
    val shopping = ShoppingRepository(db)
    val notes = NotesRepository(db)
    val recipes = RecipeRepository(db)
    val pantry = PantryRepository(db)
    val settings = SettingsStore(app)
    val scanner = RecipeScanner(app, settings)

    /**
     * Outlives screens: deletes started as a screen closes must not be
     * cancelled with that screen's ViewModel.
     */
    val appScope = kotlinx.coroutines.CoroutineScope(
        kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Main.immediate,
    )

    fun runDetached(block: suspend () -> Unit) {
        appScope.launch {
            try { block() } catch (e: Exception) { android.util.Log.w("Hearth", "Background operation failed", e) }
        }
    }

    /** A recognised recipe waiting for review in the editor. */
    val scanDraft = kotlinx.coroutines.flow.MutableStateFlow<RecipeScanner.Result?>(null)
}
