package com.example.aria.ui

import androidx.lifecycle.ViewModelStore
import com.example.aria.MainDispatcherRule
import com.example.aria.actions.ActionMessages
import com.example.aria.actions.AppChoice
import com.example.aria.actions.ExecutionResult
import com.example.aria.actions.FakeActionExecutor
import com.example.aria.command.RuleBasedCommandParser
import com.example.aria.history.FakeHistoryStore
import com.example.aria.history.MAX_HISTORY_RECORDS
import com.example.aria.permissions.MicrophonePermissionChecker
import com.example.aria.voice.FakeSpeechRecognizerManager
import com.example.aria.voice.FakeTextToSpeechManager
import com.example.aria.voice.SpeechError
import com.example.aria.voice.SpeechEvent
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * A-12: stable history ids through startup, clear and ViewModel recreation.
 * The fakes and the injected clock make the collision window deterministic;
 * the real file/JSON adapter remains covered by HistoryStoreInstrumentedTest.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class AssistantViewModelHistoryIdTest {

    private val dispatcher = UnconfinedTestDispatcher()

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule(dispatcher)

    private var nowMillis = 1_000L
    private val fixtures = mutableListOf<Fixture>()

    private class Fixture(
        val store: FakeHistoryStore,
        val speech: FakeSpeechRecognizerManager,
        val tts: FakeTextToSpeechManager,
        val executor: FakeActionExecutor,
        val vm: AssistantViewModel,
        val owner: ViewModelStore
    ) {
        fun stop() = owner.clear()
    }

    private fun fixture(store: FakeHistoryStore = FakeHistoryStore()): Fixture {
        val speech = FakeSpeechRecognizerManager()
        val tts = FakeTextToSpeechManager()
        val executor = FakeActionExecutor()
        val vm = AssistantViewModel(
            speechRecognizerManager = speech,
            permissionChecker = MicrophonePermissionChecker { true },
            textToSpeechManager = tts,
            commandParser = RuleBasedCommandParser(),
            actionExecutor = executor,
            computeDispatcher = dispatcher,
            ioDispatcher = dispatcher,
            clockMillis = { nowMillis },
            confirmationWindow = ConfirmationWindow { awaitCancellation() },
            historyStore = store
        )
        val owner = ViewModelStore().apply { put("aria-history-id", vm) }
        return Fixture(store, speech, tts, executor, vm, owner).also { fixtures += it }
    }

    @After
    fun clearViewModels() {
        fixtures.forEach { it.stop() }
    }

    private fun record(
        id: Long,
        transcript: String,
        timestamp: Long,
        status: AssistantStatus = AssistantStatus.SUCCESS,
        source: InputSource = InputSource.VOICE
    ) = CommandRecord(
        id = id,
        timestampMillis = timestamp,
        rawSpeech = transcript,
        normalizedText = transcript.lowercase(),
        commandType = "VOLUME_UP",
        handler = "VolumeActionHandler",
        status = status,
        message = "stored $transcript",
        source = source
    )

    private fun assertUnique(ids: List<Long>) {
        assertEquals("duplicate history ids: $ids", ids.size, ids.toSet().size)
    }

    private fun assertIncreasing(ids: List<Long>) {
        assertTrue("ids must strictly increase: $ids", ids.zipWithNext().all { (a, b) -> a < b })
    }

    @Test
    fun coldStartCommandBeforeLoadHasNoDuplicateIdsAndPublishesBeforeDisk() = runTest(dispatcher) {
        // RED ON THE BASE: nextId starts at 1, so the command gets 1 before
        // this gate opens; restored row "first" also has id 1. The assertion
        // below is on ids, not row count, so it measures the actual defect.
        // The extra id 1_000 also defeats a naive clock-only allocation.
        val gate = CompletableDeferred<Unit>()
        val stored = listOf(
            record(1_000L, "clock-sized legacy id", 900L, source = InputSource.TEXT),
            record(3L, "third", 3L),
            record(2L, "second", 2L),
            record(1L, "first", 1L)
        )
        val store = FakeHistoryStore(stored).apply { loadDeferred = gate }
        val f = fixture(store)
        assertTrue(store.loadStarted)
        assertFalse(gate.isCompleted)

        f.vm.onSubmitTextInput("turn the volume up")

        val beforeLoad = f.vm.uiState.value.history.single()
        assertEquals("turn the volume up", beforeLoad.rawSpeech)
        assertEquals("Media volume up to 60%.", f.vm.uiState.value.message)
        assertEquals("Media volume up to 60%.", f.vm.uiState.value.spokenReply)
        assertTrue(f.tts.spoken.contains("Media volume up to 60%."))
        assertEquals(0, store.saves.size)
        assertFalse(gate.isCompleted)

        gate.complete(Unit)

        val afterLoad = f.vm.uiState.value.history
        assertEquals(5, afterLoad.size)
        assertEquals(beforeLoad, afterLoad.first())
        assertEquals(stored, afterLoad.drop(1))
        assertUnique(afterLoad.map { it.id })
        assertNotEquals("the fake clock itself is also a legacy id", 1_000L, beforeLoad.id)
        assertEquals(afterLoad, store.stored)
        assertEquals(listOf("turn the volume up", "clock-sized legacy id", "third", "second", "first"),
            afterLoad.map { it.rawSpeech })
    }

    @Test
    fun idsAreStrictlyIncreasingWithinSessionEvenWhenClockMovesBackwards() = runTest(dispatcher) {
        val f = fixture()

        f.vm.onSubmitTextInput("turn the volume up")
        nowMillis = 999L
        f.vm.onSubmitTextInput("turn the volume down")
        nowMillis = 998L
        f.vm.onSubmitTextInput("silent mode")

        val ids = f.vm.uiState.value.history.map { it.id }.reversed()
        assertIncreasing(ids)
        assertUnique(ids)
        assertEquals(listOf("silent mode", "turn the volume down", "turn the volume up"),
            f.vm.uiState.value.history.map { it.rawSpeech })
    }

    @Test
    fun idsContinueAcrossSimulatedRestartAtSameMillisecondAfterLoad() = runTest(dispatcher) {
        val store = FakeHistoryStore()
        val first = fixture(store)
        first.vm.onSubmitTextInput("turn the volume up")
        val oldId = first.vm.uiState.value.history.single().id
        first.stop()

        val reopened = fixture(store)
        assertEquals(listOf(oldId), reopened.vm.uiState.value.history.map { it.id })
        reopened.vm.onSubmitTextInput("turn the volume down")

        val ids = reopened.vm.uiState.value.history.map { it.id }.reversed()
        assertIncreasing(ids)
        assertUnique(ids)
        assertEquals(oldId, ids.first())
        assertEquals(reopened.vm.uiState.value.history, store.stored)
    }

    @Test
    fun optimisticIdsContinueAcrossGatedRestartAtSameMillisecond() = runTest(dispatcher) {
        val firstGate = CompletableDeferred<Unit>()
        val store = FakeHistoryStore().apply { loadDeferred = firstGate }
        val first = fixture(store)
        first.vm.onSubmitTextInput("turn the volume up")
        val oldId = first.vm.uiState.value.history.single().id
        firstGate.complete(Unit)
        assertEquals(listOf(oldId), store.stored.map { it.id })
        first.stop()

        val restartGate = CompletableDeferred<Unit>()
        store.loadDeferred = restartGate
        val reopened = fixture(store)
        reopened.vm.onSubmitTextInput("turn the volume down")
        val newId = reopened.vm.uiState.value.history.single().id
        assertTrue("same-ms gated restart reused $oldId", newId > oldId)
        assertEquals(1, store.saves.size)

        restartGate.complete(Unit)

        assertEquals(listOf(newId, oldId), reopened.vm.uiState.value.history.map { it.id })
        assertUnique(reopened.vm.uiState.value.history.map { it.id })
        assertEquals(reopened.vm.uiState.value.history, store.stored)
    }

    @Test
    fun restoredLegacyIdsArePreservedVerbatimAndLoadDoesNotWrite() = runTest(dispatcher) {
        val stored = listOf(
            record(4_000_000_000L, "wide legacy id", 900L, AssistantStatus.REJECTED, InputSource.TEXT),
            record(7L, "gap", 800L, AssistantStatus.ERROR),
            record(0L, "zero", 700L)
        )
        val store = FakeHistoryStore(stored)
        val f = fixture(store)

        assertEquals(stored, f.vm.uiState.value.history)
        assertEquals(listOf(4_000_000_000L, 7L, 0L), f.vm.uiState.value.history.map { it.id })
        assertEquals(0, store.saves.size)
        assertEquals(stored, store.stored)

        f.vm.onSubmitTextInput("turn the volume up")
        assertEquals(stored, f.vm.uiState.value.history.drop(1))
        assertTrue(f.vm.uiState.value.history.first().id > 4_000_000_000L)
        assertUnique(f.vm.uiState.value.history.map { it.id })
    }

    @Test
    fun clearDuringLoadDoesNotResurrectRowsOrReuseAnAssignedId() = runTest(dispatcher) {
        val gate = CompletableDeferred<Unit>()
        val store = FakeHistoryStore(listOf(record(1L, "old", 1L))).apply { loadDeferred = gate }
        val f = fixture(store)
        f.vm.onSubmitTextInput("turn the volume up")
        val oldId = f.vm.uiState.value.history.single().id

        f.vm.clearHistory()
        assertTrue(f.vm.uiState.value.history.isEmpty())
        gate.complete(Unit)

        assertTrue(f.vm.uiState.value.history.isEmpty())
        assertTrue(store.stored.isEmpty())
        assertEquals(1, store.clearCount)
        assertEquals(0, store.saves.size)

        f.vm.onSubmitTextInput("turn the volume down")
        val newId = f.vm.uiState.value.history.single().id
        assertTrue("clear reused $oldId", newId > oldId)
        assertNotEquals(1L, newId)
        assertEquals(listOf(newId), store.stored.map { it.id })
    }

    @Test
    fun clearBeforeAnyCommandDuringLoadDoesNotReuseRestoredIds() = runTest(dispatcher) {
        val gate = CompletableDeferred<Unit>()
        val store = FakeHistoryStore(listOf(record(1L, "old", 1L))).apply { loadDeferred = gate }
        val f = fixture(store)

        f.vm.clearHistory()
        gate.complete(Unit)
        assertTrue(f.vm.uiState.value.history.isEmpty())
        assertTrue(store.stored.isEmpty())

        f.vm.onSubmitTextInput("turn the volume up")

        assertNotEquals(1L, f.vm.uiState.value.history.single().id)
        assertEquals(f.vm.uiState.value.history, store.stored)
    }

    @Test
    fun sameStoreReopenAfterClearDoesNotReuseAnAssignedId() = runTest(dispatcher) {
        val gate = CompletableDeferred<Unit>()
        val store = FakeHistoryStore(listOf(record(1L, "old", 1L))).apply { loadDeferred = gate }
        val first = fixture(store)
        first.vm.onSubmitTextInput("turn the volume up")
        val oldId = first.vm.uiState.value.history.single().id
        first.vm.clearHistory()
        gate.complete(Unit)
        assertTrue(store.stored.isEmpty())
        first.stop()

        val reopened = fixture(store)
        reopened.vm.onSubmitTextInput("turn the volume down")

        assertTrue(reopened.vm.uiState.value.history.single().id > oldId)
        assertEquals(reopened.vm.uiState.value.history, store.stored)
    }

    @Test
    fun twoCommandsInSameMillisecondHaveDistinctIds() = runTest(dispatcher) {
        val f = fixture()

        f.vm.onSubmitTextInput("turn the volume up")
        f.vm.onSubmitTextInput("turn the volume down")

        val rows = f.vm.uiState.value.history
        assertEquals(listOf(1_000L, 1_000L), rows.map { it.timestampMillis })
        assertUnique(rows.map { it.id })
        assertIncreasing(rows.map { it.id }.reversed())
    }

    @Test
    fun forceStopReopenRoundTripPreservesIdsAndOrder() = runTest(dispatcher) {
        val store = FakeHistoryStore()
        val first = fixture(store)
        first.vm.onSubmitTextInput("turn the volume up")
        nowMillis += 1L
        first.vm.onSubmitTextInput("turn the volume down")
        val beforeStop = first.vm.uiState.value.history
        assertEquals(beforeStop, store.stored)
        first.stop()

        nowMillis += 1L
        val reopened = fixture(store)

        assertEquals(beforeStop, reopened.vm.uiState.value.history)
        assertEquals(beforeStop.map { it.id }, reopened.vm.uiState.value.history.map { it.id })
        assertEquals(listOf("turn the volume down", "turn the volume up"),
            reopened.vm.uiState.value.history.map { it.rawSpeech })
        assertEquals(2, store.saves.size)
    }

    @Test
    fun newestFirstAndCapRemainUnchangedWhenLoadFinishesAfterCommand() = runTest(dispatcher) {
        val gate = CompletableDeferred<Unit>()
        val stored = (MAX_HISTORY_RECORDS downTo 1).map { index ->
            record(index.toLong(), "row $index", index.toLong())
        }
        val store = FakeHistoryStore(stored).apply { loadDeferred = gate }
        val f = fixture(store)

        nowMillis = 2_000L
        f.vm.onSubmitTextInput("turn the volume up")
        val newId = f.vm.uiState.value.history.single().id
        gate.complete(Unit)

        val rows = f.vm.uiState.value.history
        assertEquals(MAX_HISTORY_RECORDS, rows.size)
        assertEquals(newId, rows.first().id)
        assertEquals("turn the volume up", rows.first().rawSpeech)
        assertEquals("row 2", rows.last().rawSpeech)
        assertFalse(rows.any { it.rawSpeech == "row 1" })
        assertEquals(stored.take(MAX_HISTORY_RECORDS - 1), rows.drop(1))
        assertUnique(rows.map { it.id })
        assertEquals(rows, store.stored)
    }

    @Test
    fun allHistoryRowPathsShareTheIdSequence() = runTest(dispatcher) {
        val f = fixture()
        f.vm.onSubmitTextInput("turn the volume up")
        f.vm.onMicrophoneTapped()
        f.speech.emit(SpeechEvent.Failure(SpeechError.NO_MATCH))

        f.executor.result = ExecutionResult.NeedsConfirmation(
            message = ActionMessages.callConfirmationPrompt("Alex", "5550100"),
            contactName = "Alex",
            phoneNumber = "5550100",
            smsText = null
        )
        f.vm.onSubmitTextInput("call alex")
        assertEquals(2, f.vm.uiState.value.history.size)
        f.vm.onConfirmationCancelled()

        f.executor.result = ExecutionResult.NeedsChoice(
            message = "Which app?",
            spokenName = "chrome",
            options = listOf(AppChoice("com.chrome.beta", "Chrome Beta"),
                AppChoice("com.chrome.dev", "Chrome Dev")),
            remainingCount = 0
        )
        f.vm.onSubmitTextInput("open chrome")
        assertEquals(3, f.vm.uiState.value.history.size)
        f.vm.onAppChoiceCancelled()

        val rows = f.vm.uiState.value.history
        assertEquals(4, rows.size)
        assertUnique(rows.map { it.id })
        assertIncreasing(rows.map { it.id }.reversed())
        assertEquals(rows, f.store.stored)
    }

    @Test
    fun rotationRetainsTheSameViewModelAndHistoryIds() = runTest(dispatcher) {
        val f = fixture()
        f.vm.onSubmitTextInput("turn the volume up")
        val beforeRotation = f.vm.uiState.value.history

        // The Activity is recreated on rotation, not the ViewModelStore.
        val retained = androidx.lifecycle.ViewModelProvider(
            f.owner,
            object : androidx.lifecycle.ViewModelProvider.Factory {
                override fun <T : androidx.lifecycle.ViewModel> create(modelClass: Class<T>): T =
                    error("rotation must reuse the retained ViewModel")
            }
        ).get("aria-history-id", AssistantViewModel::class.java)

        assertSame(f.vm, retained)
        assertEquals(beforeRotation, retained.uiState.value.history)
        assertEquals(1, f.store.loadCount)
    }
}
