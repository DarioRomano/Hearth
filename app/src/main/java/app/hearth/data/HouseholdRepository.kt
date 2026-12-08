package app.hearth.data

import app.hearth.data.model.Household
import app.hearth.data.remote.PocketBase
import app.hearth.data.remote.PocketBase.Companion.quote
import app.hearth.data.remote.toHousehold
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

class HouseholdRepository(private val pb: PocketBase) {
    fun household(hid: String): Flow<Household?> = pb.observe("households", "users") {
        pb.getOne("households", hid)?.toHousehold(pb.list("users", "household = ${quote(hid)}", "name"))
    }

    suspend fun create(name: String) {
        pb.hearth("household", buildJsonObject { put("name", name.trim()) })
        pb.refreshAuth()
    }

    suspend fun join(code: String) {
        pb.hearth("join", buildJsonObject { put("code", code) })
        pb.refreshAuth()
    }

    suspend fun leave() {
        pb.hearth("leave")
        pb.refreshAuth()
    }

    suspend fun rename(hid: String, name: String) {
        pb.update("households", hid, buildJsonObject { put("name", name.trim()) })
    }

    /** Replaces the invite code, so the old one stops working. */
    suspend fun regenerateInviteCode() {
        pb.hearth("invite-code")
    }
}
