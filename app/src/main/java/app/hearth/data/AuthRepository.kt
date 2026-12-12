package app.hearth.data

import app.hearth.data.remote.AuthUser
import app.hearth.data.remote.PocketBase
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

class AuthRepository(private val pb: PocketBase) {
    /** The signed-in account, or null. */
    val user: StateFlow<AuthUser?> = pb.user
    val online: StateFlow<Boolean> = pb.online
    val serverUrl: String get() = pb.serverUrl
    /** The QuickConnect ID the app connects with, or "". */
    val quickConnectId: String get() = pb.quickConnectId

    /** The server as people know it: the QuickConnect ID, or the address. */
    val serverLabel: String get() = quickConnectId.ifBlank { serverUrl.removePrefix("http://") }

    suspend fun signIn(server: String, email: String, password: String) {
        pb.setServer(server)
        pb.signIn(email, password)
    }

    suspend fun register(server: String, displayName: String, email: String, password: String) {
        pb.setServer(server)
        pb.register(displayName, email, password)
    }

    /** Picks up changes to the account made elsewhere, such as leaving the household. */
    suspend fun refresh() = pb.refreshAuth()

    suspend fun rename(uid: String, name: String) {
        pb.update("users", uid, kotlinx.serialization.json.buildJsonObject { put("name", kotlinx.serialization.json.JsonPrimitive(name.trim())) })
        pb.refreshAuth()
    }

    /** The look (theme) and whether the cats roam, saved on the account. */
    suspend fun setLook(uid: String, theme: String? = null, hidePets: Boolean? = null) {
        pb.update("users", uid, kotlinx.serialization.json.buildJsonObject {
            theme?.let { put("theme", kotlinx.serialization.json.JsonPrimitive(it)) }
            hidePets?.let { put("hide_pets", kotlinx.serialization.json.JsonPrimitive(it)) }
        })
        pb.refreshAuth()
    }

    /** What the server offers: recipe scanning (with Claude or Gemini), and open sign-up. */
    suspend fun serverConfig(): ServerConfig {
        val o = pb.send("GET", "api/hearth/config")!!.jsonObject
        return ServerConfig(
            scanEnabled = o["scanEnabled"]?.jsonPrimitive?.content == "true",
            scanWith = o["scanWith"]?.jsonPrimitive?.content.orEmpty().ifBlank { "Claude" },
            signupEnabled = o["signupEnabled"]?.jsonPrimitive?.content == "true",
            serverUpdate = (o["serverUpdate"] as? kotlinx.serialization.json.JsonPrimitive)?.content,
        )
    }

    fun signOut() = pb.signOut()
}

/** [scanWith] names the service that reads photos on the server: "Claude" or "Gemini". */
data class ServerConfig(
    val scanEnabled: Boolean, val signupEnabled: Boolean, val scanWith: String = "Claude",
    /** The newest Hearth, when the NAS runs an older one. */
    val serverUpdate: String? = null,
)
