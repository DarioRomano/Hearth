package app.hearth.data

import android.app.Activity
import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import app.hearth.HearthApp
import java.util.concurrent.TimeUnit

/**
 * Updates the app by itself at home: now and then, on Wi-Fi, when the NAS
 * answers on the home network and nobody is using Hearth.
 */
class HomeUpdateWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val c = (applicationContext as HearthApp).container
        if (c.updater.auto.value && c.updater.allowed && !InUse.now() && c.pb.atHome()) c.updater.installQuietly(InUse::now)
        return Result.success() // whatever happened, the next round tries again
    }

    companion object {
        fun schedule(context: Context) {
            // Before Android 12 every update needs a tap: the banner does that.
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
            val work = PeriodicWorkRequestBuilder<HomeUpdateWorker>(2, TimeUnit.HOURS)
                .setConstraints(
                    Constraints.Builder().setRequiredNetworkType(NetworkType.UNMETERED).setRequiresBatteryNotLow(true).build(),
                ).build()
            // KEEP: Android may have started the app just to run this; replacing the work would stop it.
            try {
                WorkManager.getInstance(context).enqueueUniquePeriodicWork("update-at-home", ExistingPeriodicWorkPolicy.KEEP, work)
            } catch (e: IllegalStateException) {
                Log.w("Hearth", "Can't schedule updates", e)
            }
        }
    }
}

/**
 * Whether someone is using Hearth. An update closes the app, and with it a
 * cooking timer still running after leaving the screen, so it counts as in use
 * for a few hours more. When Android has closed the app since, nothing is lost.
 */
object InUse {
    private const val AFTER_MS = 3 * 3600_000L
    @Volatile private var showing = 0
    @Volatile private var lastSeen: Long? = null

    fun now(): Boolean = showing > 0 || lastSeen?.let { SystemClock.elapsedRealtime() - it < AFTER_MS } == true

    fun watch(app: Application) = app.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
        override fun onActivityStarted(activity: Activity) { showing++ }
        override fun onActivityStopped(activity: Activity) { showing--; lastSeen = SystemClock.elapsedRealtime() }
        override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {}
        override fun onActivityResumed(activity: Activity) {}
        override fun onActivityPaused(activity: Activity) {}
        override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}
        override fun onActivityDestroyed(activity: Activity) {}
    })
}

/** How an update in the background went. After one that worked, the new app runs this. */
class UpdateResultReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        if (status == PackageInstaller.STATUS_SUCCESS) return
        Log.w("Hearth", "Update not installed: $status ${intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)}")
        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            // Android wants a tap after all. Don't ask out of nowhere: the banner will, when Hearth is opened.
            val session = intent.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, -1)
            runCatching { context.packageManager.packageInstaller.abandonSession(session) }
        }
        // Too little space can sort itself out; anything else would only fail again.
        if (status != PackageInstaller.STATUS_FAILURE_STORAGE) {
            (context.applicationContext as HearthApp).container.updater.notQuietly(intent.getLongExtra(VERSION, 0))
        }
    }

    companion object {
        const val VERSION = "app.hearth.VERSION"
    }
}
