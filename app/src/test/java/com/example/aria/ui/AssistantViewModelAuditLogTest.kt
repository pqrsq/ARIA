package com.example.aria.ui

import com.example.aria.MainDispatcherRule
import com.example.aria.actions.ActionExecutor
import com.example.aria.actions.ActionMessages
import com.example.aria.actions.AppChoice
import com.example.aria.actions.Assurance
import com.example.aria.actions.ExecutionResult
import com.example.aria.actions.FakeActionExecutor
import com.example.aria.actions.SettingsActions
import com.example.aria.audit.AuditEntry
import com.example.aria.audit.AuditEvent
import com.example.aria.audit.AuditLog
import com.example.aria.audit.AuditResultType
import com.example.aria.audit.FakeAuditLog
import com.example.aria.command.AssistantCommand
import com.example.aria.command.RuleBasedCommandParser
import com.example.aria.history.FakeHistoryStore
import com.example.aria.history.HistoryStore
import com.example.aria.permissions.MicrophonePermissionChecker
import com.example.aria.permissions.PolicyAccessChecker
import com.example.aria.voice.FakeSpeechRecognizerManager
import com.example.aria.voice.FakeTextToSpeechManager
import com.example.aria.voice.RecognizerChoice
import com.example.aria.voice.SpeechError
import com.example.aria.voice.SpeechEvent
import com.example.aria.voice.SpeechMessages
import com.example.aria.voice.TtsError
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AssistantViewModelAuditLogTest {

    private val dispatcher = UnconfinedTestDispatcher()

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule(dispatcher)

    private val speech = FakeSpeechRecognizerManager()
    private val tts = FakeTextToSpeechManager()
    private val executor = FakeActionExecutor()
    private val history = FakeHistoryStore()
    private val audit = FakeAuditLog()
    private var nowMillis = 1_000L

    private val callGate = ExecutionResult.NeedsConfirmation(
        message = ActionMessages.callConfirmationPrompt("Alex Rivera", "5550100"),
        contactName = "Alex Rivera",
        phoneNumber = "5550100",
        smsText = null
    )

    private val options = listOf(
        AppChoice("com.chrome.beta", "Chrome Beta"),
        AppChoice("com.chrome.dev", "Chrome Dev")
    )
    private val choiceResult = ExecutionResult.NeedsChoice(
        message = ActionMessages.appChoicePrompt("chrome", options.size, 0),
        spokenName = "chrome",
        options = options,
        remainingCount = 0
    )

    private fun viewModel(
        auditLog: AuditLog = audit,
        actionExecutor: ActionExecutor = executor,
        historyStore: HistoryStore = history,
        window: ConfirmationWindow = ConfirmationWindow { awaitCancellation() },
        policyAccessChecker: PolicyAccessChecker = PolicyAccessChecker { false }
    ): AssistantViewModel {
        speech.recognitionAvailable = true
        tts.isReady = true
        return AssistantViewModel(
            speechRecognizerManager = speech,
            permissionChecker = MicrophonePermissionChecker { true },
            textToSpeechManager = tts,
            commandParser = RuleBasedCommandParser(),
            actionExecutor = actionExecutor,
            computeDispatcher = dispatcher,
            ioDispatcher = dispatcher,
            clockMillis = { nowMillis },
            confirmationWindow = window,
            policyAccessChecker = policyAccessChecker,
            historyStore = historyStore,
            auditLog = auditLog
        )
    }

    private fun AssistantViewModel.openCallGate() {
        executor.result = callGate
        onSubmitTextInput("call alex rivera")
    }

    private fun AssistantViewModel.openChoice() {
        executor.result = choiceResult
        onSubmitTextInput("open chrome")
    }

    @Test
    fun `dispatched then cancelled action leaves an audit entry but no publish row`() = runTest(dispatcher) {
        val blocking = BlockingExecutor()
        val vm = viewModel(actionExecutor = blocking)

        vm.onSubmitTextInput("turn the volume up")
        blocking.started.await()
        vm.onAppBackgrounded()
        testScheduler.runCurrent()

        val entry = audit.entries.single()
        assertEquals(AuditResultType.CANCELLED, entry.resultType)
        assertTrue("dispatch had started before cancellation", entry.sideEffectDispatched)
        assertEquals(InputSource.TEXT, entry.source)
        assertEquals("turn the volume up", entry.rawText)
        assertTrue("publish was cancelled, so history remains untouched", vm.uiState.value.history.isEmpty())
    }

    @Test
    fun `one executed command produces one audit entry and a suppressed repeat produces none`() =
        runTest(dispatcher) {
            val vm = viewModel()

            vm.onSubmitTextInput("turn the volume up")
            vm.onSubmitTextInput("turn the volume up")

            assertEquals(1, audit.entries.size)
            val entry = audit.entries.single()
            assertEquals(AuditEvent.COMMAND, entry.event)
            assertEquals(AuditResultType.SUCCESS, entry.resultType)
            assertEquals(Assurance.VERIFIED, entry.assurance)
            assertEquals(nowMillis, entry.timestampMillis)
            assertEquals("VOLUME_UP", entry.commandType)
            assertEquals(1, vm.uiState.value.history.size)
        }

    @Test
    fun `gate opened records the decision without dispatch`() = runTest(dispatcher) {
        val vm = viewModel()
        vm.openCallGate()

        val entry = audit.entries.single()
        assertEquals(AuditEvent.GATE_OPENED, entry.event)
        assertEquals(AuditResultType.NEEDS_CONFIRMATION, entry.resultType)
        assertFalse(entry.sideEffectDispatched)
        assertTrue(executor.confirmedExecuted.isEmpty())
    }

    @Test
    fun `gate confirmed records dispatch outcome and assurance`() = runTest(dispatcher) {
        val vm = viewModel()
        vm.openCallGate()
        executor.confirmedResult = ExecutionResult.Success("Calling Alex.", Assurance.HANDED_OFF)

        vm.onConfirmationConfirmed()

        assertEquals(2, audit.entries.size)
        val entry = audit.entries.last()
        assertEquals(AuditEvent.GATE_CONFIRMED, entry.event)
        assertEquals(AuditResultType.SUCCESS, entry.resultType)
        assertEquals(Assurance.HANDED_OFF, entry.assurance)
        assertTrue(entry.sideEffectDispatched)
        assertEquals(1, executor.confirmedExecuted.size)
    }

    @Test
    fun `gate cancelled records cancellation and preserves the existing rejected row`() =
        runTest(dispatcher) {
            val vm = viewModel()
            vm.openCallGate()

            vm.onConfirmationCancelled()

            val entry = audit.entries.last()
            assertEquals(AuditEvent.GATE_CANCELLED, entry.event)
            assertEquals(AuditResultType.CANCELLED, entry.resultType)
            assertFalse(entry.sideEffectDispatched)
            assertEquals(AssistantStatus.REJECTED, vm.uiState.value.history.single().status)
            assertTrue(executor.confirmedExecuted.isEmpty())
        }

    @Test
    fun `gate timed out records the timeout decision`() = runTest(dispatcher) {
        val timeout = CompletableDeferred<Unit>()
        val vm = viewModel(window = ConfirmationWindow { timeout.await() })
        vm.openCallGate()
        testScheduler.runCurrent()

        timeout.complete(Unit)
        testScheduler.runCurrent()

        assertEquals(AuditEvent.GATE_TIMED_OUT, audit.entries.last().event)
        assertTrue(executor.confirmedExecuted.isEmpty())
    }

    @Test
    fun `app choice opened and selected records both decisions`() = runTest(dispatcher) {
        val vm = viewModel()
        vm.openChoice()
        executor.choiceResult = ExecutionResult.Success("Opening Chrome Beta.", Assurance.HANDED_OFF)

        vm.onSubmitTextInput("1")

        assertEquals(AuditEvent.CHOICE_OPENED, audit.entries.first().event)
        val selected = audit.entries.last()
        assertEquals(AuditEvent.CHOICE_SELECTED, selected.event)
        assertEquals("1", selected.decisionText)
        assertEquals(Assurance.HANDED_OFF, selected.assurance)
        assertTrue(selected.sideEffectDispatched)
        assertEquals(1, executor.chosen.size)
    }

    @Test
    fun `app choice cancelled records cancellation`() = runTest(dispatcher) {
        val vm = viewModel()
        vm.openChoice()

        vm.onAppChoiceCancelled()

        val entry = audit.entries.last()
        assertEquals(AuditEvent.CHOICE_CANCELLED, entry.event)
        assertEquals(AuditResultType.CANCELLED, entry.resultType)
        assertFalse(entry.sideEffectDispatched)
        assertTrue(executor.chosen.isEmpty())
    }

    @Test
    fun `app choice timed out records the timeout decision`() = runTest(dispatcher) {
        val timeout = CompletableDeferred<Unit>()
        val vm = viewModel(window = ConfirmationWindow { timeout.await() })
        vm.openChoice()
        testScheduler.runCurrent()

        timeout.complete(Unit)
        testScheduler.runCurrent()

        assertEquals(AuditEvent.CHOICE_TIMED_OUT, audit.entries.last().event)
        assertTrue(executor.chosen.isEmpty())
    }

    @Test
    fun `boundary containment failure produces a boundary audit entry`() = runTest(dispatcher) {
        val vm = viewModel()
        vm.onMicrophoneTapped()

        speech.emit(
            SpeechEvent.Failure(
                SpeechError.RECOGNIZER_START_FAILED,
                boundaryContained = true
            )
        )

        val entry = audit.entries.single()
        assertEquals(AuditEvent.BOUNDARY_FAILURE, entry.event)
        assertTrue(entry.boundaryContained)
        assertEquals(SpeechError.RECOGNIZER_START_FAILED, entry.speechError)
        assertEquals(1, vm.uiState.value.history.size)
    }

    @Test
    fun `capability fallback is audited without ending the session or adding a failure row`() =
        runTest(dispatcher) {
            val vm = viewModel()
            vm.onMicrophoneTapped()
            val sessionId = speech.currentSessionId

            speech.emit(
                SpeechEvent.RecognizerFallback(
                    error = SpeechError.LANGUAGE_NOT_SUPPORTED,
                    from = RecognizerChoice.ON_DEVICE,
                    to = RecognizerChoice.SYSTEM
                )
            )

            val entry = audit.entries.single()
            assertEquals(AuditEvent.SPEECH_RECOGNIZER_FALLBACK, entry.event)
            assertEquals(SpeechError.LANGUAGE_NOT_SUPPORTED, entry.speechError)
            assertEquals(sessionId, speech.currentSessionId)
            assertTrue(vm.uiState.value.history.isEmpty())
        }

    @Test
    fun `ordinary speech failure produces a speech audit entry`() = runTest(dispatcher) {
        val vm = viewModel()
        vm.onMicrophoneTapped()

        speech.emit(SpeechEvent.Failure(SpeechError.NO_MATCH))

        val entry = audit.entries.single()
        assertEquals(AuditEvent.SPEECH_FAILURE, entry.event)
        assertFalse(entry.boundaryContained)
        assertEquals(SpeechError.NO_MATCH, entry.speechError)
        assertEquals(SpeechMessages.NO_SPEECH_CAPTURED, entry.rawText)
        assertEquals(AuditEntry.NO_COMMAND, entry.commandType)
    }

    @Test
    fun `tts failure produces a speech audit entry without breaking the command`() =
        runTest(dispatcher) {
            tts.acceptsSpeak = false
            val vm = viewModel()

            vm.onSubmitTextInput("turn the volume up")

            assertEquals(1, audit.entries.size)
            assertEquals(AuditEvent.COMMAND, audit.entries.single().event)
            assertEquals(TtsError.SPEAK_FAILED, audit.entries.single().ttsError)
            assertEquals(1, vm.uiState.value.history.size)
            assertTrue(tts.spoken.isEmpty())
        }

    @Test
    fun `audit write failure does not break card history or spoken reply`() = runTest(dispatcher) {
        audit.appendFailure = RuntimeException("read-only audit volume")
        val vm = viewModel()

        vm.onSubmitTextInput("turn the volume up")

        assertEquals(1, vm.uiState.value.history.size)
        assertEquals(1, history.stored.size)
        assertTrue(tts.spoken.contains(vm.uiState.value.history.single().message))
    }

    @Test
    fun `audit cancellation exception is rethrown by the guard`() = runTest(dispatcher) {
        val vm = viewModel()
        var caught: CancellationException? = null

        try {
            vm.guardAudit { throw CancellationException("audit cancelled") }
        } catch (error: CancellationException) {
            caught = error
        }

        assertEquals("audit cancelled", caught?.message)
        assertNull(vm.guardAudit { throw RuntimeException("ordinary write failure") })
    }

    @Test
    fun `audit phase leaves A-12 restored history rows and ids intact`() = runTest(dispatcher) {
        val restored = CommandRecord(
            id = 41L,
            timestampMillis = 10L,
            rawSpeech = "old command",
            commandType = "VOLUME_DOWN",
            status = AssistantStatus.SUCCESS,
            message = "old row"
        )
        val store = FakeHistoryStore(listOf(restored))
        val vm = viewModel(historyStore = store)

        vm.onSubmitTextInput("turn the volume up")

        val rows = vm.uiState.value.history
        assertEquals(2, rows.size)
        assertEquals(restored, rows.last())
        assertNotEquals(restored.id, rows.first().id)
        assertEquals("turn the volume up", rows.first().rawSpeech)
        assertEquals(1, audit.entries.size)
    }

    @Test
    fun `a new command supersedes an open gate without dispatching it`() = runTest(dispatcher) {
        val vm = viewModel()
        vm.openCallGate()
        executor.result = ExecutionResult.Success("Battery level is 50%.")

        vm.onSubmitTextInput("how much battery do i have")

        val superseded = audit.entries.single { it.event == AuditEvent.GATE_SUPERSEDED }
        assertEquals(AuditResultType.CANCELLED, superseded.resultType)
        assertEquals("how much battery do i have", superseded.decisionText)
        assertFalse(superseded.sideEffectDispatched)
        assertTrue(executor.confirmedExecuted.isEmpty())
    }

    @Test
    fun `a new command supersedes an open app choice without launching it`() = runTest(dispatcher) {
        val vm = viewModel()
        vm.openChoice()
        executor.result = ExecutionResult.Success("Media volume up to 60%.")

        vm.onSubmitTextInput("turn the volume up")

        val superseded = audit.entries.single { it.event == AuditEvent.CHOICE_SUPERSEDED }
        assertEquals(AuditResultType.CANCELLED, superseded.resultType)
        assertEquals("turn the volume up", superseded.decisionText)
        assertFalse(superseded.sideEffectDispatched)
        assertTrue(executor.chosen.isEmpty())
    }

    @Test
    fun `backgrounding and muting record the existing choice and gate exits`() = runTest(dispatcher) {
        val gateVm = viewModel()
        gateVm.openCallGate()
        gateVm.onAppBackgrounded()
        assertEquals(AuditEvent.GATE_CANCELLED, audit.entries.last().event)

        val choiceVm = viewModel()
        choiceVm.openChoice()
        choiceVm.onTtsEnabledChanged(false)
        assertEquals(AuditEvent.CHOICE_CANCELLED, audit.entries.last().event)
        assertTrue(executor.chosen.isEmpty())
    }

    @Test
    fun `settings retry records the refusal and the retry as separate decisions`() =
        runTest(dispatcher) {
            var granted = false
            executor.result = ExecutionResult.RequiresPermission(
                ActionMessages.DO_NOT_DISTURB_REQUIRED,
                SettingsActions.NOTIFICATION_POLICY_ACCESS
            )
            val vm = viewModel(policyAccessChecker = PolicyAccessChecker { granted })

            vm.onSubmitTextInput("silent mode")
            assertEquals(AuditResultType.REQUIRES_PERMISSION, audit.entries.single().resultType)

            granted = true
            executor.result = ExecutionResult.Success("Silent mode is on.")
            vm.onReturnedFromSettings()

            assertEquals(2, audit.entries.size)
            assertEquals(AuditResultType.SUCCESS, audit.entries.last().resultType)
            assertEquals(2, executor.executed.size)
        }

    @Test
    fun `a suspended audit append does not delay the card or spoken result`() =
        runTest(dispatcher) {
            val append = CompletableDeferred<Unit>()
            audit.appendDeferred = append
            val vm = viewModel()

            vm.onSubmitTextInput("turn the volume up")

            val row = vm.uiState.value.history.single()
            assertTrue(tts.spoken.contains(row.message))
            assertEquals(0, audit.entries.size)

            append.complete(Unit)
            testScheduler.runCurrent()
            assertEquals(1, audit.entries.size)
        }

    /** Starts the delegate and then remains suspended until the ViewModel cancels it. */
    private class BlockingExecutor : ActionExecutor {
        val started = CompletableDeferred<Unit>()

        override suspend fun execute(command: AssistantCommand): ExecutionResult {
            started.complete(Unit)
            awaitCancellation()
        }

        override suspend fun executeConfirmed(command: AssistantCommand): ExecutionResult = execute(command)
    }
}
