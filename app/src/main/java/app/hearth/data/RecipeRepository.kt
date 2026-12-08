package app.hearth.data

import app.hearth.data.model.Recipe
import app.hearth.domain.Names
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await

/** Recipes are always shared with the whole household. */
class RecipeRepository(db: FirebaseFirestore) {
    private val paths = Paths(db)

    fun recipes(hid: String): Flow<List<Recipe>> =
        paths.recipes(hid).observe().map { docs -> docs.map { it.toRecipe() } }

    fun recipe(hid: String, recipeId: String): Flow<Recipe?> =
        paths.recipes(hid).document(recipeId).observe().map { it?.toRecipe() }

    suspend fun save(hid: String, uid: String, recipe: Recipe): String {
        val normalized = recipe.copy(tags = recipe.tags.map(Names::tag).filter { it.isNotEmpty() }.distinct())
        val data = normalized.toMap().toMutableMap()
        data["updatedAt"] = FieldValue.serverTimestamp()
        return if (recipe.id.isEmpty()) {
            val ref = paths.recipes(hid).document()
            data["createdBy"] = uid
            data["createdAt"] = FieldValue.serverTimestamp()
            ref.set(data).logFailures()
            ref.id
        } else {
            paths.recipes(hid).document(recipe.id).update(data).logFailures()
            recipe.id
        }
    }

    suspend fun delete(hid: String, recipeId: String) {
        paths.recipes(hid).document(recipeId).delete().await()
    }
}
