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

    /**
     * A recipe from a web page (the server reads the recipe the page carries
     * for search engines), ready for the editor; with the page's picture.
     */
    suspend fun importFrom(url: String): app.hearth.recognition.RecipeScanner.Result {
        val o = pb.hearth("import", kotlinx.serialization.json.buildJsonObject { put("url", JsonPrimitive(url.trim())) }) as? JsonObject
            ?: throw app.hearth.data.remote.ApiException(0, "Hearth didn't send a recipe back.")
        val site = runCatching { java.net.URI(url.trim()).host.orEmpty().removePrefix("www.") }.getOrDefault("")
        val photo = o.str("photo").substringAfter("base64,", "").takeIf { it.isNotEmpty() }
            ?.let { runCatching { java.util.Base64.getDecoder().decode(it) }.getOrNull() }
        val recipe = Recipe(
            title = o.str("title"), description = o.str("description"), servings = o.str("servings"),
            ingredients = (o["ingredients"] as? JsonArray).orEmpty().mapNotNull { e ->
                (e as? JsonObject)?.let { app.hearth.data.model.Ingredient(it.str("quantity"), it.str("name")) }
            },
            steps = (o["steps"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.content },
            tags = (o["tags"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.content },
            source = site.take(50),
        )
        return app.hearth.recognition.RecipeScanner.Result(recipe, "From $site. Check it, then save.", photo)
    }

    /** A recipe that uses what's at home, and what else it needs. */
    data class UseUp(val id: String, val title: String, val uses: List<String>, val missing: List<String>)

    suspend fun useUp(have: List<String>): List<UseUp> =
        (pb.send("GET", "api/hearth/use-up", query = mapOf("have" to have.joinToString(","))) as? JsonArray).orEmpty().mapNotNull { e ->
            val o = e as? JsonObject ?: return@mapNotNull null
            fun list(k: String) = (o[k] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.content }
            UseUp(o.str("id"), o.str("title"), list("uses"), list("missing"))
        }
}
