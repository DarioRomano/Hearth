package app.hearth.data.remote

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.onSubscription
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.sse.EventSource
import okhttp3.sse.EventSourceListener
import okhttp3.sse.EventSources
import java.io.IOException
import java.util.concurrent.TimeUnit

/** Where the session lives between launches: the server address, token and signed-in user. */
interface SessionStore {
    /** Where Hearth answered last; with a QuickConnect ID, found from it. */
    var serverUrl: String
    var token: String
    var userJson: String
    /** The NAS's QuickConnect ID, when the server was given as one; else empty. */
    var quickConnectId: String
}

class InMemorySessionStore : SessionStore {
    override var serverUrl = ""
    override var token = ""
    override var userJson = ""
    override var quickConnectId = ""
}

/** A failure reported by the Hearth server, with a message a person can act on. */
class ApiException(val status: Int, message: String) : IOException(message)

/** What came of signing in with a DSM account. */
sealed interface DsmAnswer {
    data object SignedIn : DsmAnswer
    /** DSM wants the 2-factor code too. */
    data object NeedsCode : DsmAnswer
    /** The DSM account is fine, but no Hearth account goes with it yet. */
    data class FirstTime(val ticket: String, val username: String, val signupEnabled: Boolean) : DsmAnswer
}

/** The signed-in account, as the server last described it. */
data class AuthUser(
    val id: String,
    val name: String,
    val email: String,
    val household: String?,
    /** "fridge", "ledger" or "strawberry"; empty for the default. */
    val theme: String = "",
    val hidePets: Boolean = false,
)

/**
 * A small client for the Hearth server (PocketBase plus the /api/hearth
 * routes). Reads are kept live with PocketBase's realtime stream: any change
 * to a collection makes the flows that read it fetch again.
 */
