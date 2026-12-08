package app.hearth.recognition

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import app.hearth.data.AuthRepository
import app.hearth.data.model.Recipe
import app.hearth.data.remote.ApiException
import app.hearth.data.remote.PocketBase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.ByteArrayOutputStream
import kotlin.math.max

/**
 * Reads a photographed recipe. When the Hearth server has Claude or Gemini set up, the
 * photo is sent there; otherwise, or when the server can't be reached, it is
 * read on the phone with ML Kit.
 */
class RecipeScanner(
    private val context: Context,
    private val pb: PocketBase,
    private val auth: AuthRepository,
) {
    /** [photo] is the scaled JPEG, saved with the recipe so it shows in the recipe book. */
    data class Result(val recipe: Recipe, val notice: String?, val photo: ByteArray?)

    suspend fun scan(uri: Uri): Result {
        val bitmap = loadBitmap(uri)
        val jpeg = withContext(Dispatchers.Default) {
            ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.JPEG, 88, it) }.toByteArray()
        }
        val config = runCatching { auth.serverConfig() }.getOrNull()
        if (config?.scanEnabled == true) {
            try {
                val body = MultipartBody.Builder().setType(MultipartBody.FORM)
                    .addFormDataPart("photo", "photo.jpg", jpeg.toRequestBody("image/jpeg".toMediaType()))
                    .build()
                val json = pb.hearth("scan", body).toString()
                return Result(RecognizedRecipe.fromJson(json).toRecipe(), null, jpeg)
            } catch (e: ApiException) {
                // 422: the server read it and found no recipe; say so rather than guessing on the phone.
                if (e.status != 0 && e.status != 502 && e.status != 503) throw RecognitionException(e.message ?: "Couldn't read that photo", e)
            }
            val recipe = OnDeviceRecipeRecognizer().recognize(bitmap)
            return Result(recipe.toRecipe(), "Couldn't reach ${config.scanWith} through the Hearth server, so this was read on the phone. Check it carefully.", jpeg)
        }
        val recipe = OnDeviceRecipeRecognizer().recognize(bitmap)
        return Result(
            recipe.toRecipe(),
            "Read on the phone. For more accurate reading and tagging, add an Anthropic or Gemini API key on Hearth's admin page.",
            jpeg,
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
        private const val MAX_EDGE = 1568
    }
}
