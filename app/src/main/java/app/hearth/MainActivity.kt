package app.hearth

import androidx.activity.result.contract.ActivityResultContracts
import android.os.Build
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import app.hearth.ui.HearthRoot
import app.hearth.ui.theme.HearthTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContent {
            HearthTheme { HearthRoot(application as HearthApp) }
        }
        // Only on a fresh start: Android recreates the screen on turning the phone
        // or switching dark mode, and the question mustn't pop up each time.
        if (savedInstanceState == null) askForLocalNetwork()
        opened(intent)
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        opened(intent)
    }

    /**
     * Opened from outside: the widget (a list, or Ran out), a notification
     * (those, the plan or the calendar), a launcher shortcut
     * (the last list, or adding to it by voice), or text shared from another app.
     */
    private fun opened(intent: android.content.Intent?) {
        intent ?: return
        val c = (application as HearthApp).container
        val last = app.hearth.widget.ShoppingWidget.shownList(this)
        if (intent.action == android.content.Intent.ACTION_SEND && intent.type?.startsWith("text/") == true) {
            intent.getStringExtra(android.content.Intent.EXTRA_TEXT)?.takeIf { it.isNotBlank() }?.let { text ->
                c.sharedText.value = text.take(4000)
                c.openRoute.value = last?.let { "list/$it" } ?: "lists"
            }
            intent.action = null
            return
        }
        val route = when (val asked = intent.getStringExtra(OPEN) ?: return) {
            "last" -> last?.let { "list/$it" } ?: "lists"
            "voice" -> last?.let { "list/$it?voice=true" } ?: "lists"
            // Straight to the camera.
            "receipt" -> "spending?camera=true"
            else -> asked
        }
        if (route in setOf("pantry", "lists", "plan", "calendar", "recipes", "household", "spending?camera=true") || Regex("^list/[a-z0-9]{1,30}(\\?voice=true)?$").matches(route)) {
            c.openRoute.value = route
        }
        intent.removeExtra(OPEN)
    }

    /**
     * Android 17 blocks apps from devices on the home network (the NAS, the
     * TV) unless they may: ask once. Without it, Hearth still works through
     * QuickConnect's relay or a public address.
     */
    private val localNetwork = registerForActivityResult(ActivityResultContracts.RequestPermission()) {}

    private fun askForLocalNetwork() {
        if (Build.VERSION.SDK_INT < 37) return
        if (checkSelfPermission(LOCAL_NETWORK) == PackageManager.PERMISSION_GRANTED) return
        // Once is enough: after an answer, the messages say where to allow it.
        val prefs = getSharedPreferences("session", MODE_PRIVATE)
        if (prefs.getBoolean("asked_local_network", false)) return
        prefs.edit().putBoolean("asked_local_network", true).apply()
        localNetwork.launch(LOCAL_NETWORK)
    }

    companion object {
        const val LOCAL_NETWORK = "android.permission.ACCESS_LOCAL_NETWORK"
        /** Extra: the screen to open ("list/<id>", "pantry"). */
        const val OPEN = "app.hearth.OPEN"
    }
}
