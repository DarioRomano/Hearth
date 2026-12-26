package app.hearth.data

import android.Manifest
import android.app.Application
import android.app.NotificationManager
import androidx.test.core.app.ApplicationProvider
import app.hearth.data.remote.ApiException
import app.hearth.data.remote.InMemorySessionStore
import app.hearth.data.remote.PocketBase
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.net.InetSocketAddress
import java.util.concurrent.Executors

/** The household's news as notifications, straight from the NAS. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class NewsTest {
    private val app: Application = ApplicationProvider.getApplicationContext()
    private val manager = app.getSystemService(NotificationManager::class.java)
    private val asked = mutableListOf<String>()
    @Volatile private var status = 200
    @Volatile private var answer = ""
    /** Set: the server starts its answer and then says nothing more. */
    @Volatile private var hang = false
    private val threads = Executors.newCachedThreadPool()
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        executor = threads
        createContext("/") { ex ->
            if (ex.requestURI.path.endsWith("auth-refresh")) {
                val b = """{"token":"renewed","record":$ME}""".toByteArray()
                ex.sendResponseHeaders(200, b.size.toLong()); ex.responseBody.write(b); ex.close()
                return@createContext
            }
            synchronized(asked) { asked += ex.requestURI.query.orEmpty() + " " + ex.requestHeaders.getFirst("Authorization") }
            ex.sendResponseHeaders(status, 0)
            ex.responseBody.write("  ".toByteArray()); ex.responseBody.flush()
            if (hang) Thread.sleep(60_000)
            ex.responseBody.write(answer.toByteArray())
            ex.close()
        }
        start()
    }
    private val pb = PocketBase(
        InMemorySessionStore().apply { serverUrl = "http://127.0.0.1:${server.address.port}"; token = "old"; userJson = ME },
        quickConnect = null,
    )
    private val news = News(app, pb)

    @Before fun allow() = shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
    @After fun stop() { server.stop(0); threads.shutdownNow() }

    private fun said(cursor: String, vararg items: String) = """{"cursor":"$cursor","news":[${items.joinToString()}]}"""
    private fun shop(id: String) =
        """{"id":"$id","kind":"shop","title":"Bob is at the shop","body":"Need anything?","open":"list/abc","at":1766736000000}"""
    private val titles get() = manager.activeNotifications.map { it.notification.extras.getString("android.title") }

    @Test fun `shows news once, and asks from where it was`() = runBlocking {
        news.setMode(NewsMode.NowAndThen)
        answer = said("h:1")
        news.fetch()
        assertTrue(titles.isEmpty())
        answer = said("h:2", shop("n1"))
        news.fetch()
        assertEquals(listOf("Bob is at the shop"), titles)
        assertEquals("shop", manager.activeNotifications.single().notification.channelId)
        // Swiped away, then brought again by the other way of fetching: not shown twice.
        manager.cancelAll()
        news.fetch(240)
        assertTrue(titles.isEmpty())
        assertEquals(listOf("after=&wait=0 renewed", "after=h:1&wait=0 renewed", "after=h:2&wait=240 renewed"), asked)
    }

    @Test fun `turning it on again starts from now`() = runBlocking {
        news.setMode(NewsMode.RightAway)
        answer = said("h:5")
        news.fetch()
        news.setMode(NewsMode.NowAndThen) // still on: carries on
        news.fetch()
        news.setMode(NewsMode.Off)
        news.setMode(NewsMode.RightAway)
        news.fetch()
        assertEquals(listOf("", "h:5", ""), asked.map { it.substringAfter("after=").substringBefore('&') })
    }

    @Test fun `an older NAS is named as the problem, until it's updated`() = runBlocking {
        news.setMode(NewsMode.RightAway)
        status = 404
        answer = """{"message":"not found"}"""
        try { news.fetch(); fail("expected an ApiException") } catch (e: ApiException) { assertEquals(404, e.status) }
        assertNotNull(news.problem.value)
        status = 200
        answer = said("h:1")
        news.fetch()
        assertNull(news.problem.value)
    }

    @Test fun `signing out takes the old account's notifications away`() = runBlocking {
        news.setMode(NewsMode.RightAway)
        answer = said("h:2", shop("n1"))
        news.fetch()
        assertEquals(1, titles.size)
        assertTrue(news.listens)
        pb.signOut()
        news.forget()
        assertTrue(titles.isEmpty())
        assertTrue("nobody to listen for", !news.listens)
    }

    @Test fun `an open request ends at once when the network changes`() = runBlocking {
        news.setMode(NewsMode.RightAway)
        hang = true
        val listening = launch(Dispatchers.IO) { news.fetch(240) }
        withTimeout(10_000) { while (synchronized(asked) { asked.isEmpty() }) delay(20) }
        delay(200) // reading the answer by now
        withTimeout(3_000) { listening.cancelAndJoin() }
        assertTrue("a request cut short isn't an outage", pb.online.value)
    }

    private companion object {
        const val ME = """{"id":"me","name":"Alice","email":"a@example.com","household":"h"}"""
    }
}
