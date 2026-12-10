package com.example.aria.actions

import com.example.aria.command.AssistantCommand
import com.example.aria.notes.NoteEntry
import com.example.aria.notes.NoteStore

/**
 * Pure command-to-note logic. Persistence is supplied through [NoteStore]; the
 * handler itself has no Android APIs, permissions, or device-side effects.
 *
 * PHASE A-05 — a success here stays [Assurance.VERIFIED]: the claim is backed by
 * the store's own answer (`append` returning true, `readAll` returning the rows
 * that produced the count). A NOTE ON THE LIMIT: the store's contract is that it
 * does not throw, so a false return is the only failure signal available; when it
 * returns true, the note is in the store, and the read path is a genuine
 * read-back of what is there.
 */
class NoteActionHandler(
    private val noteStore: NoteStore,
    private val clockMillis: () -> Long
) {

    private val idLock = Any()
    private var monotonicCounter = 0L
    private var lastGeneratedId: Long? = null

    suspend fun handle(command: AssistantCommand): ExecutionResult = when (command) {
        is AssistantCommand.SaveNote -> save(command)
        AssistantCommand.ReadNotes -> read()
        else -> ExecutionResult.NotSupported(ActionMessages.UNEXPECTED)
    }

    private suspend fun save(command: AssistantCommand.SaveNote): ExecutionResult {
        val entry = createEntry(command.text)
        return if (noteStore.append(entry)) {
            ExecutionResult.Success(ActionMessages.NOTE_SAVED)
        } else {
            ExecutionResult.Failure(ActionMessages.NOTE_SAVE_FAILED)
        }
    }

    private suspend fun read(): ExecutionResult {
        val newestFirst = noteStore.readAll().sortedWith(
            compareByDescending<NoteEntry> { it.timestampMillis }.thenByDescending { it.id }
        )
        if (newestFirst.isEmpty()) {
            return ExecutionResult.Success(ActionMessages.NO_NOTES_YET)
        }

        val count = newestFirst.size
        val noun = if (count == 1) "note" else "notes"
        val latestThree = newestFirst.take(3)
            .mapIndexed { index, entry -> "${index + 1}. ${entry.text}" }
            .joinToString(" ")
        return ExecutionResult.Success(
            "You have $count $noun. The latest three: $latestThree"
        )
    }

    /**
     * Uses wall time as the id seed and a monotonic offset to disambiguate saves
     * in the same millisecond or when the clock moves backward.
     */
    private fun createEntry(text: String): NoteEntry = synchronized(idLock) {
        val timestamp = clockMillis()
        val clockSeededId = Math.addExact(timestamp, monotonicCounter)
        monotonicCounter = Math.addExact(monotonicCounter, 1L)
        val previousId = lastGeneratedId
        val id = if (previousId == null || clockSeededId > previousId) {
            clockSeededId
        } else {
            Math.addExact(previousId, 1L)
        }
        lastGeneratedId = id
        NoteEntry(id = id, timestampMillis = timestamp, text = text)
    }
}
