package com.example.aria.actions

import com.example.aria.command.AssistantCommand
import com.example.aria.notes.FakeNoteStore
import com.example.aria.notes.NoteEntry
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class NoteActionHandlerTest {

    @Test
    fun `saving a note appends it with the clock value`() = runTest {
        val store = FakeNoteStore()
        val handler = NoteActionHandler(store, clockMillis = { 1_234L })

        val result = handler.handle(AssistantCommand.SaveNote("Buy milk and bread."))

        val expected = NoteEntry(1_234L, 1_234L, "Buy milk and bread.")
        assertEquals("save result", ExecutionResult.Success("Saved your note."), result)
        assertEquals("one note is appended", listOf(expected), store.appended)
        assertEquals("saved note is visible", listOf(expected), store.stored)
        assertEquals("save does not read the store", 0, store.readCalls)
    }

    @Test
    fun `a failed append returns the contracted failure`() = runTest {
        val store = FakeNoteStore(appendResult = false)
        val handler = NoteActionHandler(store, clockMillis = { 2_000L })

        val result = handler.handle(AssistantCommand.SaveNote("Call Alex"))

        assertEquals(
            "failed save wording",
            ExecutionResult.Failure("Could not save your note."),
            result
        )
        assertEquals("failed appends still receive the note", 1, store.appended.size)
        assertEquals("failed append does not alter stored notes", emptyList<NoteEntry>(), store.stored)
    }

    @Test
    fun `reading an empty store returns the empty wording`() = runTest {
        val store = FakeNoteStore()
        val handler = NoteActionHandler(store, clockMillis = { 3_000L })

        val result = handler.handle(AssistantCommand.ReadNotes)

        assertEquals(
            "empty read wording",
            ExecutionResult.Success("You have no notes yet."),
            result
        )
        assertEquals("read is called once", 1, store.readCalls)
        assertEquals("read does not append", emptyList<NoteEntry>(), store.appended)
    }

    @Test
    fun `reading notes lists the newest three first`() = runTest {
        val store = FakeNoteStore(
            stored = mutableListOf(
                NoteEntry(1L, 1_000L, "oldest"),
                NoteEntry(4L, 4_000L, "newest"),
                NoteEntry(2L, 2_000L, "middle"),
                NoteEntry(3L, 3_000L, "newer")
            )
        )
        val handler = NoteActionHandler(store, clockMillis = { 5_000L })

        val result = handler.handle(AssistantCommand.ReadNotes)

        assertEquals(
            "latest three wording and order",
            ExecutionResult.Success(
                "You have 4 notes. The latest three: 1. newest 2. newer 3. middle"
            ),
            result
        )
        assertEquals("read is called once", 1, store.readCalls)
        assertEquals("read does not append", emptyList<NoteEntry>(), store.appended)
    }

    @Test
    fun `a single note uses singular count wording`() = runTest {
        val store = FakeNoteStore(
            stored = mutableListOf(NoteEntry(7L, 7_000L, "Remember the keys"))
        )
        val handler = NoteActionHandler(store, clockMillis = { 8_000L })

        val result = handler.handle(AssistantCommand.ReadNotes)

        assertEquals(
            "singular note wording",
            ExecutionResult.Success(
                "You have 1 note. The latest three: 1. Remember the keys"
            ),
            result
        )
    }

    @Test
    fun `two notes are listed without adding an empty third item`() = runTest {
        val store = FakeNoteStore(
            stored = mutableListOf(
                NoteEntry(1L, 1_000L, "older note"),
                NoteEntry(2L, 2_000L, "newer note")
            )
        )
        val handler = NoteActionHandler(store, clockMillis = { 3_000L })

        val result = handler.handle(AssistantCommand.ReadNotes)

        assertEquals(
            "two-note wording",
            ExecutionResult.Success(
                "You have 2 notes. The latest three: 1. newer note 2. older note"
            ),
            result
        )
    }

    @Test
    fun `generated ids increase when the clock repeats or moves backward`() = runTest {
        val store = FakeNoteStore()
        val times = listOf(5_000L, 5_000L, 4_000L)
        var clockIndex = 0
        val handler = NoteActionHandler(store, clockMillis = { times[clockIndex++] })

        listOf("first", "second", "third").forEach { text ->
            handler.handle(AssistantCommand.SaveNote(text))
        }

        assertEquals("ids remain strictly increasing", listOf(5_000L, 5_001L, 5_002L), store.appended.map { it.id })
        assertEquals("timestamps retain the injected clock", times, store.appended.map { it.timestampMillis })
    }
}
