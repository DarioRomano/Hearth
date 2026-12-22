package app.hearth.data

import app.hearth.data.remote.ApiException
import app.hearth.data.remote.InMemorySessionStore
import app.hearth.data.remote.PocketBase
import app.hearth.data.remote.QuickConnect
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.net.InetSocketAddress

class QuickConnectTest {
    private val servers = mutableListOf<HttpServer>()

    @After fun stop() = servers.forEach { it.stop(0) }

    /** A tiny web server: path to (status, body). Returns its port. */
    private fun serve(routes: Map<String, Pair<Int, String>>, seen: MutableList<String> = mutableListOf()): Int {
        val s = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        s.createContext("/") { ex ->
            seen += ex.requestMethod + " " + ex.requestURI.path + " " + ex.requestBody.readBytes().decodeToString()
            val (status, body) = routes[ex.requestURI.path] ?: (404 to "not here")
            val bytes = body.toByteArray()
            ex.sendResponseHeaders(status, bytes.size.toLong())
            ex.responseBody.use { it.write(bytes) }
        }
        s.start()
        servers += s
        return s.address.port
    }

    private val hearthConfig = 200 to """{"scanEnabled":false,"scanWith":"","signupEnabled":true}"""

    /** QuickConnect's answer for a NAS at home on 127.0.0.1 with the given DSM ports. */
    private fun info(httpPort: Int = 5000, httpsPort: Int = 5001, extra: String = "") = 200 to """[
        {"command":"get_server_info","errno":0,"version":1,"env":{"control_host":"dec.quickconnect.to","relay_region":"de"},
         "server":{"serverID":"123456","ddns":"NULL","fqdn":"NULL","external":{"ip":"203.0.113.7"},
           "interface":[{"ip":"127.0.0.1","mask":"255.0.0.0","name":"eth0"},{"ip":"203.0.113.7","name":"eth1"}]},
         "service":{"port":$httpsPort,"ext_port":0}$extra},
        {"command":"get_server_info","errno":0,"version":1,
         "server":{"serverID":"123456","interface":[{"ip":"127.0.0.1"}]},
         "service":{"port":$httpPort,"ext_port":0}}]"""

    private fun qc(control: Int, hearthPort: Int = 1, viaBrowser: (suspend (String) -> String?)? = null) =
        QuickConnect(OkHttpClient(), "http://127.0.0.1:$control/Serv.php", viaBrowser, hearthPort = hearthPort)

    @Test fun `tells QuickConnect IDs from addresses`() {
        assertEquals("myhome", QuickConnect.idFrom("myhome"))
        assertEquals("my-home", QuickConnect.idFrom(" My-Home "))
        assertEquals("myhome", QuickConnect.idFrom("quickconnect.to/myhome"))
        assertEquals("myhome", QuickConnect.idFrom("https://quickconnect.to/myhome/"))
        assertEquals("myhome", QuickConnect.idFrom("https://myhome.quickconnect.to"))
        assertNull(QuickConnect.idFrom("192.168.1.20:8090"))
        assertNull(QuickConnect.idFrom("nas.example.com"))
        assertNull(QuickConnect.idFrom("http://nas:8090"))
        assertNull(QuickConnect.idFrom("https://nas.example.com:5001/hearth"))
        assertNull(QuickConnect.idFrom("12345"))
    }

    @Test fun `asks QuickConnect, then tries the ways in order`() {
        val info = QuickConnect(OkHttpClient()).parse(listOf(
            Json.parseToJsonElement("""{"errno":0,"server":{"fqdn":"nas.example.com","ddns":"home.synology.me",
                "interface":[{"ip":"192.168.1.20"},{"ip":"203.0.113.7"}]},"service":{"port":5001,"ext_port":443},
                "smartdns":{"host":"myhome.direct.quickconnect.to","lan":["192-168-1-20.myhome.direct.quickconnect.to","syn4-x"]}}""") as JsonObject,
            Json.parseToJsonElement("""{"errno":0,"server":{},"service":{"port":5000,"ext_port":0}}""") as JsonObject,
        ))
        assertEquals(listOf("192.168.1.20"), info.lanIps)
        assertEquals(
            listOf(
                "http://192.168.1.20:8090",
                "http://192.168.1.20/hearth",
                "https://192-168-1-20.myhome.direct.quickconnect.to:5001/hearth",
                "http://192.168.1.20:5000/hearth",
                "https://nas.example.com:443/hearth",
                "https://home.synology.me:443/hearth",
                "https://myhome.direct.quickconnect.to:443/hearth",
            ),
            QuickConnect(OkHttpClient()).directCandidates(info),
        )
    }