class PocketBase(
    private val store: SessionStore,
    http: OkHttpClient = OkHttpClient(),
    private val log: (String, Throwable?) -> Unit = { _, _ -> },
    /** Finds the server from a QuickConnect ID; tests pass their own. */
    quickConnect: ((OkHttpClient) -> QuickConnect)? = { QuickConnect(it) },
) {
    val json = Json { ignoreUnknownKeys = true; explicitNulls = false }
    private val http = http.newBuilder().connectTimeout(10, TimeUnit.SECONDS).readTimeout(90, TimeUnit.SECONDS).build()
    private val streamHttp = this.http.newBuilder().readTimeout(0, TimeUnit.SECONDS).build()
    /** Never follows a redirect, which could lead a password elsewhere. */
    private val encryptedHttp = this.http.newBuilder().followRedirects(false).followSslRedirects(false).build()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val quickConnect = quickConnect?.invoke(this.http)
    private val resolving = kotlinx.coroutines.sync.Mutex()
    @Volatile private var resolvedAt = 0L

    private val _user = MutableStateFlow(store.userJson.takeIf { it.isNotBlank() }?.let { parseUser(json.parseToJsonElement(it).jsonObject) })
    /** Null when signed out. */
    val user: StateFlow<AuthUser?> = _user.asStateFlow()

    private val _online = MutableStateFlow(true)
    /** False after the server could not be reached, until it can be again. */
    val online: StateFlow<Boolean> = _online.asStateFlow()

    val serverUrl: String get() = store.serverUrl
    /** The QuickConnect ID the app connects with, or "". */
    val quickConnectId: String get() = store.quickConnectId

    /** Whether the phone is on the home network: Hearth answers at an address there. */
    suspend fun atHome(): Boolean = quickConnect?.atHome(store.serverUrl, store.quickConnectId) ?: false

    // ---- HTTP ----

    private fun base(): HttpUrl = store.serverUrl.toHttpUrlOrNull()
        ?: throw ApiException(0, "Set the address of your Hearth server first.")

    private fun url(path: String, query: Map<String, String> = emptyMap()): HttpUrl {
        val b = base().newBuilder()
        path.trimStart('/').split('/').forEach { b.addPathSegment(it) }
        query.forEach { (k, v) -> b.addQueryParameter(k, v) }
        return b.build()
    }

    suspend fun send(method: String, path: String, body: RequestBody? = null, query: Map<String, String> = emptyMap()): JsonElement? {
        fun request() = Request.Builder().url(url(path, query)).method(method, body ?: if (method == "GET" || method == "DELETE") null else EMPTY_JSON)
            .apply { if (store.token.isNotBlank()) header("Authorization", store.token) }
            .build()
        val response = try {
            withContext(Dispatchers.IO) { http.newCall(request()).execute() }
        } catch (e: IOException) {
            if (blockedByAndroid(e)) {
                _online.value = false
                throw ApiException(0, "Android isn't letting Hearth reach devices on your home network. Allow it under " +
                    "Settings, Apps, Hearth, Permissions, Nearby devices.")
            }
            // With QuickConnect the way to the NAS changes, e.g. on leaving home: find it again, once.
            val retried = if (store.quickConnectId.isNotBlank() && reresolve()) {
                runCatching { withContext(Dispatchers.IO) { http.newCall(request()).execute() } }.getOrNull()
            } else null
            if (retried == null) {
                _online.value = false
                throw ApiException(0, if (store.quickConnectId.isNotBlank())
                    "Can't reach your NAS through QuickConnect (${store.quickConnectId}). Check the phone's connection and that the NAS is on."
                else "Can't reach the Hearth server at ${store.serverUrl}. Check that you're on the home network and the NAS is on.")
            }
            retried
        }
        _online.value = true
        // Reading the answer can fail too (the connection drops halfway, or something
        // other than Hearth answers): say so, like any other failure, rather than crash.
        return try {
            response.use { handle(it) }
        } catch (e: ApiException) {
            throw e
        } catch (e: IOException) {
            throw ApiException(0, "The connection to the Hearth server broke off. Try again.")
        } catch (e: kotlinx.serialization.SerializationException) {
            // QuickConnect's relay answers with its own page once its session runs out:
            // find the way to the NAS again, once, and repeat the request there.
            if (store.quickConnectId.isNotBlank() && reresolve()) return send(method, path, body, query)
            throw ApiException(response.code, "Something other than Hearth answered at ${store.serverUrl}.")
        }
    }

    /**
     * A GET in the background that the server may take minutes to answer.
     * Unlike [send] it ends at once when cancelled, and a failure doesn't
     * tell the screens that the server can't be reached.
     */
    suspend fun poll(path: String, query: Map<String, String>): JsonElement? {
        while (true) {
            val request = Request.Builder().url(url(path, query)).header("Authorization", store.token).build()
            val why = try {
                val call = http.newCall(request)
                return kotlinx.coroutines.coroutineScope {
                    // Closes the connection when this is cancelled, which ends the blocking read.
                    val hangUp = launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
                        try { kotlinx.coroutines.awaitCancellation() } finally { call.cancel() }
                    }
                    try {
                        withContext(Dispatchers.IO) { call.execute().use { handle(it) } }
                    } finally {
                        hangUp.cancel()
                    }
                }
            } catch (e: ApiException) {
                throw e
            } catch (e: IOException) {
                e.message
            } catch (e: kotlinx.serialization.SerializationException) {
                "something other than Hearth answered"
            }
            currentCoroutineContext().ensureActive()
            // With QuickConnect the way to the NAS may have changed: find it and ask there.
            if (store.quickConnectId.isBlank() || !reresolve()) throw ApiException(0, "No answer from ${store.serverUrl}: $why")
        }
    }

    /** Android 17's local network protection refuses the connection, rather than the NAS. */
    private fun blockedByAndroid(e: Throwable): Boolean {
        val m = (e.message.orEmpty() + " " + e.cause?.message.orEmpty()).lowercase()
        return "eperm" in m || "operation not permitted" in m
    }

    /** Looks up the QuickConnect ID again; true if that found a different way to the server. */
    private suspend fun reresolve(): Boolean {
        val qc = quickConnect ?: return false
        val before = store.serverUrl
        resolving.withLock {
            if (store.serverUrl != before) return true // another call just did it
            if (System.currentTimeMillis() - resolvedAt < 20_000) return false
            resolvedAt = System.currentTimeMillis()
            val found = runCatching { qc.resolve(store.quickConnectId) }.onFailure { log("QuickConnect lookup failed", it) }.getOrNull()
                ?: return false
            if (found == before) return false
            store.serverUrl = found
            restartRealtime()
            return true
        }
    }

    suspend fun sendJson(method: String, path: String, body: JsonElement): JsonElement? =
        send(method, path, json.encodeToString(JsonElement.serializer(), body).toRequestBody(JSON))

    private fun handle(response: Response): JsonElement? {
        val text = response.body.string()
        if (response.isSuccessful) return text.takeIf { it.isNotBlank() }?.let { json.parseToJsonElement(it) }
        if (response.code == 401 && store.token.isNotBlank()) signOut()
        throw ApiException(response.code, errorMessage(response.code, text))
    }

    private fun errorMessage(code: Int, text: String): String {
        val obj = runCatching { json.parseToJsonElement(text).jsonObject }.getOrNull()
        val fields = obj?.get("data") as? JsonObject
        val fieldErrors = fields?.entries?.mapNotNull { (field, v) ->
            (v as? JsonObject)?.get("message")?.jsonPrimitive?.contentOrNull?.let { "$field: $it" }
        }.orEmpty()
        if (fieldErrors.isNotEmpty()) return fieldErrors.joinToString(". ")
        return obj?.get("message")?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
            ?: "The server answered $code."
    }

    // ---- Records ----

    suspend fun list(collection: String, filter: String? = null, sort: String? = null): List<JsonObject> {
        val all = mutableListOf<JsonObject>()
        var page = 1
        while (true) {
            val q = buildMap {
                put("page", page.toString()); put("perPage", "500"); put("skipTotal", "1")
                filter?.let { put("filter", it) }; sort?.let { put("sort", it) }
            }
            val items = send("GET", "api/collections/$collection/records", query = q)!!.jsonObject["items"]!!.jsonArray
            all += items.map { it.jsonObject }
            if (items.size < 500) return all
            page++
        }
    }

    /** Null when the record doesn't exist or isn't visible to this user. */
    suspend fun getOne(collection: String, id: String): JsonObject? = try {
        send("GET", "api/collections/$collection/records/$id")?.jsonObject
    } catch (e: ApiException) {
        if (e.status == 404 || e.status == 403) null else throw e
    }

    suspend fun create(collection: String, fields: JsonObject): JsonObject =
        sendJson("POST", "api/collections/$collection/records", fields)!!.jsonObject

    suspend fun create(collection: String, body: RequestBody): JsonObject =
        send("POST", "api/collections/$collection/records", body)!!.jsonObject

    suspend fun update(collection: String, id: String, fields: JsonObject): JsonObject =
        sendJson("PATCH", "api/collections/$collection/records/$id", fields)!!.jsonObject

    suspend fun update(collection: String, id: String, body: RequestBody): JsonObject =
        send("PATCH", "api/collections/$collection/records/$id", body)!!.jsonObject

    suspend fun delete(collection: String, id: String) {
        send("DELETE", "api/collections/$collection/records/$id")
    }

    /** POST to one of the Hearth routes (server/hearth/routes.go). */
    suspend fun hearth(path: String, body: JsonObject = JsonObject(emptyMap())): JsonElement? =
        sendJson("POST", "api/hearth/${path.trimStart('/')}", body)

    suspend fun hearth(path: String, body: RequestBody): JsonElement? =
        send("POST", "api/hearth/${path.trimStart('/')}", body)

    fun fileUrl(record: JsonObject, filename: String, thumb: String? = null): String {
        val collection = record["collectionId"]!!.jsonPrimitive.content
        val id = record["id"]!!.jsonPrimitive.content
        return url("api/files/$collection/$id/$filename", thumb?.let { mapOf("thumb" to it) } ?: emptyMap()).toString()
    }

    /** Downloads a file such as a recipe photo. */
    suspend fun download(fileUrl: String): ByteArray = withContext(Dispatchers.IO) {
        http.newCall(Request.Builder().url(fileUrl).build()).execute().use { r ->
            if (!r.isSuccessful) throw ApiException(r.code, "Couldn't load the photo.")
            r.body.bytes()
        }
    }

    // ---- Auth ----

    /**
     * Points the app at a server: an address such as "192.168.1.20:8090" or
     * "https://nas.example.com:5001/hearth", or a QuickConnect ID, which is
     * looked up here.
     */
    suspend fun setServer(address: String) {
        val id = QuickConnect.idFrom(address)
        if (id != null) {
            val qc = quickConnect ?: throw ApiException(0, "QuickConnect isn't available in this build.")
            if (id == store.quickConnectId && store.serverUrl.isNotBlank()) return
            val found = qc.resolve(id)
            signOut()
            store.quickConnectId = id
            store.serverUrl = found
            return
        }
        val normalized = normalizeServerUrl(address)
        if (normalized != store.serverUrl || store.quickConnectId.isNotBlank()) {
            signOut()
            store.quickConnectId = ""
            store.serverUrl = normalized
        }
    }

    suspend fun signIn(email: String, password: String) {
        val r = sendJson("POST", "api/collections/users/auth-with-password",
            buildJsonObject { put("identity", email.trim()); put("password", password) })!!.jsonObject
        saveAuth(r)
    }

    /**
     * Signs in with a DSM account (server/hearth/dsm.go). The first time one
     * is used, the answer is a ticket to connect it to a Hearth account with.
     */
    suspend fun dsmSignIn(username: String, password: String, code: String): DsmAnswer =
        dsmAnswer(sendEncrypted("api/hearth/dsm/sign-in", dsmBody(username, password, code)), username)

    /** Makes a new Hearth account for the DSM account, and signs in. */
    suspend fun dsmCreate(ticket: String, name: String) =
        saveAuth(sendEncrypted("api/hearth/dsm/create", buildJsonObject { put("ticket", ticket); put("name", name.trim()) }))

    /** Connects a DSM account to an existing Hearth account, and signs in to it. */
    suspend fun dsmConnect(ticket: String, email: String, password: String) {
        val auth = sendEncrypted("api/collections/users/auth-with-password",
            buildJsonObject { put("identity", email.trim()); put("password", password) })
        sendEncrypted("api/hearth/dsm/link", buildJsonObject { put("ticket", ticket) }, token = auth.str("token"))
        saveAuth(auth)
    }

    /** Connects a DSM account to the account signed in here; true once done, false when a code is needed. */
    suspend fun dsmLink(username: String, password: String, code: String): Boolean =
        !sendEncrypted("api/hearth/dsm/link", dsmBody(username, password, code), token = store.token).bool("needsCode")

    private fun dsmBody(username: String, password: String, code: String) = buildJsonObject {
        put("username", username.trim()); put("password", password); put("code", code.trim())
    }

    private fun dsmAnswer(r: JsonObject, username: String): DsmAnswer = when {
        r.bool("needsCode") -> DsmAnswer.NeedsCode
        r["token"] != null -> { saveAuth(r); DsmAnswer.SignedIn }
        else -> DsmAnswer.FirstTime(r.str("ticket"), r.str("username").ifBlank { username.trim() }, r.bool("signupEnabled"))
    }

    /** The server's address when it's encrypted; else, with a QuickConnect ID, an encrypted way to it. */
    private suspend fun encryptedUrl(): HttpUrl {
        val now = base()
        if (now.isHttps) return now
        val qc = quickConnect
        if (qc == null || store.quickConnectId.isBlank()) throw ApiException(0,
            "Your DSM password should only travel encrypted, and this server address isn't. Enter your NAS's QuickConnect ID or an https address instead.")
        return qc.resolveEncrypted(store.quickConnectId).toHttpUrlOrNull()?.takeIf { it.isHttps }
            ?: throw ApiException(0, "Couldn't find an encrypted way to your NAS.")
    }

    /**
     * POSTs something that must not cross any network unencrypted. The rest of
     * the app goes on at the usual address: the session is good at all of them.
     */
    private suspend fun sendEncrypted(path: String, body: JsonObject, token: String = ""): JsonObject {
        val url = encryptedUrl().newBuilder().apply { path.split('/').forEach { addPathSegment(it) } }.build()
        val request = Request.Builder().url(url).post(body.toString().toRequestBody(JSON))
            .apply { if (token.isNotBlank()) header("Authorization", token) }.build()
        try {
            return withContext(Dispatchers.IO) {
                encryptedHttp.newCall(request).execute().use { r ->
                    val text = r.body.string()
                    if (r.code == 404 && path.startsWith("api/hearth/dsm/"))
                        throw ApiException(404, "Hearth on the NAS is too old for this. Update it in Package Center first.")
                    if (!r.isSuccessful) throw ApiException(r.code, errorMessage(r.code, text))
                    json.parseToJsonElement(text).jsonObject
                }
            }
        } catch (e: ApiException) {
            throw e
        } catch (e: IOException) {
            throw ApiException(0, "Can't reach your NAS over an encrypted connection. Try again.")
        } catch (e: IllegalArgumentException) { // not JSON, or not an object
            throw ApiException(0, "Something other than Hearth answered at ${url.host}.")
        }
    }

    suspend fun register(name: String, email: String, password: String) {
        sendJson("POST", "api/collections/users/records", buildJsonObject {
            put("name", name.trim()); put("email", email.trim()); put("password", password); put("passwordConfirm", password)
        })
        signIn(email, password)
    }

    /** Fetches the account again, e.g. after joining a household. */
    suspend fun refreshAuth() {
        if (store.token.isBlank()) return
        saveAuth(sendJson("POST", "api/collections/users/auth-refresh", JsonObject(emptyMap()))!!.jsonObject)
    }

    fun signOut() {
        store.token = ""
        store.userJson = ""
        _user.value = null
        restartRealtime()
    }

    private fun saveAuth(r: JsonObject) {
        val record = r["record"]!!.jsonObject
        store.token = r["token"]!!.jsonPrimitive.content
        store.userJson = record.toString()
        _user.value = parseUser(record)
        restartRealtime()
    }

    private fun parseUser(o: JsonObject) = AuthUser(
        id = o.str("id"), name = o.str("name"), email = o.str("email"), household = o.str("household").ifBlank { null },
        theme = o.str("theme"), hidePets = o.bool("hide_pets"),
    )

    // ---- Realtime ----

    private val changes = MutableSharedFlow<String>(extraBufferCapacity = 64)
    private var watchers = 0
    private var source: EventSource? = null
    private var reconnect: Job? = null
    private val lock = Any()

    /**
     * Emits [fetch]'s result now and again whenever one of [collections]
     * changes on the server. While the server can't be reached it keeps the
     * last result and tries again when the connection is back.
     */
    @OptIn(FlowPreview::class)
    fun <T> observe(vararg collections: String, fetch: suspend () -> T): Flow<T> = flow {
        watch(+1)
        try {
            changes.onSubscription { emit(ALL) }
                .filter { it == ALL || it in collections }
                .debounce(60)
                .collect {
                    val result = try {
                        Result.success(fetch())
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        // Whatever went wrong (no connection, an answer that can't be read),
                        // keep showing the last result; the next change or reconnect fetches
                        // again. An error here must never reach the screen's coroutine: that
                        // would close the app.
                        log("Fetching ${collections.joinToString()} failed: ${e.message}", e)
                        null
                    }
                    result?.let { emit(it.getOrThrow()) }
                }
        } finally {
            watch(-1)
        }
    }.distinctUntilChanged()

    private fun watch(delta: Int) = synchronized(lock) {
        watchers += delta
        if (watchers > 0 && source == null && reconnect == null) connect()
        if (watchers == 0) {
            reconnect?.cancel(); reconnect = null
            source?.cancel(); source = null
        }
    }

    private fun restartRealtime() = synchronized(lock) {
        reconnect?.cancel(); reconnect = null
        source?.cancel(); source = null
        if (watchers > 0) connect()
    }

    private fun connect() {
        if (store.token.isBlank() || store.serverUrl.isBlank()) return
        val request = runCatching { Request.Builder().url(url("api/realtime")).header("Accept", "text/event-stream").build() }
            .getOrNull() ?: return
        source = EventSources.createFactory(streamHttp).newEventSource(request, object : EventSourceListener() {
            override fun onEvent(eventSource: EventSource, id: String?, type: String?, data: String) {
                if (type == "PB_CONNECT") {
                    val clientId = runCatching { json.parseToJsonElement(data).jsonObject.str("clientId") }.getOrDefault("")
                    scope.launch { subscribe(eventSource, clientId) }
                } else if (type != null) {
                    changes.tryEmit(type.substringBefore('/'))
                }
            }

            override fun onClosed(eventSource: EventSource) = retry(eventSource, null)
            override fun onFailure(eventSource: EventSource, t: Throwable?, response: Response?) = retry(eventSource, t)
        })
    }

    private suspend fun subscribe(eventSource: EventSource, clientId: String) {
        try {
            sendJson("POST", "api/realtime", buildJsonObject {
                put("clientId", clientId)
                putJsonArray("subscriptions") { TOPICS.forEach { add(kotlinx.serialization.json.JsonPrimitive("$it/*")) } }
            })
            changes.emit(ALL) // catch up on anything missed while disconnected
        } catch (e: Exception) {
            log("Realtime subscribe failed", e)
            eventSource.cancel()
            retry(eventSource, e)
        }
    }

    private fun retry(eventSource: EventSource, t: Throwable?) = synchronized(lock) {
        if (source !== eventSource) return@synchronized // replaced or stopped on purpose
        source = null
        if (t != null) log("Realtime connection lost", t)
        if (watchers > 0) {
            reconnect = scope.launch {
                delay(if (t == null) 500 else 5_000)
                synchronized(lock) { reconnect = null; if (watchers > 0 && source == null) connect() }
            }
        }
    }

    companion object {
        /** Not a collection: tells observers to fetch everything again. */
        const val ALL = "*"
        val TOPICS = listOf(
            "users", "households", "lists", "items", "notes", "recipes", "pantry", "activity",
            "meals", "meal_votes", "purchases", "friendships", "sent_recipes", "receipts", "cookings", "recipe_ratings",
            "recipe_drafts",
        )
        private val JSON = "application/json".toMediaType()
        private val EMPTY_JSON = "{}".toRequestBody(JSON)

        fun normalizeServerUrl(address: String): String {
            val a = address.trim().trimEnd('/')
            if (a.isEmpty()) return ""
            return if (a.startsWith("http://") || a.startsWith("https://")) a else "http://$a"
        }

        /** A PocketBase filter string literal. */
        fun quote(value: String): String = "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\""
    }
}

internal fun JsonObject.str(key: String): String = (this[key] as? kotlinx.serialization.json.JsonPrimitive)?.contentOrNull.orEmpty()
internal fun JsonObject.bool(key: String): Boolean = str(key) == "true"
internal fun JsonObject.strings(key: String): List<String> =
    (this[key] as? JsonArray)?.mapNotNull { (it as? kotlinx.serialization.json.JsonPrimitive)?.contentOrNull }.orEmpty()
