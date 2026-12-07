package com.example.aria.notes

/** One saved note, independent of Android and storage representation. */
data class NoteEntry(
    val id: Long,
    val timestampMillis: Long,
    val text: String
)

/**
 * Storage port for private quick notes.
 *
 * [append] returns false when the entry could not be persisted. [readAll] returns
 * entries newest first; a missing or corrupt backing store is treated as empty by
 * the Android adapter rather than exposed as an application failure.
 */
interface NoteStore {
    suspend fun append(entry: NoteEntry): Boolean

    suspend fun readAll(): List<NoteEntry>
}
