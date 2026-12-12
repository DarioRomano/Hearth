package app.hearth

import android.content.Context
import android.os.Build
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Keeps what went wrong when the app closed by itself, so the next start can
 * show it (and it can be copied and sent on). Stays on the phone: nothing is
 * uploaded anywhere.
 */
object CrashLog {
    private fun file(context: Context) = File(context.filesDir, "last-crash.txt")

    fun install(context: Context) {
        val app = context.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, e ->
            runCatching { file(app).writeText(describe(app, thread, e)) }
            previous?.uncaughtException(thread, e)
        }
    }

    /** The last crash, if the app closed by itself since it was last shown. */
    fun last(context: Context): String? = file(context).takeIf { it.exists() }?.let { runCatching { it.readText() }.getOrNull() }

    fun clear(context: Context) { file(context).delete() }

    internal fun describe(context: Context, thread: Thread, e: Throwable): String {
        val version = runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull()
        val trace = StringWriter().also { e.printStackTrace(PrintWriter(it)) }.toString()
        return buildString {
            append("Hearth ").append(version ?: "?")
            append(" on Android ").append(Build.VERSION.RELEASE).append(" (API ").append(Build.VERSION.SDK_INT).append("), ")
            append(Build.MANUFACTURER).append(' ').append(Build.MODEL).append('\n')
            append(SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.ROOT).format(Date())).append(", thread ").append(thread.name).append("\n\n")
            append(trace.take(12_000))
        }
    }
}
