package com.example.aria

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.aria.notes.FileNoteStore
import com.example.aria.notes.NoteEntry
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Device checks for the Android-only JSON adapter. */
@RunWith(AndroidJUnit4::class)
class NoteStoreInstrumentedTest {

    private lateinit var directory: File

    private fun newStore() = FileNoteStore(directory)

    @Before
    fun setUp() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        directory = File(context.filesDir, "notes-test-${System.nanoTime()}").apply { mkdirs() }
    }

    @After
    fun tearDown() {
        directory.deleteRecursively()
    }

    @Test
    fun appendedNotes_roundTripIdTimestampAndTextThroughJson() = runBlocking {
        val written = listOf(
            NoteEntry(2L, 2_000L, "second note with \"quotes\""),
            NoteEntry(1L, 1_000L, "first note")
        )
        val store = newStore()

        written.forEach { entry ->
            assertTrue("append succeeds for $entry", store.append(entry))
        }

        val json = store.file.readText()
        assertTrue("JSON stores the id", json.contains("\"id\":2"))
        assertTrue("JSON stores the timestamp", json.contains("\"timestampMillis\":2000"))
        assertTrue("JSON stores the note text", json.contains("second note with"))
        assertEquals("fresh store round-trip", written, newStore().readAll())
    }

    @Test
    fun notesFileName_isStableForThePrivacyExclusions() {
        assertEquals("declared notes file", "notes.json", FileNoteStore.FILE_NAME)
        assertEquals("store uses the excluded file", "notes.json", newStore().file.name)
    }

    @Test
    fun readAll_returnsNewestFirstEvenWhenTheFileIsOutOfOrder() = runBlocking {
        val store = newStore()
        store.file.writeText(
            """[
                {"id":1,"timestampMillis":1000,"text":"old"},
                {"id":3,"timestampMillis":3000,"text":"new"},
                {"id":2,"timestampMillis":2000,"text":"middle"}
            ]"""
        )

        assertEquals(
            "notes are newest first",
            listOf("new", "middle", "old"),
            store.readAll().map { it.text }
        )
    }

    @Test
    fun corruptJson_recoversToAnEmptyList() = runBlocking {
        val store = newStore()
        store.file.writeText("{ not a notes array ][")

        assertEquals("corrupt file is ignored", emptyList<NoteEntry>(), store.readAll())
    }

    @Test
    fun malformedRows_areDroppedWithoutLosingValidNotes() = runBlocking {
        val store = newStore()
        store.file.writeText(
            """[
                {"id":2,"timestampMillis":2000,"text":"kept"},
                {"timestampMillis":1500,"text":"missing id"},
                {"id":1,"timestampMillis":1000,"text":"also kept"}
            ]"""
        )

        assertEquals(
            "valid rows survive a malformed neighbor",
            listOf("kept", "also kept"),
            store.readAll().map { it.text }
        )
    }

    @Test
    fun readingDoesNotRewriteTheStoredBytes() = runBlocking {
        val store = newStore()
        store.file.writeText(
            """[
              { "id" : 1, "timestampMillis" : 1000, "text" : "old" },
              { "id" : 2, "timestampMillis" : 2000, "text" : "new" }
            ]
            """
        )
        val before = store.file.readBytes()

        store.readAll()

        assertTrue("readAll must not rewrite JSON bytes", before.contentEquals(store.file.readBytes()))
    }
}
