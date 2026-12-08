package app.hearth.data

import app.hearth.data.model.Recipe
import app.hearth.data.remote.PocketBase
import app.hearth.data.remote.PocketBase.Companion.quote
import app.hearth.data.remote.str
import app.hearth.data.remote.toJson
import app.hearth.data.remote.toRecipe
import app.hearth.domain.Names
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.RequestBody.Companion.toRequestBody

/** Recipes are always shared with the whole household. */
class RecipeRepository(private val pb: PocketBase) {
    fun recipes(hid: String): Flow<List<Recipe>> = pb.observe("recipes") {
        pb.list("recipes", "household = ${quote(hid)}", "title").map(::toRecipe)
    }

    fun recipe(hid: String, recipeId: String): Flow<Recipe?> = pb.observe("recipes") {
        pb.getOne("recipes", recipeId)?.let(::toRecipe)
    }

    private fun toRecipe(o: JsonObject) = o.toRecipe { file -> pb.fileUrl(o, file) }

    /** Saves the recipe and, if given, its photo (JPEG). Returns the recipe id. */
    suspend fun save(hid: String, uid: String, recipe: Recipe, photoJpeg: ByteArray? = null): String {
        val tags = recipe.tags.map(Names::tag).filter { it.isNotEmpty() }.distinct()
        val form = MultipartBody.Builder().setType(MultipartBody.FORM)
            .addFormDataPart("title", recipe.title.trim())
            .addFormDataPart("description", recipe.description.trim())
            .addFormDataPart("servings", recipe.servings.trim())
            .addFormDataPart("source", recipe.source.trim())
            .addFormDataPart("ingredients", recipe.ingredients.filter { it.name.isNotBlank() }.toJson().toString())
            .addFormDataPart("steps", JsonArray(recipe.steps.map { it.trim() }.filter { it.isNotEmpty() }.map(::JsonPrimitive)).toString())
            .addFormDataPart("tags", JsonArray(tags.map(::JsonPrimitive)).toString())
        if (photoJpeg != null) form.addFormDataPart("photo", "photo.jpg", photoJpeg.toRequestBody("image/jpeg".toMediaType()))
        return if (recipe.id.isEmpty()) {
            form.addFormDataPart("household", hid).addFormDataPart("created_by", uid)
            pb.create("recipes", form.build()).str("id")
        } else {
            pb.update("recipes", recipe.id, form.build()).str("id")
        }
    }

    suspend fun delete(hid: String, recipeId: String) = pb.delete("recipes", recipeId)
}
