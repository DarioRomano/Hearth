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
        askForLocalNetwork()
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
        localNetwork.launch(LOCAL_NETWORK)
    }

    companion object {
        const val LOCAL_NETWORK = "android.permission.ACCESS_LOCAL_NETWORK"
    }
}
