package app.hearth.recognition

import android.graphics.Bitmap
import android.util.Base64
import com.anthropic.client.okhttp.AnthropicOkHttpClient
import com.anthropic.core.JsonValue
import com.anthropic.errors.AnthropicIoException
import com.anthropic.errors.AnthropicServiceException
import com.anthropic.errors.PermissionDeniedException
import com.anthropic.errors.RateLimitException
import com.anthropic.errors.UnauthorizedException
import com.anthropic.models.beta.messages.BetaBase64ImageSource
import com.anthropic.models.beta.messages.BetaContentBlockParam
import com.anthropic.models.beta.messages.BetaJsonOutputFormat
import com.anthropic.models.beta.messages.BetaOutputConfig
import com.anthropic.models.beta.messages.BetaStopReason
import com.anthropic.models.beta.messages.MessageCreateParams
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream

/**
 * Reads a photographed recipe with Claude's vision and returns it as
 * structured JSON, tagged. Requires the user's own Claude API key.
 */
class ClaudeRecipeRecognizer(private val apiKey: String) {

    suspend fun recognize(image: Bitmap, knownTags: List<String>): RecognizedRecipe = withContext(Dispatchers.IO) {
        val client = AnthropicOkHttpClient.builder().apiKey(apiKey).build()
        try {
            val params = MessageCreateParams.builder()
                .model(MODEL)
                .maxTokens(16000L)
                .system(SYSTEM_PROMPT)
                .outputConfig(
                    BetaOutputConfig.builder()
                        .effort(BetaOutputConfig.Effort.MEDIUM)
                        .format(BetaJsonOutputFormat.builder().schema(SCHEMA).build())
                        .build(),
                )
                // If a safety classifier declines, retry on the model the API picks.
                .addBeta("server-side-fallback-2026-07-01")
                .fallbacksDefault()
                .addUserMessageOfContentBlockParams(
                    listOf(
                        BetaContentBlockParam.ofImage(
                            BetaBase64ImageSource.builder()
                                .mediaType(BetaBase64ImageSource.MediaType.IMAGE_JPEG)
                                .data(image.toBase64Jpeg())
                                .build(),
                        ),
                        BetaContentBlockParam.ofText(userPrompt(knownTags)),
                    ),
                )
                .build()

            val response = client.beta().messages().create(params)
            when (response.stopReason().orElse(null)) {
                BetaStopReason.REFUSAL -> throw RecognitionException("Claude could not read this photo. Try another one.")
                BetaStopReason.MAX_TOKENS -> throw RecognitionException("This recipe is too long to read in one go.")
                else -> Unit
            }
            val text = response.content().mapNotNull { it.text().orElse(null)?.text() }.joinToString("")
            val recipe = RecognizedRecipe.fromJson(text)
            if (!recipe.isRecipe) throw RecognitionException("That photo doesn't look like a recipe.")
            recipe
        } catch (e: UnauthorizedException) {
            throw RecognitionException("The Claude API key was rejected. Check it on the Household tab.", e)
        } catch (e: PermissionDeniedException) {
            throw RecognitionException("This Claude API key isn't allowed to use $MODEL.", e)
        } catch (e: RateLimitException) {
            throw RecognitionException("Claude is rate limiting this key. Try again in a minute.", e)
        } catch (e: AnthropicServiceException) {
            throw RecognitionException("Claude returned an error (${e.statusCode()}). Try again.", e)
        } catch (e: AnthropicIoException) {
            throw RecognitionException("Couldn't reach Claude. Check your connection.", e)
        } finally {
            client.close()
        }
    }

    private fun userPrompt(knownTags: List<String>): String = buildString {
        append("Transcribe the recipe in this photo.")
        if (knownTags.isNotEmpty()) {
            append("\n\nTags this household already uses (reuse these where they fit): ")
            append(knownTags.take(60).joinToString(", "))
        }
    }

    companion object {
        const val MODEL = "claude-opus-5-5"

        private val SYSTEM_PROMPT = """
            You read photos of recipes (cookbook pages, recipe cards, handwritten notes, screenshots) for a
            household cooking app, and return them as JSON.

            - Transcribe faithfully in the recipe's own language. Do not invent ingredients or steps; if part of
              the page is cut off or unreadable, transcribe what is legible.
            - If the photo holds several recipes, transcribe the most prominent one.
            - ingredients: one entry per ingredient. "quantity" holds the amount and unit exactly as written
              ("2 1/2 cups", "200 g", "a pinch"), or "" if none; "name" holds the rest ("plain flour, sifted").
              Fold sub-headings like "For the sauce" into the names only if needed to keep them distinct.
            - steps: one entry per step, without step numbers. Rejoin sentences broken across lines.
            - servings: as written ("4", "6-8", "12 cookies"), or "".
            - description: the recipe's intro or a one-sentence summary if there is none.
            - tags: 3 to 8 short lowercase tags (English) that help someone search for this recipe later:
              meal type (breakfast, lunch, dinner, dessert, snack, side, drink), main ingredient (chicken, beef,
              fish, tofu...), cuisine (italian, indian, mexican...), diet only when it clearly applies
              (vegetarian, vegan, gluten-free, dairy-free), method (baking, grill, slow-cook, one-pot), and
              "quick" if it takes 30 minutes or less in total.
            - is_recipe: false if the photo is not a recipe; then leave the other fields empty.
        """.trimIndent()

        val SCHEMA: BetaJsonOutputFormat.Schema = BetaJsonOutputFormat.Schema.builder()
            .putAdditionalProperty("type", JsonValue.from("object"))
            .putAdditionalProperty("additionalProperties", JsonValue.from(false))
            .putAdditionalProperty(
                "required",
                JsonValue.from(listOf("is_recipe", "title", "description", "servings", "ingredients", "steps", "tags")),
            )
            .putAdditionalProperty(
                "properties",
                JsonValue.from(
                    mapOf(
                        "is_recipe" to mapOf("type" to "boolean"),
                        "title" to mapOf("type" to "string"),
                        "description" to mapOf("type" to "string"),
                        "servings" to mapOf("type" to "string"),
                        "ingredients" to mapOf(
                            "type" to "array",
                            "items" to mapOf(
                                "type" to "object",
                                "additionalProperties" to false,
                                "required" to listOf("quantity", "name"),
                                "properties" to mapOf(
                                    "quantity" to mapOf("type" to "string"),
                                    "name" to mapOf("type" to "string"),
                                ),
                            ),
                        ),
                        "steps" to mapOf("type" to "array", "items" to mapOf("type" to "string")),
                        "tags" to mapOf("type" to "array", "items" to mapOf("type" to "string")),
                    ),
                ),
            )
            .build()

        private fun Bitmap.toBase64Jpeg(): String {
            val out = ByteArrayOutputStream()
            compress(Bitmap.CompressFormat.JPEG, 88, out)
            return Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
        }
    }
}
