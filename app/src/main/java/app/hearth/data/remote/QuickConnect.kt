package app.hearth.data.remote

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * Finds Hearth on a Synology NAS from the NAS's QuickConnect ID, the way
 * Synology's own apps find DSM: ask QuickConnect where the NAS can be
 * reached, then try those ways in order and keep the first that answers.
 *
 * Hearth is tried on its own port at home (fastest), then under /hearth on
 * DSM's addresses, where the Synology package registers it. Away from home,
 * when nothing answers directly, QuickConnect's relay is used: [viaBrowser]
 * opens Synology's own QuickConnect page and reports the DSM address it lands
 * on (see BrowserQuickConnect), and Hearth is reached under /hearth there.
 *
 * Plain http is only ever tried on home-network addresses; anything that
 * crosses the internet uses https with a valid certificate.
 */
class QuickConnect(
    http: OkHttpClient,
    private val controlUrl: String = "https://global.quickconnect.to/Serv.php",
    private val viaBrowser: (suspend (portalUrl: String) -> String?)? = null,
    private val portalUrl: (id: String) -> String = { "https://quickconnect.to/$it" },
    private val hearthPort: Int = 8090,
    /** The address of a regional QuickConnect server QuickConnect sends us on to. */
    private val siteUrl: (site: String) -> String = { "https://$it/Serv.php" },
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val control = http.newBuilder().callTimeout(15, TimeUnit.SECONDS).build()
    private val probeHttp = http.newBuilder().connectTimeout(3, TimeUnit.SECONDS).callTimeout(8, TimeUnit.SECONDS).build()

    /** What QuickConnect knows about a NAS: where it might be reached. */
    data class ServerInfo(
        val lanIps: List<String> = emptyList(),
        val hosts: List<String> = emptyList(), // DDNS, FQDN: public names with their own certificates
        val smartLan: List<String> = emptyList(),
        val smartHost: String? = null,
        val httpPort: Int = 5000,
        val httpsPort: Int = 5001,
        val httpsExtPort: Int? = null,
    )

    /** The address of Hearth on the NAS, e.g. "http://192.168.1.20:8090" or "https://….quickconnect.to/hearth". */
    suspend fun resolve(id: String): String = resolve(id, encryptedOnly = false)

    /** Like [resolve], but only over https with a valid certificate, at home too: for sending a DSM password. */
    suspend fun resolveEncrypted(id: String): String = resolve(id, encryptedOnly = true)

    private suspend fun resolve(id: String, encryptedOnly: Boolean): String {
        fun fits(url: String) = !encryptedOnly || url.startsWith("https://")
        val info = serverInfo(id)
        val tried = mutableListOf<Pair<String, String>>()
        firstAnswering(directCandidates(info).filter(::fits), tried)?.let { return it }
        // Not at home and no public name that answers: QuickConnect's relay.
        val relayed = viaBrowser?.let { browse -> withTimeoutOrNull(30_000) { browse(portalUrl(id)) } }
        if (relayed != null) {
            val origin = originOf(relayed)
            firstAnswering(listOf("$origin/hearth", origin).filter(::fits), tried)?.let { return it }
        } else if (viaBrowser != null) {
            tried += "QuickConnect relay" to "didn't open"
        }
        if (encryptedOnly) throw ApiException(0, "Couldn't find an encrypted way to your NAS, which your DSM password needs. " +
            "Check that QuickConnect is on in DSM, or sign in with your email.")
        val blocked = tried.any { it.second == BLOCKED }
        throw ApiException(0, buildString {
            append("Found your NAS through QuickConnect, but not Hearth on it.")
            if (blocked) append(" Android isn't letting Hearth reach devices on your home network: allow it under Settings, Apps, Hearth, Permissions, Nearby devices.")
            else append(" Check that the Hearth package is running and up to date (it needs Web Station, which Package Center installs with it).")
            append("\n\nTried:\n")
            tried.forEach { (where, what) -> append("• ${where.removePrefix("http://").removePrefix("https://")}: $what\n") }
        }.trim())
    }

    /**
     * Whether Hearth answers on the home network: at [serverUrl] when that is
     * a home address, else at the addresses the NAS with this QuickConnect ID
     * has at home (the app may still be using the relay from before).
     */
    suspend fun atHome(serverUrl: String, id: String): Boolean {
        val known = serverUrl.toHttpUrlOrNull()
        if (known != null && withContext(Dispatchers.IO) { onHomeNetwork(known.host) && probe(serverUrl.trimEnd('/')) == null }) return true
        if (id.isBlank()) return false
        val info = try { serverInfo(id) } catch (_: IOException) { return false }
        return firstAnswering(directCandidates(info.copy(hosts = emptyList(), smartHost = null)), mutableListOf()) != null
    }

    /** Asks QuickConnect about an ID; follows it to the regional server it names, if it does. */
    suspend fun serverInfo(id: String): ServerInfo {
        var url = controlUrl
        repeat(2) {
            val answers = post(url, id)
            val ok = answers.filter { it.int("errno") == 0 }
            if (ok.isNotEmpty()) return parse(ok)
            val site = answers.firstNotNullOfOrNull { (it["sites"] as? JsonArray)?.firstOrNull()?.str() }
            if (site.isNullOrBlank()) return@repeat
            url = siteUrl(site)
        }
        throw ApiException(0, "QuickConnect doesn't know the ID \"$id\". You'll find it in DSM under Control Panel, External Access, QuickConnect.")
    }

    private suspend fun post(url: String, id: String): List<JsonObject> = withContext(Dispatchers.IO) {
        val body = buildJsonArray {
            for (service in listOf("dsm_portal_https", "dsm_portal")) add(buildJsonObject {
                put("version", 1); put("command", "get_server_info"); put("stop_when_error", false)
                put("stop_when_success", false); put("id", service); put("serverID", id); put("is_gofile", false)
            })
        }
        val request = Request.Builder().url(url).post(body.toString().toRequestBody("application/json".toMediaType())).build()
        try {
            control.newCall(request).execute().use { r ->
                if (!r.isSuccessful) throw ApiException(0, "QuickConnect isn't answering right now (${r.code}). Try again in a minute.")
                when (val e = json.parseToJsonElement(r.body.string())) {
                    is JsonArray -> e.mapNotNull { it as? JsonObject }
                    is JsonObject -> listOf(e)
                    else -> emptyList()
                }
            }
        } catch (e: IOException) {
            if (e is ApiException) throw e
            throw ApiException(0, "Can't reach QuickConnect. Check the phone's internet connection.")
        }
    }

    internal fun parse(answers: List<JsonObject>): ServerInfo {
        var info = ServerInfo()
        for (a in answers) {
            val server = a["server"] as? JsonObject
            val service = a["service"] as? JsonObject
            val smart = a["smartdns"] as? JsonObject
            val port = service?.int("port")
            val ext = service?.int("ext_port")?.takeIf { it > 0 && it != port }
            info = info.copy(
                lanIps = (info.lanIps + (server?.get("interface") as? JsonArray).orEmpty()
                    .mapNotNull { (it as? JsonObject)?.get("ip")?.str() }.filter(::isPrivate)).distinct(),
                hosts = (info.hosts + listOfNotNull(server?.get("fqdn")?.str(), server?.get("ddns")?.str())
                    .filter { it.isNotBlank() && it != "NULL" }).distinct(),
                smartLan = (info.smartLan + (smart?.get("lan") as? JsonArray).orEmpty().mapNotNull { it.str() }
                    .filter { it.isNotBlank() && !it.startsWith("syn4-") }).distinct(),
                smartHost = info.smartHost ?: smart?.get("host")?.str()?.takeIf { it.isNotBlank() && it != "NULL" },
            )
            when (a["id"]?.str() ?: if (port == 5001) "dsm_portal_https" else "dsm_portal") {
                "dsm_portal_https" -> info = info.copy(httpsPort = port ?: info.httpsPort, httpsExtPort = ext)
                "dsm_portal" -> info = info.copy(httpPort = port ?: info.httpPort)
            }
        }
        return info
    }

    /** The ways to try, best first. */
    internal fun directCandidates(info: ServerInfo): List<String> = buildList {
        val publicPort = info.httpsExtPort ?: info.httpsPort
        info.lanIps.forEach { add("http://$it:$hearthPort") } // Hearth itself, at home
        info.lanIps.forEach { add("http://$it/hearth") } // Web Station's own port, at home
        info.smartLan.forEach { add("https://$it:${info.httpsPort}/hearth") } // DSM at home, by a name with a certificate
        info.lanIps.forEach { add("http://$it:${info.httpPort}/hearth") } // DSM at home
        info.hosts.forEach { add("https://$it:$publicPort/hearth") } // DSM by its public name
        info.smartHost?.let { add("https://$it:$publicPort/hearth") }
    }.distinct()

    /** Tries all at once and returns the best one that turned out to be Hearth; notes why the others didn't. */
    private suspend fun firstAnswering(candidates: List<String>, tried: MutableList<Pair<String, String>>): String? = coroutineScope {
        val results = candidates.map { c -> async(Dispatchers.IO) { c to probe(c) } }.awaitAll()
        results.forEach { (c, why) -> if (why != null) tried += c to why }
        results.firstOrNull { it.second == null }?.first
    }

    /** Null when Hearth answers at base; otherwise what happened, in a few words. */
    private fun probe(base: String): String? = try {
        probeHttp.newCall(Request.Builder().url("$base/api/hearth/config").build()).execute().use { r ->
            when {
                !r.isSuccessful -> "answered ${r.code}, not Hearth"
                (json.parseToJsonElement(r.body.string()) as? JsonObject)?.containsKey("signupEnabled") == true -> null
                else -> "answered, but not as Hearth"
            }
        }
    } catch (e: Exception) {
        val m = (e.message ?: "").lowercase() + " " + (e.cause?.message ?: "").lowercase()
        when {
            "eperm" in m || "operation not permitted" in m || e is SecurityException -> BLOCKED
            e is java.net.SocketTimeoutException || "timeout" in m -> "no answer"
            e is java.net.ConnectException || "refused" in m -> "refused"
            e is javax.net.ssl.SSLException || "certificate" in m || "hostname" in m -> "its certificate wasn't accepted"
            e is java.net.UnknownHostException -> "name not found"
            e is kotlinx.serialization.SerializationException -> "answered with a web page, not Hearth"
            else -> "failed (${e.message?.take(80) ?: "no reason given"})"
        }
    }

    companion object {
        /** What probe says when Android blocks the home network (Android 17's local network permission). */
        const val BLOCKED = "blocked by Android (local network permission)"

        private val ID = Regex("^[a-z0-9][a-z0-9-]{1,62}$")

        /**
         * The QuickConnect ID in what someone typed as the server, or null when
         * it is an ordinary address: "myhome", "quickconnect.to/myhome",
         * "https://myhome.quickconnect.to".
         */
        fun idFrom(input: String): String? {
            val a = input.trim().lowercase().removePrefix("https://").removePrefix("http://").trimEnd('/')
            Regex("^(?:[a-z]+\\.)?quickconnect\\.(?:to|cn)/([^/?#]+)").find(a)?.let { m -> return m.groupValues[1].takeIf { ID.matches(it) } }
            Regex("^([a-z0-9-]+)\\.quickconnect\\.(?:to|cn)$").find(a)?.let { m -> return m.groupValues[1].takeIf { ID.matches(it) && it != "global" } }
            return a.takeIf { ID.matches(it) && !it.all(Char::isDigit) }
        }

        fun isSynologyHost(host: String): Boolean {
            val h = host.lowercase()
            return h == "quickconnect.to" || h.endsWith(".quickconnect.to") || h == "quickconnect.cn" || h.endsWith(".quickconnect.cn")
        }

        /** <ID>.quickconnect.to: Synology's page for this NAS, which works out where to go. */
        fun ownHost(host: String, id: String): Boolean {
            val h = host.lowercase()
            return id.isNotEmpty() && (h == "$id.quickconnect.to" || h == "$id.quickconnect.cn")
        }

        /**
         * Whether Synology's page has moved on to the NAS: a home or public
         * address of its own, a direct name (….direct.quickconnect.to) or a relay
         * (<ID>.<relay>.quickconnect.to). Not quickconnect.to itself, and not
         * <ID>.quickconnect.to, where the page is still working it out.
         */
        fun arrived(host: String, id: String): Boolean {
            val h = host.lowercase()
            if (!isSynologyHost(h)) return true
            if (id.isEmpty() || ownHost(h, id)) return false
            val labels = h.split('.')
            return labels.size >= 4 && (labels[0] == id || id in labels)
        }

        internal fun isPrivate(ip: String): Boolean {
            val p = ip.split('.').mapNotNull { it.toIntOrNull() }
            if (p.size != 4) return false
            return p[0] == 10 || p[0] == 127 || (p[0] == 172 && p[1] in 16..31) || (p[0] == 192 && p[1] == 168)
        }

        /**
         * Whether every address behind this name is one on a home network.
         * Tailscale's (100.64.0.0/10) aren't: they work from anywhere.
         */
        internal fun onHomeNetwork(host: String): Boolean {
            val found = try { java.net.InetAddress.getAllByName(host) } catch (_: Exception) { return false }
            return found.isNotEmpty() && found.all { a ->
                a.isSiteLocalAddress || a.isLinkLocalAddress || a.isLoopbackAddress ||
                    (a is java.net.Inet6Address && (a.address[0].toInt() and 0xfe) == 0xfc) // fc00::/7
            }
        }

        internal fun originOf(url: String): String {
            val m = Regex("^(https?://[^/?#]+)").find(url.trim()) ?: return url.trimEnd('/')
            return m.groupValues[1]
        }

        private fun JsonElement.str(): String? = (this as? JsonPrimitive)?.contentOrNull
        private fun JsonObject.int(key: String): Int? = (this[key] as? JsonPrimitive)?.contentOrNull?.toIntOrNull()
    }
}
