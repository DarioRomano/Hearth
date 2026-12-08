package app.hearth.data

import app.hearth.data.model.UserProfile
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.userProfileChangeRequest
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.SetOptions
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await

class AuthRepository(
    private val auth: FirebaseAuth,
    db: FirebaseFirestore,
) {
    private val paths = Paths(db)

    val currentUser: FirebaseUser? get() = auth.currentUser

    fun authState(): Flow<FirebaseUser?> = callbackFlow {
        val listener = FirebaseAuth.AuthStateListener { trySend(it.currentUser) }
        auth.addAuthStateListener(listener)
        awaitClose { auth.removeAuthStateListener(listener) }
    }

    fun profile(uid: String): Flow<UserProfile?> = paths.user(uid).observe().map { it?.toUserProfile() }

    suspend fun signIn(email: String, password: String) {
        auth.signInWithEmailAndPassword(email.trim(), password).await()
        ensureProfile()
    }

    suspend fun register(displayName: String, email: String, password: String) {
        val user = auth.createUserWithEmailAndPassword(email.trim(), password).await().user
            ?: error("Account was not created")
        user.updateProfile(userProfileChangeRequest { this.displayName = displayName.trim() }).await()
        paths.user(user.uid).set(
            mapOf(
                "displayName" to displayName.trim(),
                "email" to email.trim(),
                "householdId" to null,
            ),
        ).await()
    }

    /** Creates the profile document for accounts that somehow lack one. */
    private suspend fun ensureProfile() {
        val user = auth.currentUser ?: return
        val ref = paths.user(user.uid)
        if (!ref.get().await().exists()) {
            ref.set(
                mapOf(
                    "displayName" to (user.displayName ?: user.email?.substringBefore('@').orEmpty()),
                    "email" to user.email.orEmpty(),
                    "householdId" to null,
                ),
                SetOptions.merge(),
            ).await()
        }
    }

    suspend fun sendPasswordReset(email: String) {
        auth.sendPasswordResetEmail(email.trim()).await()
    }

    fun signOut() = auth.signOut()
}
