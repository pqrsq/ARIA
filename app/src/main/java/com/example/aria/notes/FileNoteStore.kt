package com.example.aria.notes

import android.util.Log
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * App-private JSON implementation of [NoteStore].
 *
 * This is the only notes class that touches Android or `org.json`. Reads never
 * migrate or rewrite the file; appends decode the current array and replace it
 * through a temporary file, matching the internal-file strategy of
 * [com.example.aria.history.FileHistoryStore].
 */
class FileNoteStore(
    private val directory: File,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
) : NoteStore {

    /** The app-private JSON file. Exposed for adapter checks and backup policy. */
    val file: File get() = File(directory, FILE_NAME)

    override suspend fun append(entry: NoteEntry): Boolean = withContext(ioDispatcher) {
        val notes = (readFromDisk() + entry).newestFirst()
        val array = JSONArray()
        notes.forEach { array.put(it.toJson()) }

        val target = file
        val temporary = File(directory, "$FILE_NAME.tmp")
        try {
            target.parentFile?.mkdirs()
            temporary.writeText(array.toString())
            if (moveIntoPlace(temporary, target)) {
                true
            } else {
                temporary.delete()
                false
            }
        } catch (error: IOException) {
            Log.w(TAG, "Could not write $FILE_NAME; note not saved.", error)
            temporary.delete()
            false
        }
    }

    override suspend fun readAll(): List<NoteEntry> = withContext(ioDispatcher) {
        readFromDisk()
    }

    /** Synchronous disk decode, called only from [ioDispatcher]. */
    private fun readFromDisk(): List<NoteEntry> {
        val source = file
        if (!source.isFile) return emptyList()

        val raw = try {
            source.readText()
        } catch (error: IOException) {
            Log.w(TAG, "Could not read $FILE_NAME; starting with an empty notes list.", error)
            return emptyList()
        }
        if (raw.isBlank()) return emptyList()

        val decoded = try {
            JSONArray(raw)
        } catch (error: JSONException) {
            Log.w(TAG, "Ignoring corrupt $FILE_NAME.", error)
            return emptyList()
        }

        val notes = ArrayList<NoteEntry>(decoded.length())
        for (index in 0 until decoded.length()) {
            val objectAt = decoded.optJSONObject(index) ?: continue
            objectAt.toNoteEntry()?.let(notes::add)
        }
        return notes.newestFirst()
    }

    private fun NoteEntry.toJson(): JSONObject = JSONObject().apply {
        put(KEY_ID, id)
        put(KEY_TIMESTAMP, timestampMillis)
        put(KEY_TEXT, text)
    }

    /** Invalid rows are skipped so one malformed object cannot hide other notes. */
    private fun JSONObject.toNoteEntry(): NoteEntry? {
        val id = optLong(KEY_ID, -1L)
        if (id < 0L) return null
        val timestamp = optLong(KEY_TIMESTAMP, -1L)
        if (timestamp < 0L) return null
        return NoteEntry(
            id = id,
            timestampMillis = timestamp,
            text = optString(KEY_TEXT, "")
        )
    }

    private fun List<NoteEntry>.newestFirst(): List<NoteEntry> =
        sortedWith(compareByDescending<NoteEntry> { it.timestampMillis }.thenByDescending { it.id })

    /** Atomic replacement when supported; otherwise replace without deleting first. */
    private fun moveIntoPlace(temporary: File, target: File): Boolean =
        try {
            Files.move(
                temporary.toPath(),
                target.toPath(),
                StandardCopyOption.ATOMIC_MOVE,
                StandardCopyOption.REPLACE_EXISTING
            )
            true
        } catch (notAtomic: AtomicMoveNotSupportedException) {
            try {
                Files.move(
                    temporary.toPath(),
                    target.toPath(),
                    StandardCopyOption.REPLACE_EXISTING
                )
                true
            } catch (error: IOException) {
                Log.w(TAG, "Could not replace $FILE_NAME; note not saved.", error)
                false
            }
        } catch (error: IOException) {
            Log.w(TAG, "Could not replace $FILE_NAME; note not saved.", error)
            false
        }

    companion object {
        private const val TAG = "FileNoteStore"

        const val FILE_NAME: String = "notes.json"

        private const val KEY_ID = "id"
        private const val KEY_TIMESTAMP = "timestampMillis"
        private const val KEY_TEXT = "text"
    }
}
