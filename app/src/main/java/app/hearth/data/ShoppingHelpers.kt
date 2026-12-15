package app.hearth.data

import android.graphics.Bitmap
import app.hearth.data.remote.ApiException
import app.hearth.data.remote.PocketBase
import app.hearth.domain.Names
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.tasks.await
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.RequestBody.Companion.toRequestBody

/** Adding by voice: "milk, eggs and bread" is three items (in the languages Hearth speaks). */
object Spoken {
    private val split = Regex("""[,;]|\s+(?:and|und|e|et|y|en|plus)\s+""", RegexOption.IGNORE_CASE)
    fun items(text: String): List<String> = text.split(split).map { it.trim().trimEnd('.', '!', '?') }.filter { it.isNotEmpty() }
}

/** What a receipt line ticks off: an item on the list, or a staple that ran out. */
@Serializable
data class ReceiptMatch(val kind: String = "", val id: String = "", val name: String = "")

@Serializable
data class ReceiptLine(val text: String = "", val name: String = "", val price: Double = 0.0, val match: ReceiptMatch? = null)

@Serializable
data class Receipt(val shop: String = "", val total: Double = 0.0, val lines: List<ReceiptLine> = emptyList(), val onPhone: Boolean = false)

/** A barcode, and what it is (the household's link, or Open Food Facts). */
@Serializable
data class Barcode(val code: String = "", val known: Boolean = false, val name: String = "", val product: String? = null, val icon: String = "")

class ShoppingExtras(private val pb: PocketBase, private val context: android.content.Context) {
    /** A photo, upright and at most 1568 px on its long edge: as JPEG for the server, and as a bitmap. */
    suspend fun photo(uri: android.net.Uri): Pair<ByteArray, Bitmap> = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        val bitmap = android.graphics.ImageDecoder.decodeBitmap(android.graphics.ImageDecoder.createSource(context.contentResolver, uri)) { d, info, _ ->
            d.allocator = android.graphics.ImageDecoder.ALLOCATOR_SOFTWARE
            val long = maxOf(info.size.width, info.size.height)
            if (long > 1568) { val k = 1568f / long; d.setTargetSize((info.size.width * k).toInt(), (info.size.height * k).toInt()) }
        }
        val jpeg = java.io.ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.JPEG, 88, it) }.toByteArray()
        jpeg to bitmap
    }

    /**
     * Reads a receipt: on the server with Claude or Gemini when there's a key;
     * otherwise on the phone (text recognition, names matched as they're printed).
     */
    suspend fun readReceipt(jpeg: ByteArray, bitmap: Bitmap, listId: String, items: List<ReceiptMatch>, staples: List<ReceiptMatch>): Receipt {
        try {
            val body = MultipartBody.Builder().setType(MultipartBody.FORM)
                .addFormDataPart("photo", "receipt.jpg", jpeg.toRequestBody("image/jpeg".toMediaType()))
                .addFormDataPart("list", listId)
                .build()
            return pb.json.decodeFromJsonElement(Receipt.serializer(), pb.hearth("receipt", body)!!)
        } catch (e: ApiException) {
            if (e.status != 503) throw e // 503: no AI key on the server
        }
        val text = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
            .process(InputImage.fromBitmap(bitmap, 0)).await()
        val lines = text.textBlocks.flatMap { b -> b.lines.map { it.text } }
        return Receipt(lines = match(lines, items, staples), onPhone = true)
    }

    suspend fun barcode(code: String): Barcode =
        pb.json.decodeFromJsonElement(Barcode.serializer(), pb.send("GET", "api/hearth/barcode/$code")!!)

    /** Remembers what the barcode is, and flags it as run out. */
    suspend fun linkBarcode(code: String, name: String) {
        pb.hearth("barcode", buildJsonObject { put("code", code); put("name", name.trim()) })
    }

    companion object {
        /**
         * The phone's own matching, for receipts read without AI: a printed line
         * ticks off a thing whose name's words are all in it ("MILK 1L" → milk).
         */
        fun match(printed: List<String>, items: List<ReceiptMatch>, staples: List<ReceiptMatch>): List<ReceiptLine> {
            val used = mutableSetOf<String>()
            fun words(s: String) = Names.key(s).split(' ').filter { it.isNotBlank() }
            return printed.mapNotNull { line ->
                val lw = words(line).toSet()
                if (lw.isEmpty()) return@mapNotNull null
                val m = (items + staples).firstOrNull { c ->
                    val cw = words(c.name)
                    cw.isNotEmpty() && "${c.kind}${c.id}" !in used && lw.containsAll(cw)
                }
                m?.let { used += "${it.kind}${it.id}" }
                ReceiptLine(text = line, name = m?.name ?: line, match = m)
            }.filter { it.match != null }
        }
    }
}
