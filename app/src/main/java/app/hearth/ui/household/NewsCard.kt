package app.hearth.ui.household

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.hearth.HearthApp
import app.hearth.data.NewsMode
import app.hearth.ui.common.sticker

/** Notifications on this phone: whether, and right away or now and then. */
@Composable
internal fun NewsCard() {
    val context = LocalContext.current
    val container = (context.applicationContext as HearthApp).container
    val news = container.news
    val mode by news.mode.collectAsStateWithLifecycle()
    val problem by news.problem.collectAsStateWithLifecycle()
    var allowed by remember { mutableStateOf(news.allowed) }
    var unrestricted by remember { mutableStateOf(news.unrestricted) }
    // Looked at again on coming back from Android's settings.
    LifecycleResumeEffect(Unit) {
        allowed = news.allowed
        unrestricted = news.unrestricted
        onPauseOrDispose { }
    }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed = news.allowed }

    fun turn(to: NewsMode) {
        val was = mode
        news.setMode(to)
        if (to == NewsMode.Off) {
            container.runDetached { news.tellOff() }
        } else if (was == NewsMode.Off) {
            if (Build.VERSION.SDK_INT >= 33 && !allowed) ask.launch(Manifest.permission.POST_NOTIFICATIONS)
            // Says hello to the NAS now, so the others' phones count on this one, and a NAS that's too old says so.
            container.runDetached { news.fetch() }
        }
    }

    Box(Modifier.fillMaxWidth().sticker(MaterialTheme.colorScheme.surfaceContainerLowest, offset = 3.dp).testTag("news")) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f).padding(end = 12.dp)) {
                    Text("Notifications", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "When someone's at the shop or something ran out, tonight's dinner, and calendar reminders. " +
                            "Straight from your NAS, for your household only.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                Switch(checked = mode != NewsMode.Off, onCheckedChange = { turn(if (it) NewsMode.RightAway else NewsMode.Off) })
            }
            if (mode == NewsMode.Off) return@Column
            Choice(
                "Right away", "Stays connected to the NAS. Uses a little battery.",
                mode == NewsMode.RightAway,
            ) { turn(NewsMode.RightAway) }
            Choice(
                "Now and then", "Looks about every 15 minutes, less often while the phone sleeps. Easiest on the battery.",
                mode == NewsMode.NowAndThen,
            ) { turn(NewsMode.NowAndThen) }
            problem?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error) }
            if (!allowed) {
                Text("Android is blocking Hearth's notifications.", style = MaterialTheme.typography.bodyMedium)
                OutlinedButton(onClick = { openNotificationSettings(context) }) { Text("Allow notifications") }
            } else {
                if (mode == NewsMode.RightAway && !unrestricted) {
                    Text(
                        "To save battery, Android cuts the connection while the phone sleeps. Allow Hearth to stay connected to hear at once.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    OutlinedButton(onClick = { askToStayConnected(context) }) { Text("Stay connected") }
                }
                TextButton(onClick = { openNotificationSettings(context) }) { Text("Choose which ones") }
            }
        }
    }
}

@Composable
private fun Choice(name: String, about: String, selected: Boolean, onClick: () -> Unit) = Row(
    Modifier.fillMaxWidth().selectable(selected = selected, onClick = onClick, role = Role.RadioButton).padding(vertical = 4.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    RadioButton(selected = selected, onClick = null)
    Column(Modifier.padding(start = 8.dp)) {
        Text(name, style = MaterialTheme.typography.bodyLarge)
        Text(about, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

private fun openNotificationSettings(context: Context) = open(
    context, Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName),
)

@SuppressLint("BatteryLife") // the person chose "right away", which needs it; Hearth isn't on Play
private fun askToStayConnected(context: Context) = open(
    context, Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${context.packageName}")),
)

/** Some phones lack one of these pages; the app's own settings page is always there. */
private fun open(context: Context, page: Intent) {
    runCatching { context.startActivity(page) }.recoverCatching {
        context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}")))
    }
}
