package app.hearth.data

import app.hearth.data.model.Household
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await
import java.security.SecureRandom

class HouseholdRepository(private val db: FirebaseFirestore) {
    private val paths = Paths(db)

    fun household(hid: String): Flow<Household?> = paths.household(hid).observe().map { it?.toHousehold() }

    suspend fun create(name: String, uid: String, displayName: String): String {
        val ref = paths.households().document()
        val code = newInviteCode()
        db.runBatch { batch ->
            batch.set(
                ref,
                mapOf(
                    "name" to name.trim(),
                    "inviteCode" to code,
                    "memberIds" to listOf(uid),
                    "members" to mapOf(uid to displayName),
                    "createdBy" to uid,
                    "createdAt" to FieldValue.serverTimestamp(),
                ),
            )
            batch.set(paths.invite(code), mapOf("householdId" to ref.id))
            batch.update(paths.user(uid), "householdId", ref.id)
        }.await()
        return ref.id
    }

    /** Joins the household behind an invite code. Returns the household id. */
    suspend fun join(code: String, uid: String, displayName: String): String {
        val normalized = normalizeInviteCode(code)
        val invite = paths.invite(normalized).get().await()
        val hid = invite.getString("householdId")
            ?: throw IllegalArgumentException("No household uses the code $normalized")
        // Security rules only allow a non-member to add themselves when they
        // present the household's current invite code (joinCode).
        paths.household(hid).update(
            mapOf(
                "memberIds" to FieldValue.arrayUnion(uid),
                "members.$uid" to displayName,
                "joinCode" to normalized,
            ),
        ).await()
        paths.user(uid).update("householdId", hid).await()
        return hid
    }

    suspend fun leave(hid: String, uid: String) {
        paths.household(hid).update(
            mapOf(
                "memberIds" to FieldValue.arrayRemove(uid),
                "members.$uid" to FieldValue.delete(),
            ),
        ).await()
        paths.user(uid).update("householdId", null).await()
    }

    suspend fun rename(hid: String, name: String) {
        paths.household(hid).update("name", name.trim()).await()
    }

    /** Replaces the invite code, so the old one stops working. */
    suspend fun regenerateInviteCode(household: Household) {
        val code = newInviteCode()
        db.runBatch { batch ->
            batch.set(paths.invite(code), mapOf("householdId" to household.id))
            batch.update(paths.household(household.id), "inviteCode", code)
            if (household.inviteCode.isNotEmpty()) batch.delete(paths.invite(household.inviteCode))
        }.await()
    }

    companion object {
        // No 0/O or 1/I/L, so codes are easy to read aloud.
        private const val ALPHABET = "ABCDEFGHJKMNPQRSTUVWXYZ23456789"
        private val random = SecureRandom()

        fun newInviteCode(): String = (1..6).map { ALPHABET[random.nextInt(ALPHABET.length)] }.joinToString("")

        fun normalizeInviteCode(code: String): String = code.uppercase().filter { it.isLetterOrDigit() }
    }
}
