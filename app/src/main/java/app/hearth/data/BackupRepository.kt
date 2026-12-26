package app.hearth.data

import app.hearth.data.remote.PocketBase
import java.util.Locale
import kotlinx.serialization.Serializable

/** How the nightly backups are doing (server/hearth/backups.go). */
@Serializable
data class BackupStatus(
    /** This household looks after the server; the rest is empty for others. */
    val mine: Boolean = false,
    val on: Boolean = false, val running: Boolean = false, val folder: String = "",
    val last: String? = null, val size: Long = 0,
    /** Why the last try failed, in plain words. */
    val error: String? = null,
) {
    val lastAt: Long? get() = last?.let { runCatching { java.time.Instant.parse(it).toEpochMilli() }.getOrNull() }
}

class BackupRepository(private val pb: PocketBase) {
    /** A server from before backups has nothing to say about them. */
    suspend fun status(): BackupStatus =
        pb.send("GET", "api/hearth/backups")?.let { pb.json.decodeFromJsonElement(BackupStatus.serializer(), it) } ?: BackupStatus()

    /** Starts one; [status] tells how it goes. */
    suspend fun now(): BackupStatus =
        pb.hearth("backups/now")?.let { pb.json.decodeFromJsonElement(BackupStatus.serializer(), it) } ?: BackupStatus()
}

/** A file's size, for people: "84 MB". */
fun fileSize(bytes: Long): String {
    val mb = bytes / 1e6
    return when {
        mb < 1 -> "under 1 MB"
        mb < 1000 -> "${Math.round(mb)} MB"
        else -> String.format(Locale.ROOT, "%.1f GB", mb / 1000)
    }
}
