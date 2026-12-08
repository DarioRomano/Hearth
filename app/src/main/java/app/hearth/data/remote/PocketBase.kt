package app.hearth.data.remote

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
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
    var serverUrl: String
    var token: String
    var userJson: String
}

class InMemorySessionStore : SessionStore {
    override var serverUrl = ""
    override var token = ""
    override var userJson = ""
}

/** A failure reported by the Hearth server, with a message a person can act on. */
class ApiException(val status: Int, message: String) : IOException(message)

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
) {
    val json = Json { ignoreUnknownKeys = true; explicitNulls = false }
    private val http = http.newBuilder().connectTimeout(10, TimeUnit.SECONDS).readTimeout(90, TimeUnit.SECONDS).build()
    private val streamHttp = this.http.newBuilder().readTimeout(0, TimeUnit.SECONDS).build()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _user = MutableStateFlow(store.userJson.takeIf { it.isNotBlank() }?.let { parseUser(json.parseToJsonElement(it).jsonObject) })
    /** Null when signed out. */
    val user: StateFlow<AuthUser?> = _user.asStateFlow()

    private val _online = MutableStateFlow(true)
    /** False after the server could not be reached, until it can be again. */
    val online: StateFlow<Boolean> = _online.asStateFlow()

    val serverUrl: String get() = store.serverUrl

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
        val request = Request.Builder().url(url(path, query)).method(method, body ?: if (method == "GET" || method == "DELETE") null else EMPTY_JSON)
            .apply { if (store.token.isNotBlank()) header("Authorization", store.token) }
            .build()
        val response = try {
            withContext(Dispatchers.IO) { http.newCall(request).execute() }
        } catch (e: IOException) {
            _online.value = false
            throw ApiException(0, "Can't reach the Hearth server at ${store.serverUrl}. Check that you're on the home network and the NAS is on.")
        }
        _online.value = true
        return response.use { handle(it) }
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

    /** Points the app at a server, e.g. "192.168.1.20:8090" or "http://nas.local:8090". */
    fun setServer(address: String) {
        val normalized = normalizeServerUrl(address)
        if (normalized != store.serverUrl) {
            signOut()
            store.serverUrl = normalized
        }
    }

    suspend fun signIn(email: String, password: String) {
        val r = sendJson("POST", "api/collections/users/auth-with-password",
            buildJsonObject { put("identity", email.trim()); put("password", password) })!!.jsonObject
        saveAuth(r)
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
                    try {
                        emit(fetch())
                    } catch (e: ApiException) {
                        // Keep showing the last result; the next change or reconnect fetches again.
                        log("Fetching ${collections.joinToString()} failed: ${e.message}", e)
                    }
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
        val TOPICS = listOf("users", "households", "lists", "items", "notes", "recipes", "pantry", "activity")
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
