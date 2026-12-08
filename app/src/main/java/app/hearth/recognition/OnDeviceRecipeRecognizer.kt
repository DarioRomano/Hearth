package app.hearth.recognition

import android.graphics.Bitmap
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.tasks.await

/** Offline fallback: ML Kit OCR + [RecipeTextParser]. Works without an API key. */
class OnDeviceRecipeRecognizer {
    suspend fun recognize(image: Bitmap): RecognizedRecipe {
        val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        try {
            val text = recognizer.process(InputImage.fromBitmap(image, 0)).await()
            // Read blocks top-to-bottom, then left-to-right, to approximate reading order.
            val lines = text.textBlocks
                .sortedWith(compareBy({ (it.boundingBox?.top ?: 0) / 40 }, { it.boundingBox?.left ?: 0 }))
                .flatMap { block -> block.lines.map { it.text } }
            val recipe = RecipeTextParser.parse(lines)
            if (!recipe.isRecipe) throw RecognitionException("Couldn't find a recipe in that photo.")
            return recipe
        } finally {
            recognizer.close()
        }
    }
}