    @Test fun `at home Hearth answers on its own port`() = runBlocking {
        val hearth = serve(mapOf("/api/hearth/config" to hearthConfig))
        val seen = mutableListOf<String>()
        val control = serve(mapOf("/Serv.php" to info()), seen)
        assertEquals("http://127.0.0.1:$hearth", qc(control, hearth).resolve("myhome"))
        // What was asked: both DSM portals, for this ID.
        val body = Json.parseToJsonElement(seen.single().substringAfter("/Serv.php ")) as JsonArray
        assertEquals(listOf("\"dsm_portal_https\"", "\"dsm_portal\""), body.map { (it as JsonObject)["id"].toString() })
        assertTrue(body.all { (it as JsonObject)["serverID"].toString() == "\"myhome\"" && it["command"].toString() == "\"get_server_info\"" })
    }

    @Test fun `or under hearth on DSM`() = runBlocking {
        val dsm = serve(mapOf("/hearth/api/hearth/config" to hearthConfig))
        val control = serve(mapOf("/Serv.php" to info(httpPort = dsm)))
        assertEquals("http://127.0.0.1:$dsm/hearth", qc(control).resolve("myhome"))
    }

    @Test fun `away from home through the relay`() = runBlocking {
        val relay = serve(mapOf("/hearth/api/hearth/config" to hearthConfig))
        val control = serve(mapOf("/Serv.php" to info()))
        var asked: String? = null
        val found = qc(control) { portal -> asked = portal; "http://127.0.0.1:$relay/#/signin" }.resolve("myhome")
        assertEquals("https://quickconnect.to/myhome", asked)
        assertEquals("http://127.0.0.1:$relay/hearth", found)
    }

    @Test fun `waits for Synology's page to reach the NAS`() {
        // Still Synology's own page, working out the way:
        assertTrue(!QuickConnect.arrived("quickconnect.to", "myhome"))
        assertTrue(!QuickConnect.arrived("myhome.quickconnect.to", "myhome"))
        assertTrue(!QuickConnect.arrived("global.quickconnect.to", "myhome"))
        assertTrue(!QuickConnect.arrived("other.de3.quickconnect.to", "myhome"))
        // At the NAS: a relay, a direct name, or an address of its own.
        assertTrue(QuickConnect.arrived("myhome.de3.quickconnect.to", "myhome"))
        assertTrue(QuickConnect.arrived("MYHOME.direct.quickconnect.to", "myhome"))
        assertTrue(QuickConnect.arrived("192.168.0.190", "myhome"))
        assertTrue(QuickConnect.arrived("myhome.synology.me", "myhome"))
    }

    @Test fun `a page instead of Hearth is named as such`() = runBlocking {
        val relay = serve(mapOf("/hearth/api/hearth/config" to (200 to "<!DOCTYPE html>\n<html><head><title>QuickConnect</title></head></html>")))
        val control = serve(mapOf("/Serv.php" to info(httpPort = 1)))
        try {
            qc(control) { "http://127.0.0.1:$relay/" }.resolve("myhome")
            fail("expected an error")
        } catch (e: ApiException) {
            assertTrue(e.message!!, e.message!!.contains("127.0.0.1:$relay/hearth: answered with a web page, not Hearth"))
        }
    }

