package app.hearth.data

import android.graphics.Bitmap
import app.hearth.data.remote.ApiException
import app.hearth.data.remote.PocketBase
import app.hearth.data.remote.str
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

/** What a receipt line ticks off: an item on a list, or a staple that ran out. */
@Serializable
data class ReceiptMatch(val kind: String = "", val id: String = "", val name: String = "", val list: String = "")

@Serializable
data class ReceiptLine(val text: String = "", val name: String = "", val price: Double = 0.0, val match: ReceiptMatch? = null)

@Serializable
data class Receipt(
    /** Empty when Hearth didn't keep it (a server from before it did). */
    val id: String = "", val shop: String = "",
    /** 2026-12-08, and 17:42 or empty. */
    val date: String = "", val time: String = "",
    val total: Double = 0.0, val currency: String = "", val lines: List<ReceiptLine>? = null,
    /** It was in the household's spending already. */
    val already: Boolean = false,
    /** No total could be read: it's the lines added up. */
    val estimated: Boolean = false,
    val onPhone: Boolean = false,
)

/** A barcode, and what it is (the household's link, or Open Food Facts). */
@Serializable
data class Barcode(val code: String = "", val known: Boolean = false, val name: String = "", val product: String? = null, val icon: String = "")

class ShoppingExtras(private val pb: PocketBase, private val context: android.content.Context) {
    /** A receipt's photo as JPEG: upright, and as large as Claude looks at (receipts are long, their print small). */
    suspend fun photo(uri: android.net.Uri): ByteArray = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        val bitmap = android.graphics.ImageDecoder.decodeBitmap(android.graphics.ImageDecoder.createSource(context.contentResolver, uri)) { d, info, _ ->
            d.allocator = android.graphics.ImageDecoder.ALLOCATOR_SOFTWARE
            val long = maxOf(info.size.width, info.size.height)
            if (long > MAX_EDGE) { val k = MAX_EDGE.toFloat() / long; d.setTargetSize((info.size.width * k).toInt(), (info.size.height * k).toInt()) }
        }
        // The camera's own copy isn't needed any more.
        if (uri.authority == "${context.packageName}.fileprovider") runCatching { context.contentResolver.delete(uri, null, null) }
        java.io.ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.JPEG, 88, it) }.toByteArray()
    }

    /**
     * Has a receipt read and saved: on the server with Claude or Gemini when
     * there's a key; otherwise on the phone, which sends what it made of it.
     */
    suspend fun readReceipt(jpeg: ByteArray, listId: String?): Receipt {
        try {
            val body = MultipartBody.Builder().setType(MultipartBody.FORM)
                .addFormDataPart("photo", "receipt.jpg", jpeg.toRequestBody("image/jpeg".toMediaType()))
                .apply { if (listId != null) addFormDataPart("list", listId) }
                .build()
            return pb.json.decodeFromJsonElement(Receipt.serializer(), pb.hearth("receipt", body)!!)
        } catch (e: ApiException) {
            if (e.status != 503) throw e // 503: no AI key on the server
        }
        val bitmap = android.graphics.BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size) ?: throw ApiException(422, "Couldn't open that photo.")
        val text = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
            .process(InputImage.fromBitmap(bitmap, 0)).await()
        val rows = ReceiptText.rows(text.textBlocks.flatMap { it.lines }.mapNotNull { l ->
            l.boundingBox?.let { ReceiptText.Piece(l.text, it.left, it.top, it.bottom) }
        })
        val currency = runCatching { java.util.Currency.getInstance(java.util.Locale.getDefault()).currencyCode }.getOrNull() ?: "EUR"
        val read = ReceiptText.parse(rows, currency)
            ?: throw ApiException(422, "Couldn't find the total. Try again with the receipt flat and all of it in the picture.")
        val kept = keepReceipt(read)

        val items = pb.list("items", "checked = false" + if (listId != null) " && list = ${PocketBase.quote(listId)}" else "")
            .map { ReceiptMatch("item", it.str("id"), it.str("name"), it.str("list")) }
        val staples = pb.list("pantry", "out_of_stock = true").map { ReceiptMatch("staple", it.str("id"), it.str("name")) }
        return kept.copy(lines = match(rows, items, staples), onPhone = true)
    }

    /** Saves a receipt the phone read by itself. */
    suspend fun keepReceipt(r: Receipt): Receipt = try {
        pb.json.decodeFromJsonElement(Receipt.serializer(),
            pb.hearth("receipt/keep", pb.json.encodeToJsonElement(Receipt.serializer(), r) as kotlinx.serialization.json.JsonObject)!!)
    } catch (e: ApiException) {
        if (e.status == 404 || e.status == 405) r else throw e // an older Hearth, which doesn't keep them
    }

    suspend fun barcode(code: String): Barcode =
        pb.json.decodeFromJsonElement(Barcode.serializer(), pb.send("GET", "api/hearth/barcode/$code")!!)

    /** Remembers what the barcode is, and flags it as run out. */
    suspend fun linkBarcode(code: String, name: String) {
        pb.hearth("barcode", buildJsonObject { put("code", code); put("name", name.trim()) })
    }

    companion object {
        private const val MAX_EDGE = 2576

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
