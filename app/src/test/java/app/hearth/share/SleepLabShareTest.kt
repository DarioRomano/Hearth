package app.hearth.share

import android.app.Application
import android.content.pm.PackageInfo
import android.content.pm.Signature
import android.content.pm.SigningInfo
import androidx.test.core.app.ApplicationProvider
import app.hearth.data.model.Ingredient
import app.hearth.data.model.Recipe
import app.hearth.data.remote.InMemorySessionStore
import app.hearth.data.remote.PocketBase
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.net.InetSocketAddress
import java.net.URLDecoder

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class SleepLabShareTest {
    private val asked = mutableListOf<String>()
    private var server: HttpServer? = null

    @After fun stop() { server?.stop(0) }

    private fun pb(answers: Map<String, String>): PocketBase {
        val s = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        s.createContext("/") { ex ->
            asked += URLDecoder.decode(ex.requestURI.toString(), "UTF-8")
            val body = answers.getValue(ex.requestURI.path).toByteArray()
            ex.sendResponseHeaders(200, body.size.toLong())
            ex.responseBody.write(body)
            ex.close()
        }
        s.start()
        server = s
        return PocketBase(InMemorySessionStore().apply { serverUrl = "http://127.0.0.1:${s.address.port}" }, quickConnect = null)
    }

    @Test fun `what was cooked comes from the activity log`() = runBlocking {
        val pb = pb(mapOf("/api/collections/activity/records" to """{"items":[
            {"id":"a1","label":"Dal","user":"me","created":"2026-12-20 18:30:00.000Z"},
            {"id":"a2","label":"Fish pie","user":"other","created":"2026-12-21 18:00:00.000Z"}]}"""))
        val l = SleepLabShare.cooked(pb, "h1", "me", 1_766_000_000_000)
        assertEquals(listOf("Dal", "Fish pie"), l.map { it.title })
        assertEquals(listOf(true, false), l.map { it.mine })
        assertEquals(java.time.Instant.parse("2026-12-20T18:30:00Z").toEpochMilli(), l[0].at)
        assertTrue(asked.single(), asked.single().contains("""household = "h1" && kind = "cooked" && created >= "2025-12-17 19:33:20.000Z""""))
    }

    @Test fun `recipes come with their rating as food groups`() = runBlocking {
        val pb = pb(mapOf(
            "/api/hearth/health" to """{"r1":{"level":"everyday","good":["lots of vegetables","beans or lentils"]},"r2":{"level":"treat","watch":["sweet"]}}""",
            "/api/collections/recipes/records" to """{"items":[
                {"id":"r1","title":"Dal","tags":["dinner"],"ingredients":[{"quantity":"200g","name":"red lentils"},{"quantity":"","name":"yoghurt"}]},
                {"id":"r2","title":"Cake","tags":["dessert"],"ingredients":[]},{"id":"r3","title":"New","tags":[],"ingredients":[]}]}""",
        ))
        assertEquals(
            listOf(
                SleepLabShare.Dish("r1", "Dal", "everyday", setOf("veg", "legumes", "protein"), true),
                SleepLabShare.Dish("r2", "Cake", "treat", setOf("sweet"), false),
                SleepLabShare.Dish("r3", "New", "sometimes", emptySet(), true),
            ),
            SleepLabShare.dishes(pb, "h1"),
        )
    }

    @Test fun `words are matched whole`() {
        fun groups(vararg names: String) = SleepLabShare.groups(Recipe(ingredients = names.map { Ingredient("", it) }), Json.parseToJsonElement("{}").jsonObject)
        assertEquals(setOf("protein"), groups("2 Eier"))
        assertEquals(emptySet<String>(), groups("eggplant", "Weißwein"))
        assertTrue(SleepLabShare.forDinner(listOf("breakfast", "lunch")))
        assertFalse(SleepLabShare.forDinner(listOf("Brunch")))
    }

    @Test fun `only SleepLab's own key opens it`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        assertFalse(SleepLabShare.isSleepLab(app, null))
        assertFalse(SleepLabShare.isSleepLab(app, "com.example"))
        // Another app that calls itself SleepLab, signed with another key.
        val signer = Signature("00ff")
        val fake = PackageInfo()
        fake.packageName = "app.sleeplab"
        fake.signingInfo = SigningInfo().also { shadowOf(it).setSignatures(arrayOf(signer)) }
        assertFalse(SleepLabShare.isSleepLab(app, "app.sleeplab"))
        shadowOf(app.packageManager).installPackage(fake)
        assertFalse(SleepLabShare.isSleepLab(app, "app.sleeplab"))
        val print = java.security.MessageDigest.getInstance("SHA-256").digest(signer.toByteArray()).joinToString("") { "%02x".format(it) }
        assertTrue(SleepLabShare.isSleepLab(app, "app.sleeplab", print))
    }
}
