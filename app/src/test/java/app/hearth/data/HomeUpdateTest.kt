package app.hearth.data

import android.app.Application
import android.content.Intent
import android.content.pm.PackageInstaller
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.security.MessageDigest

/** The app updating itself in the background: only when it may, and only the release's own file. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class HomeUpdateTest {
    private val app: Application = ApplicationProvider.getApplicationContext()
    private val apk = "the new app".toByteArray()
    private val asked = mutableListOf<String>()
    private val link = "https://github.com/DarioRomano/Hearth/releases/download/v99.0.0/hearth-99.0.0.apk"

    private val sessions get() = app.packageManager.packageInstaller.mySessions

    @Before fun allow() = shadowOf(app.packageManager).setCanRequestPackageInstalls(true)

    /** An updater for which GitHub answers with this release and [apk]. */
    private fun updater(code: Long = 990000, sha: String = sha(apk), url: String = link) = AppUpdater(
        app, "https://github.com/manifest",
        OkHttpClient.Builder().addInterceptor { chain ->
            val at = chain.request().url.toString()
            asked += at
            val body = if (at.endsWith("manifest")) {
                """{"version":"99.0.0","apk":"$url","apkSize":${apk.size},"apkSha256":"$sha","versionCode":$code}""".toByteArray()
            } else apk
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK").body(body.toResponseBody()).build()
        }.build(),
    )

    private fun sha(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }

    @Test fun `hands a newer app to Android without asking`() = runBlocking {
        assertTrue(updater().installQuietly { false })
        assertEquals(listOf("https://github.com/manifest", link), asked)
        assertEquals(app.packageName, sessions.single().appPackageName)
    }

    @Test fun `leaves the app alone while someone uses it`() = runBlocking {
        assertFalse(updater().installQuietly { true })
        assertTrue(asked.isEmpty())
        // Opened during the download: kept for next time, not installed.
        var calls = 0
        assertFalse(updater().installQuietly { calls++ > 0 })
        assertTrue(sessions.isEmpty())
        asked.clear()
        assertTrue(updater().installQuietly { false })
        assertEquals("not downloaded twice", listOf("https://github.com/manifest"), asked)
    }

    @Test fun `does nothing when switched off, not allowed, or up to date`() = runBlocking {
        assertFalse(updater(code = 1).installQuietly { false })
        shadowOf(app.packageManager).setCanRequestPackageInstalls(false)
        assertFalse(updater().installQuietly { false })
        allow()
        updater().setAuto(false)
        assertFalse("the switch is remembered", updater().installQuietly { false })
        assertTrue(sessions.isEmpty())
    }

    @Test fun `refuses a file that isn't the release's`() = runBlocking {
        assertFalse(updater(sha = sha("something else".toByteArray())).installQuietly { false })
        assertFalse(updater(sha = "").installQuietly { false })
        assertFalse(updater(url = "https://example.com/hearth.apk").installQuietly { false })
        assertTrue(sessions.isEmpty())
    }

    @Test @Config(sdk = [30]) fun `before Android 12 the banner does it`() = runBlocking {
        assertFalse(updater().installQuietly { false })
        assertTrue(asked.isEmpty())
    }

    @Test fun `when Android wants a tap, that version is left to the banner`() = runBlocking {
        UpdateResultReceiver().onReceive(
            app,
            Intent().putExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_PENDING_USER_ACTION)
                .putExtra(UpdateResultReceiver.VERSION, 990000L),
        )
        assertFalse(updater().installQuietly { false })
        assertTrue("the next version gets its chance", updater(code = 990100).installQuietly { false })
    }
}
