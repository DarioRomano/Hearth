package app.hearth.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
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
        val release = withContext(Dispatchers.IO) {
            runCatching {
                http.newCall(Request.Builder().url(manifestUrl).build()).execute().use { r ->
                    if (!r.isSuccessful) null else json.decodeFromString(Release.serializer(), r.body.string())
                }
            }.getOrNull()
        } ?: return
        prefs.edit().putLong("checked", now).putString("release", json.encodeToString(Release.serializer(), release)).apply()
        _state.value = if (release.versionCode > installed && trusted(release.apk)) State.Available(release) else State.Idle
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
        val file = File(context.cacheDir, "updates/hearth-${release.version.filter { it.isLetterOrDigit() || it == '.' }}.apk")
        try {
            // Downloaded already (e.g. before Android asked to allow installing): not again.
            withContext(Dispatchers.IO) { if (!matches(file, release)) download(release, file) }
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            file.delete()
            _state.value = State.Failed(release, e.message ?: "The download broke off.")
            return
        }
        _state.value = State.Available(release)
        if (Build.VERSION.SDK_INT >= 26 && !context.packageManager.canRequestPackageInstalls()) {
            // Android asks once whether Hearth may install its updates.
            context.startActivity(
                Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
            return
        }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        context.startActivity(
            Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }

    private fun matches(file: File, release: Release): Boolean {
        if (!file.exists() || release.apkSha256.isBlank()) return false
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(64 * 1024)
            while (true) { val n = input.read(buf); if (n < 0) break; digest.update(buf, 0, n) }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }.equals(release.apkSha256, ignoreCase = true)
    }

    private fun download(release: Release, file: File) {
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
                        if (percent != shown) { shown = percent; _state.value = State.Downloading(release, percent) }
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
