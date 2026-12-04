package com.example.aria.ui

import android.media.AudioManager
import com.example.aria.MainDispatcherRule
import com.example.aria.actions.ActionExecutor
import com.example.aria.actions.ActionMessages
import com.example.aria.actions.AndroidActionExecutor
import com.example.aria.actions.AppActionHandler
import com.example.aria.actions.AppEntry
import com.example.aria.actions.ExecutionResult
import com.example.aria.actions.FakeInstalledAppsProvider
import com.example.aria.actions.FakeLauncher
import com.example.aria.actions.FakeMediaKeyController
import com.example.aria.actions.FakePolicyAccessChecker
import com.example.aria.actions.FakeRingerController
import com.example.aria.actions.FakeVolumeController
import com.example.aria.actions.FailureReason
import com.example.aria.actions.LaunchOutcome
import com.example.aria.actions.LaunchSpec
import com.example.aria.actions.MapsActionHandler
import com.example.aria.actions.MediaActionHandler
import com.example.aria.actions.MediaKey
import com.example.aria.actions.SettingsActionHandler
import com.example.aria.actions.SettingsActions
import com.example.aria.actions.SoundModeActionHandler
import com.example.aria.actions.UnknownActionHandler
import com.example.aria.actions.VolumeActionHandler
import com.example.aria.command.AssistantCommand
import com.example.aria.command.CommandParser
import com.example.aria.command.RejectionReason
import com.example.aria.command.RuleBasedCommandParser
import com.example.aria.history.FakeHistoryStore
import com.example.aria.permissions.MicrophonePermissionChecker
import com.example.aria.voice.FakeSpeechRecognizerManager
import com.example.aria.voice.FakeTextToSpeechManager
import com.example.aria.voice.SpeakPriority
import com.example.aria.voice.SpeechError
import com.example.aria.voice.SpeechEvent
import com.example.aria.voice.SpeechMessages
import com.example.aria.voice.TtsError
import com.example.aria.voice.TtsEvent
import com.example.aria.voice.TtsMessages
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * Contract matrix introduced in V1.1 Phase 5 and extended for V1.2 Package 1.
 * The parser and action ports are injected so it exercises the real ViewModel →
 * executor → handler → history/TTS path without Android system services.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class AssistantViewModelPhase5ContractTest {

    private val dispatcher = UnconfinedTestDispatcher()

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule(dispatcher)

    private enum class ParserMode { FIXED_COMMAND, RULE_BASED }

    private enum class ExpectedDeviceEffect {
        NONE,
        VOLUME_UP,
        PAUSE_REQUEST,
        PLAY_REQUEST,
        NEXT_AND_PLAY_REQUEST,
        PREVIOUS_AND_PLAY_REQUEST,
        MUSIC_SEARCH_REQUEST,
        MUSIC_SEARCH_FALLBACK,
        MAPS_NAVIGATION,
        FIXED_VOLUME_CHECK,
        REFUSED_VOLUME_UP
    }

    private data class MatrixCase(
        val name: String,
        val input: String,
        val command: AssistantCommand,
        val parserMode: ParserMode,
        val result: ExecutionResult,
        val status: AssistantStatus,
        val commandType: String,
        val handler: String,
        val deviceEffect: ExpectedDeviceEffect,
        val volumeFixed: Boolean = false,
        val volumeHonoursChanges: Boolean = true,
        val policyGranted: Boolean = true,
        val pendingSettingsAction: String? = null,
        val launchOutcomes: List<LaunchOutcome> = emptyList()
    )

    private data class Fixture(
        val viewModel: AssistantViewModel,
        val parser: RecordingParser,
        val executor: RecordingActionExecutor,
        val speech: FakeSpeechRecognizerManager,
        val tts: FakeTextToSpeechManager,
        val history: FakeHistoryStore,
        val volume: FakeVolumeController,
        val ringer: FakeRingerController,
        val launcher: FakeLauncher,
        val keys: FakeMediaKeyController,
        val apps: FakeInstalledAppsProvider
    )

    private fun matrix(): List<MatrixCase> = listOf(
        MatrixCase(
            name = "volume read-back success",
            input = "turn the volume up",
            command = AssistantCommand.VolumeUp,
            parserMode = ParserMode.FIXED_COMMAND,
            result = ExecutionResult.Success("Media volume up to 60%."),
            status = AssistantStatus.SUCCESS,
            commandType = "VOLUME_UP",
            handler = "VolumeActionHandler",
            deviceEffect = ExpectedDeviceEffect.VOLUME_UP
        ),
        MatrixCase(
            name = "media transport request wording",
            input = "pause the music",
            command = AssistantCommand.PauseMusic,
            parserMode = ParserMode.FIXED_COMMAND,
            result = ExecutionResult.Success("Sent a pause request to the media app."),
            status = AssistantStatus.SUCCESS,
            commandType = "PAUSE_MUSIC",
            handler = "MediaActionHandler",
            deviceEffect = ExpectedDeviceEffect.PAUSE_REQUEST
        ),
        MatrixCase(
            name = "bare play is an honest play-key request",
            input = "play",
            command = AssistantCommand.ResumeMusic,
            parserMode = ParserMode.RULE_BASED,
            result = ExecutionResult.Success("Sent a play request to the media app."),
            status = AssistantStatus.SUCCESS,
            commandType = "RESUME_MUSIC",
            handler = "MediaActionHandler",
            deviceEffect = ExpectedDeviceEffect.PLAY_REQUEST
        ),
        MatrixCase(
            name = "play music is a generic transport request",
            input = "play music",
            command = AssistantCommand.ResumeMusic,
            parserMode = ParserMode.RULE_BASED,
            result = ExecutionResult.Success("Sent a play request to the media app."),
            status = AssistantStatus.SUCCESS,
            commandType = "RESUME_MUSIC",
            handler = "MediaActionHandler",
            deviceEffect = ExpectedDeviceEffect.PLAY_REQUEST
        ),
        MatrixCase(
            name = "next-track plus play request wording",
            input = "next",
            command = AssistantCommand.NextTrack,
            parserMode = ParserMode.RULE_BASED,
            result = ExecutionResult.Success("Sent next-track and play requests to the media app."),
            status = AssistantStatus.SUCCESS,
            commandType = "NEXT_TRACK",
            handler = "MediaActionHandler",
            deviceEffect = ExpectedDeviceEffect.NEXT_AND_PLAY_REQUEST
        ),
        MatrixCase(
            name = "previous-track plus play request wording",
            input = "previous",
            command = AssistantCommand.PreviousTrack,
            parserMode = ParserMode.RULE_BASED,
            result = ExecutionResult.Success("Sent previous-track and play requests to the media app."),
            status = AssistantStatus.SUCCESS,
            commandType = "PREVIOUS_TRACK",
            handler = "MediaActionHandler",
            deviceEffect = ExpectedDeviceEffect.PREVIOUS_AND_PLAY_REQUEST
        ),
        MatrixCase(
            name = "play query is an honest media-search request",
            input = "play jazz",
            command = AssistantCommand.PlayMusic("jazz"),
            parserMode = ParserMode.RULE_BASED,
            result = ExecutionResult.Success("Asked your music app to play jazz."),
            status = AssistantStatus.SUCCESS,
            commandType = "PLAY_MUSIC",
            handler = "MediaActionHandler",
            deviceEffect = ExpectedDeviceEffect.MUSIC_SEARCH_REQUEST
        ),
        MatrixCase(
            name = "play query falls back only when search has no handler",
            input = "play jazz",
            command = AssistantCommand.PlayMusic("jazz"),
            parserMode = ParserMode.RULE_BASED,
            result = ExecutionResult.Success("Opening your music app."),
            status = AssistantStatus.SUCCESS,
            commandType = "PLAY_MUSIC",
            handler = "MediaActionHandler",
            deviceEffect = ExpectedDeviceEffect.MUSIC_SEARCH_FALLBACK,
            launchOutcomes = listOf(LaunchOutcome.ACTIVITY_NOT_FOUND, LaunchOutcome.ACCEPTED)
        ),
        MatrixCase(
            name = "maps hand-off wording",
            input = "navigate to Milan",
            command = AssistantCommand.NavigateTo("Milan"),
            parserMode = ParserMode.FIXED_COMMAND,
            result = ExecutionResult.Success("Opening navigation to Milan in your map app."),
            status = AssistantStatus.SUCCESS,
            commandType = "NAVIGATE_TO",
            handler = "MapsActionHandler",
            deviceEffect = ExpectedDeviceEffect.MAPS_NAVIGATION
        ),
        MatrixCase(
            name = "unknown",
            input = "make me a sandwich",
            command = AssistantCommand.Unknown("make me a sandwich"),
            parserMode = ParserMode.RULE_BASED,
            result = ExecutionResult.NotUnderstood(ActionMessages.NOT_UNDERSTOOD),
            status = AssistantStatus.SUCCESS,
            commandType = "UNKNOWN",
            handler = "UnknownActionHandler",
            deviceEffect = ExpectedDeviceEffect.NONE
        ),
        MatrixCase(
            name = "compound request rejected",
            input = "set the volume to 30 percent and turn off wifi",
            command = AssistantCommand.Rejected(RejectionReason.COMPOUND_SENTENCE),
            parserMode = ParserMode.RULE_BASED,
            result = ExecutionResult.Rejected(ActionMessages.ONE_COMMAND_AT_A_TIME),
            status = AssistantStatus.REJECTED,
            commandType = "REJECTED",
            handler = "UnknownActionHandler",
            deviceEffect = ExpectedDeviceEffect.NONE
        ),
        MatrixCase(
            name = "out-of-range volume rejected",
            input = "set the volume to 120 percent",
            command = AssistantCommand.Rejected(RejectionReason.VOLUME_OUT_OF_RANGE),
            parserMode = ParserMode.RULE_BASED,
            result = ExecutionResult.Rejected(ActionMessages.VOLUME_OUT_OF_RANGE),
            status = AssistantStatus.REJECTED,
            commandType = "REJECTED",
            handler = "UnknownActionHandler",
            deviceEffect = ExpectedDeviceEffect.NONE
        ),
        MatrixCase(
            name = "permission required, no automatic settings launch",
            input = "silent mode",
            command = AssistantCommand.SilentMode,
            parserMode = ParserMode.FIXED_COMMAND,
            result = ExecutionResult.RequiresPermission(
                ActionMessages.DO_NOT_DISTURB_REQUIRED,
                SettingsActions.NOTIFICATION_POLICY_ACCESS
            ),
            status = AssistantStatus.ERROR,
            commandType = "SILENT_MODE",
            handler = "SoundModeActionHandler",
            deviceEffect = ExpectedDeviceEffect.NONE,
            policyGranted = false,
            pendingSettingsAction = SettingsActions.NOTIFICATION_POLICY_ACCESS
        ),
        MatrixCase(
            name = "fixed volume is not supported",
            input = "turn the volume up",
            command = AssistantCommand.VolumeUp,
            parserMode = ParserMode.FIXED_COMMAND,
            result = ExecutionResult.NotSupported(ActionMessages.VOLUME_FIXED),
            status = AssistantStatus.ERROR,
            commandType = "VOLUME_UP",
            handler = "VolumeActionHandler",
            deviceEffect = ExpectedDeviceEffect.FIXED_VOLUME_CHECK,
            volumeFixed = true
        ),
        MatrixCase(
            name = "volume request refused after attempt",
            input = "turn the volume up",
            command = AssistantCommand.VolumeUp,
            parserMode = ParserMode.FIXED_COMMAND,
            result = ExecutionResult.Failure(
                "Media volume did not change.",
                FailureReason.NOT_SUPPORTED
            ),
            status = AssistantStatus.ERROR,
            commandType = "VOLUME_UP",
            handler = "VolumeActionHandler",
            deviceEffect = ExpectedDeviceEffect.REFUSED_VOLUME_UP,
            volumeHonoursChanges = false
        )
    )

    @Test
    fun `outcome matrix is identical for voice and typed input apart from source`() = runTest(dispatcher) {
        matrix().forEach { case ->
            listOf(InputSource.VOICE, InputSource.TEXT).forEach { source ->
                val fixture = fixture(case)
                val context = "${case.name} via $source"

                fixture.submit(source, case.input)

                assertEquals(context, listOf(case.input), fixture.parser.inputs)
                assertEquals(context, listOf(case.command), fixture.executor.commands)
                assertEquals(context, listOf(case.result), fixture.executor.results)

                assertEquals(
                    "$context exact TTS text",
                    listOf("I heard you.", case.result.message),
                    fixture.tts.spoken
                )
                assertEquals(
                    "$context TTS queue order",
                    listOf(SpeakPriority.REPLACE, SpeakPriority.APPEND),
                    fixture.tts.priorities
                )

                // Result status is transiently SPEAKING only for outcomes that
                // use that state; finish first and assert the durable status.
                fixture.tts.finishSpeaking()
                val state = fixture.viewModel.uiState.value
                assertEquals("$context settled status", case.status, state.status)
                assertEquals("$context card message", case.result.message, state.message)
                assertEquals("$context command type", case.commandType, state.commandType)
                assertEquals("$context handler label", case.handler, state.handler)
                assertEquals("$context source", source, state.inputSource)
                assertEquals("$context raw input", case.input, state.rawSpeech)
                assertEquals(
                    "$context normalized input",
                    case.input.lowercase().trim(),
                    state.normalizedText
                )
                assertEquals(
                    "$context pending settings action",
                    case.pendingSettingsAction,
                    state.pendingSettingsAction
                )
                assertEquals(
                    "$context pending command",
                    if (case.pendingSettingsAction == null) null else case.command,
                    state.pendingCommand
                )
                assertEquals(
                    "$context pending transcript",
                    if (case.pendingSettingsAction == null) null else case.input,
                    state.pendingRawSpeech
                )

                assertEquals("$context in-memory history size", 1, state.history.size)
                assertEquals("$context persisted history size", 1, fixture.history.stored.size)
                val row = state.history.single()
                assertEquals("$context row id", 1L, row.id)
                assertEquals("$context row timestamp", 1_000L, row.timestampMillis)
                assertEquals("$context row raw input", case.input, row.rawSpeech)
                assertEquals(
                    "$context row normalized input",
                    case.input.lowercase().trim(),
                    row.normalizedText
                )
                assertEquals("$context row command type", case.commandType, row.commandType)
                assertEquals("$context row handler", case.handler, row.handler)
                assertEquals("$context row status", case.status, row.status)
                assertEquals("$context row message", case.result.message, row.message)
                assertEquals("$context row source", source, row.source)
                assertEquals("$context persisted row matches UI", row, fixture.history.stored.single())

                assertDeviceEffects(case.deviceEffect, fixture, context)
            }
        }
    }

    @Test
    fun `speech failure creates an error row without parsing executing or speaking`() = runTest(dispatcher) {
        val fixture = fixture(matrix().first())
        fixture.viewModel.onMicrophoneTapped()
        fixture.speech.emit(SpeechEvent.Failure(SpeechError.NO_MATCH))

        val state = fixture.viewModel.uiState.value
        val failureMessage = SpeechMessages.forError(SpeechError.NO_MATCH)
        assertEquals(emptyList<String>(), fixture.parser.inputs)
        assertEquals(emptyList<AssistantCommand>(), fixture.executor.commands)
        assertEquals(emptyList<ExecutionResult>(), fixture.executor.results)
        assertEquals(AssistantStatus.ERROR, state.status)
        assertEquals(failureMessage, state.message)
        assertTrue(fixture.tts.spoken.isEmpty())
        assertTrue(state.pendingSettingsAction == null)
        assertDeviceEffects(
            ExpectedDeviceEffect.NONE,
            fixture,
            "speech failure"
        )

        assertEquals(1, state.history.size)
        assertEquals(1, fixture.history.stored.size)
        val row = state.history.single()
        assertEquals(1L, row.id)
        assertEquals(SpeechMessages.NO_SPEECH_CAPTURED, row.rawSpeech)
        assertEquals("", row.normalizedText)
        assertEquals(AssistantViewModel.NO_COMMAND_YET, row.commandType)
        assertEquals(AssistantViewModel.NO_HANDLER_YET, row.handler)
        assertEquals(AssistantStatus.ERROR, row.status)
        assertEquals(failureMessage, row.message)
        assertEquals(InputSource.VOICE, row.source)
        assertEquals(row, fixture.history.stored.single())
    }

    @Test
    fun `duplicate input restores the first result without a second row or TTS`() = runTest(dispatcher) {
        val case = matrix().first()
        listOf(InputSource.VOICE, InputSource.TEXT).forEach { source ->
            val fixture = fixture(case)
            val context = "duplicate via $source"

            fixture.submit(source, case.input)
            fixture.tts.finishSpeaking()
            val firstCard = fixture.viewModel.uiState.value
            val firstTts = fixture.tts.spoken.toList()

            fixture.submit(source, case.input)

            val restored = fixture.viewModel.uiState.value
            assertEquals(context, listOf(case.input, case.input), fixture.parser.inputs)
            assertEquals(context, listOf(case.command), fixture.executor.commands)
            assertEquals(context, listOf(case.result), fixture.executor.results)
            assertEquals(context, 1, restored.history.size)
            assertEquals(context, 1, fixture.history.stored.size)
            assertEquals(context, firstCard.status, restored.status)
            assertEquals(context, firstCard.rawSpeech, restored.rawSpeech)
            assertEquals(context, firstCard.commandType, restored.commandType)
            assertEquals(context, firstCard.handler, restored.handler)
            assertEquals(context, firstCard.message, restored.message)
            assertEquals(context, firstCard.inputSource, restored.inputSource)
            assertEquals(context, firstCard.history, restored.history)
            assertEquals(context, firstTts, fixture.tts.spoken)
            assertDeviceEffects(case.deviceEffect, fixture, context)
        }
    }

    private enum class TtsFault { ENGINE_UNAVAILABLE, SPEAK_REJECTED, ASYNC_SPEAK_FAILED }

    @Test
    fun `TTS faults remain presentation warnings and do not change the execution result`() = runTest(dispatcher) {
        val case = matrix().first()
        TtsFault.values().forEach { fault ->
            val fixture = fixture(
                case,
                ttsReady = fault != TtsFault.ENGINE_UNAVAILABLE
            )
            if (fault == TtsFault.SPEAK_REJECTED) {
                fixture.tts.acceptsSpeak = false
            }
            val context = "TTS fault $fault"

            fixture.submit(InputSource.TEXT, case.input)

            if (fault == TtsFault.ASYNC_SPEAK_FAILED) {
                fixture.tts.emit(TtsEvent.SpeakFailed(fixture.tts.lastUtteranceId()))
            } else {
                // No audio was queued in these cases; this also confirms that
                // settling TTS cannot rewrite the already-published result.
                fixture.tts.finishSpeaking()
            }

            val state = fixture.viewModel.uiState.value
            val expectedTtsWarning = when (fault) {
                TtsFault.ENGINE_UNAVAILABLE -> TtsMessages.forError(TtsError.ENGINE_INIT_FAILED)
                TtsFault.SPEAK_REJECTED,
                TtsFault.ASYNC_SPEAK_FAILED -> TtsMessages.forError(TtsError.SPEAK_FAILED)
            }
            val expectedSpoken = if (fault == TtsFault.ASYNC_SPEAK_FAILED) {
                listOf("I heard you.", case.result.message)
            } else {
                emptyList()
            }

            assertEquals(context, listOf(case.command), fixture.executor.commands)
            assertEquals(context, listOf(case.result), fixture.executor.results)
            assertEquals(context, AssistantStatus.SUCCESS, state.status)
            assertEquals(context, fault != TtsFault.ENGINE_UNAVAILABLE, state.isTtsAvailable)
            assertEquals(context, case.result.message, state.message)
            assertEquals(context, expectedTtsWarning, state.ttsMessage)
            assertEquals(context, expectedSpoken, fixture.tts.spoken)
            assertEquals(context, 1, state.history.size)
            assertEquals(context, AssistantStatus.SUCCESS, state.history.single().status)
            assertEquals(context, state.history, fixture.history.stored)
            assertDeviceEffects(case.deviceEffect, fixture, context)
        }
    }

    private fun fixture(case: MatrixCase, ttsReady: Boolean = true): Fixture {
        val speech = FakeSpeechRecognizerManager().apply { recognitionAvailable = true }
        val tts = FakeTextToSpeechManager(readyInitially = ttsReady)
        val history = FakeHistoryStore()
        val volume = FakeVolumeController(
            fixed = case.volumeFixed,
            honoursChanges = case.volumeHonoursChanges
        )
        val ringer = FakeRingerController()
        val policy = FakePolicyAccessChecker(granted = case.policyGranted)
        val launcher = FakeLauncher(launchOutcomes = case.launchOutcomes.toMutableList())
        val keys = FakeMediaKeyController()
        val apps = FakeInstalledAppsProvider(listOf(AppEntry("com.example.maps", "Maps")))
        val parserDelegate = when (case.parserMode) {
            ParserMode.FIXED_COMMAND -> FixedCommandParser(case.command)
            ParserMode.RULE_BASED -> RuleBasedCommandParser()
        }
        val parser = RecordingParser(parserDelegate)
        val delegate = AndroidActionExecutor(
            volumeHandler = VolumeActionHandler(volume, sleeper = { }),
            soundModeHandler = SoundModeActionHandler(ringer, policy),
            mediaHandler = MediaActionHandler(launcher, keys),
            mapsHandler = MapsActionHandler(launcher),
            appHandler = AppActionHandler(apps, launcher),
            settingsHandler = SettingsActionHandler(launcher),
            unknownHandler = UnknownActionHandler()
        )
        val executor = RecordingActionExecutor(delegate)
        val viewModel = AssistantViewModel(
            speechRecognizerManager = speech,
            permissionChecker = MicrophonePermissionChecker { true },
            textToSpeechManager = tts,
            commandParser = parser,
            actionExecutor = executor,
            computeDispatcher = dispatcher,
            ioDispatcher = dispatcher,
            clockMillis = { 1_000L },
            policyAccessChecker = policy,
            historyStore = history
        )
        return Fixture(
            viewModel = viewModel,
            parser = parser,
            executor = executor,
            speech = speech,
            tts = tts,
            history = history,
            volume = volume,
            ringer = ringer,
            launcher = launcher,
            keys = keys,
            apps = apps
        )
    }

    private fun Fixture.submit(source: InputSource, input: String) {
        when (source) {
            InputSource.VOICE -> {
                viewModel.onMicrophoneTapped()
                speech.emitSuccessfulSession(input)
            }
            InputSource.TEXT -> viewModel.onSubmitTextInput(input)
        }
    }

    private fun assertDeviceEffects(effect: ExpectedDeviceEffect, fixture: Fixture, context: String) {
        when (effect) {
            ExpectedDeviceEffect.NONE -> {
                assertTrue("$context volume port", fixture.volume.calls.isEmpty())
                assertNoOtherActionEffects(fixture, context)
            }
            ExpectedDeviceEffect.VOLUME_UP -> {
                assertOnlyVolumeUpMutation(fixture, context)
                assertEquals("$context volume read-back", 9, fixture.volume.currentIndexValue)
                assertNoOtherActionEffects(fixture, context)
            }
            ExpectedDeviceEffect.PAUSE_REQUEST -> {
                assertEquals("$context media request", listOf(MediaKey.PAUSE), fixture.keys.presses)
                assertTrue("$context volume port", fixture.volume.calls.isEmpty())
                assertTrue("$context ringer port", fixture.ringer.requestedModes.isEmpty())
                assertTrue("$context launcher port", fixture.launcher.launched.isEmpty())
                assertEquals("$context app lookup", 0, fixture.apps.queryCount)
            }
            ExpectedDeviceEffect.PLAY_REQUEST -> {
                assertEquals("$context media request", listOf(MediaKey.PLAY), fixture.keys.presses)
                assertTrue("$context volume port", fixture.volume.calls.isEmpty())
                assertTrue("$context ringer port", fixture.ringer.requestedModes.isEmpty())
                assertTrue("$context launcher port", fixture.launcher.launched.isEmpty())
                assertEquals("$context app lookup", 0, fixture.apps.queryCount)
            }
            ExpectedDeviceEffect.NEXT_AND_PLAY_REQUEST -> {
                assertEquals(
                    "$context ordered media requests",
                    listOf(MediaKey.NEXT, MediaKey.PLAY),
                    fixture.keys.presses
                )
                assertTrue("$context volume port", fixture.volume.calls.isEmpty())
                assertTrue("$context ringer port", fixture.ringer.requestedModes.isEmpty())
                assertTrue("$context launcher port", fixture.launcher.launched.isEmpty())
                assertEquals("$context app lookup", 0, fixture.apps.queryCount)
            }
            ExpectedDeviceEffect.PREVIOUS_AND_PLAY_REQUEST -> {
                assertEquals(
                    "$context ordered media requests",
                    listOf(MediaKey.PREVIOUS, MediaKey.PLAY),
                    fixture.keys.presses
                )
                assertTrue("$context volume port", fixture.volume.calls.isEmpty())
                assertTrue("$context ringer port", fixture.ringer.requestedModes.isEmpty())
                assertTrue("$context launcher port", fixture.launcher.launched.isEmpty())
                assertEquals("$context app lookup", 0, fixture.apps.queryCount)
            }
            ExpectedDeviceEffect.MUSIC_SEARCH_REQUEST -> {
                assertEquals(
                    "$context exact media-search launch spec",
                    listOf(LaunchSpec.MediaPlayFromSearch("jazz")),
                    fixture.launcher.launched
                )
                assertTrue("$context media-key port", fixture.keys.presses.isEmpty())
                assertTrue("$context volume port", fixture.volume.calls.isEmpty())
                assertTrue("$context ringer port", fixture.ringer.requestedModes.isEmpty())
                assertEquals("$context app lookup", 0, fixture.apps.queryCount)
            }
            ExpectedDeviceEffect.MUSIC_SEARCH_FALLBACK -> {
                assertEquals(
                    "$context search-to-app-open launch sequence",
                    listOf(
                        LaunchSpec.MediaPlayFromSearch("jazz"),
                        LaunchSpec.MusicApp("jazz")
                    ),
                    fixture.launcher.launched
                )
                assertTrue("$context media-key port", fixture.keys.presses.isEmpty())
                assertTrue("$context volume port", fixture.volume.calls.isEmpty())
                assertTrue("$context ringer port", fixture.ringer.requestedModes.isEmpty())
                assertEquals("$context app lookup", 0, fixture.apps.queryCount)
            }
            ExpectedDeviceEffect.MAPS_NAVIGATION -> {
                assertEquals(
                    "$context maps hand-off",
                    listOf(LaunchSpec.ViewUri(MapsActionHandler.Uris.navigation("Milan"))),
                    fixture.launcher.launched
                )
                assertTrue("$context volume port", fixture.volume.calls.isEmpty())
                assertTrue("$context media port", fixture.keys.presses.isEmpty())
                assertTrue("$context ringer port", fixture.ringer.requestedModes.isEmpty())
                assertEquals("$context app lookup", 0, fixture.apps.queryCount)
            }
            ExpectedDeviceEffect.FIXED_VOLUME_CHECK -> {
                assertEquals("$context fixed-volume check only", listOf("isVolumeFixed"), fixture.volume.calls)
                assertNoVolumeMutation(fixture, context)
                assertNoOtherActionEffects(fixture, context)
            }
            ExpectedDeviceEffect.REFUSED_VOLUME_UP -> {
                assertOnlyVolumeUpMutation(fixture, context)
                assertEquals("$context unchanged volume read-back", 8, fixture.volume.currentIndexValue)
                assertNoOtherActionEffects(fixture, context)
            }
        }
    }

    private fun assertOnlyVolumeUpMutation(fixture: Fixture, context: String) {
        val expectedCall = "adjust(${AudioManager.STREAM_MUSIC},RAISE)"
        assertEquals(
            "$context exact volume adjustment",
            listOf(expectedCall),
            fixture.volume.calls.filter { it.startsWith("adjust(") }
        )
        assertFalse(
            "$context must not set volume",
            fixture.volume.calls.any { it.startsWith("set(") }
        )
    }

    private fun assertNoVolumeMutation(fixture: Fixture, context: String) {
        assertFalse(
            "$context must not adjust volume",
            fixture.volume.calls.any { it.startsWith("adjust(") }
        )
        assertFalse(
            "$context must not set volume",
            fixture.volume.calls.any { it.startsWith("set(") }
        )
    }

    private fun assertNoOtherActionEffects(fixture: Fixture, context: String) {
        assertTrue("$context ringer port", fixture.ringer.requestedModes.isEmpty())
        assertTrue("$context media port", fixture.keys.presses.isEmpty())
        assertTrue("$context launcher port", fixture.launcher.launched.isEmpty())
        assertEquals("$context app lookup", 0, fixture.apps.queryCount)
    }

    private class FixedCommandParser(
        private val command: AssistantCommand
    ) : CommandParser {
        override fun parse(rawText: String): AssistantCommand = command
    }

    private class RecordingParser(
        private val delegate: CommandParser
    ) : CommandParser {
        val inputs: MutableList<String> = mutableListOf()

        override fun parse(rawText: String): AssistantCommand {
            inputs += rawText
            return delegate.parse(rawText)
        }
    }

    private class RecordingActionExecutor(
        private val delegate: ActionExecutor
    ) : ActionExecutor {
        val commands: MutableList<AssistantCommand> = mutableListOf()
        val results: MutableList<ExecutionResult> = mutableListOf()

        override suspend fun execute(command: AssistantCommand): ExecutionResult {
            commands += command
            val result = delegate.execute(command)
            results += result
            return result
        }
    }
}
