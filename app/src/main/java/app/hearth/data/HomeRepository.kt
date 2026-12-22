package app.hearth.data

import app.hearth.data.remote.PocketBase
import app.hearth.data.remote.str
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.add
import kotlinx.serialization.json.putJsonArray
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
    val room: String = "",
)

@Serializable
data class HomeState(val enabled: Boolean = false, val error: String? = null, val devices: List<Device> = emptyList())

/** Home Assistant through Hearth: no Home Assistant app needed. */
class HomeRepository(private val pb: PocketBase) {
    private val again = kotlinx.coroutines.flow.MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    /** Something changed here: look now instead of at the next turn. */
    private fun lookAgain() { again.tryEmit(Unit) }

    /** The household's devices, looked at again every few seconds while someone watches. */
    fun home(): Flow<HomeState> = flow {
        while (true) {
            runCatching { pb.send("GET", "api/hearth/home")?.let { pb.json.decodeFromJsonElement(HomeState.serializer(), it) } }
                .getOrNull()?.let { emit(it) }
            kotlinx.coroutines.withTimeoutOrNull(5_000) { again.first() }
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

    suspend fun change(device: Device, name: String, icon: String, room: String) {
        pb.update("devices", device.id, buildJsonObject { put("name", name.trim()); put("icon", icon.trim()); put("room", room.trim()) })
        lookAgain()
    }

    /** Puts the devices in order: all ids, first to last. */
    suspend fun order(ids: List<String>) {
        pb.hearth("home/order", buildJsonObject { putJsonArray("ids") { ids.forEach { add(it) } } })
        lookAgain()
    }

    suspend fun remove(device: Device) { pb.delete("devices", device.id); lookAgain() }
}

/** Devices under their rooms, rooms in the order of their first device; those without a room last. */
fun byRoom(devices: List<Device>): List<Pair<String, List<Device>>> =
    devices.groupBy { it.room }.toList().sortedBy { it.first.isEmpty() }

private fun <T> List<T>.swapped(i: Int, j: Int): List<T> =
    if (i !in indices || j !in indices) this else toMutableList().also { it[i] = this[j]; it[j] = this[i] }

private fun ids(rooms: List<Pair<String, List<Device>>>) = rooms.flatMap { r -> r.second.map { it.id } }

/** All ids in order, after moving one device a place earlier (-1) or later (1) in its room. */
fun moveDevice(devices: List<Device>, id: String, by: Int): List<String> = ids(byRoom(devices).map { (room, list) ->
    val i = list.indexOfFirst { it.id == id }
    room to (if (i < 0) list else list.swapped(i, i + by))
})

/** All ids in order, after moving a whole room up (-1) or down (1); those without a room stay last. */
fun moveRoom(devices: List<Device>, room: String, by: Int): List<String> {
    val rooms = byRoom(devices)
    val i = rooms.indexOfFirst { it.first == room }
    return ids(if (rooms.getOrNull(i + by)?.first.isNullOrEmpty()) rooms else rooms.swapped(i, i + by))
}
