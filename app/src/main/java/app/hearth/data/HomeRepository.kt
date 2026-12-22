package app.hearth.data

import app.hearth.data.remote.PocketBase
import app.hearth.data.remote.str
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** One of the household's things in Home Assistant (server/hearth/homeassistant.go). */
@Serializable
data class Device(
    val id: String = "", val entity: String = "", val name: String = "", val icon: String = "", val kind: String = "",
    val text: String = "", val on: Boolean = false, val available: Boolean = true, val action: String? = null,
    val target: Double? = null, val step: Double = 0.5,
)

@Serializable
data class HomeState(val enabled: Boolean = false, val error: String? = null, val devices: List<Device> = emptyList())

/** Home Assistant through Hearth: no Home Assistant app needed. */
class HomeRepository(private val pb: PocketBase) {
    /** The household's devices, looked at again every few seconds while someone watches. */
    fun home(): Flow<HomeState> = flow {
        while (true) {
            runCatching { pb.send("GET", "api/hearth/home")?.let { pb.json.decodeFromJsonElement(HomeState.serializer(), it) } }
                .getOrNull()?.let { emit(it) }
            delay(5_000)
        }
    }

    suspend fun available(): List<Device> =
        pb.send("GET", "api/hearth/home/available")?.let { pb.json.decodeFromJsonElement(ListSerializer(Device.serializer()), it) }.orEmpty()

    /** Adds one; its new id. */
    suspend fun add(entity: String): String = pb.hearth("home/devices", buildJsonObject { put("entity", entity) })?.let { (it as? kotlinx.serialization.json.JsonObject)?.str("id") }.orEmpty()

    /** A tap: switch or run it; a thermostat by [change] degrees. */
    suspend fun act(device: Device, change: Double? = null) {
        pb.hearth("home/${device.id}/act", buildJsonObject { change?.let { put("change", it) } })
    }

    suspend fun rename(device: Device, name: String, icon: String) {
        pb.update("devices", device.id, buildJsonObject { put("name", name.trim()); put("icon", icon.trim()) })
    }

    suspend fun remove(device: Device) = pb.delete("devices", device.id)
}
