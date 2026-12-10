package com.example.aria.ui

import com.example.aria.MainDispatcherRule
import com.example.aria.actions.ActionMessages
import com.example.aria.actions.Assurance
import com.example.aria.actions.ExecutionResult
import com.example.aria.actions.FakeActionExecutor
import com.example.aria.command.CommandParser
import com.example.aria.command.RuleBasedCommandParser
import com.example.aria.history.FakeHistoryStore
import com.example.aria.permissions.MicrophonePermissionChecker
import com.example.aria.voice.FakeSpeechRecognizerManager
import com.example.aria.voice.FakeTextToSpeechManager
import com.example.aria.voice.TtsEvent
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Rule
import org.junit.Test

/**
 * PHASE A-05 — how a [ExecutionResult.Success] reaches the screen, by assurance.
 *
 * WHAT THIS FILE PINS: the status mapping (VERIFIED → SUCCESS, REQUESTED →
 * REQUESTED, HANDED_OFF → HANDED_OFF), that speech cannot repaint either of the
 * unverified statuses, that settling keeps them, and that history persists them.
 *
 * WHY THE EXECUTOR IS A FAKE: the handler-level truth is pinned by
 * `ResultAssuranceTest`; here the question is only what the ViewModel does with
 * the result it is handed. The **real** [RuleBasedCommandParser] still runs, so
 * the transcript → command → result → state chain is genuine.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class AssistantViewModelAssuranceTest {

    private val dispatcher = UnconfinedTestDispatcher()

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule(dispatcher)

    private val speech = FakeSpeechRecognizerManager()
    private val tts = FakeTextToSpeechManager()
    private val executor = FakeActionExecutor()
    private val parser: CommandParser = RuleBasedCommandParser()

    private fun viewModel(store: FakeHistoryStore = FakeHistoryStore()): AssistantViewModel {
        speech.recognitionAvailable = true
        tts.isReady = true
        return AssistantViewModel(
            speechRecognizerManager = speech,
            permissionChecker = MicrophonePermissionChecker { true },
            textToSpeechManager = tts,
            commandParser = parser,
            actionExecutor = executor,
            computeDispatcher = dispatcher,
            ioDispatcher = dispatcher,
            clockMillis = { 1_000L },
            historyStore = store
        )
    }

    /** One complete interaction: tap, speak, final transcript. */
    private fun AssistantViewModel.say(transcript: String) {
        onMicrophoneTapped()
        speech.emitSuccessfulSession(transcript)
    }

    // ── 1 & 3 — mapping + neutral labels through the real mapping ─────────────

    @Test
    fun `a torch timeout maps to REQUESTED and never to SUCCESS`() = runTest(dispatcher) {
        executor.result = ExecutionResult.Success(
            ActionMessages.flashlightRequest(true),
            Assurance.REQUESTED
        )
        val vm = viewModel()

        vm.say("turn on the flashlight")
        // Settle the spoken reply: the card must still be REQUESTED afterwards.
        tts.finishSpeaking()

        val state = vm.uiState.value
        assertEquals(AssistantStatus.REQUESTED, state.status)
        assertEquals(AssistantStatus.REQUESTED, state.history.single().status)
        // The SENTENCE is unchanged — this phase is about the status only.
        assertEquals(ActionMessages.flashlightRequest(true), state.message)
    }

    @Test
    fun `an app launch maps to HANDED_OFF and never to SUCCESS`() = runTest(dispatcher) {
        executor.result = ExecutionResult.Success("Opening Spotify.", Assurance.HANDED_OFF)
        val vm = viewModel()

        vm.say("open spotify")
        tts.finishSpeaking()

        assertEquals(AssistantStatus.HANDED_OFF, vm.uiState.value.status)
        assertEquals(AssistantStatus.HANDED_OFF, vm.uiState.value.history.single().status)
    }

    @Test
    fun `a default-constructed success is delivered as SPEAKING first, then SUCCESS`() = runTest(dispatcher) {
        // The contrast with the two tests above, and the reason they can be
        // written the way they are: a VERIFIED success IS read aloud, so it
        // passes through SPEAKING and only settles when the audio ends.
        executor.result = ExecutionResult.Success("Media volume up to 60%.")
        val vm = viewModel()

        vm.say("turn the volume up")
        assertEquals(AssistantStatus.SPEAKING, vm.uiState.value.status)
        tts.finishSpeaking()

        assertEquals(AssistantStatus.SUCCESS, vm.uiState.value.status)
    }

    @Test
    fun `a default-constructed success still maps to SUCCESS`() = runTest(dispatcher) {
        // The backward-compatibility promise, end to end: a handler that has not
        // been annotated keeps today's behaviour exactly.
        executor.result = ExecutionResult.Success("Media volume up to 60%.")
        val vm = viewModel()

        vm.say("turn the volume up")
        tts.finishSpeaking()

        assertEquals(AssistantStatus.SUCCESS, vm.uiState.value.status)
        assertEquals(AssistantStatus.SUCCESS, vm.uiState.value.history.single().status)
    }

    // ── 7 — speech cannot repaint an unverified result ────────────────────────

    @Test
    fun `speaking a REQUESTED result does not repaint it as SPEAKING or SUCCESS`() = runTest(dispatcher) {
        executor.result = ExecutionResult.Success(
            ActionMessages.flashlightRequest(false),
            Assurance.REQUESTED
        )
        val vm = viewModel()

        vm.say("turn off the torch")

        // The result is settled the moment it is published: no SPEAKING detour.
        assertEquals(AssistantStatus.REQUESTED, vm.uiState.value.status)

        // A late SpeakStarted from the fake's own synchronous emit must not reopen
        // it, and finishing the utterance must not settle it into SUCCESS.
        tts.emit(TtsEvent.SpeakStarted(tts.lastUtteranceId()))
        assertEquals(AssistantStatus.REQUESTED, vm.uiState.value.status)
        tts.finishSpeaking()
        assertEquals(AssistantStatus.REQUESTED, vm.uiState.value.status)
        assertNotEquals(AssistantStatus.SUCCESS, vm.uiState.value.status)
    }

    @Test
    fun `speaking a HANDED_OFF result does not repaint it`() = runTest(dispatcher) {
        executor.result = ExecutionResult.Success(
            ActionMessages.navigation("Milan"),
            Assurance.HANDED_OFF
        )
        val vm = viewModel()

        vm.say("navigate to milan")
        assertEquals(AssistantStatus.HANDED_OFF, vm.uiState.value.status)

        tts.emit(TtsEvent.SpeakStarted(tts.lastUtteranceId()))
        tts.finishSpeaking()

        assertEquals(AssistantStatus.HANDED_OFF, vm.uiState.value.status)
    }

    @Test
    fun `toggling mute cannot turn a HANDED_OFF row into SUCCESS`() = runTest(dispatcher) {
        // `onTtsEnabledChanged` only rewrites SPEAKING, and a hand-off is never
        // SPEAKING — but that is exactly the kind of assumption worth pinning,
        // because the pre-A-05 code reached SUCCESS from that branch.
        executor.result = ExecutionResult.Success("Opening settings.", Assurance.HANDED_OFF)
        val vm = viewModel()
        vm.say("open settings")
        assertEquals(AssistantStatus.HANDED_OFF, vm.uiState.value.status)

        vm.onTtsEnabledChanged(false)
        assertEquals(AssistantStatus.HANDED_OFF, vm.uiState.value.status)

        vm.onTtsEnabledChanged(true)
        assertEquals(AssistantStatus.HANDED_OFF, vm.uiState.value.status)
    }

    // ── 8 — settling returns the row's own status ─────────────────────────────

    @Test
    fun `settledStatusFor keeps the row's own assurance status`() = runTest(dispatcher) {
        // The second half of the original defect: the history row was honest while
        // the CARD drifted to COMPLETED once the reply finished. Both new statuses
        // must survive that transition.
        listOf(
            Assurance.REQUESTED to AssistantStatus.REQUESTED,
            Assurance.HANDED_OFF to AssistantStatus.HANDED_OFF,
            Assurance.VERIFIED to AssistantStatus.SUCCESS
        ).forEach { (assurance, expected) ->
            val vm = viewModel()
            executor.result = ExecutionResult.Success("Done: $assurance.", assurance)

            vm.say("volume up")
            tts.finishSpeaking()

            assertEquals("settled status for $assurance", expected, vm.uiState.value.status)
        }
    }

    // ── 9 — persistence of the new statuses ──────────────────────────────────

    @Test
    fun `the new statuses are persisted verbatim and reload identically`() = runTest(dispatcher) {
        // The store sees the enum itself; FileHistoryStore writes `status.name`
        // (pinned on a device), so this proves the ViewModel does not translate
        // an unverified row into something greener on the way to disk.
        val store = FakeHistoryStore()
        val vm = viewModel(store)
        executor.result = ExecutionResult.Success("Opening Spotify.", Assurance.HANDED_OFF)

        vm.say("open spotify")

        assertEquals(AssistantStatus.HANDED_OFF, store.stored.single().status)
        assertEquals(vm.uiState.value.history.single(), store.stored.single())

        // A fresh ViewModel over the same store restores the row unchanged.
        val restored = viewModel(store)
        assertEquals(AssistantStatus.HANDED_OFF, restored.uiState.value.history.single().status)
    }

    // ── The gate's dispatched half is a hand-off ─────────────────────────────

    @Test
    fun `a consented dial writes a HANDED_OFF row, not a COMPLETED one`() = runTest(dispatcher) {
        val vm = viewModel()
        executor.result = ExecutionResult.NeedsConfirmation(
            message = ActionMessages.callConfirmationPrompt("Alex", "5550100"),
            contactName = "Alex",
            phoneNumber = "5550100",
            smsText = null
        )
        executor.confirmedResult = ExecutionResult.Success(
            ActionMessages.callingContact("Alex"),
            Assurance.HANDED_OFF
        )

        vm.onSubmitTextInput("call alex")
        assertEquals(AssistantStatus.CONFIRMING, vm.uiState.value.status)

        vm.onConfirmationConfirmed()
        tts.finishSpeaking()

        val row = vm.uiState.value.history.single()
        assertEquals(AssistantStatus.HANDED_OFF, row.status)
        assertEquals(ActionMessages.callingContact("Alex"), row.message)
        assertFalse(
            "a dial intent must never be reported as a completed call",
            vm.uiState.value.status == AssistantStatus.SUCCESS
        )
    }
}
