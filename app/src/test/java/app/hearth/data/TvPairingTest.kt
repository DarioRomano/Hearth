package app.hearth.data

import app.hearth.data.remote.ApiException
import app.hearth.data.remote.InMemorySessionStore
import app.hearth.data.remote.PocketBase
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.net.InetSocketAddress

class TvPairingTest {
    private val servers = mutableListOf<HttpServer>()

    @After fun stop() = servers.forEach { it.stop(0) }

    private fun serve(handle: (path: String, body: String) -> Pair<Int, String>): Int {
        val s = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        s.createContext("/") { ex ->
            val (status, body) = handle(ex.requestURI.path, ex.requestBody.readBytes().decodeToString())
            val bytes = body.toByteArray()
            ex.sendResponseHeaders(status, bytes.size.toLong())
            ex.responseBody.use { it.write(bytes) }
        }
        s.start()
        servers += s
        return s.address.port
    }

    @Test fun `reads the code PiDash shows`() {
        assertEquals(
            TvLink("http://192.168.1.50:8080", "9MKRM7BQUA"),
            TvLink.parse("hearth://pair-tv?at=http%3A%2F%2F192.168.1.50%3A8080&code=9MKRM7BQUA"),
        )
        assertNull(TvLink.parse("WIFI:S:Home;T:WPA;P:secret;;"))
        assertNull(TvLink.parse("https://example.com/pair-tv?at=x&code=y"))
        assertNull(TvLink.parse("hearth://pair-tv?at=javascript%3Aalert(1)&code=9MKRM7BQUA"))
        assertNull(TvLink.parse("hearth://pair-tv?at=http%3A%2F%2F192.168.1.50%3A8080%2Fother&code=9MKRM7BQUA"))
        assertNull(TvLink.parse("hearth://pair-tv?at=http%3A%2F%2F192.168.1.50%3A8080&code=x"))
    }

    /** A Hearth that hands out a TV key, and a PiDash that takes it with the right code. */
    @Test fun `makes a key on Hearth and hands it to the TV with the code`() = runBlocking {
        val hearth = serve { path, _ ->
            if (path == "/api/hearth/dashboard-token") 200 to """{"token":"hd_NEWKEY0123456789"}""" else 404 to ""
        }
        var sent: JsonObject? = null
        val pi = serve { path, body ->
            if (path != "/api/hearth/pair") return@serve 404 to ""
            val b = Json.parseToJsonElement(body) as JsonObject
            sent = b
            if (b["code"]!!.jsonPrimitive.content != "9MKRM7BQUA") 403 to "That isn't the code on the TV. Scan it again.\n"
            else 200 to """{"household":"Maple Street"}"""
        }
        val store = InMemorySessionStore().apply { serverUrl = "http://127.0.0.1:$hearth"; token = "t" }
        val game = GameRepository(PocketBase(store))

        assertEquals("Maple Street", game.pairTv(TvLink("http://127.0.0.1:$pi", "9MKRM7BQUA")))
        assertEquals("http://127.0.0.1:$hearth", sent!!["url"]!!.jsonPrimitive.content)
        assertEquals("hd_NEWKEY0123456789", sent!!["key"]!!.jsonPrimitive.content)

        // PiDash's own words come through when it says no.
        try {
            game.pairTv(TvLink("http://127.0.0.1:$pi", "WRONGCODE2"))
            fail("expected an error")
        } catch (e: ApiException) {
            assertEquals("That isn't the code on the TV. Scan it again.", e.message)
        }
        // And a TV that can't be reached is named.
        try {
            game.pairTv(TvLink("http://127.0.0.1:1", "9MKRM7BQUA"))
            fail("expected an error")
        } catch (e: ApiException) {
            assertTrue(e.message!!, e.message!!.contains("same Wi-Fi"))
        }
    }
}
