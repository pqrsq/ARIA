package com.example.aria.ui

import com.example.aria.MainDispatcherRule
import com.example.aria.actions.ActionMessages
import com.example.aria.actions.Assurance
import com.example.aria.actions.ExecutionResult
import com.example.aria.actions.FakeActionExecutor
import com.example.aria.actions.SettingsActions
import com.example.aria.command.AssistantCommand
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
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * V1.4 — the fail-closed call/SMS confirmation gate, from the ViewModel's side.
 *
 * WHAT THESE TESTS PROVE (the acceptance criteria, one each):
 *  - a resolved call/SMS opens a gate and dispatches NOTHING,
 *  - the gate shows the resolved name + number and the exact SMS text,
 *  - explicit consent (button OR a "yes" through the same runCommand pipeline)
 *    dispatches EXACTLY ONCE,
 *  - cancel, 20-second timeout, ON_STOP, a superseding command and a speech
 *    failure each clear the gate with ONE truthful REJECTED history row and
 *    never dispatch,
 *  - permission and ambiguity failures never open a gate (checks stay BEFORE
 *    confirmation),
 *  - stale callbacks (a confirm after the gate left) are no-ops.
 *
 * The real parser runs; the executor, speech and TTS engines are fakes. The
 * 20-second window is injected so the auto-cancel is asserted exactly — no
 * sleeping, no virtual-time scheduler assumptions.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class AssistantViewModelConfirmationGateTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val speech = FakeSpeechRecognizerManager()
    private val tts = FakeTextToSpeechManager()
    private val executor = FakeActionExecutor()
    private val parser: CommandParser = RuleBasedCommandParser()

    private val callGate = ExecutionResult.NeedsConfirmation(
        message = ActionMessages.callConfirmationPrompt("Alex Rivera", "5550100"),
        contactName = "Alex Rivera",
        phoneNumber = "5550100",
        smsText = null
    )

    private val smsText = "On my way, see you at 6!"
    private val smsGate = ExecutionResult.NeedsConfirmation(
        message = ActionMessages.smsConfirmationPrompt("Alex Rivera", "5550100", smsText),
        contactName = "Alex Rivera",
        phoneNumber = "5550100",
        smsText = smsText
    )

    /**
     * @param window the confirmation window port; the default parks forever so
     *   no test can be failed by a timeout it did not ask for.
     */
    private fun viewModel(
        window: ConfirmationWindow = ConfirmationWindow { awaitCancellation() }
    ): AssistantViewModel {
        speech.recognitionAvailable = true
        tts.isReady = true
        return AssistantViewModel(
            speechRecognizerManager = speech,
            permissionChecker = MicrophonePermissionChecker { true },
            textToSpeechManager = tts,
            commandParser = parser,
            actionExecutor = executor,
            computeDispatcher = mainDispatcherRule.testDispatcher,
            ioDispatcher = mainDispatcherRule.testDispatcher,
            confirmationWindow = window,
            historyStore = FakeHistoryStore()
        )
    }

    /** Opens the call gate through the normal pipeline (typed = same runCommand). */
    private fun AssistantViewModel.openCallGate() {
        executor.result = callGate
        onSubmitTextInput("call alex rivera")
    }

    private fun assertCallGateOpen(vm: AssistantViewModel) {
        val gate = vm.uiState.value.pendingConfirmation
        assertNotNull("a resolved call must open the gate", gate)
        assertEquals(AssistantStatus.CONFIRMING, vm.uiState.value.status)
        assertEquals("Alex Rivera", gate!!.contactName)
        assertEquals("5550100", gate.phoneNumber)
        assertNull("a call gate carries no SMS text", gate.smsText)
        assertEquals(callGate.message, vm.uiState.value.message)
        assertTrue(
            "the prompt must be spoken",
            tts.spoken.contains(callGate.message)
        )
        assertTrue(
            "no consent, nothing is dispatched",
            executor.confirmedExecuted.isEmpty()
        )
    }

    // --- Opening the gate ---------------------------------------------------

    @Test
    fun `a resolved call opens the gate and dispatches nothing`() {
        val vm = viewModel()
        vm.openCallGate()

        assertCallGateOpen(vm)
        assertEquals("no history row before consent or cancellation", 0, vm.uiState.value.history.size)
        assertEquals(listOf(AssistantCommand.CallContact("alex rivera")), executor.executed)
    }

    @Test
    fun `the gate carries the exact SMS text and the parsed command`() {
        val vm = viewModel()
        executor.result = smsGate
        vm.onSubmitTextInput("text alex $smsText")

        val gate = vm.uiState.value.pendingConfirmation
        assertNotNull(gate)
        assertEquals(smsText, gate!!.smsText)
        assertEquals(ConfirmationKind.SMS, gate.kind)
        assertEquals(AssistantCommand.SendMessage("alex", smsText), gate.command)
        assertEquals(smsGate.message, vm.uiState.value.message)
        assertTrue("no send before consent", executor.confirmedExecuted.isEmpty())
    }

    @Test
    fun `a permission failure never opens a gate`() {
        val vm = viewModel()
        executor.result = ExecutionResult.RequiresPermission(
            ActionMessages.CALL_PHONE_REQUIRED,
            SettingsActions.APPLICATION_DETAILS_SETTINGS
        )

        vm.onSubmitTextInput("call alex rivera")

        assertNull(vm.uiState.value.pendingConfirmation)
        assertEquals(AssistantStatus.ERROR, vm.uiState.value.status)
        assertEquals(1, vm.uiState.value.history.size)
        assertTrue(executor.confirmedExecuted.isEmpty())
    }

    @Test
    fun `an ambiguous contact never opens a gate`() {
        val vm = viewModel()
        executor.result = ExecutionResult.Failure(ActionMessages.ambiguousContact("alex rivera"))

        vm.onSubmitTextInput("call alex rivera")

        assertNull(vm.uiState.value.pendingConfirmation)
        assertEquals(AssistantStatus.ERROR, vm.uiState.value.status)
        assertTrue("ambiguity must not reach dispatch", executor.confirmedExecuted.isEmpty())
    }

    // --- Consent dispatches exactly once ------------------------------------

    @Test
    fun `the Confirm button dispatches exactly once and writes the dispatch row`() {
        val vm = viewModel()
        // PHASE A-05: the real handler marks a consented dial HANDED_OFF; the
        // fake mirrors that shape so the gate tests assert what ships.
        executor.confirmedResult =
            ExecutionResult.Success("Calling Alex Rivera.", Assurance.HANDED_OFF)
        vm.openCallGate()

        vm.onConfirmationConfirmed()

        assertEquals(
            listOf(AssistantCommand.CallContact("alex rivera")),
            executor.confirmedExecuted
        )
        assertNull(vm.uiState.value.pendingConfirmation)
        val row = vm.uiState.value.history.single()
        // PHASE A-05: an accepted dial is a hand-off, so the row says SENT.
        assertEquals(AssistantStatus.HANDED_OFF, row.status)
        assertEquals("Calling Alex Rivera.", row.message)
        assertEquals("CALL_CONTACT", row.commandType)
    }

    @Test
    fun `a double Confirm tap still dispatches exactly once`() {
        val vm = viewModel()
        // PHASE A-05: the real handler marks a consented dial HANDED_OFF; the
        // fake mirrors that shape so the gate tests assert what ships.
        executor.confirmedResult =
            ExecutionResult.Success("Calling Alex Rivera.", Assurance.HANDED_OFF)
        vm.openCallGate()

        vm.onConfirmationConfirmed()
        vm.onConfirmationConfirmed()

        assertEquals("exactly once after consent", 1, executor.confirmedExecuted.size)
        assertEquals("exactly one row", 1, vm.uiState.value.history.size)
    }

    @Test
    fun `a spoken yes through the same runCommand pipeline dispatches exactly once`() {
        val vm = viewModel()
        // PHASE A-05: the real handler marks a consented dial HANDED_OFF; the
        // fake mirrors that shape so the gate tests assert what ships.
        executor.confirmedResult =
            ExecutionResult.Success("Calling Alex Rivera.", Assurance.HANDED_OFF)
        vm.openCallGate()

        vm.onSubmitTextInput("yes")

        assertEquals(1, executor.confirmedExecuted.size)
        assertEquals(AssistantCommand.CallContact("alex rivera"), executor.confirmedExecuted.single())
        assertNull(vm.uiState.value.pendingConfirmation)
        assertEquals(1, vm.uiState.value.history.size)
        assertEquals(AssistantStatus.HANDED_OFF, vm.uiState.value.history.single().status)
    }

    @Test
    fun `a button confirm racing a spoken yes never dispatches twice`() {
        val vm = viewModel()
        // PHASE A-05: the real handler marks a consented dial HANDED_OFF; the
        // fake mirrors that shape so the gate tests assert what ships.
        executor.confirmedResult =
            ExecutionResult.Success("Calling Alex Rivera.", Assurance.HANDED_OFF)
        vm.openCallGate()

        vm.onSubmitTextInput("yes")
        vm.onConfirmationConfirmed()

        assertEquals(1, executor.confirmedExecuted.size)
        assertEquals(1, vm.uiState.value.history.size)
    }

    // --- Cancellation is truthful and never dispatches ----------------------

    @Test
    fun `the Cancel button never dispatches and records one truthful row`() {
        val vm = viewModel()
        vm.openCallGate()

        vm.onConfirmationCancelled()

        assertTrue(executor.confirmedExecuted.isEmpty())
        assertNull(vm.uiState.value.pendingConfirmation)
        val row = vm.uiState.value.history.single()
        assertEquals(AssistantStatus.REJECTED, row.status)
        assertEquals(
            ActionMessages.callCancelled("Alex Rivera"),
            row.message
        )
        assertEquals("CALL_CONTACT", row.commandType)
        assertEquals(AssistantStatus.REJECTED, vm.uiState.value.status)
    }

    @Test
    fun `a spoken no through the pipeline cancels truthfully`() {
        val vm = viewModel()
        vm.openCallGate()

        vm.onSubmitTextInput("no")

        assertTrue(executor.confirmedExecuted.isEmpty())
        val row = vm.uiState.value.history.single()
        assertEquals(AssistantStatus.REJECTED, row.status)
        assertEquals(ActionMessages.callCancelled("Alex Rivera"), row.message)
    }

    @Test
    fun `an SMS cancel row says nothing was sent`() {
        val vm = viewModel()
        executor.result = smsGate
        vm.onSubmitTextInput("text alex $smsText")

        vm.onConfirmationCancelled()

        assertTrue(executor.confirmedExecuted.isEmpty())
        val row = vm.uiState.value.history.single()
        assertEquals(AssistantStatus.REJECTED, row.status)
        assertEquals(ActionMessages.smsCancelled("Alex Rivera"), row.message)
    }

    @Test
    fun `a stale confirm after the gate left is a no-op`() {
        val vm = viewModel()
        // PHASE A-05: the real handler marks a consented dial HANDED_OFF; the
        // fake mirrors that shape so the gate tests assert what ships.
        executor.confirmedResult =
            ExecutionResult.Success("Calling Alex Rivera.", Assurance.HANDED_OFF)
        vm.openCallGate()
        vm.onConfirmationCancelled()

        vm.onConfirmationConfirmed()
        vm.onConfirmationCancelled()

        assertTrue("a late tap must never dispatch", executor.confirmedExecuted.isEmpty())
        assertEquals("and must never write a second row", 1, vm.uiState.value.history.size)
    }

    @Test
    fun `a stale spoken yes with no gate never dispatches`() {
        val vm = viewModel()
        vm.openCallGate()
        vm.onConfirmationCancelled()
        // With no gate, "yes" is just an unrecognised utterance again — the
        // fake must not answer it with another gate for this to be meaningful.
        executor.result = ExecutionResult.NotUnderstood(ActionMessages.NOT_UNDERSTOOD)

        vm.onSubmitTextInput("yes")

        assertTrue(executor.confirmedExecuted.isEmpty())
        assertNull(vm.uiState.value.pendingConfirmation)
        assertEquals(2, vm.uiState.value.history.size)
        assertEquals(
            AssistantStatus.NOT_UNDERSTOOD,
            vm.uiState.value.history.first().status
        )
    }

    // --- Supersede, background, failure -------------------------------------

    @Test
    fun `a new command supersedes the gate with a truthful cancelled row`() {
        val vm = viewModel()
        vm.openCallGate()
        executor.result = ExecutionResult.Success("Battery level is 50%.")

        vm.onSubmitTextInput("how much battery do i have")

        assertTrue("the new command is not a consent", executor.confirmedExecuted.isEmpty())
        assertNull(vm.uiState.value.pendingConfirmation)
        val rows = vm.uiState.value.history
        assertEquals(2, rows.size)
        assertEquals("the superseded gate row", ActionMessages.callCancelled("Alex Rivera"), rows[1].message)
        assertEquals(AssistantStatus.REJECTED, rows[1].status)
        assertEquals("the new command's own row", AssistantStatus.SUCCESS, rows[0].status)
    }

    @Test
    fun `ON_STOP clears the gate with a truthful row and no dispatch`() {
        val vm = viewModel()
        vm.openCallGate()

        vm.onAppBackgrounded()

        assertTrue(executor.confirmedExecuted.isEmpty())
        assertNull(vm.uiState.value.pendingConfirmation)
        val row = vm.uiState.value.history.single()
        assertEquals(AssistantStatus.REJECTED, row.status)
        assertEquals(ActionMessages.callCancelled("Alex Rivera"), row.message)
    }

    @Test
    fun `a speech failure while the gate is open cancels it before the error row`() {
        val vm = viewModel()
        vm.openCallGate()
        // The failure arrives from a real recognition session — open one the
        // same way the user would (the gate itself survives the tap; see the
        // mic-tap test above).
        vm.onMicrophoneTapped()

        speech.emit(SpeechEvent.Failure(SpeechError.NO_MATCH))

        assertTrue(executor.confirmedExecuted.isEmpty())
        assertNull(vm.uiState.value.pendingConfirmation)
        val rows = vm.uiState.value.history
        assertEquals(2, rows.size)
        assertEquals("the error lands on top", AssistantStatus.ERROR, rows[0].status)
        assertEquals("the cancelled gate row survives below", ActionMessages.callCancelled("Alex Rivera"), rows[1].message)
    }

    @Test
    fun `a new mic tap opens the answer session without clearing the gate`() {
        // Interpretation pinned by test: the tap itself must NOT cancel, or
        // voice confirmation would be unreachable (the tap is how the user
        // opens the mic to say yes). The gate leaves when the interaction
        // yields anything other than an explicit answer.
        val vm = viewModel()
        vm.openCallGate()

        vm.onMicrophoneTapped()

        assertNotNull("the gate survives the tap", vm.uiState.value.pendingConfirmation)
        assertEquals(AssistantStatus.LISTENING, vm.uiState.value.status)
        assertEquals(1, speech.startCount)
        assertTrue(executor.confirmedExecuted.isEmpty())
    }

    // --- The 20-second window ------------------------------------------------

    @Test
    fun `the 20 second window auto-cancels truthfully and never dispatches`() = runTest {
        val requested = mutableListOf<Long>()
        val windowElapsed = CompletableDeferred<Unit>()
        val vm = viewModel(ConfirmationWindow { millis ->
            requested += millis
            windowElapsed.await()
        })
        vm.openCallGate()

        assertEquals("the spec's window", listOf(AssistantViewModel.CONFIRMATION_TIMEOUT_MILLIS), requested)
        assertEquals(AssistantViewModel.CONFIRMATION_TIMEOUT_MILLIS, 20_000L)
        assertNotNull(vm.uiState.value.pendingConfirmation)

        windowElapsed.complete(Unit)
        testScheduler.runCurrent()

        assertTrue(executor.confirmedExecuted.isEmpty())
        assertNull(vm.uiState.value.pendingConfirmation)
        val row = vm.uiState.value.history.single()
        assertEquals(AssistantStatus.REJECTED, row.status)
        assertEquals(
            ActionMessages.callConfirmationTimedOut("Alex Rivera"),
            row.message
        )
    }

    @Test
    fun `a resolved gate disarms its window so a late elapsed never double-records`() = runTest {
        val windowElapsed = CompletableDeferred<Unit>()
        val vm = viewModel(ConfirmationWindow { windowElapsed.await() })
        // PHASE A-05: the real handler marks a consented dial HANDED_OFF; the
        // fake mirrors that shape so the gate tests assert what ships.
        executor.confirmedResult =
            ExecutionResult.Success("Calling Alex Rivera.", Assurance.HANDED_OFF)
        vm.openCallGate()

        vm.onConfirmationCancelled()
        // The window's awaiter was cancelled with the gate's job; completing
        // the deferred now must not produce a second row or a dispatch.
        windowElapsed.complete(Unit)
        testScheduler.runCurrent()

        assertTrue(executor.confirmedExecuted.isEmpty())
        assertEquals("only the cancel row", 1, vm.uiState.value.history.size)
        assertNull(vm.uiState.value.pendingConfirmation)
    }

    // --- The answer vocabulary (fail-closed) --------------------------------

    @Test
    fun `only explicit answers count as answers`() {
        assertEquals(ConfirmationAnswers.Answer.CONFIRM, ConfirmationAnswers.of("yes"))
        assertEquals(ConfirmationAnswers.Answer.CONFIRM, ConfirmationAnswers.of("Yes!"))
        assertEquals(ConfirmationAnswers.Answer.CONFIRM, ConfirmationAnswers.of("please confirm"))
        assertEquals(ConfirmationAnswers.Answer.CANCEL, ConfirmationAnswers.of("no"))
        assertEquals(ConfirmationAnswers.Answer.CANCEL, ConfirmationAnswers.of("Cancel."))
        assertEquals(ConfirmationAnswers.Answer.CANCEL, ConfirmationAnswers.of("no thanks"))
        // Everything else is NOT an answer — it supersedes the gate instead of
        // confirming it, which is what makes the gate fail-closed.
        assertNull(ConfirmationAnswers.of("call bob"))
        assertNull(ConfirmationAnswers.of("send it"))
        assertNull(ConfirmationAnswers.of(""))
    }

    @Test
    fun `an unrecognised utterance is not consent even when it is enthusiastic`() {
        val vm = viewModel()
        vm.openCallGate()
        executor.result = ExecutionResult.Success("Media volume up to 60%.")

        vm.onSubmitTextInput("volume up")

        assertTrue("never dispatch without an explicit yes", executor.confirmedExecuted.isEmpty())
        assertNull(vm.uiState.value.pendingConfirmation)
        val rows = vm.uiState.value.history
        assertEquals(2, rows.size)
        assertEquals("the new command ran on its own", AssistantStatus.SUCCESS, rows[0].status)
        assertEquals("the gate was superseded, not confirmed", AssistantStatus.REJECTED, rows[1].status)
        assertEquals(ActionMessages.callCancelled("Alex Rivera"), rows[1].message)
    }

    // --- The gate result type -----------------------------------------------

    @Test
    fun `a gate result is never reported as success`() {
        assertFalse(callGate.isSuccess)
        assertFalse(smsGate.isSuccess)
    }
}
