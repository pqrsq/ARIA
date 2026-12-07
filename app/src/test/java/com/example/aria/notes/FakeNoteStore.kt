package com.example.aria.notes

/** In-memory [NoteStore] for JVM tests. */
class FakeNoteStore(
    val stored: MutableList<NoteEntry> = mutableListOf(),
    var appendResult: Boolean = true
) : NoteStore {

    val appended: MutableList<NoteEntry> = mutableListOf()
    var readCalls: Int = 0
        private set

    override suspend fun append(entry: NoteEntry): Boolean {
        appended += entry
        if (appendResult) stored += entry
        return appendResult
    }

    override suspend fun readAll(): List<NoteEntry> {
        readCalls += 1
        return stored.toList()
    }
}
