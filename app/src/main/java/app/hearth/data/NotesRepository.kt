package app.hearth.data

import app.hearth.data.model.Note
import app.hearth.data.remote.PocketBase
import app.hearth.data.remote.PocketBase.Companion.quote
import app.hearth.data.remote.str
import app.hearth.data.remote.toNote
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

class NotesRepository(private val pb: PocketBase) {
    /** Shared notes plus the user's own private ones; the server filters the rest out. */
    fun notes(hid: String, uid: String): Flow<List<Note>> = pb.observe("notes") {
        pb.list("notes", "household = ${quote(hid)}", "-pinned,-updated").map { it.toNote() }
    }

    fun note(hid: String, noteId: String): Flow<Note?> = pb.observe("notes") { pb.getOne("notes", noteId)?.toNote() }

    /** Creates the note when [noteId] is null. Returns the note id. Only the owner may change [shared]. */
    suspend fun save(hid: String, uid: String, noteId: String?, title: String, body: String, shared: Boolean, pinned: Boolean): String {
        val fields = buildJsonObject {
            put("title", title.trim()); put("body", body); put("pinned", pinned)
            if (noteId == null) {
                put("household", hid); put("owner", uid); put("shared", shared)
            }
        }
        if (noteId == null) return pb.create("notes", fields).str("id")
        val owner = pb.getOne("notes", noteId)?.str("owner")
        pb.update("notes", noteId, if (owner == uid) buildJsonObject { fields.forEach { (k, v) -> put(k, v) }; put("shared", shared) } else fields)
        return noteId
    }

    suspend fun delete(hid: String, noteId: String) = pb.delete("notes", noteId)
}
