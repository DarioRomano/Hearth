package app.hearth.data

import android.Manifest
import android.app.NotificationManager
import android.net.ConnectivityManager
import android.os.Looper
import app.hearth.HearthApp
import app.hearth.data.remote.InMemorySessionStore
import app.hearth.data.remote.PocketBase
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * "Right away", from one phone through a real server to another: skipped
 * unless HEARTH_TEST_URL is set (see ServerIntegrationTest).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class NewsServiceTest {
    private val url = System.getenv("HEARTH_TEST_URL").orEmpty()
    private val app = RuntimeEnvironment.getApplication() as HearthApp
    private val manager = app.getSystemService(NotificationManager::class.java)
    private val titles
        get() = manager.activeNotifications.filter { it.id == News.NEWS_ID }.map { it.notification.extras.getString("android.title") }

    private fun waitFor(what: String, met: () -> Boolean) {
        val end = System.currentTimeMillis() + 15_000
        while (!met()) {
            assertTrue("waited too long: $what", System.currentTimeMillis() < end)
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(20)
        }
    }

    private class Person { val pb = PocketBase(InMemorySessionStore()); val auth = AuthRepository(pb); val households = HouseholdRepository(pb) }

    @Test fun `another phone's news arrives while connected`() {
        assumeTrue("HEARTH_TEST_URL not set", url.isNotBlank())
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val tag = System.nanoTime().toString(36)
        val c = app.container
        val bob = Person()
        val neighbour = Person()
        runBlocking {
            c.auth.register(url, "Alice", "news-alice-$tag@example.com", "password123")
            c.households.create("Home $tag")
            bob.auth.register(url, "Bob", "news-bob-$tag@example.com", "password123")
            bob.households.join(c.households.household(c.pb.user.value!!.household!!).first()!!.inviteCode)
            neighbour.auth.register(url, "Neighbour", "news-n-$tag@example.com", "password123")
            neighbour.households.create("Next door $tag")
        }

        c.news.setMode(NewsMode.RightAway)
        waitFor("the app starting the service") { shadowOf(app).peekNextStartedService()?.component?.className == NewsService::class.java.name }
        val service = Robolectric.buildService(NewsService::class.java).create().startCommand(0, 1)
        assertNotNull("Android wants its notification", shadowOf(service.get()).lastForegroundNotification)
        val connectivity = app.getSystemService(ConnectivityManager::class.java)
        shadowOf(connectivity).networkCallbacks.forEach { it.onAvailable(connectivity.activeNetwork!!) }
        waitFor("the NAS answering") { c.news.lastAnswer > 0 }

        runBlocking {
            neighbour.pb.hearth("at-shop")
            bob.pb.hearth("at-shop")
        }
        waitFor("Bob's news") { titles.isNotEmpty() }
        assertEquals(listOf("Bob is at the shop"), titles)

        c.news.setMode(NewsMode.Off)
        waitFor("the service stopping") { shadowOf(service.get()).isStoppedBySelf }
        service.destroy()
    }
}
