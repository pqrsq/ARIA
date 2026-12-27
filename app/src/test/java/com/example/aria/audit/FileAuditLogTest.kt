package com.example.aria.audit

import com.example.aria.actions.Assurance
import com.example.aria.ui.InputSource
import com.example.aria.voice.SpeechError
import com.example.aria.voice.TtsError
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalCoroutinesApi::class)
class FileAuditLogTest {

    private val dispatcher = UnconfinedTestDispatcher()

    @get:Rule
    val temporary = TemporaryFolder()

    private fun log(maxEntries: Int = MAX_AUDIT_ENTRIES, rotationKeep: Int = AUDIT_ROTATION_KEEP) =
        FileAuditLog(
            directory = temporary.root,
            ioDispatcher = dispatcher,
            maxEntries = maxEntries,
            rotationKeep = rotationKeep
        )

    private fun entry(
        text: String,
        timestamp: Long = 1_000L,
        event: AuditEvent = AuditEvent.COMMAND
    ) = AuditEntry(
        id = 0L,
        timestampMillis = timestamp,
        event = event,
        source = InputSource.TEXT,
        rawText = text,
        commandType = "VOLUME_UP",
        resultType = AuditResultType.SUCCESS,
        assurance = Assurance.VERIFIED,
        sideEffectDispatched = true,
        message = "result",
        decisionText = "answer",
        speechError = SpeechError.NO_MATCH,
        ttsError = TtsError.SPEAK_FAILED,
        boundaryContained = true
    )

    @Test
    fun `append assigns ids and round trips escaped JSON fields`() = runTest(dispatcher) {
        val store = log()
        val first = store.append(entry("first \"quoted\"\nline", timestamp = 100L))
        val second = store.append(entry("second", timestamp = 200L))

        assertEquals(1L, first.id)
        assertEquals(2L, second.id)
        assertEquals(listOf(first, second), store.load())
        assertTrue(store.file.readText().lineSequence().count { it.isNotBlank() } == 2)
    }

    @Test
    fun `truncated last line preserves earlier entries and next id`() = runTest(dispatcher) {
        val store = log()
        val first = store.append(entry("one"))
        val second = store.append(entry("two"))
        store.file.appendText("{\"id\":3,\"timestampMillis\":")

        assertEquals(listOf(first, second), store.load())

        val third = store.append(entry("three"))
        assertEquals(3L, third.id)
        assertEquals(listOf("one", "two", "three"), store.load().map { it.rawText })
    }

    @Test
    fun `rotation keeps newest entries in append order`() = runTest(dispatcher) {
        val store = log(maxEntries = 5, rotationKeep = 2)
        repeat(5) { index -> store.append(entry("entry-${index + 1}", timestamp = index + 1L)) }

        store.append(entry("entry-6", timestamp = 6L))
        assertEquals(listOf(4L, 5L, 6L), store.load().map { it.id })

        store.append(entry("entry-7", timestamp = 7L))
        store.append(entry("entry-8", timestamp = 8L))
        assertEquals(listOf(4L, 5L, 6L, 7L, 8L), store.load().map { it.id })

        store.append(entry("entry-9", timestamp = 9L))
        assertEquals(listOf(7L, 8L, 9L), store.load().map { it.id })
        assertTrue(store.file.readLines().size <= 5)
    }

    @Test
    fun `reopening after rotation continues rather than reuses ids`() = runTest(dispatcher) {
        val store = log(maxEntries = 5, rotationKeep = 2)
        repeat(6) { index -> store.append(entry("entry-${index + 1}", timestamp = index + 1L)) }

        val reopened = log(maxEntries = 5, rotationKeep = 2)
        val next = reopened.append(entry("entry-7", timestamp = 7L))

        assertEquals(7L, next.id)
        assertEquals(listOf(4L, 5L, 6L, 7L), reopened.load().map { it.id })
    }

    @Test
    fun `truncated utf 8 tail preserves earlier transcript bytes`() = runTest(dispatcher) {
        val store = log()
        store.append(entry("héllo 😀"))
        store.file.appendText("{\"id\":2,\"timestampMillis\":")

        val next = store.append(entry("after crash"))

        assertEquals(2L, next.id)
        assertEquals(listOf("héllo 😀", "after crash"), store.load().map { it.rawText })
    }

    @Test
    fun `complete final object without newline is preserved`() = runTest(dispatcher) {
        val store = log()
        val first = store.append(entry("first"))
        store.file.writeText(store.file.readText().removeSuffix("\n"))

        val second = store.append(entry("second"))

        assertEquals(listOf(first, second), store.load())
        assertEquals(2, store.file.readLines().size)
    }

    @Test
    fun `high water mark survives removal of the jsonl file`() = runTest(dispatcher) {
        val store = log()
        store.append(entry("first"))
        store.file.delete()

        val next = store.append(entry("second"))

        assertEquals(2L, next.id)
        assertEquals(listOf("second"), store.load().map { it.rawText })
    }
}
