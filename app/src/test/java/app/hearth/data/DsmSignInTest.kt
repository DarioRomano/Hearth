package app.hearth.data

import app.hearth.data.remote.ApiException
import app.hearth.data.remote.DsmAnswer
import app.hearth.data.remote.InMemorySessionStore
import app.hearth.data.remote.PocketBase
import app.hearth.data.remote.QuickConnect
import com.sun.net.httpserver.HttpServer
import com.sun.net.httpserver.HttpsConfigurator
import com.sun.net.httpserver.HttpsServer
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList

/** A DSM password goes to the NAS over https or not at all, also when the app otherwise uses plain http at home. */
class DsmSignInTest {
    private val cert = HeldCertificate.Builder().addSubjectAlternativeName("localhost").build()
    private val client = HandshakeCertificates.Builder().addTrustedCertificate(cert.certificate).build().let {
        OkHttpClient.Builder().sslSocketFactory(it.sslSocketFactory(), it.trustManager).build()
    }
    private val servers = mutableListOf<HttpServer>()
    private val plain = CopyOnWriteArrayList<String>()
    private val encrypted = CopyOnWriteArrayList<String>()

    @After fun stop() = servers.forEach { it.stop(0) }

    private fun start(s: HttpServer, seen: MutableList<String>, answer: (path: String, body: String) -> Pair<Int, String>): Int {
        s.createContext("/") { ex ->
            val body = ex.requestBody.readBytes().decodeToString()
            seen += "${ex.requestURI.path} $body ${ex.requestHeaders.getFirst("Authorization").orEmpty()}"
            val (status, text) = answer(ex.requestURI.path, body)
            val bytes = text.toByteArray()
            ex.sendResponseHeaders(status, bytes.size.toLong())
            ex.responseBody.use { it.write(bytes) }
        }
        s.start()
        servers += s
        return s.address.port
    }

    private val config = """{"scanEnabled":false,"signupEnabled":true,"dsmSignIn":true}"""
    private val session = """{"token":"tok","record":{"id":"u1","name":"Dario","email":"","household":"h1"}}"""

    private fun hearth(path: String, body: String): Pair<Int, String> = when {
        path.endsWith("/api/hearth/config") -> 200 to config
        path.endsWith("/dsm/sign-in") -> when {
            "\"code\":\"\"" in body -> 200 to """{"needsCode":true}"""
            "123456" in body -> 200 to """{"ticket":"T","username":"dario","signupEnabled":false}"""
            else -> 400 to """{"message":"DSM doesn't accept that code."}"""
        }
        path.endsWith("/auth-with-password") -> 200 to session
        path.endsWith("/dsm/link") -> 200 to """{"username":"dario"}"""
        else -> 404 to "{}"
    }

    private val none = InetSocketAddress("127.0.0.1", 0)

    /** The app as it is at home: found by QuickConnect ID, talking to Hearth's own port over http. */
    private fun atHome(encryptedAnswer: (String, String) -> Pair<Int, String> = ::hearth): Pair<PocketBase, InMemorySessionStore> {
        val http = start(HttpServer.create(none, 0), plain, ::hearth)
        val tls = HandshakeCertificates.Builder().heldCertificate(cert).build()
        val https = start(HttpsServer.create(none, 0).apply { httpsConfigurator = HttpsConfigurator(tls.sslContext()) }, encrypted, encryptedAnswer)
        val control = start(HttpServer.create(none, 0), mutableListOf()) { _, _ ->
            200 to """[{"errno":0,"id":"dsm_portal_https","server":{"interface":[{"ip":"127.0.0.1"}]},
                "smartdns":{"lan":["localhost"]},"service":{"port":$https,"ext_port":0}}]"""
        }
        val store = InMemorySessionStore()
        val pb = PocketBase(store, client, quickConnect = { QuickConnect(it, "http://127.0.0.1:$control/Serv.php", hearthPort = http) })
        runBlocking { pb.setServer("myhome") }
        assertTrue(store.serverUrl.startsWith("http://127.0.0.1:"))
        return pb to store
    }

    private fun failure(block: suspend () -> Unit): String = runBlocking {
        try { block(); fail("no exception"); "" } catch (e: ApiException) { e.message.orEmpty() }
    }

    @Test fun `asks for the code, then connects, all of it encrypted`() = runBlocking {
        val (pb, store) = atHome()
        val home = store.serverUrl
        assertEquals(DsmAnswer.NeedsCode, pb.dsmSignIn("dario", "s3cret-dsm", ""))
        assertTrue("code" in failure { pb.dsmSignIn("dario", "s3cret-dsm", "000000") })
        assertEquals(DsmAnswer.FirstTime("T", "dario", false), pb.dsmSignIn(" dario ", "s3cret-dsm", " 123456 "))
        assertEquals(null, pb.user.value)
        pb.dsmConnect("T", "me@example.com", "hearth-pass")
        assertEquals("u1", pb.user.value?.id)
        assertEquals("tok", store.token)
        assertEquals("the rest goes on at home", home, store.serverUrl)
        assertTrue(encrypted.any { it.startsWith("/hearth/api/hearth/dsm/link") && it.endsWith(" tok") })
        assertFalse("a password went over plain http", plain.any { "s3cret-dsm" in it || "hearth-pass" in it })
    }

    @Test fun `without an encrypted way, sends nothing`() {
        val http = start(HttpServer.create(none, 0), plain, ::hearth)
        val pb = PocketBase(InMemorySessionStore(), client)
        runBlocking { pb.setServer("127.0.0.1:$http") }
        assertTrue("encrypted" in failure { pb.dsmSignIn("dario", "s3cret-dsm", "") })
        assertTrue(plain.isEmpty())
    }

    @Test fun `answers that aren't Hearth's come out as messages`() {
        // The probe finds Hearth, then something else answers.
        for (odd in listOf(200 to "<html>", 200 to "[]", 302 to "", 404 to "{}")) {
            val (pb, _) = atHome { path, body -> if (path.endsWith("/config")) hearth(path, body) else odd }
            assertTrue(failure { pb.dsmSignIn("dario", "pw", "") }.isNotBlank())
        }
    }
}
