package app.hearth.recognition

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import app.hearth.data.SettingsStore
import app.hearth.data.model.Recipe
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.max

/**
 * Picks the recognizer: Claude when the user has set an API key, otherwise
 * on-device OCR. If Claude can't be reached, falls back to on-device too.
 */
class RecipeScanner(
    private val context: Context,
    private val settings: SettingsStore,
) {
    data class Result(val recipe: Recipe, val notice: String?)

    suspend fun scan(uri: Uri, knownTags: List<String>): Result {
        val bitmap = loadBitmap(uri)
        val key = settings.currentClaudeApiKey()
        if (key.isNotBlank()) {
            try {
                val recipe = ClaudeRecipeRecognizer(key).recognize(bitmap, knownTags)
                return Result(recipe.toRecipe(SOURCE_CLAUDE), null)
            } catch (e: RecognitionException) {
                if (e.cause !is com.anthropic.errors.AnthropicIoException) throw e
                val recipe = OnDeviceRecipeRecognizer().recognize(bitmap)
                return Result(
                    recipe.toRecipe(SOURCE_ON_DEVICE),
                    "Couldn't reach Claude, so this was read on the device. Check it carefully.",
                )
            }
        }
        val recipe = OnDeviceRecipeRecognizer().recognize(bitmap)
        return Result(
            recipe.toRecipe(SOURCE_ON_DEVICE),
            "Read on the device. Add a Claude API key on the Household tab for more accurate reading and tagging.",
        )
    }

    /** Decodes the photo upright, scaled so its long edge is at most [MAX_EDGE] px. */
    private suspend fun loadBitmap(uri: Uri): Bitmap = withContext(Dispatchers.IO) {
        val source = ImageDecoder.createSource(context.contentResolver, uri)
        ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val longEdge = max(info.size.width, info.size.height)
            if (longEdge > MAX_EDGE) {
                val scale = MAX_EDGE.toFloat() / longEdge
                decoder.setTargetSize((info.size.width * scale).toInt(), (info.size.height * scale).toInt())
            }
        }
    }

    companion object {
        const val SOURCE_CLAUDE = "photo-claude"
        const val SOURCE_ON_DEVICE = "photo-ondevice"
        private const val MAX_EDGE = 1568
    }
}