    @Test fun `follows QuickConnect to its regional server`() = runBlocking {
        val hearth = serve(mapOf("/api/hearth/config" to hearthConfig))
        val regional = serve(mapOf("/Serv.php" to info()))
        val global = serve(mapOf("/Serv.php" to (200 to """[{"errno":4,"suberrno":2,"sites":["127.0.0.1:$regional"]}]""")))
        val qc = QuickConnect(OkHttpClient(), "http://127.0.0.1:$global/Serv.php", hearthPort = hearth, siteUrl = { "http://$it/Serv.php" })
        assertEquals("http://127.0.0.1:$hearth", qc.resolve("myhome"))
    }

    @Test fun `says so when QuickConnect doesn't know the ID`() = runBlocking {
        val control = serve(mapOf("/Serv.php" to (200 to """[{"errno":4,"suberrno":1},{"errno":4,"suberrno":1}]""")))
        try {
            qc(control).resolve("nosuchnas")
            fail("expected an error")
        } catch (e: ApiException) {
            assertTrue(e.message!!, e.message!!.contains("doesn't know the ID \"nosuchnas\""))
        }
    }

    @Test fun `says so when the NAS is found but Hearth isn't`() = runBlocking {
        val control = serve(mapOf("/Serv.php" to info(httpPort = 1)))
        try {
            qc(control) { null }.resolve("myhome")
            fail("expected an error")
        } catch (e: ApiException) {
            assertTrue(e.message!!, e.message!!.contains("not Hearth on it"))
            // It says where it looked, and what happened there.
            assertTrue(e.message!!, e.message!!.contains("Tried:") && e.message!!.contains("127.0.0.1:1/hearth: refused"))
        }
    }

    @Test fun `the client signs in through QuickConnect and finds the way again when it changes`() = runBlocking {
        // At home: Hearth on its own port, and under /hearth on DSM.
        val hearth = serve(mapOf("/api/hearth/config" to hearthConfig))
        val dsm = serve(mapOf("/hearth/api/hearth/config" to hearthConfig))
        val control = serve(mapOf("/Serv.php" to info(httpPort = dsm)))
        val store = InMemorySessionStore()
        val pb = PocketBase(store, quickConnect = { http -> QuickConnect(http, "http://127.0.0.1:$control/Serv.php", hearthPort = hearth) })
        pb.setServer("quickconnect.to/myhome")
        assertEquals("myhome", store.quickConnectId)
        assertEquals("http://127.0.0.1:$hearth", store.serverUrl)
        assertEquals("myhome", AuthRepository(pb).serverLabel)

        // Hearth's own port goes away (as when leaving home): the next request finds DSM's instead.
        servers.first().stop(0)
        AuthRepository(pb).serverConfig()
        assertEquals("http://127.0.0.1:$dsm/hearth", store.serverUrl)

        // Typing an ordinary address afterwards drops the ID.
        pb.setServer("127.0.0.1:$dsm/hearth")
        assertEquals("", store.quickConnectId)
        assertEquals("http://127.0.0.1:$dsm/hearth", store.serverUrl)
    }

    @Test fun `knows when the phone is at home`() = runBlocking {
        val hearth = serve(mapOf("/api/hearth/config" to hearthConfig))
        val other = serve(emptyMap())
        val control = serve(mapOf("/Serv.php" to info(httpPort = 1, httpsPort = 1)))
        val none = qc(control)
        assertTrue(none.atHome("http://127.0.0.1:$hearth", ""))
        assertFalse("something else at that address", none.atHome("http://127.0.0.1:$other", ""))
        assertFalse(none.atHome("", ""))
        // Still on the relay's address from before, but the NAS answers at home.
        assertTrue(qc(control, hearthPort = hearth).atHome("https://relay.invalid/hearth", "myhome"))
        assertFalse(none.atHome("https://relay.invalid/hearth", "myhome"))
    }

    @Test fun `tells home addresses from others`() {
        for (home in listOf("192.168.1.20", "10.0.0.5", "172.16.3.4", "fd12:3456::1")) assertTrue(home, QuickConnect.onHomeNetwork(home))
        for (away in listOf("8.8.8.8", "100.101.102.103", "2001:4860:4860::8888")) assertFalse(away, QuickConnect.onHomeNetwork(away))
    }
}
