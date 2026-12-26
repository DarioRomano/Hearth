package app.hearth.data

import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.Network
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import app.hearth.HearthApp
import app.hearth.R
import app.hearth.data.remote.ApiException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import java.util.concurrent.TimeUnit

/** Starts and stops what brings news to the phone, to match [News.mode] and who is signed in. */
object NewsDelivery {
    private const val WORK = "news"

    fun apply(context: Context, news: News) {
        try {
            val work = WorkManager.getInstance(context)
            if (news.wanted) {
                // Also while the connection is open: it brings the connection back when Android closed it.
                val request = PeriodicWorkRequestBuilder<NewsWorker>(15, TimeUnit.MINUTES)
                    .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()).build()
                work.enqueueUniquePeriodicWork(WORK, ExistingPeriodicWorkPolicy.KEEP, request)
            } else {
                work.cancelUniqueWork(WORK)
            }
        } catch (e: IllegalStateException) {
            Log.w("Hearth", "Can't schedule news", e)
        }
        // It stops by itself.
        if (news.listens) NewsService.start(context)
    }
}

/** The regular look for news, about every quarter of an hour. */
class NewsWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val news = (applicationContext as HearthApp).container.news
        if (!news.wanted) return Result.success()
        if (news.mode.value == NewsMode.RightAway) {
            if (!NewsService.running) NewsService.start(applicationContext)
            // The open connection brings the news, unless it has gone quiet.
            if (NewsService.running && System.currentTimeMillis() - news.lastAnswer < 10 * 60_000L) return Result.success()
        }
        try {
            news.fetch()
        } catch (e: ApiException) {
            Log.i("Hearth", "No news: ${e.message}") // the next round tries again
        }
        return Result.success()
    }
}

/**
 * Keeps a request to the NAS open, which it answers the moment there's news.
 * Android only allows that with a notification of its own.
 */
class NewsService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    /** The network in use, null without one. Another one means the open request is dead: ask again. */
    private val network = MutableStateFlow<Network?>(null)
    private var listening = false
    private var lastStart = 0

    private val watcher = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(n: Network) { network.value = n }
        override fun onLost(n: Network) { network.compareAndSet(n, null) }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        lastStart = startId
        News.makeChannels(this)
        val note = NotificationCompat.Builder(this, News.LISTENING)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("Listening for household news")
            .setContentIntent(News.opens(this, "lists", 0))
            .setOngoing(true).setSilent(true).setShowWhen(false)
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .build()
        try {
            ServiceCompat.startForeground(
                this, News.LISTENING_ID, note,
                if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0,
            )
        } catch (e: IllegalStateException) {
            // Android restarted it at a moment it doesn't allow this; the regular look brings it back.
            Log.w("Hearth", "Can't listen now", e)
            stopSelf()
            return START_NOT_STICKY
        }
        val news = (application as HearthApp).container.news
        if (!news.listens) {
            stopSelf(startId)
            return START_NOT_STICKY
        }
        if (!listening) {
            listening = true
            running = true
            getSystemService(ConnectivityManager::class.java).registerDefaultNetworkCallback(watcher)
            scope.launch { network.collectLatest { if (it != null) listen(news) } }
            // Turned off or signed out. With the number of the last start: if it was
            // turned on again just now, that start goes on instead.
            scope.launch(Dispatchers.Main) { news.listening.collect { if (!it) stopSelf(lastStart) } }
        }
        return START_STICKY
    }

    private suspend fun listen(news: News) {
        var pause = FIRST_PAUSE
        while (true) {
            val asked = System.currentTimeMillis()
            try {
                news.fetch(WAIT_SECONDS)
                pause = FIRST_PAUSE
                // The server answers at once the first time and when there's news. Anything
                // else that quick (a server that doesn't wait) mustn't become a busy loop.
                if (System.currentTimeMillis() - asked < 1_000) delay(1_000)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.i("Hearth", "Listening again in ${pause / 1000} s: ${e.message}")
                delay(pause)
                // An older server won't learn this by asking again soon.
                pause = if ((e as? ApiException)?.status == 404) LONGEST_PAUSE else minOf(pause * 2, LONGEST_PAUSE)
            }
        }
    }

    override fun onDestroy() {
        if (listening) runCatching { getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(watcher) }
        running = false
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val WAIT_SECONDS = 240
        private const val FIRST_PAUSE = 5_000L
        private const val LONGEST_PAUSE = 10 * 60_000L

        @Volatile var running = false
            private set

        /** Starting it when it runs already changes nothing. */
        fun start(context: Context) {
            try {
                context.startForegroundService(Intent(context, NewsService::class.java))
            } catch (e: IllegalStateException) {
                // Not allowed from the background just now; the regular look still brings news.
                Log.i("Hearth", "Can't start listening from here: ${e.message}")
            }
        }
    }
}

/** After the phone restarts or the app was updated, listening goes on. Starting the app does the rest (HearthApp). */
class NewsRestart : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED && intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        NewsDelivery.apply(context.applicationContext, (context.applicationContext as HearthApp).container.news)
    }
}
