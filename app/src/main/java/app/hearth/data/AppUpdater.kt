package app.hearth.data

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.util.Log
import androidx.annotation.RequiresApi
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/**
 * The app's own updates. Every release on GitHub carries hearth-release.json
 * (the same file the NAS reads for Package Center): when it names a newer app,
 * this downloads it, checks it is exactly the file the release lists, and
 * hands it to Android's installer. Android installs it over this app only
 * when it is signed with the same key, so nothing else can be slipped in.
 *
 * From Android 12 an app may update itself without asking, once it has been
 * allowed to install apps: [installQuietly], which HomeUpdateWorker calls when
 * the phone is at home. Everything else goes through the banner.
 */
class AppUpdater(
    private val context: Context,
    private val manifestUrl: String = MANIFEST_URL,
    private val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).build(),
) {
    @Serializable
    data class Release(
        val version: String = "", val notes: String = "",
        val apk: String = "", val apkSize: Long = 0, val apkSha256: String = "", val versionCode: Long = 0,
    )

    sealed interface State {
        data object Idle : State
        data class Available(val release: Release) : State
        data class Downloading(val release: Release, val percent: Int) : State
        data class Failed(val release: Release, val why: String) : State
    }

    private val json = Json { ignoreUnknownKeys = true }
    private val prefs = context.getSharedPreferences("updates", Context.MODE_PRIVATE)
    private val _state = MutableStateFlow<State>(State.Idle)
    val state: StateFlow<State> = _state.asStateFlow()

    /** One download at a time: the banner's and the background's use the same file. */
    private val working = Mutex()

    private val _auto = MutableStateFlow(prefs.getBoolean("auto", true))
    /** Whether the app may update itself at home (the switch on the Household page). */
    val auto: StateFlow<Boolean> = _auto.asStateFlow()

    fun setAuto(on: Boolean) {
        prefs.edit().putBoolean("auto", on).apply()
        _auto.value = on
    }

    /** Whether Android lets Hearth install updates; it asks the person once. */
    val allowed: Boolean get() = context.packageManager.canRequestPackageInstalls()

    val installedVersion: String
        get() = runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull().orEmpty()

    private val installed: Long
        get() = runCatching {
            val info = context.packageManager.getPackageInfo(context.packageName, 0)
            if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else @Suppress("DEPRECATION") info.versionCode.toLong()
        }.getOrDefault(Long.MAX_VALUE)

    /** Looks for a newer app, at most twice a day unless [force]; quietly does nothing offline. */
    suspend fun check(force: Boolean = false) {
        if (_state.value is State.Downloading) return
        val now = System.currentTimeMillis()
        if (!force && now - prefs.getLong("checked", 0) < 12 * 3600_000L) {
            // Still offer what was found last time.
            prefs.getString("release", null)?.let { saved ->
                runCatching { json.decodeFromString(Release.serializer(), saved) }.getOrNull()
                    ?.takeIf { it.versionCode > installed }?.let { _state.value = State.Available(it) }
            }
            return
        }
        val release = newest() ?: return
        _state.value = if (release.versionCode > installed && trusted(release.apk)) State.Available(release) else State.Idle
    }

    /** The newest release, kept for next time; null when GitHub can't be reached. */
    private suspend fun newest(): Release? = withContext(Dispatchers.IO) {
        runCatching {
            http.newCall(Request.Builder().url(manifestUrl).build()).execute().use { r ->
                if (!r.isSuccessful) null else json.decodeFromString(Release.serializer(), r.body.string())
            }
        }.getOrNull()
    }?.also {
        prefs.edit().putLong("checked", System.currentTimeMillis()).putString("release", json.encodeToString(Release.serializer(), it)).apply()
    }

    /** Not now: hides the offer until the next version. */
    fun later() {
        when (val s = _state.value) {
            is State.Available -> s.release
            is State.Failed -> s.release
            else -> null
        }?.let { prefs.edit().putLong("skipped", it.versionCode).apply() }
        _state.value = State.Idle
    }

    /** Whether the offer was put off for this version. */
    fun putOff(release: Release) = prefs.getLong("skipped", 0) >= release.versionCode

    /**
     * Downloads the new app, checks it, and opens Android's installer (or, the
     * first time, the setting that lets Hearth install updates).
     */
    suspend fun install(release: Release) {
        if (!trusted(release.apk)) return
        _state.value = State.Downloading(release, 0)
        val file = fileFor(release)
        try {
            // Downloaded already (e.g. before Android asked to allow installing): not again.
            withContext(Dispatchers.IO) {
                working.withLock {
                    if (!matches(file, release)) download(release, file) { _state.value = State.Downloading(release, it) }
                }
            }
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            file.delete()
            _state.value = State.Failed(release, e.message ?: "The download broke off.")
            return
        }
        _state.value = State.Available(release)
        if (!allowed) {
            askToAllow()
            return
        }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        context.startActivity(
            Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }

    /** Opens Android's setting that lets Hearth install its updates. */
    fun askToAllow() = context.startActivity(
        Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
    )

    /**
     * Installs a newer app without asking, when Android allows that. Android
     * closes Hearth while it does, so [inUse] is asked again right before.
     * True when an update was handed to Android; UpdateResultReceiver hears how it went.
     */
    suspend fun installQuietly(inUse: () -> Boolean): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || !_auto.value || !allowed || inUse()) return false
        val release = newest() ?: return false
        if (release.versionCode <= installed || !trusted(release.apk) || release.apkSha256.isBlank()) return false
        // Android wanted a tap for this one, or refused it: leave it to the banner.
        if (prefs.getLong("not_quietly", 0) >= release.versionCode) return false
        return withContext(Dispatchers.IO) {
            working.withLock {
                val file = fileFor(release)
                try {
                    if (!matches(file, release)) download(release, file) {}
                    if (inUse()) return@withLock false // the download is kept for next time
                    commit(file, release)
                    true
                } catch (e: java.io.IOException) {
                    Log.w("Hearth", "Update in the background failed", e)
                    false
                }
            }
        }
    }

    /** Leaves this version to the banner: Android won't install it without a tap. */
    internal fun notQuietly(versionCode: Long) = prefs.edit().putLong("not_quietly", versionCode).apply()

    @RequiresApi(Build.VERSION_CODES.S)
    private fun commit(file: File, release: Release) {
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(context.packageName)
            setSize(file.length())
            setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        }
        val id = installer.createSession(params)
        try {
            installer.openSession(id).use { session ->
                session.openWrite("hearth.apk", 0, file.length()).use { out ->
                    file.inputStream().use { it.copyTo(out) }
                    session.fsync(out)
                }
                // Mutable: Android adds how it went.
                val result = PendingIntent.getBroadcast(
                    context, id,
                    Intent(context, UpdateResultReceiver::class.java).putExtra(UpdateResultReceiver.VERSION, release.versionCode),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
                )
                session.commit(result.intentSender)
            }
        } catch (e: Exception) {
            runCatching { installer.abandonSession(id) }
            throw e as? java.io.IOException ?: java.io.IOException("Android didn't take the update.", e)
        }
    }

    private fun fileFor(release: Release) =
        File(context.cacheDir, "updates/hearth-${release.version.filter { it.isLetterOrDigit() || it == '.' }}.apk")

    private fun matches(file: File, release: Release): Boolean {
        if (!file.exists() || release.apkSha256.isBlank()) return false
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(64 * 1024)
            while (true) { val n = input.read(buf); if (n < 0) break; digest.update(buf, 0, n) }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }.equals(release.apkSha256, ignoreCase = true)
    }

    private fun download(release: Release, file: File, progress: (percent: Int) -> Unit) {
        file.parentFile?.listFiles()?.forEach { if (it != file) it.delete() } // older downloads
        file.parentFile?.mkdirs()
        val digest = MessageDigest.getInstance("SHA-256")
        http.newCall(Request.Builder().url(release.apk).build()).execute().use { r ->
            if (!r.isSuccessful) throw java.io.IOException("GitHub answered ${r.code}.")
            val total = release.apkSize.takeIf { it > 0 } ?: r.body.contentLength()
            var done = 0L
            var shown = -1
            r.body.byteStream().use { input ->
                file.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        digest.update(buf, 0, n)
                        done += n
                        val percent = if (total > 0) (100 * done / total).toInt().coerceIn(0, 100) else 0
                        if (percent != shown) { shown = percent; progress(percent) }
                    }
                }
            }
        }
        val sha = digest.digest().joinToString("") { "%02x".format(it) }
        if (release.apkSha256.isNotBlank() && !sha.equals(release.apkSha256, ignoreCase = true)) {
            file.delete()
            throw java.io.IOException("The download doesn't match the release. Try again.")
        }
    }

    companion object {
        const val MANIFEST_URL = "https://github.com/DarioRomano/Hearth/releases/latest/download/hearth-release.json"

        /** Only Hearth's own releases on GitHub, over https. */
        fun trusted(url: String) = url.startsWith("https://github.com/DarioRomano/Hearth/releases/download/")
    }
}
