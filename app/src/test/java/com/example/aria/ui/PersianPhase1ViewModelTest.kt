package com.example.aria.ui

import com.example.aria.DEFAULT_LANGUAGE_TAG
import com.example.aria.LanguageSettings
import com.example.aria.MainDispatcherRule
import com.example.aria.PERSIAN_LANGUAGE_TAG
import com.example.aria.actions.ActionMessages
import com.example.aria.actions.AppChoice
import com.example.aria.actions.Assurance
import com.example.aria.actions.ExecutionResult
import com.example.aria.actions.FakeActionExecutor
import com.example.aria.command.AssistantCommand
import com.example.aria.command.CommandParser
import com.example.aria.command.LanguageAwareCommandParser
import com.example.aria.command.RuleBasedCommandParser
import com.example.aria.history.FakeHistoryStore
import com.example.aria.permissions.MicrophonePermissionChecker
import com.example.aria.voice.FakeSpeechRecognizerManager
import com.example.aria.voice.FakeTextToSpeechManager
import com.example.aria.voice.TtsEvent
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PersianPhase1ViewModelTest {

    private val dispatcher = UnconfinedTestDispatcher()

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule(dispatcher)

    private val speech = FakeSpeechRecognizerManager()
    private val tts = FakeTextToSpeechManager()
    private val executor = FakeActionExecutor()
    private val settings = LanguageSettings()

    private val callGate = ExecutionResult.NeedsConfirmation(
        message = ActionMessages.callConfirmationPrompt("Alex Rivera", "5550100"),
        contactName = "Alex Rivera",
        phoneNumber = "5550100",
        smsText = null
    )

    private fun viewModel(parser: CommandParser = RuleBasedCommandParser()): AssistantViewModel {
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
            confirmationWindow = ConfirmationWindow { awaitCancellation() },
            historyStore = FakeHistoryStore(),
            languageSettings = settings
        )
    }

    private fun openCallGate(vm: AssistantViewModel) {
        executor.result = callGate
        executor.confirmedResult = ExecutionResult.Success(
            ActionMessages.callingContact("Alex Rivera"),
            Assurance.HANDED_OFF
        )
        vm.onSubmitTextInput("call alex rivera")
    }

    private fun openAppChoice(vm: AssistantViewModel) {
        val options = listOf(
            AppChoice("com.chrome.beta", "Chrome Beta"),
            AppChoice("com.chrome.dev", "Chrome Dev")
        )
        executor.result = ExecutionResult.NeedsChoice(
            message = ActionMessages.appChoicePrompt("chrome", options.size, remaining = 0),
            spokenName = "chrome",
            options = options,
            remainingCount = 0
        )
        // As with the gate fixture, the English parser opens an existing English
        // question; the answer resolver must use the question's fa-IR pin.
        vm.onSubmitTextInput("open chrome")
    }

    @Test
    fun `Persian yes confirms an open gate exactly once`() {
        settings.setLanguageTag(PERSIAN_LANGUAGE_TAG)
        // The measured Persian command set does not include call commands. Use
        // the English parser only to open this test gate; answer resolution below
        // is exercised with the production Persian language pin.
        val vm = viewModel()
        openCallGate(vm)
        vm.onLanguageChanged(DEFAULT_LANGUAGE_TAG)
        assertEquals(
            "a pending gate must keep its answer language",
            PERSIAN_LANGUAGE_TAG,
            settings.current()
        )

        vm.onSubmitTextInput("بله")

        assertEquals(1, executor.confirmedExecuted.size)
        assertEquals(AssistantCommand.CallContact("alex rivera"), executor.confirmedExecuted.single())
        assertNull(vm.uiState.value.pendingConfirmation)
    }

    @Test
    fun `Persian yes without a gate is Unknown and dispatches no consented action`() {
        settings.setLanguageTag(PERSIAN_LANGUAGE_TAG)
        executor.result = ExecutionResult.NotUnderstood(ActionMessages.NOT_UNDERSTOOD)
        val vm = viewModel(LanguageAwareCommandParser(languageTagProvider = settings::current))

        vm.onSubmitTextInput("بله")

        // Unknown follows the existing no-op UnknownActionHandler path. It must
        // never reach the consented call/SMS dispatch path.
        assertEquals(listOf(AssistantCommand.Unknown("بله")), executor.executed)
        assertTrue(executor.confirmedExecuted.isEmpty())
        assertEquals(AssistantStatus.NOT_UNDERSTOOD, vm.uiState.value.status)
    }

    @Test
    fun `Persian cancel writes one truthful cancelled row`() {
        settings.setLanguageTag(PERSIAN_LANGUAGE_TAG)
        val vm = viewModel()
        openCallGate(vm)

        vm.onSubmitTextInput("لغو")

        assertTrue(executor.confirmedExecuted.isEmpty())
        assertNull(vm.uiState.value.pendingConfirmation)
        val row = vm.uiState.value.history.single()
        assertEquals(AssistantStatus.REJECTED, row.status)
        assertEquals(ActionMessages.callCancelled("Alex Rivera"), row.message)
        assertEquals("CALL_CONTACT", row.commandType)
    }

    @Test
    fun `English gate does not accept Persian yes`() {
        val vm = viewModel()
        openCallGate(vm)
        executor.result = ExecutionResult.NotUnderstood(ActionMessages.NOT_UNDERSTOOD)

        vm.onSubmitTextInput("بله")

        assertTrue(executor.confirmedExecuted.isEmpty())
        assertNull(vm.uiState.value.pendingConfirmation)
    }

    @Test
    fun `Persian gate does not accept English yes`() {
        settings.setLanguageTag(PERSIAN_LANGUAGE_TAG)
        val vm = viewModel()
        openCallGate(vm)
        executor.result = ExecutionResult.NotUnderstood(ActionMessages.NOT_UNDERSTOOD)

        vm.onSubmitTextInput("yes")

        assertTrue(executor.confirmedExecuted.isEmpty())
        assertNull(vm.uiState.value.pendingConfirmation)
    }

    @Test
    fun `Persian card presentation keeps English result and TTS text`() {
        settings.setLanguageTag(PERSIAN_LANGUAGE_TAG)
        executor.result = ExecutionResult.Success("Media volume is now 35%.")
        val vm = viewModel(LanguageAwareCommandParser(languageTagProvider = settings::current))

        vm.onSubmitTextInput("صدا رو ۳۵ درصد کن")

        val state = vm.uiState.value
        assertEquals(AssistantCommand.SetVolume(35), executor.executed.single())
        assertEquals("Media volume is now 35%.", state.message)
        assertEquals("صدا روی ۳۵ درصد تنظیم شد", state.presentationMessage)
        assertEquals("Media volume is now 35%.", state.spokenReply)
        assertEquals("Media volume is now 35%.", tts.spoken.last())
    }

    @Test
    fun `Persian cancel dismisses an app choice without launching`() {
        settings.setLanguageTag(PERSIAN_LANGUAGE_TAG)
        val vm = viewModel()
        openAppChoice(vm)

        vm.onSubmitTextInput("لغو")

        assertTrue(executor.chosen.isEmpty())
        assertNull(vm.uiState.value.pendingAppChoice)
        val row = vm.uiState.value.history.single()
        assertEquals(AssistantStatus.REJECTED, row.status)
        assertEquals(ActionMessages.appChoiceCancelled("chrome"), row.message)
        assertEquals("OPEN_APP", row.commandType)
    }

    @Test
    fun `clearing history does not change the current Persian card or speaking outcome`() =
        runTest(dispatcher) {
            settings.setLanguageTag(PERSIAN_LANGUAGE_TAG)
            executor.result = ExecutionResult.Success("Media volume is now 35%.")
            val vm = viewModel(LanguageAwareCommandParser(languageTagProvider = settings::current))
            vm.onSubmitTextInput("صدا رو ۳۵ درصد کن")
            assertEquals(AssistantStatus.SPEAKING, vm.uiState.value.status)

            vm.clearHistory()

            assertTrue(vm.uiState.value.history.isEmpty())
            assertEquals("صدا روی ۳۵ درصد تنظیم شد", vm.uiState.value.presentationMessage)
            tts.finishSpeaking()
            assertEquals(AssistantStatus.SUCCESS, vm.uiState.value.status)
            assertEquals("Media volume is now 35%.", vm.uiState.value.message)
            assertEquals("Media volume is now 35%.", tts.spoken.last())
        }

    @Test
    fun `presentation ignores an unrelated newest history row while speaking`() {
        val state = AssistantUiState(
            status = AssistantStatus.SPEAKING,
            languageTag = PERSIAN_LANGUAGE_TAG,
            rawSpeech = "صدا رو ۳۵ درصد کن",
            commandType = "SET_VOLUME",
            message = "Media volume is now 35%.",
            history = listOf(
                CommandRecord(
                    id = 1L,
                    timestampMillis = 1L,
                    rawSpeech = "old command",
                    commandType = "SET_VOLUME",
                    status = AssistantStatus.ERROR,
                    message = "old error"
                )
            )
        )

        assertEquals("صدا روی ۳۵ درصد تنظیم شد", state.presentationMessage)
    }

    @Test
    fun `language cannot change while a result is speaking`() = runTest(dispatcher) {
        settings.setLanguageTag(PERSIAN_LANGUAGE_TAG)
        executor.result = ExecutionResult.Success("Media volume is now 35%.")
        val vm = viewModel(LanguageAwareCommandParser(languageTagProvider = settings::current))

        vm.onSubmitTextInput("صدا رو ۳۵ درصد کن")
        assertEquals(AssistantStatus.SPEAKING, vm.uiState.value.status)

        vm.onLanguageChanged(DEFAULT_LANGUAGE_TAG)

        assertEquals(PERSIAN_LANGUAGE_TAG, settings.current())
        assertEquals(PERSIAN_LANGUAGE_TAG, vm.uiState.value.languageTag)
    }

    @Test
    fun `a suppressed duplicate restores the card language`() = runTest(dispatcher) {
        settings.setLanguageTag(PERSIAN_LANGUAGE_TAG)
        val parser = object : CommandParser {
            override fun parse(rawText: String): AssistantCommand = AssistantCommand.VolumeUp
        }
        val vm = viewModel(parser)

        vm.onSubmitTextInput("repeat")
        tts.finishSpeaking()
        assertEquals(AssistantStatus.SUCCESS, vm.uiState.value.status)
        vm.onLanguageChanged(DEFAULT_LANGUAGE_TAG)
        assertEquals(DEFAULT_LANGUAGE_TAG, vm.uiState.value.languageTag)

        vm.onSubmitTextInput("repeat")

        assertEquals(1, executor.executed.size)
        assertEquals(PERSIAN_LANGUAGE_TAG, vm.uiState.value.languageTag)
        assertEquals("Media volume up to 60%.", vm.uiState.value.message)
        assertEquals("صدا زیاد شد و روی ۶۰ درصد است.", vm.uiState.value.presentationMessage)
    }

    @Test
    fun `a stale utterance event cannot settle a cleared speaking card`() = runTest(dispatcher) {
        settings.setLanguageTag(PERSIAN_LANGUAGE_TAG)
        executor.result = ExecutionResult.Success("Media volume is now 35%.")
        val vm = viewModel(LanguageAwareCommandParser(languageTagProvider = settings::current))
        vm.onSubmitTextInput("صدا رو ۳۵ درصد کن")
        val currentUtterance = requireNotNull(tts.lastUtteranceId())
        assertEquals(AssistantStatus.SPEAKING, vm.uiState.value.status)

        vm.clearHistory()
        tts.emit(TtsEvent.SpeakFinished("old-utterance"))

        assertEquals(AssistantStatus.SPEAKING, vm.uiState.value.status)
        assertEquals("صدا روی ۳۵ درصد تنظیم شد", vm.uiState.value.presentationMessage)

        tts.finishSpeaking(currentUtterance)
        assertEquals(AssistantStatus.SUCCESS, vm.uiState.value.status)
        assertEquals("Media volume is now 35%.", vm.uiState.value.message)
    }

    @Test
    fun `answer resolution is pinned to the active language`() {
        val options = listOf(AppChoice("chrome", "Chrome"))
        assertEquals(
            ConfirmationAnswers.Answer.CONFIRM,
            ConfirmationAnswers.of("بله", PERSIAN_LANGUAGE_TAG)
        )
        assertNull(ConfirmationAnswers.of("yes", PERSIAN_LANGUAGE_TAG))
        assertNull(ConfirmationAnswers.of("بله"))
        assertEquals(
            AppChoiceAnswers.Answer.Cancel,
            AppChoiceAnswers.of("لغو", options, PERSIAN_LANGUAGE_TAG)
        )
        assertNull(AppChoiceAnswers.of("یک", options, PERSIAN_LANGUAGE_TAG))
        assertNull(AppChoiceAnswers.of("no", options, PERSIAN_LANGUAGE_TAG))
    }
}
