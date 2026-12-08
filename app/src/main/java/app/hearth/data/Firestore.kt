package app.hearth.data

import app.hearth.data.model.Household
import app.hearth.data.model.Ingredient
import app.hearth.data.model.ListItem
import app.hearth.data.model.Note
import app.hearth.data.model.PantryItem
import app.hearth.data.model.Recipe
import app.hearth.data.model.ShoppingList
import app.hearth.data.model.UserProfile
import com.google.firebase.firestore.CollectionReference
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.Query
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow

/** Firestore layout. Everything a household shares lives under households/{id}. */
internal class Paths(private val db: FirebaseFirestore) {
    fun user(uid: String): DocumentReference = db.collection("users").document(uid)
    fun households(): CollectionReference = db.collection("households")
    fun household(hid: String): DocumentReference = households().document(hid)
    fun invite(code: String): DocumentReference = db.collection("invites").document(code)
    fun lists(hid: String): CollectionReference = household(hid).collection("lists")
    fun items(hid: String, listId: String): CollectionReference = lists(hid).document(listId).collection("items")
    fun notes(hid: String): CollectionReference = household(hid).collection("notes")
    fun recipes(hid: String): CollectionReference = household(hid).collection("recipes")
    fun pantry(hid: String): CollectionReference = household(hid).collection("pantry")
}

internal fun Query.observe(): Flow<List<DocumentSnapshot>> = callbackFlow {
    val registration = addSnapshotListener { snapshot, error ->
        if (error != null) {
            close(error)
        } else if (snapshot != null) {
            trySend(snapshot.documents)
        }
    }
    awaitClose { registration.remove() }
}

internal fun DocumentReference.observe(): Flow<DocumentSnapshot?> = callbackFlow {
    val registration = addSnapshotListener { snapshot, error ->
        if (error != null) {
            close(error)
        } else {
            trySend(snapshot?.takeIf { it.exists() })
        }
    }
    awaitClose { registration.remove() }
}

private fun DocumentSnapshot.str(field: String): String = getString(field).orEmpty()
private fun DocumentSnapshot.millis(field: String): Long = getTimestamp(field)?.toDate()?.time ?: getLong(field) ?: 0L

@Suppress("UNCHECKED_CAST")
private fun DocumentSnapshot.stringList(field: String): List<String> =
    (get(field) as? List<*>)?.mapNotNull { it as? String }.orEmpty()

internal fun DocumentSnapshot.toUserProfile() = UserProfile(
    uid = id,
    displayName = str("displayName"),
    email = str("email"),
    householdId = getString("householdId"),
)

@Suppress("UNCHECKED_CAST")
internal fun DocumentSnapshot.toHousehold() = Household(
    id = id,
    name = str("name"),
    inviteCode = str("inviteCode"),
    members = (get("members") as? Map<String, Any?>)
        ?.mapValues { it.value as? String ?: "" }
        .orEmpty(),
    createdBy = str("createdBy"),
)

internal fun DocumentSnapshot.toShoppingList() = ShoppingList(
    id = id,
    name = str("name"),
    ownerId = str("ownerId"),
    shared = getBoolean("shared") ?: true,
    updatedAt = millis("updatedAt"),
)

internal fun DocumentSnapshot.toListItem() = ListItem(
    id = id,
    name = str("name"),
    quantity = str("quantity"),
    checked = getBoolean("checked") ?: false,
    addedBy = str("addedBy"),
    recipeTitle = getString("recipeTitle"),
    createdAt = millis("createdAt"),
)

internal fun DocumentSnapshot.toNote() = Note(
    id = id,
    title = str("title"),
    body = str("body"),
    ownerId = str("ownerId"),
    shared = getBoolean("shared") ?: true,
    pinned = getBoolean("pinned") ?: false,
    updatedAt = millis("updatedAt"),
)

internal fun DocumentSnapshot.toPantryItem() = PantryItem(
    id = id,
    name = str("name"),
    outOfStock = getBoolean("outOfStock") ?: false,
    flaggedBy = getString("flaggedBy"),
    flaggedAt = getTimestamp("flaggedAt")?.toDate()?.time,
)

internal fun DocumentSnapshot.toRecipe() = Recipe(
    id = id,
    title = str("title"),
    description = str("description"),
    servings = str("servings"),
    ingredients = (get("ingredients") as? List<*>)?.mapNotNull { raw ->
        (raw as? Map<*, *>)?.let {
            Ingredient(quantity = it["quantity"] as? String ?: "", name = it["name"] as? String ?: "")
        }
    }.orEmpty(),
    steps = stringList("steps"),
    tags = stringList("tags"),
    source = getString("source") ?: "manual",
    createdBy = str("createdBy"),
    createdAt = millis("createdAt"),
    updatedAt = millis("updatedAt"),
)

internal fun Recipe.toMap(): Map<String, Any?> = mapOf(
    "title" to title.trim(),
    "description" to description.trim(),
    "servings" to servings.trim(),
    "ingredients" to ingredients.filter { it.name.isNotBlank() }
        .map { mapOf("quantity" to it.quantity.trim(), "name" to it.name.trim()) },
    "steps" to steps.map { it.trim() }.filter { it.isNotEmpty() },
    "tags" to tags,
    "source" to source,
)

/**
 * Firestore applies writes to its local cache at once but only completes the
 * Task when the server confirms, which never happens while offline. Writes the
 * UI should not wait for use this instead of await().
 */
internal fun com.google.android.gms.tasks.Task<Void>.logFailures() {
    addOnFailureListener { android.util.Log.w("Hearth", "Firestore write failed", it) }
}
