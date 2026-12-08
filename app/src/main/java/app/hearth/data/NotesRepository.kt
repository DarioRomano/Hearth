package app.hearth.data

import app.hearth.data.model.Note
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await

class NotesRepository(db: FirebaseFirestore) {
    private val paths = Paths(db)

    fun notes(hid: String, uid: String): Flow<List<Note>> =
        visibleTo(paths.notes(hid), uid).map { docs ->
            docs.map { it.toNote() }
                .sortedWith(compareByDescending<Note> { it.pinned }.thenByDescending { it.updatedAt })
        }

    fun note(hid: String, noteId: String): Flow<Note?> =
        paths.notes(hid).document(noteId).observe().map { it?.toNote() }

    /** Creates the note when [noteId] is null. Returns the note id. */
    suspend fun save(
        hid: String,
        uid: String,
        noteId: String?,
        title: String,
        body: String,
        shared: Boolean,
        pinned: Boolean,
    ): String {
        val data = mutableMapOf<String, Any?>(
            "title" to title.trim(),
            "body" to body,
            "shared" to shared,
            "pinned" to pinned,
            "updatedAt" to FieldValue.serverTimestamp(),
        )
        return if (noteId == null) {
            val ref = paths.notes(hid).document()
            data["ownerId"] = uid
            data["createdAt"] = FieldValue.serverTimestamp()
            ref.set(data).logFailures()
            ref.id
        } else {
            paths.notes(hid).document(noteId).update(data).logFailures()
            noteId
        }
    }

    suspend fun delete(hid: String, noteId: String) {
        paths.notes(hid).document(noteId).delete().await()
    }
}
