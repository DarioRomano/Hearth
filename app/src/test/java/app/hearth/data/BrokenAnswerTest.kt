package app.hearth.data

import app.hearth.data.remote.ApiException
import app.hearth.data.remote.InMemorySessionStore
import app.hearth.data.remote.PocketBase
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.net.InetSocketAddress

/**
 * Answers that can't be read (a login page from a proxy, a reply cut off
 * halfway) must come out as messages, never as crashes: an exception that
 * escapes a screen's coroutine closes the app.
 */
class BrokenAnswerTest {
    private val servers = mutableListOf<HttpServer>()

    @After fun stop() = servers.forEach { it.stop(0) }

    private fun serve(body: String, claimedLength: Long = body.toByteArray().size.toLong()): String {
        val s = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        s.createContext("/") { ex ->
            val bytes = body.toByteArray()
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(200, claimedLength)
            ex.responseBody.write(bytes)
            ex.close() // shorter than claimed when the test says so
        }
        s.start()
        servers += s
        return "http://127.0.0.1:${s.address.port}"
    }

    private fun pb(url: String) = PocketBase(InMemorySessionStore().apply { serverUrl = url }, quickConnect = null)

    @Test fun `a page that is not Hearth becomes a message`() = runBlocking {
        val pb = pb(serve("<html>Sign in to your router</html>"))
        try {
            pb.send("GET", "api/hearth/config")
            fail("expected an ApiException")
        } catch (e: ApiException) {
            assertTrue(e.message, e.message!!.contains("Something other than Hearth"))
        }
    }

    @Test fun `a reply cut off halfway becomes a message`() = runBlocking {
        val pb = pb(serve("""{"items":[""", claimedLength = 5_000))
        try {
            pb.send("GET", "api/collections/items/records")
            fail("expected an ApiException")
        } catch (e: ApiException) {
            assertEquals(0, e.status)
        }
    }

    @Test fun `a failed fetch while watching keeps the screen alive`() = runBlocking {
        val pb = pb(serve("not json"))
        val watching = launch(Dispatchers.IO) {
            pb.observe("items") { throw IllegalStateException("broken answer") }.collect { fail("nothing to show") }
        }
        delay(500)
        assertTrue("the watcher must still be running", watching.isActive)
        watching.cancel()
    }
}
