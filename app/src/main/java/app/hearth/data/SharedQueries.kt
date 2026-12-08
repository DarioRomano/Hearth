package app.hearth.data

import com.google.firebase.firestore.CollectionReference
import com.google.firebase.firestore.DocumentSnapshot
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine

/**
 * Documents in [collection] that the user may see: everything shared with the
 * household plus their own private ones. Two queries, because security rules
 * must be able to prove each query only returns readable documents.
 */
internal fun visibleTo(collection: CollectionReference, uid: String): Flow<List<DocumentSnapshot>> =
    combine(
        collection.whereEqualTo("shared", true).observe(),
        collection.whereEqualTo("ownerId", uid).observe(),
    ) { shared, own -> (shared + own).distinctBy { it.id } }
