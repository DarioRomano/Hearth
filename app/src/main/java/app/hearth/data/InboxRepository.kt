package app.hearth.data

import app.hearth.data.model.Recipe
import app.hearth.data.remote.PocketBase
import app.hearth.data.remote.PocketBase.Companion.quote
import app.hearth.data.remote.bool
import app.hearth.data.remote.str
import app.hearth.data.remote.strings
import app.hearth.data.remote.toRecipe
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.json.JsonObject

/** A recipe read from a scan on the NAS, waiting to be checked. */
data class Draft(
    val id: String,
    val recipe: Recipe,
    /** "Nonna's book, page 12" */
    val from: String,
    /** Addresses of the scanned pages. */
    val pictures: List<String>,
    /** The same pages as a PDF, if they came from one. */
    val pdf: String?,
)

/** What the folder with scans is up to; [mine] is false for every household but the first on the server. */
data class InboxStatus(
    val mine: Boolean,
    val folder: String,
    val problem: String,
    val scanWith: String,
    val reading: Boolean,
    val waiting: Int,
    val perNight: Int,
)

/** The recipe inbox: scans of cookbooks in a folder on the NAS, which the server reads at night. */
class InboxRepository(private val pb: PocketBase) {
    fun drafts(hid: String): Flow<List<Draft>> = pb.observe("recipe_drafts") {
        pb.list("recipe_drafts", "household = ${quote(hid)}", "source,file,page,created").map(::toDraft)
    }

    /** Null when it's been checked already. */
    suspend fun draft(id: String): Draft? = pb.getOne("recipe_drafts", id)?.let(::toDraft)

    suspend fun discard(id: String) = pb.delete("recipe_drafts", id)

    suspend fun status(): InboxStatus {
        val o = pb.send("GET", "api/hearth/inbox") as? JsonObject ?: JsonObject(emptyMap())
        return InboxStatus(
            mine = o.bool("mine"), folder = o.str("folder"), problem = o.str("problem"), scanWith = o.str("scanWith"),
            reading = o.bool("reading"), waiting = o.int("waiting"), perNight = o.int("perNight"),
        )
    }

    suspend fun readNow() { pb.hearth("inbox/read") }

    private fun toDraft(o: JsonObject) = Draft(
        id = o.str("id"),
        recipe = o.toRecipe { null }.copy(id = ""),
        from = whereFrom(o.str("source"), o.str("file"), o.int("page"), o.int("last_page")),
        pictures = o.strings("pictures").map { pb.fileUrl(o, it) },
        pdf = o.str("pdf").ifBlank { null }?.let { pb.fileUrl(o, it) },
    )

    private fun JsonObject.int(key: String): Int = str(key).toDoubleOrNull()?.toInt() ?: 0

    companion object {
        fun whereFrom(source: String, file: String, page: Int, lastPage: Int): String {
            val name = file.substringAfterLast('/')
            if (!name.endsWith(".pdf", ignoreCase = true)) return if (source.isBlank()) name else "$source, $name"
            return source.ifBlank { name } + if (lastPage > page) ", pages $page to $lastPage" else ", page $page"
        }

        /** The draft to check after this one: the next in the list, or else the first. */
        fun next(all: List<Draft>, id: String): Draft? {
            val at = all.indexOfFirst { it.id == id }
            val rest = all.filter { it.id != id }
            return rest.getOrNull(at) ?: rest.firstOrNull()
        }
    }
}
