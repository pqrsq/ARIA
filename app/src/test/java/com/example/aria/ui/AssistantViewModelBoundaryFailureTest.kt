package com.example.aria.ui

import com.example.aria.MainDispatcherRule
import com.example.aria.actions.ActionMessages
import com.example.aria.actions.ExecutionResult
import com.example.aria.actions.FakeActionExecutor
import com.example.aria.command.CommandParser
import com.example.aria.command.RuleBasedCommandParser
import com.example.aria.history.FakeHistoryStore
import com.example.aria.permissions.MicrophonePermissionChecker
import com.example.aria.voice.FakeSpeechRecognizerManager
import com.example.aria.voice.FakeTextToSpeechManager
import com.example.aria.voice.SpeechError
import com.example.aria.voice.SpeechEvent
import com.example.aria.voice.SpeechMessages
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * PHASE A-08 — what the USER sees when the recogniser boundary fails.
 *
 * WHY THIS IS SEPARATE FROM [com.example.aria.voice.RecognizerBoundaryTest]:
 * that file proves the manager-side contract (throw → invalidate → one typed
 * event). This one proves the other half the audit cared about — that the
 * ViewModel's existing [AssistantViewModel] failure path turns that event into a
 * usable card, exactly ONE truthful history row, and a state the next mic tap can
 * recover from. A contained exception that produced no card would still be a
 * broken app; only both halves together satisfy A-08.
 *
 * The recogniser here is the fake, so the "throw" is modelled as the manager's
 * post-containment output ([SpeechEvent.Failure]) arriving through the same
 * session-filtered stream the real one uses. That is deliberate: A-08 must not
 * add a second route into the ViewModel, so the test drives the route that
 * already exists.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class AssistantViewModelBoundaryFailureTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val dispatcher = UnconfinedTestDispatcher()

    private val speech = FakeSpeechRecognizerManager()
    private val tts = FakeTextToSpeechManager()
    private val executor = FakeActionExecutor()
    private val parser: CommandParser = RuleBasedCommandParser()
    private val history = FakeHistoryStore()

    private val callGate = ExecutionResult.NeedsConfirmation(
        message = ActionMessages.callConfirmationPrompt("Alex Rivera", "5550100"),
        contactName = "Alex Rivera",
        phoneNumber = "5550100",
        smsText = null
    )

    private fun viewModel(hasPermission: Boolean = true): AssistantViewModel {
        speech.recognitionAvailable = true
        tts.isReady = true
        return AssistantViewModel(
            speechRecognizerManager = speech,
            permissionChecker = MicrophonePermissionChecker { hasPermission },
            textToSpeechManager = tts,
            commandParser = parser,
            actionExecutor = executor,
            computeDispatcher = dispatcher,
            ioDispatcher = dispatcher,
            historyStore = history
        )
    }

    // ── one failure → one truthful row, and a usable card ────────────────────

    @Test
    fun `a contained boundary failure shows ONE error card and exactly ONE history row`() =
        runTest(dispatcher) {
            val vm = viewModel()
            vm.onMicrophoneTapped()
            val rowsBefore = vm.uiState.value.history.size

            speech.emit(SpeechEvent.Failure(SpeechError.RECOGNIZER_START_FAILED))

            val state = vm.uiState.value
            assertEquals(AssistantStatus.ERROR, state.status)
            assertEquals(
                SpeechMessages.forError(SpeechError.RECOGNIZER_START_FAILED),
                state.message
            )
            assertEquals("exactly one new row", rowsBefore + 1, state.history.size)
            assertEquals(AssistantStatus.ERROR, state.history.first().status)
            assertEquals(
                "the row carries the same truthful sentence as the card",
                state.message,
                state.history.first().message
            )
            assertEquals("and it is persisted once", 1, history.stored.size)
            assertNull("a failed boundary has no transcript", state.rawSpeech)
        }

    @Test
    fun `the error copy is usable and never claims the service is missing`() =
        runTest(dispatcher) {
            val vm = viewModel()
            vm.onMicrophoneTapped()

            speech.emit(SpeechEvent.Failure(SpeechError.RECOGNIZER_START_FAILED))

            val message = vm.uiState.value.message.orEmpty()
            assertTrue("tells the user what to do: $message", message.contains("try again", true))
            assertTrue(
                "must not say the device has no recognition service: $message",
                !message.contains("No speech recognition service")
            )
        }

    @Test
    fun `the listening state is cleared, so the card is not left pretending to listen`() =
        runTest(dispatcher) {
            val vm = viewModel()
            vm.onMicrophoneTapped()
            assertEquals(AssistantStatus.LISTENING, vm.uiState.value.status)

            speech.emit(SpeechEvent.Failure(SpeechError.RECOGNIZER_START_FAILED))

            val state = vm.uiState.value
            assertEquals(AssistantStatus.ERROR, state.status)
            assertNull("no live partial transcript survives", state.rawSpeech)
            assertFalse(
                "and the permission prompt is not left armed",
                state.isAwaitingPermission
            )
        }

    // ── B. no wedged state: the next explicit tap tries again ────────────────

    @Test
    fun `the next explicit mic tap is not wedged by a contained failure`() =
        runTest(dispatcher) {
            // THE "no wedged state" REQUIREMENT. A containment that reported an
            // error but left the manager looking busy would trade a crash for a
            // permanently dead microphone.
            val vm = viewModel()
            vm.onMicrophoneTapped()
            speech.emit(SpeechEvent.Failure(SpeechError.RECOGNIZER_START_FAILED))
            assertEquals(AssistantStatus.ERROR, vm.uiState.value.status)
            val startsBefore = speech.startCount

            vm.onMicrophoneTapped()

            assertEquals("the tap really opened a new session", startsBefore + 1, speech.startCount)
            assertEquals(AssistantStatus.LISTENING, vm.uiState.value.status)
            assertNull("and the old error is not left on the card", vm.uiState.value.message)

            // And that session can complete normally, proving nothing was wedged.
            speech.emitSuccessfulSession("turn the volume up")
            assertEquals(AssistantStatus.SPEAKING, vm.uiState.value.status)
        }

    @Test
    fun `a contained permission failure is recoverable once the grant comes back`() =
        runTest(dispatcher) {
            // The SecurityException case, end to end: the VM's check passed, the
            // platform said no. The card must explain it, and the permission flow
            // must still be able to open a session afterwards.
            val vm = viewModel()
            vm.onMicrophoneTapped()
            speech.emit(SpeechEvent.Failure(SpeechError.PERMISSION_DENIED))

            assertEquals(AssistantStatus.ERROR, vm.uiState.value.status)
            assertEquals(1, vm.uiState.value.history.size)
            assertEquals(
                SpeechMessages.PERMISSION_DENIED,
                vm.uiState.value.message
            )

            val startsBefore = speech.startCount
            vm.onMicrophonePermissionResult(granted = true, permanentlyDenied = false)

            assertEquals(startsBefore + 1, speech.startCount)
            assertEquals(AssistantStatus.LISTENING, vm.uiState.value.status)
        }

    // ── C. gate dismissal follows the EXISTING V1.4 rule ─────────────────────

    @Test
    fun `a contained boundary failure dismisses a pending gate with ONE truthful cancelled row`() =
        runTest(dispatcher) {
            // A-08 must not invent gate semantics. A failure is a "new interaction
            // that produced nothing usable", which V1.4 already defines as a
            // supersede: one cancelled row, then the error row on top.
            val vm = viewModel()
            executor.result = callGate
            vm.onSubmitTextInput("call alex rivera")
            assertNotNull("the gate is open", vm.uiState.value.pendingConfirmation)

            vm.onMicrophoneTapped()
            speech.emit(SpeechEvent.Failure(SpeechError.RECOGNIZER_START_FAILED))

            val state = vm.uiState.value
            assertNull("the gate must not survive a failed new interaction", state.pendingConfirmation)
            assertEquals(
                "one cancelled row, then the error row — in that order",
                2,
                state.history.size
            )
            assertEquals(
                "the newest row is the boundary failure",
                SpeechMessages.forError(SpeechError.RECOGNIZER_START_FAILED),
                state.history.first().message
            )
            assertEquals(
                "and beneath it, the truthful cancellation",
                AssistantStatus.REJECTED,
                state.history[1].status
            )
            assertEquals(AssistantStatus.ERROR, state.status)
            assertTrue("nothing was dispatched", executor.confirmedExecuted.isEmpty())
        }

    @Test
    fun `an idle boundary failure writes one row, not one per listener callback`() =
        runTest(dispatcher) {
            // The "no duplicate rows" requirement, expressed the way a device
            // would break it: the manager emits once, and the ViewModel must not
            // add a row for anything that follows (no stray event is invented
            // here; this pins that a single event stays a single row).
            val vm = viewModel()
            vm.onMicrophoneTapped()
            val rowsBefore = vm.uiState.value.history.size

            speech.emit(SpeechEvent.Failure(SpeechError.RECOGNIZER_START_FAILED))

            assertEquals(rowsBefore + 1, vm.uiState.value.history.size)
            assertEquals(1, history.stored.size)
        }
}
