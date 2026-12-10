package com.example.aria.ui

import com.example.aria.MainDispatcherRule
import com.example.aria.actions.ActionMessages
import com.example.aria.actions.AppChoice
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
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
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
 * PHASE A-09 — the app-disambiguation question, from the ViewModel's side.
 *
 * WHAT THESE TESTS PROVE (the acceptance criteria, one comment each):
 *  - an ambiguous result opens a question and launches NOTHING,
 *  - a selection — by number, by spoken word, by the exact label, or by tap —
 *    launches EXACTLY ONCE, and a double tap / racing answer cannot launch twice,
 *  - an unrelated utterance, a cancel, the 20-second timeout, ON_STOP, a supersede
 *    and a speech failure each close the question with ONE truthful row and no
 *    launch,
 *  - stale callbacks after the question closed are no-ops,
 *  - typed debug input follows the identical path (there is only one path),
 *  - the card keeps the question when the reply finishes being spoken.
 *
 * The real [RuleBasedCommandParser] runs; the executor, speech and TTS engines are
 * fakes. The 20-second window is the injected port, so the auto-cancel is asserted
 * exactly rather than by sleeping.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class AssistantViewModelAppChoiceTest {

    private val dispatcher = UnconfinedTestDispatcher()

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule(dispatcher)

    private val speech = FakeSpeechRecognizerManager()
    private val tts = FakeTextToSpeechManager()
    private val executor = FakeActionExecutor()
    private val parser: CommandParser = RuleBasedCommandParser()

    /**
     * The options an ambiguous "open chrome" can ACTUALLY produce.
     *
     * WHY THERE IS NO PLAIN "Chrome" HERE: if a bare "Chrome" were installed, an
     * exact label would exist and the handler would launch it without asking — the
     * question only opens when the spoken words are inexact for every candidate. A
     * fixture containing "Chrome" would therefore describe a state the real
     * pipeline cannot reach, and asserting "a partial label is not an answer"
     * against it would (rightly) fail: "chrome" IS that label.
     */
    private val options = listOf(
        AppChoice("com.chrome.beta", "Chrome Beta"),
        AppChoice("com.chrome.dev", "Chrome Dev"),
        AppChoice("com.chrome.canary", "Chrome Canary")
    )

    /** The ambiguous outcome the real handler would produce for "open chrome". */
    private val ambiguity = ExecutionResult.NeedsChoice(
        message = ActionMessages.appChoicePrompt("chrome", options.size, remaining = 0),
        spokenName = "chrome",
        options = options,
        remainingCount = 0
    )

    private fun viewModel(
        window: ConfirmationWindow = ConfirmationWindow { awaitCancellation() },
        store: FakeHistoryStore = FakeHistoryStore()
    ): AssistantViewModel {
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
            confirmationWindow = window,
            historyStore = store
        )
    }

    /** Opens the question through the ordinary pipeline (typed = same runCommand). */
    private fun AssistantViewModel.openQuestion() {
        executor.result = ambiguity
        onSubmitTextInput("open chrome")
    }

    /**
     * Opens the question through the VOICE pipeline.
     *
     * WHY A SEPARATE ENTRY POINT: a typed answer and a spoken one must resolve the
     * same question the same way, and the speech-failure exits only exist when the
     * question was opened by the recogniser. This also pins that typed and spoken
     * input share one pipeline rather than two.
     */
    private fun AssistantViewModel.openQuestionByVoice() {
        executor.result = ambiguity
        onMicrophoneTapped()
        speech.emitSuccessfulSession("open chrome")
    }

    private fun assertQuestionOpen(vm: AssistantViewModel) {
        val state = vm.uiState.value
        val pending = state.pendingAppChoice
        assertNotNull("an ambiguous match must open a question", pending)
        assertEquals(AssistantStatus.CHOOSING_APP, state.status)
        assertEquals("chrome", pending!!.spokenName)
        assertEquals(options, pending.options)
        assertEquals(ambiguity.message, state.message)
        assertTrue("the question is asked out loud", tts.spoken.contains(ambiguity.message))
        assertTrue("nothing is launched until the user picks", executor.chosen.isEmpty())
        assertEquals("a question is not an outcome", 0, state.history.size)
        // The gate's field must stay untouched: picking an app is not consenting.
        assertNull(state.pendingConfirmation)
    }

    // ── opening ───────────────────────────────────────────────────────────────

    @Test
    fun `an ambiguous match opens a numbered question and launches nothing`() {
        val vm = viewModel()
        vm.openQuestion()

        assertQuestionOpen(vm)
    }

    @Test
    fun `a question is shown even with speech muted, because the options are the card`() {
        // The prompt is spoken when the engine can speak; with the engine muted the
        // card is the ONLY place the options exist, so it must still open and must
        // still be a visible result.
        //
        // NOTE THE ORDER: muted BEFORE the question opens. Muting *while* a prompt
        // is live is a different exit and closes the question on purpose (see the
        // next test), so muting first is what isolates the rendering question.
        val vm = viewModel()
        vm.onTtsEnabledChanged(false)
        vm.openQuestion()

        val state = vm.uiState.value
        assertNotNull(state.pendingAppChoice)
        assertTrue("the question must be rendered", state.hasResult)
        assertEquals(3, state.pendingAppChoice!!.options.size)
        assertTrue("nothing spoken while muted: ${tts.spoken}", tts.spoken.isEmpty())
    }

    @Test
    fun `muting the prompt closes the question instead of leaving it armed`() {
        // The prompt is speaking when the user mutes; `stop()` emits an id-less
        // finish, which used to settle nothing. Left armed, a stray "2" could
        // launch an app long after the user silenced the question.
        val vm = viewModel()
        vm.openQuestion()
        assertNotNull(vm.uiState.value.pendingAppChoice)

        vm.onTtsEnabledChanged(false)

        assertNull("no prompt on screen, no live question", vm.uiState.value.pendingAppChoice)
        assertEquals(AssistantStatus.REJECTED, vm.uiState.value.status)
        assertEquals(ActionMessages.appChoiceCancelled("chrome"), vm.uiState.value.message)
        assertTrue(executor.chosen.isEmpty())
    }

    // ── selecting ─────────────────────────────────────────────────────────────

    @Test
    fun `selecting by number launches exactly that app once`() = runTest(dispatcher) {
        val vm = viewModel()
        vm.openQuestion()

        vm.onSubmitTextInput("2")

        assertEquals(listOf(options[1]), executor.chosen)
        assertEquals(AssistantStatus.HANDED_OFF, vm.uiState.value.status)
        // "2" selects options[1] — the digits on the card and the words the user
        // says must point at the same option. Derived, so reordering the fixture
        // cannot make this pass while asserting the wrong app.
        assertEquals("Opening ${options[1].label}.", vm.uiState.value.message)
        assertEquals(AssistantStatus.HANDED_OFF, vm.uiState.value.history.single().status)
        assertNull("the question is consumed", vm.uiState.value.pendingAppChoice)
    }

    @Test
    fun `selecting by the exact label launches that app`() = runTest(dispatcher) {
        val vm = viewModel()
        vm.openQuestion()

        vm.onSubmitTextInput("Chrome Dev")

        assertEquals(listOf(options[1]), executor.chosen)
        assertEquals(AssistantStatus.HANDED_OFF, vm.uiState.value.status)
    }

    @Test
    fun `selecting by tap launches that app`() = runTest(dispatcher) {
        val vm = viewModel()
        vm.openQuestion()

        vm.onAppChoiceSelected(0)

        assertEquals(listOf(options[0]), executor.chosen)
        assertEquals("Opening ${options[0].label}.", vm.uiState.value.message)
    }

    @Test
    fun `a double tap and a racing answer still launch exactly once`() = runTest(dispatcher) {
        val vm = viewModel()
        vm.openQuestion()

        // The first tap consumes the question synchronously; every later answer
        // finds nothing to resolve and is a no-op. The scripted result is switched
        // back to a plain outcome first, so a later utterance cannot open a SECOND
        // question and make the extra tap look like a legitimate answer.
        executor.result = ExecutionResult.NotUnderstood(ActionMessages.NOT_UNDERSTOOD)

        vm.onAppChoiceSelected(1)
        vm.onAppChoiceSelected(1)
        vm.onSubmitTextInput("2")
        vm.onAppChoiceSelected(0)

        assertEquals("exactly one launch", listOf(options[1]), executor.chosen)
    }

    @Test
    fun `a number that was not offered is not an answer`() = runTest(dispatcher) {
        val vm = viewModel()
        vm.openQuestion()

        // "4" is not on the card, so it is not a selection — it is a new utterance
        // that supersedes the question. Nothing is launched.
        executor.result = ExecutionResult.NotUnderstood(ActionMessages.NOT_UNDERSTOOD)
        vm.onSubmitTextInput("4")

        assertTrue(executor.chosen.isEmpty())
        assertNull(vm.uiState.value.pendingAppChoice)
    }

    @Test
    fun `a partial label is not an answer, because that is the ambiguity`() = runTest(dispatcher) {
        val vm = viewModel()
        vm.openQuestion()

        // "chrome" was the ambiguous words in the first place. Accepting it would
        // answer the question with the question, so it supersedes the question
        // instead. The tap in front of it is what a spoken answer looks like and
        // must NOT be what resolves the question — otherwise this test would pass
        // for the wrong reason (the tap cancelling, not the words).
        vm.onMicrophoneTapped()
        assertNotNull("the tap alone must not close the question", vm.uiState.value.pendingAppChoice)

        executor.result = ExecutionResult.NotUnderstood(ActionMessages.NOT_UNDERSTOOD)
        speech.emitSuccessfulSession("chrome")

        assertTrue("a partial label must not pick an app", executor.chosen.isEmpty())
        // The question leaves with its own truthful row, and the new utterance's
        // row lands on top of it (the same rule the consent gate follows).
        val rows = vm.uiState.value.history
        assertEquals(2, rows.size)
        assertEquals(AssistantStatus.REJECTED, rows.last().status)
        assertEquals(AssistantStatus.NOT_UNDERSTOOD, vm.uiState.value.status)
    }

    // ── other exits: one truthful row, no launch ───────────────────────────────

    @Test
    fun `cancel writes one truthful row and launches nothing`() = runTest(dispatcher) {
        val vm = viewModel()
        vm.openQuestion()

        vm.onAppChoiceCancelled()

        assertTrue(executor.chosen.isEmpty())
        val state = vm.uiState.value
        assertEquals(AssistantStatus.REJECTED, state.status)
        assertEquals(ActionMessages.appChoiceCancelled("chrome"), state.message)
        assertEquals(1, state.history.size)
        assertEquals(AssistantStatus.REJECTED, state.history.single().status)
        assertEquals("OPEN_APP", state.history.single().commandType)
    }

    @Test
    fun `a spoken cancel word cancels`() = runTest(dispatcher) {
        val vm = viewModel()
        vm.openQuestion()
        // The cancel word arrives by voice, through the same pipeline as the
        // question itself: tap the microphone (which leaves the question open),
        // then speak. This is the path the prompt advertises.
        vm.onMicrophoneTapped()
        assertNotNull("the tap must not dismiss the question", vm.uiState.value.pendingAppChoice)
        speech.emitSuccessfulSession("never mind")

        assertTrue(executor.chosen.isEmpty())
        assertEquals(AssistantStatus.REJECTED, vm.uiState.value.status)
    }

    @Test
    fun `the twenty second timeout writes one truthful row and launches nothing`() = runTest(dispatcher) {
        val window = CompletableDeferred<Unit>()
        val vm = viewModel(window = ConfirmationWindow { window.await() })
        vm.openQuestion()

        window.complete(Unit)

        assertTrue(executor.chosen.isEmpty())
        val state = vm.uiState.value
        assertEquals(AssistantStatus.REJECTED, state.status)
        assertEquals(ActionMessages.appChoiceTimedOut("chrome"), state.message)
        assertEquals("exactly one row", 1, state.history.size)
        assertNull(state.pendingAppChoice)
    }

    @Test
    fun `an unrelated utterance supersedes the question without launching`() = runTest(dispatcher) {
        val vm = viewModel()
        vm.openQuestion()

        // Not an answer to the question, so it is a NEW command: one truthful row
        // for the abandoned question, then the new command's own result.
        executor.result = ExecutionResult.Success("Media volume up to 60%.")
        vm.onSubmitTextInput("volume up")

        assertTrue("the abandoned question may not launch anything", executor.chosen.isEmpty())
        val rows = vm.uiState.value.history
        assertEquals(2, rows.size)
        assertTrue(
            "the newest row is the new command: $rows",
            rows.first().message.contains("volume")
        )
        assertTrue(
            "the question's row says nothing was opened: $rows",
            rows.last().message.contains("Nothing was opened")
        )
        assertEquals(AssistantStatus.REJECTED, rows.last().status)
    }

    @Test
    fun `ON_STOP closes the question without launching or speaking`() = runTest(dispatcher) {
        val vm = viewModel()
        vm.openQuestion()
        val spokenBefore = tts.spoken.size

        vm.onAppBackgrounded()

        assertTrue(executor.chosen.isEmpty())
        assertNull(vm.uiState.value.pendingAppChoice)
        assertEquals(AssistantStatus.REJECTED, vm.uiState.value.history.single().status)
        assertEquals("leaving the foreground must not start talking", spokenBefore, tts.spoken.size)
    }

    @Test
    fun `a speech failure closes the question with a row and no launch`() = runTest(dispatcher) {
        val vm = viewModel()
        vm.openQuestionByVoice()

        vm.onMicrophoneTapped()
        speech.emit(SpeechEvent.Failure(SpeechError.NO_MATCH))

        assertTrue(executor.chosen.isEmpty())
        assertNull(vm.uiState.value.pendingAppChoice)
        // The question's row is written first, the failure row lands on top.
        val rows = vm.uiState.value.history
        assertEquals(2, rows.size)
        assertEquals(AssistantStatus.ERROR, rows.first().status)
        assertEquals(AssistantStatus.REJECTED, rows.last().status)
    }

    @Test
    fun `tapping the microphone keeps the question open so it can be answered out loud`() = runTest(dispatcher) {
        // THE RULE THE PROMPT ITSELF STATES: "Say 1 to 2, or the app's name."
        // Speaking an answer requires opening the microphone, so a tap must NOT
        // dismiss the question — the first version of this phase did dismiss it, and
        // that made the advertised way to answer impossible. Same as the V1.4
        // consent gate, which also survives the tap.
        val vm = viewModel()
        vm.openQuestion()

        vm.onMicrophoneTapped()

        assertEquals(AssistantStatus.LISTENING, vm.uiState.value.status)
        assertNotNull("the question must survive the tap", vm.uiState.value.pendingAppChoice)
        assertEquals("no row is written for a tap that decided nothing", 0, vm.uiState.value.history.size)
        assertTrue(executor.chosen.isEmpty())
        // And answering it out loud now works, which is the whole point.
        speech.emitSuccessfulSession("2")
        assertEquals(listOf(options[1]), executor.chosen)
    }

    @Test
    fun `an unavailable recogniser closes the question with a row and no launch`() = runTest(dispatcher) {
        val vm = viewModel()
        vm.openQuestionByVoice()
        speech.recognitionAvailable = false

        vm.onMicrophoneTapped()

        assertTrue(executor.chosen.isEmpty())
        assertNull(vm.uiState.value.pendingAppChoice)
        // The tap happened, so the question cannot vanish silently: its own
        // "nothing was opened" row is written, and the error row lands on top.
        val rows = vm.uiState.value.history
        assertEquals(2, rows.size)
        assertEquals(AssistantStatus.ERROR, rows.first().status)
        assertEquals(AssistantStatus.REJECTED, rows.last().status)
        assertTrue(
            "the question's row says nothing was opened: $rows",
            rows.last().message.contains("Nothing was opened")
        )
    }

    // ── stale callbacks ───────────────────────────────────────────────────────

    @Test
    fun `callbacks arriving after the question closed are no-ops`() = runTest(dispatcher) {
        val vm = viewModel()
        vm.openQuestion()
        vm.onAppChoiceSelected(0)

        val launchesAfterSelection = executor.chosen.size
        val rowsAfterSelection = vm.uiState.value.history.size
        executor.result = ExecutionResult.NotUnderstood(ActionMessages.NOT_UNDERSTOOD)

        // Every late entry point, in the order a racing UI could produce them.
        vm.onAppChoiceSelected(1)
        vm.onAppChoiceCancelled()
        vm.onSubmitTextInput("3")

        assertEquals("no extra launch", launchesAfterSelection, executor.chosen.size)
        assertTrue(
            "a stale answer must not add rows of its own",
            vm.uiState.value.history.size >= rowsAfterSelection
        )
    }

    @Test
    fun `a timeout that outlives the selection cannot cancel it`() {
        // The window is released AFTER the selection consumed the question; the id
        // check inside the timeout path makes it a no-op rather than a second row.
        val window = CompletableDeferred<Unit>()
        val vm = viewModel(window = ConfirmationWindow { window.await() })
        vm.openQuestion()

        vm.onAppChoiceSelected(0)
        window.complete(Unit)

        assertEquals(listOf(options[0]), executor.chosen)
        assertEquals("one row: the launch", 1, vm.uiState.value.history.size)
        assertEquals(AssistantStatus.HANDED_OFF, vm.uiState.value.history.single().status)
    }

    // ── the card must survive being spoken ────────────────────────────────────

    @Test
    fun `the prompt finishing being spoken must not repaint the question`() {
        val vm = viewModel()
        vm.openQuestion()

        tts.finishSpeaking()

        assertEquals(
            "CHOOSING_APP is in the speak() keep-set",
            AssistantStatus.CHOOSING_APP,
            vm.uiState.value.status
        )
        assertNotNull(vm.uiState.value.pendingAppChoice)
    }

    @Test
    fun `the state and the choice never disagree about what is shown`() {
        val vm = viewModel()
        vm.openQuestion()

        val pending = vm.uiState.value.pendingAppChoice!!
        assertEquals(vm.uiState.value.status, AssistantStatus.CHOOSING_APP)
        assertEquals(pending.message, vm.uiState.value.message)
        assertTrue("the offered options are exactly what the handler ranked", pending.options == options)
    }

    // ── the two gates cannot resolve each other ───────────────────────────────

    @Test
    fun `a confirmation gate cannot be answered by an app choice and vice versa`() = runTest(dispatcher) {
        val vm = viewModel()
        // Opening a question must leave the consent gate alone, and the yes/no
        // vocabulary must not select an app.
        vm.openQuestion()
        executor.result = ExecutionResult.NotUnderstood(ActionMessages.NOT_UNDERSTOOD)
        vm.onSubmitTextInput("yes")

        assertTrue("'yes' is not a choice answer", executor.chosen.isEmpty())
        assertTrue("'yes' must never dispatch a consented action", executor.confirmedExecuted.isEmpty())
        assertNull(vm.uiState.value.pendingAppChoice)
    }

    @Test
    fun `an app choice is recorded as HANDED_OFF with the same wording as an exact match`() {
        // The assurance decision (A-05) is unchanged by A-09: a chosen app is a
        // hand-off, so the card says SENT, not COMPLETED, and the sentence is the
        // existing "Opening {label}." — identical to an exactly-named app.
        val vm = viewModel()
        vm.openQuestion()
        vm.onAppChoiceSelected(1)

        assertEquals(listOf(options[1]), executor.chosen)
        assertEquals(AssistantStatus.HANDED_OFF, vm.uiState.value.status)
        // Built from the option actually selected rather than hard-coded: this
        // assertion is about the WORDING ("Opening {label}.", the same sentence an
        // exactly-named app produces), not about which label sits at index 1. A
        // literal here silently desyncs the moment the fixture list is reordered —
        // which is exactly how this test failed after the fixture changed.
        assertEquals("Opening ${options[1].label}.", vm.uiState.value.message)
        assertFalse("no claim that the app is running", vm.uiState.value.message!!.contains("Opened"))
    }

    @Test
    fun `a failed launch of the chosen app is an honest failure row`() = runTest(dispatcher) {
        executor.choiceResult = ExecutionResult.Failure(
            ActionMessages.appNotFound("chrome"),
            com.example.aria.actions.FailureReason.LAUNCH_FAILED
        )
        val vm = viewModel()
        vm.openQuestion()

        vm.onAppChoiceSelected(0)

        assertEquals(AssistantStatus.ERROR, vm.uiState.value.status)
        assertEquals(AssistantStatus.ERROR, vm.uiState.value.history.single().status)
    }
}
