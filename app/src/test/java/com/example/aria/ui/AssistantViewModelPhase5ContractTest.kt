package com.example.aria.ui

import android.media.AudioManager
import com.example.aria.MainDispatcherRule
import com.example.aria.actions.ActionExecutor
import com.example.aria.actions.ActionMessages
import com.example.aria.actions.Assurance
import com.example.aria.actions.AlarmActionHandler
import com.example.aria.actions.AndroidActionExecutor
import com.example.aria.actions.AppActionHandler
import com.example.aria.actions.AppEntry
import com.example.aria.actions.CallActionHandler
import com.example.aria.actions.ConnectivityActionHandler
import com.example.aria.actions.ContactMatch
import com.example.aria.actions.DeviceSettingsActionHandler
import com.example.aria.actions.ExecutionResult
import com.example.aria.actions.DeviceStatusActionHandler
import com.example.aria.actions.FakeBatteryProvider
import com.example.aria.actions.FakeContactsProvider
import com.example.aria.actions.FakeClockProvider
import com.example.aria.actions.FakeInstalledAppsProvider
import com.example.aria.actions.FakeLauncher
import com.example.aria.actions.FakeMediaKeyController
import com.example.aria.actions.FakeNetworkProvider
import com.example.aria.actions.FakePolicyAccessChecker
import com.example.aria.actions.FakeRingerController
import com.example.aria.actions.FakeRuntimePermissionChecker
import com.example.aria.actions.FakeSmsController
import com.example.aria.actions.FakeSystemSettingsController
import com.example.aria.actions.FakeTorchController
import com.example.aria.actions.FakeVolumeController
import com.example.aria.actions.FakeWriteSettingsChecker
import com.example.aria.actions.FailureReason
import com.example.aria.actions.LaunchOutcome
import com.example.aria.actions.LaunchSpec
import com.example.aria.actions.MapsActionHandler
import com.example.aria.actions.MediaActionHandler
import com.example.aria.actions.NoteActionHandler
import com.example.aria.actions.MediaKey
import com.example.aria.actions.SettingsActionHandler
import com.example.aria.actions.SettingsActions
import com.example.aria.actions.SmsActionHandler
import com.example.aria.actions.SoundModeActionHandler
import com.example.aria.actions.TorchActionHandler
import com.example.aria.actions.UnitConverterActionHandler
import com.example.aria.actions.UnknownActionHandler
import com.example.aria.actions.VolumeActionHandler
import com.example.aria.command.AssistantCommand
import com.example.aria.command.CommandParser
import com.example.aria.command.RejectionReason
import com.example.aria.command.RuleBasedCommandParser
import com.example.aria.command.UnitType
import com.example.aria.history.FakeHistoryStore
import com.example.aria.notes.FakeNoteStore
import com.example.aria.notes.NoteEntry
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
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * Contract matrix introduced in V1.1 Phase 5 and extended through V1.3 Package 4.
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
        BATTERY_STATUS,
        NETWORK_STATUS,
        CURRENT_TIME,
        CURRENT_DATE,
        TORCH_ON,
        TORCH_UNVERIFIED_REQUEST,
        TORCH_NO_FLASH,
        ALARM_HANDOFF,
        TIMER_HANDOFF,
        WIFI_SETTINGS_HANDOFF,
        BLUETOOTH_SETTINGS_HANDOFF,
        LOCATION_SETTINGS_HANDOFF,
        BRIGHTNESS_WRITE,
        AUTO_ROTATE_WRITE,
        SCREEN_TIMEOUT_WRITE,
        CONVERSION,
        NOTE_SAVE,
        NOTE_READ,
        CALL_CONTACT,
        SEND_MESSAGE,
        WRITE_SETTINGS_NOT_GRANTED,
        WRITE_SETTINGS_REFUSED,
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
        val writeSettingsGranted: Boolean = true,
        val writeAccepted: Boolean = true,
        val honoursSettingsWrites: Boolean = true,
        val initialBrightnessLevel: Int = 128,
        val initialAutoRotateEnabled: Boolean = true,
        val initialTimeoutMillis: Int = 300_000,
        val flashAvailable: Boolean = true,
        val torchCallbackAvailable: Boolean = true,
        val pendingSettingsAction: String? = null,
        val launchOutcomes: List<LaunchOutcome> = emptyList(),
        val noteEntries: List<NoteEntry> = emptyList(),
        val contactMatches: List<ContactMatch> = emptyList(),
        /**
         * V1.4 — non-null for a gated row (call/SMS): the exact
         * [ExecutionResult.NeedsConfirmation] `execute` must return BEFORE the
         * fixture consents. The row's [result] stays the consented outcome, so
         * the shared assertions below still pin the dispatched half unchanged.
         */
        val gate: ExecutionResult.NeedsConfirmation? = null
    )

    private data class Fixture(
        val viewModel: AssistantViewModel,
        val parser: RecordingParser,
        val executor: RecordingActionExecutor,
        val speech: FakeSpeechRecognizerManager,
        val tts: FakeTextToSpeechManager,
        val history: FakeHistoryStore,
        val notes: FakeNoteStore,
        val contacts: FakeContactsProvider,
        val sms: FakeSmsController,
        val runtimePermissions: FakeRuntimePermissionChecker,
        val volume: FakeVolumeController,
        val ringer: FakeRingerController,
        val launcher: FakeLauncher,
        val keys: FakeMediaKeyController,
        val apps: FakeInstalledAppsProvider,
        val battery: FakeBatteryProvider,
        val network: FakeNetworkProvider,
        val clock: FakeClockProvider,
        val torch: FakeTorchController,
        val systemSettings: FakeSystemSettingsController,
        val writeSettings: FakeWriteSettingsChecker
    )

    /**
     * PHASE A-05 — every row now carries TWO linked facts: the [Assurance] the
     * handler attaches to its Success, and the [AssistantStatus] that assurance
     * must produce. The shared assertions below compare both, so a row cannot
     * claim "COMPLETED" for an outcome the handler marks REQUESTED or HANDED_OFF.
     */
    private fun matrix(): List<MatrixCase> = listOf(
        MatrixCase(
            name = "volume read-back success",
            input = "turn the volume up",
            command = AssistantCommand.VolumeUp,
            parserMode = ParserMode.FIXED_COMMAND,
            result = ExecutionResult.Success("Media volume up to 60%.", Assurance.VERIFIED),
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
            result = ExecutionResult.Success(
                "Sent a pause request to the media app.",
                Assurance.HANDED_OFF
            ),
            status = AssistantStatus.HANDED_OFF,
            commandType = "PAUSE_MUSIC",
            handler = "MediaActionHandler",
            deviceEffect = ExpectedDeviceEffect.PAUSE_REQUEST
        ),
        MatrixCase(
            name = "bare play is an honest play-key request",
            input = "play",
            command = AssistantCommand.ResumeMusic,
            parserMode = ParserMode.RULE_BASED,
            result = ExecutionResult.Success(
                "Sent a play request to the media app.",
                Assurance.HANDED_OFF
            ),
            status = AssistantStatus.HANDED_OFF,
            commandType = "RESUME_MUSIC",
            handler = "MediaActionHandler",
            deviceEffect = ExpectedDeviceEffect.PLAY_REQUEST
        ),
        MatrixCase(
            name = "play music is a generic transport request",
            input = "play music",
            command = AssistantCommand.ResumeMusic,
            parserMode = ParserMode.RULE_BASED,
            result = ExecutionResult.Success(
                "Sent a play request to the media app.",
                Assurance.HANDED_OFF
            ),
            status = AssistantStatus.HANDED_OFF,
            commandType = "RESUME_MUSIC",
            handler = "MediaActionHandler",
            deviceEffect = ExpectedDeviceEffect.PLAY_REQUEST
        ),
        MatrixCase(
            name = "next-track plus play request wording",
            input = "next",
            command = AssistantCommand.NextTrack,
            parserMode = ParserMode.RULE_BASED,
            result = ExecutionResult.Success(
                "Sent next-track and play requests to the media app.",
                Assurance.HANDED_OFF
            ),
            status = AssistantStatus.HANDED_OFF,
            commandType = "NEXT_TRACK",
            handler = "MediaActionHandler",
            deviceEffect = ExpectedDeviceEffect.NEXT_AND_PLAY_REQUEST
        ),
        MatrixCase(
            name = "previous-track plus play request wording",
            input = "previous",
            command = AssistantCommand.PreviousTrack,
            parserMode = ParserMode.RULE_BASED,
            result = ExecutionResult.Success(
                "Sent previous-track and play requests to the media app.",
                Assurance.HANDED_OFF
            ),
            status = AssistantStatus.HANDED_OFF,
            commandType = "PREVIOUS_TRACK",
            handler = "MediaActionHandler",
            deviceEffect = ExpectedDeviceEffect.PREVIOUS_AND_PLAY_REQUEST
        ),
        MatrixCase(
            name = "play query is an honest media-search request",
            input = "play jazz",
            command = AssistantCommand.PlayMusic("jazz"),
            parserMode = ParserMode.RULE_BASED,
            result = ExecutionResult.Success(
                "Asked your music app to play jazz.",
                Assurance.HANDED_OFF
            ),
            status = AssistantStatus.HANDED_OFF,
            commandType = "PLAY_MUSIC",
            handler = "MediaActionHandler",
            deviceEffect = ExpectedDeviceEffect.MUSIC_SEARCH_REQUEST
        ),
        MatrixCase(
            name = "play query falls back only when search has no handler",
            input = "play jazz",
            command = AssistantCommand.PlayMusic("jazz"),
            parserMode = ParserMode.RULE_BASED,
            result = ExecutionResult.Success("Opening your music app.", Assurance.HANDED_OFF),
            status = AssistantStatus.HANDED_OFF,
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
            result = ExecutionResult.Success(
                "Opening navigation to Milan in your map app.",
                Assurance.HANDED_OFF
            ),
            status = AssistantStatus.HANDED_OFF,
            commandType = "NAVIGATE_TO",
            handler = "MapsActionHandler",
            deviceEffect = ExpectedDeviceEffect.MAPS_NAVIGATION
        ),
        MatrixCase(
            name = "unit conversion is a pure local calculation",
            input = "convert 5 meters to feet",
            command = AssistantCommand.ConvertUnit(5.0, UnitType.METER, UnitType.FOOT),
            parserMode = ParserMode.RULE_BASED,
            result = ExecutionResult.Success("5 meters is 16.4 feet.", Assurance.VERIFIED),
            status = AssistantStatus.SUCCESS,
            commandType = "CONVERT_UNIT",
            handler = "UnitConverterActionHandler",
            deviceEffect = ExpectedDeviceEffect.CONVERSION
        ),
        MatrixCase(
            name = "note save is a local note-store append",
            input = "note that buy milk and bread",
            command = AssistantCommand.SaveNote("buy milk and bread"),
            parserMode = ParserMode.RULE_BASED,
            result = ExecutionResult.Success("Saved your note.", Assurance.VERIFIED),
            status = AssistantStatus.SUCCESS,
            commandType = "SAVE_NOTE",
            handler = "NoteActionHandler",
            deviceEffect = ExpectedDeviceEffect.NOTE_SAVE
        ),
        MatrixCase(
            name = "note read lists the latest notes from local storage",
            input = "read my notes",
            command = AssistantCommand.ReadNotes,
            parserMode = ParserMode.RULE_BASED,
            result = ExecutionResult.Success(
                "You have 3 notes. The latest three: 1. coffee 2. dentist 3. old reminder",
                Assurance.VERIFIED
            ),
            status = AssistantStatus.SUCCESS,
            commandType = "READ_NOTES",
            handler = "NoteActionHandler",
            deviceEffect = ExpectedDeviceEffect.NOTE_READ,
            noteEntries = listOf(
                NoteEntry(1L, 1_000L, "old reminder"),
                NoteEntry(3L, 3_000L, "coffee"),
                NoteEntry(2L, 2_000L, "dentist")
            )
        ),
        MatrixCase(
            name = "call resolves one contact, gates, then dispatches the dial intent on consent",
            input = "call Alex",
            command = AssistantCommand.CallContact("Alex"),
            parserMode = ParserMode.RULE_BASED,
            result = ExecutionResult.Success("Calling Alex.", Assurance.HANDED_OFF),
            status = AssistantStatus.HANDED_OFF,
            commandType = "CALL_CONTACT",
            handler = "CallActionHandler",
            deviceEffect = ExpectedDeviceEffect.CALL_CONTACT,
            contactMatches = listOf(ContactMatch("Alex", "5550100")),
            gate = ExecutionResult.NeedsConfirmation(
                message = ActionMessages.callConfirmationPrompt("Alex", "5550100"),
                contactName = "Alex",
                phoneNumber = "5550100",
                smsText = null
            )
        ),
        MatrixCase(
            name = "SMS resolves one contact, gates, then dispatches on consent",
            input = "text Alex Hello there.",
            command = AssistantCommand.SendMessage("Alex", "Hello there."),
            parserMode = ParserMode.RULE_BASED,
            result = ExecutionResult.Success("Sent your message to Alex.", Assurance.HANDED_OFF),
            status = AssistantStatus.HANDED_OFF,
            commandType = "SEND_MESSAGE",
            handler = "SmsActionHandler",
            deviceEffect = ExpectedDeviceEffect.SEND_MESSAGE,
            contactMatches = listOf(ContactMatch("Alex", "5550100")),
            gate = ExecutionResult.NeedsConfirmation(
                message = ActionMessages.smsConfirmationPrompt("Alex", "5550100", "Hello there."),
                contactName = "Alex",
                phoneNumber = "5550100",
                smsText = "Hello there."
            )
        ),
        // Owner-approved V1.2 Package 3 behavior supersedes V1.1's SUCCESS
        // mapping for new NotUnderstood results; the contract row pins TTS too.
        MatrixCase(
            name = "battery status query",
            input = "how much battery do I have",
            command = AssistantCommand.BatteryLevel,
            parserMode = ParserMode.RULE_BASED,
            result = ExecutionResult.Success(
                "Battery is at 73 percent and charging.",
                Assurance.VERIFIED
            ),
            status = AssistantStatus.SUCCESS,
            commandType = "BATTERY_LEVEL",
            handler = "DeviceStatusActionHandler",
            deviceEffect = ExpectedDeviceEffect.BATTERY_STATUS
        ),
        MatrixCase(
            name = "network status query",
            input = "am I connected to the internet",
            command = AssistantCommand.NetworkStatus,
            parserMode = ParserMode.RULE_BASED,
            result = ExecutionResult.Success("You are connected to Wi-Fi.", Assurance.VERIFIED),
            status = AssistantStatus.SUCCESS,
            commandType = "NETWORK_STATUS",
            handler = "DeviceStatusActionHandler",
            deviceEffect = ExpectedDeviceEffect.NETWORK_STATUS
        ),
        MatrixCase(
            name = "current time query",
            input = "what time is it",
            command = AssistantCommand.CurrentTime,
            parserMode = ParserMode.RULE_BASED,
            result = ExecutionResult.Success("It is 3:45 PM.", Assurance.VERIFIED),
            status = AssistantStatus.SUCCESS,
            commandType = "CURRENT_TIME",
            handler = "DeviceStatusActionHandler",
            deviceEffect = ExpectedDeviceEffect.CURRENT_TIME
        ),
        MatrixCase(
            name = "current date query",
            input = "what's today's date",
            command = AssistantCommand.CurrentDate,
            parserMode = ParserMode.RULE_BASED,
            result = ExecutionResult.Success(
                "Today is Saturday, December 5th.",
                Assurance.VERIFIED
            ),
            status = AssistantStatus.SUCCESS,
            commandType = "CURRENT_DATE",
            handler = "DeviceStatusActionHandler",
            deviceEffect = ExpectedDeviceEffect.CURRENT_DATE
        ),
        MatrixCase(
            name = "unknown result stays neutral during the spoken reply",
            input = "make me a sandwich",
            command = AssistantCommand.Unknown("make me a sandwich"),
            parserMode = ParserMode.RULE_BASED,
            result = ExecutionResult.NotUnderstood(ActionMessages.NOT_UNDERSTOOD),
            status = AssistantStatus.NOT_UNDERSTOOD,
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
            name = "flashlight on is verified by torch read back",
            input = "turn on the flashlight",
            command = AssistantCommand.SetTorch(true),
            parserMode = ParserMode.FIXED_COMMAND,
            result = ExecutionResult.Success("Flashlight is on.", Assurance.VERIFIED),
            status = AssistantStatus.SUCCESS,
            commandType = "SET_TORCH",
            handler = "TorchActionHandler",
            deviceEffect = ExpectedDeviceEffect.TORCH_ON
        ),
        MatrixCase(
            name = "flashlight request without callback stays honestly unverified",
            input = "turn off the torch",
            command = AssistantCommand.SetTorch(false),
            parserMode = ParserMode.FIXED_COMMAND,
            result = ExecutionResult.Success(
                ActionMessages.flashlightRequest(false),
                Assurance.REQUESTED
            ),
            status = AssistantStatus.REQUESTED,
            commandType = "SET_TORCH",
            handler = "TorchActionHandler",
            deviceEffect = ExpectedDeviceEffect.TORCH_UNVERIFIED_REQUEST,
            torchCallbackAvailable = false
        ),
        MatrixCase(
            name = "a device without a flash unit is NotSupported",
            input = "turn on the flashlight",
            command = AssistantCommand.SetTorch(true),
            parserMode = ParserMode.FIXED_COMMAND,
            result = ExecutionResult.NotSupported(ActionMessages.NO_FLASH_UNIT),
            status = AssistantStatus.ERROR,
            commandType = "SET_TORCH",
            handler = "TorchActionHandler",
            deviceEffect = ExpectedDeviceEffect.TORCH_NO_FLASH,
            flashAvailable = false
        ),
        MatrixCase(
            name = "alarm handoff",
            input = "set an alarm for 7 am",
            command = AssistantCommand.SetAlarm(7, 0),
            parserMode = ParserMode.FIXED_COMMAND,
            result = ExecutionResult.Success(
                ActionMessages.alarmHandoff(7, 0),
                Assurance.HANDED_OFF
            ),
            status = AssistantStatus.HANDED_OFF,
            commandType = "SET_ALARM",
            handler = "AlarmActionHandler",
            deviceEffect = ExpectedDeviceEffect.ALARM_HANDOFF
        ),
        MatrixCase(
            name = "timer handoff",
            input = "set a timer for 10 minutes",
            command = AssistantCommand.SetTimer(600),
            parserMode = ParserMode.FIXED_COMMAND,
            result = ExecutionResult.Success(
                ActionMessages.timerHandoff(600),
                Assurance.HANDED_OFF
            ),
            status = AssistantStatus.HANDED_OFF,
            commandType = "SET_TIMER",
            handler = "AlarmActionHandler",
            deviceEffect = ExpectedDeviceEffect.TIMER_HANDOFF
        ),
        MatrixCase(
            name = "wifi toggle request hands off to connectivity settings",
            input = "turn on Wi-Fi",
            command = AssistantCommand.SetWifiEnabled(true),
            parserMode = ParserMode.FIXED_COMMAND,
            result = ExecutionResult.Success(
                ActionMessages.connectivityHandoff("internet connectivity settings", "Wi-Fi"),
                Assurance.HANDED_OFF
            ),
            status = AssistantStatus.HANDED_OFF,
            commandType = "SET_WIFI_ENABLED",
            handler = "ConnectivityActionHandler",
            deviceEffect = ExpectedDeviceEffect.WIFI_SETTINGS_HANDOFF
        ),
        MatrixCase(
            name = "bluetooth toggle request hands off to settings",
            input = "turn off Bluetooth",
            command = AssistantCommand.SetBluetoothEnabled(false),
            parserMode = ParserMode.FIXED_COMMAND,
            result = ExecutionResult.Success(
                ActionMessages.connectivityHandoff("Bluetooth settings", "it"),
                Assurance.HANDED_OFF
            ),
            status = AssistantStatus.HANDED_OFF,
            commandType = "SET_BLUETOOTH_ENABLED",
            handler = "ConnectivityActionHandler",
            deviceEffect = ExpectedDeviceEffect.BLUETOOTH_SETTINGS_HANDOFF
        ),
        MatrixCase(
            name = "location toggle request hands off to settings",
            input = "turn on location",
            command = AssistantCommand.SetLocationEnabled(true),
            parserMode = ParserMode.FIXED_COMMAND,
            result = ExecutionResult.Success(
                ActionMessages.connectivityHandoff("location settings", "it"),
                Assurance.HANDED_OFF
            ),
            status = AssistantStatus.HANDED_OFF,
            commandType = "SET_LOCATION_ENABLED",
            handler = "ConnectivityActionHandler",
            deviceEffect = ExpectedDeviceEffect.LOCATION_SETTINGS_HANDOFF
        ),
        MatrixCase(
            name = "WRITE_SETTINGS granted and brightness is read back",
            input = "set brightness to 40 percent",
            command = AssistantCommand.SetBrightness(40),
            parserMode = ParserMode.FIXED_COMMAND,
            result = ExecutionResult.Success(
                ActionMessages.brightnessSettingValue(40),
                Assurance.VERIFIED
            ),
            status = AssistantStatus.SUCCESS,
            commandType = "SET_BRIGHTNESS",
            handler = "DeviceSettingsActionHandler",
            deviceEffect = ExpectedDeviceEffect.BRIGHTNESS_WRITE
        ),
        MatrixCase(
            name = "WRITE_SETTINGS missing carries the explicit settings action without writing",
            input = "set brightness to 40 percent",
            command = AssistantCommand.SetBrightness(40),
            parserMode = ParserMode.FIXED_COMMAND,
            result = ExecutionResult.RequiresPermission(
                ActionMessages.WRITE_SETTINGS_REQUIRED,
                SettingsActions.MANAGE_WRITE_SETTINGS
            ),
            status = AssistantStatus.ERROR,
            commandType = "SET_BRIGHTNESS",
            handler = "DeviceSettingsActionHandler",
            deviceEffect = ExpectedDeviceEffect.WRITE_SETTINGS_NOT_GRANTED,
            writeSettingsGranted = false,
            pendingSettingsAction = SettingsActions.MANAGE_WRITE_SETTINGS
        ),
        MatrixCase(
            name = "WRITE_SETTINGS write refused reports the actual read back value",
            input = "set brightness to 40 percent",
            command = AssistantCommand.SetBrightness(40),
            parserMode = ParserMode.FIXED_COMMAND,
            result = ExecutionResult.Failure(
                "${ActionMessages.WRITE_SETTINGS_WRITE_REFUSED} ${ActionMessages.brightnessSettingValue(50)}"
            ),
            status = AssistantStatus.ERROR,
            commandType = "SET_BRIGHTNESS",
            handler = "DeviceSettingsActionHandler",
            deviceEffect = ExpectedDeviceEffect.WRITE_SETTINGS_REFUSED,
            writeAccepted = false
        ),
        MatrixCase(
            name = "auto rotate is read back after the write",
            input = "turn off auto-rotate",
            command = AssistantCommand.SetAutoRotateEnabled(false),
            parserMode = ParserMode.FIXED_COMMAND,
            result = ExecutionResult.Success(
                ActionMessages.autoRotateValue(false),
                Assurance.VERIFIED
            ),
            status = AssistantStatus.SUCCESS,
            commandType = "SET_AUTO_ROTATE_ENABLED",
            handler = "DeviceSettingsActionHandler",
            deviceEffect = ExpectedDeviceEffect.AUTO_ROTATE_WRITE
        ),
        MatrixCase(
            name = "screen timeout is read back after the write",
            input = "set screen timeout to 5 minutes",
            command = AssistantCommand.SetScreenTimeout(300_000),
            parserMode = ParserMode.FIXED_COMMAND,
            result = ExecutionResult.Success(
                ActionMessages.screenTimeoutValue(300_000),
                Assurance.VERIFIED
            ),
            status = AssistantStatus.SUCCESS,
            commandType = "SET_SCREEN_TIMEOUT",
            handler = "DeviceSettingsActionHandler",
            deviceEffect = ExpectedDeviceEffect.SCREEN_TIMEOUT_WRITE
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

                // V1.4: a gated row (call/SMS) resolves in two phases, and the
                // gate itself must be identical for voice and typed input —
                // that is what this matrix exists to prove. Assert phase one
                // (resolved, nothing dispatched, nothing recorded), then
                // consent through the same entry point the Confirm button
                // uses, so every shared assertion below pins the dispatched
                // half exactly as before.
                case.gate?.let { expectedGate ->
                    assertGatePhase(expectedGate, case, source, fixture, context)
                    fixture.viewModel.onConfirmationConfirmed()
                }

                if (case.status == AssistantStatus.NOT_UNDERSTOOD) {
                    // This matrix row pins the neutral result across an active
                    // TTS start, before the common SpeakFinished assertion below.
                    assertEquals(
                        "$context remains neutral while speaking",
                        AssistantStatus.NOT_UNDERSTOOD,
                        fixture.viewModel.uiState.value.status
                    )
                    fixture.tts.emit(TtsEvent.SpeakStarted(fixture.tts.lastUtteranceId()))
                    assertEquals(
                        "$context SpeakStarted cannot repaint the card",
                        AssistantStatus.NOT_UNDERSTOOD,
                        fixture.viewModel.uiState.value.status
                    )
                }

                assertEquals(context, listOf(case.input), fixture.parser.inputs)
                // V1.4: a gated row executes once (the gate) and once more
                // through the consented path; an ungated row executes once.
                assertEquals(context, expectedCommands(case), fixture.executor.commands)
                assertEquals(context, expectedResults(case), fixture.executor.results)

                assertEquals(
                    "$context exact TTS text",
                    expectedSpoken(case),
                    fixture.tts.spoken
                )
                assertEquals(
                    "$context TTS queue order",
                    expectedPriorities(case),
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
                // PHASE A-05: the row and the card must agree with the RESULT's
                // own assurance, not merely with each other.
                val expectedAssurance =
                    (case.result as? ExecutionResult.Success)?.assurance
                if (expectedAssurance != null) {
                    val expectedStatus = when (expectedAssurance) {
                        Assurance.VERIFIED -> AssistantStatus.SUCCESS
                        Assurance.REQUESTED -> AssistantStatus.REQUESTED
                        Assurance.HANDED_OFF -> AssistantStatus.HANDED_OFF
                    }
                    assertEquals(
                        "$context assurance drives the status",
                        expectedStatus,
                        row.status
                    )
                }
                assertEquals("$context row message", case.result.message, row.message)
                assertEquals("$context row source", source, row.source)
                assertEquals("$context persisted row matches UI", row, fixture.history.stored.single())

                assertDeviceEffects(case.deviceEffect, fixture, context)
            }
        }
    }

    // ── V1.4 — the two-phase (gated) contract of a matrix row ───────────────

    /**
     * Phase one of a gated row: resolved, shown, and dispatching NOTHING.
     *
     * Pinned before the fixture consents, because the whole point of the matrix
     * is that voice and typed input are identical — including the gate: same
     * prompt, same resolved contact, same "no row yet", same untouched ports.
     */
    private fun assertGatePhase(
        expectedGate: ExecutionResult.NeedsConfirmation,
        case: MatrixCase,
        source: InputSource,
        fixture: Fixture,
        context: String
    ) {
        val state = fixture.viewModel.uiState.value
        val pending = state.pendingConfirmation
        assertEquals("$context gate status", AssistantStatus.CONFIRMING, state.status)
        assertEquals("$context gate prompt", expectedGate.message, state.message)
        assertEquals("$context gate label", case.command.displayName, state.commandLabel)
        assertNotNull("$context gate is open", pending)
        assertEquals("$context gate contact", expectedGate.contactName, pending!!.contactName)
        assertEquals("$context gate number", expectedGate.phoneNumber, pending.phoneNumber)
        assertEquals("$context gate text", expectedGate.smsText, pending.smsText)
        assertEquals("$context gate command", case.command, pending.command)
        assertEquals("$context gate transcript", case.input, pending.rawSpeech)
        assertEquals(
            "$context gate normalized",
            case.input.lowercase().trim(),
            pending.normalizedText
        )
        assertEquals("$context gate command type", case.commandType, pending.commandType)
        assertEquals("$context gate source", source, pending.source)
        assertEquals("$context no row before consent", 0, state.history.size)
        assertEquals("$context nothing persisted before consent", 0, fixture.history.stored.size)
        assertTrue("$context no dial before consent", fixture.launcher.launched.isEmpty())
        assertTrue("$context no send before consent", fixture.sms.sent.isEmpty())
        assertEquals(
            "$context prompt spoken after the acknowledgement",
            listOf("I heard you.", expectedGate.message),
            fixture.tts.spoken
        )
    }

    /** V1.4: a gated row runs execute() once, then executeConfirmed() once. */
    private fun expectedCommands(case: MatrixCase): List<AssistantCommand> =
        if (case.gate != null) listOf(case.command, case.command) else listOf(case.command)

    /** V1.4: the recorded results are the gate first, the consented outcome second. */
    private fun expectedResults(case: MatrixCase): List<ExecutionResult> =
        if (case.gate != null) listOf(case.gate, case.result) else listOf(case.result)

    /** V1.4: gated rows speak acknowledgement → prompt → result; others, two. */
    private fun expectedSpoken(case: MatrixCase): List<String> =
        if (case.gate != null) {
            listOf("I heard you.", case.gate.message, case.result.message)
        } else {
            listOf("I heard you.", case.result.message)
        }

    private fun expectedPriorities(case: MatrixCase): List<SpeakPriority> =
        if (case.gate != null) {
            listOf(SpeakPriority.REPLACE, SpeakPriority.APPEND, SpeakPriority.APPEND)
        } else {
            listOf(SpeakPriority.REPLACE, SpeakPriority.APPEND)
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
        val notes = FakeNoteStore(stored = case.noteEntries.toMutableList())
        val contacts = FakeContactsProvider(case.contactMatches)
        val sms = FakeSmsController()
        val runtimePermissions = FakeRuntimePermissionChecker()
        val volume = FakeVolumeController(
            fixed = case.volumeFixed,
            honoursChanges = case.volumeHonoursChanges
        )
        val ringer = FakeRingerController()
        val policy = FakePolicyAccessChecker(granted = case.policyGranted)
        val launcher = FakeLauncher(launchOutcomes = case.launchOutcomes.toMutableList())
        val keys = FakeMediaKeyController()
        val apps = FakeInstalledAppsProvider(listOf(AppEntry("com.example.maps", "Maps")))
        val battery = FakeBatteryProvider()
        val network = FakeNetworkProvider()
        val clock = FakeClockProvider()
        val torch = FakeTorchController(
            flashAvailable = case.flashAvailable,
            callbackAvailable = case.torchCallbackAvailable
        )
        val systemSettings = FakeSystemSettingsController(
            brightnessLevel = case.initialBrightnessLevel,
            autoRotateEnabled = case.initialAutoRotateEnabled,
            timeoutMillis = case.initialTimeoutMillis,
            writeAccepted = case.writeAccepted,
            honoursWrites = case.honoursSettingsWrites
        )
        val writeSettings = FakeWriteSettingsChecker(granted = case.writeSettingsGranted)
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
            deviceStatusHandler = DeviceStatusActionHandler(battery, network, clock),
            torchHandler = TorchActionHandler(torch),
            alarmHandler = AlarmActionHandler(launcher),
            connectivityHandler = ConnectivityActionHandler(launcher),
            deviceSettingsHandler = DeviceSettingsActionHandler(systemSettings, writeSettings),
            conversionHandler = UnitConverterActionHandler(),
            noteHandler = NoteActionHandler(notes, clockMillis = { 1_000L }),
            callHandler = CallActionHandler(contacts, launcher, runtimePermissions),
            smsHandler = SmsActionHandler(contacts, sms, runtimePermissions),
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
            writeSettingsChecker = writeSettings,
            historyStore = history
        )
        return Fixture(
            viewModel = viewModel,
            parser = parser,
            executor = executor,
            speech = speech,
            tts = tts,
            history = history,
            notes = notes,
            contacts = contacts,
            sms = sms,
            runtimePermissions = runtimePermissions,
            volume = volume,
            ringer = ringer,
            launcher = launcher,
            keys = keys,
            apps = apps,
            battery = battery,
            network = network,
            clock = clock,
            torch = torch,
            systemSettings = systemSettings,
            writeSettings = writeSettings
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

    private fun assertNoNonNoteEffects(fixture: Fixture, context: String) {
        assertNoMutatingActionEffects(fixture, context)
        assertTrue("$context battery port", fixture.battery.calls.isEmpty())
        assertTrue("$context network port", fixture.network.calls.isEmpty())
        assertTrue("$context clock port", fixture.clock.calls.isEmpty())
    }

    private fun assertDeviceEffects(effect: ExpectedDeviceEffect, fixture: Fixture, context: String) {
        when (effect) {
            ExpectedDeviceEffect.NONE -> {
                assertTrue("$context volume port", fixture.volume.calls.isEmpty())
                assertNoOtherActionEffects(fixture, context)
                assertTrue("$context battery port", fixture.battery.calls.isEmpty())
                assertTrue("$context network port", fixture.network.calls.isEmpty())
                assertTrue("$context clock port", fixture.clock.calls.isEmpty())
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
            ExpectedDeviceEffect.CONVERSION -> {
                assertNoMutatingActionEffects(fixture, context)
                assertTrue("$context battery port", fixture.battery.calls.isEmpty())
                assertTrue("$context network port", fixture.network.calls.isEmpty())
                assertTrue("$context clock port", fixture.clock.calls.isEmpty())
            }
            ExpectedDeviceEffect.NOTE_SAVE -> {
                val saved = NoteEntry(1_000L, 1_000L, "buy milk and bread")
                assertEquals("$context appended note", listOf(saved), fixture.notes.appended)
                assertEquals("$context persisted note", listOf(saved), fixture.notes.stored)
                assertEquals("$context did not read notes", 0, fixture.notes.readCalls)
                assertNoNonNoteEffects(fixture, context)
            }
            ExpectedDeviceEffect.NOTE_READ -> {
                assertEquals("$context read notes once", 1, fixture.notes.readCalls)
                assertEquals("$context did not append", emptyList<NoteEntry>(), fixture.notes.appended)
                assertNoNonNoteEffects(fixture, context)
            }
            ExpectedDeviceEffect.CALL_CONTACT -> {
                // V1.4: the check/resolve pass runs twice by design — once to
                // open the gate, once for the consented dispatch (fail-closed:
                // a grant revoked in between must block the dial). Both passes
                // are part of the contract now.
                assertEquals(
                    "$context contact query (gate + dispatch)",
                    listOf("Alex", "Alex"),
                    fixture.contacts.queries
                )
                assertEquals(
                    "$context permission checks (gate + dispatch)",
                    listOf("READ_CONTACTS", "CALL_PHONE", "READ_CONTACTS", "CALL_PHONE"),
                    fixture.runtimePermissions.checks
                )
                assertEquals(
                    "$context dial request",
                    listOf(LaunchSpec.Call("5550100")),
                    fixture.launcher.launched
                )
                assertTrue("$context no SMS dispatch", fixture.sms.sent.isEmpty())
                assertTrue("$context volume port", fixture.volume.calls.isEmpty())
                assertNoOtherActionEffects(
                    fixture,
                    context,
                    allowLauncher = true,
                    allowContacts = true,
                    allowRuntimePermissionChecks = true
                )
                assertTrue("$context battery port", fixture.battery.calls.isEmpty())
                assertTrue("$context network port", fixture.network.calls.isEmpty())
                assertTrue("$context clock port", fixture.clock.calls.isEmpty())
            }
            ExpectedDeviceEffect.SEND_MESSAGE -> {
                // V1.4: gate pass + consented dispatch pass, same as CALL_CONTACT.
                assertEquals(
                    "$context contact query (gate + dispatch)",
                    listOf("Alex", "Alex"),
                    fixture.contacts.queries
                )
                assertEquals(
                    "$context permission checks (gate + dispatch)",
                    listOf("READ_CONTACTS", "SEND_SMS", "READ_CONTACTS", "SEND_SMS"),
                    fixture.runtimePermissions.checks
                )
                assertTrue("$context no call launch", fixture.launcher.launched.isEmpty())
                assertEquals(
                    "$context SMS dispatch",
                    listOf(FakeSmsController.SentMessage("5550100", "Hello there.")),
                    fixture.sms.sent
                )
                assertTrue("$context volume port", fixture.volume.calls.isEmpty())
                assertNoOtherActionEffects(
                    fixture,
                    context,
                    allowContacts = true,
                    allowSms = true,
                    allowRuntimePermissionChecks = true
                )
                assertTrue("$context battery port", fixture.battery.calls.isEmpty())
                assertTrue("$context network port", fixture.network.calls.isEmpty())
                assertTrue("$context clock port", fixture.clock.calls.isEmpty())
            }
            ExpectedDeviceEffect.BATTERY_STATUS -> {
                assertEquals(listOf("level", "isCharging"), fixture.battery.calls)
                assertTrue("$context network port", fixture.network.calls.isEmpty())
                assertTrue("$context clock port", fixture.clock.calls.isEmpty())
                assertNoMutatingActionEffects(fixture, context)
            }
            ExpectedDeviceEffect.NETWORK_STATUS -> {
                assertEquals(listOf("isConnected", "networkType"), fixture.network.calls)
                assertTrue("$context battery port", fixture.battery.calls.isEmpty())
                assertTrue("$context clock port", fixture.clock.calls.isEmpty())
                assertNoMutatingActionEffects(fixture, context)
            }
            ExpectedDeviceEffect.CURRENT_TIME -> {
                assertEquals(listOf("currentTime"), fixture.clock.calls)
                assertTrue("$context battery port", fixture.battery.calls.isEmpty())
                assertTrue("$context network port", fixture.network.calls.isEmpty())
                assertNoMutatingActionEffects(fixture, context)
            }
            ExpectedDeviceEffect.CURRENT_DATE -> {
                assertEquals(listOf("currentDate"), fixture.clock.calls)
                assertTrue("$context battery port", fixture.battery.calls.isEmpty())
                assertTrue("$context network port", fixture.network.calls.isEmpty())
                assertNoMutatingActionEffects(fixture, context)
            }
            ExpectedDeviceEffect.TORCH_ON -> {
                assertEquals("$context torch request", listOf(true), fixture.torch.requests)
                assertEquals("$context torch read back", true, fixture.torch.enabled)
                assertNoOtherActionEffects(fixture, context, allowTorch = true)
            }
            ExpectedDeviceEffect.TORCH_UNVERIFIED_REQUEST -> {
                assertEquals("$context torch request", listOf(false), fixture.torch.requests)
                assertNoOtherActionEffects(fixture, context, allowTorch = true)
            }
            ExpectedDeviceEffect.TORCH_NO_FLASH -> {
                assertEquals("$context torch capability check", listOf(true), fixture.torch.requests)
                assertNoOtherActionEffects(fixture, context, allowTorch = true)
            }
            ExpectedDeviceEffect.ALARM_HANDOFF -> {
                assertEquals(
                    "$context alarm payload",
                    listOf(LaunchSpec.SetAlarm(7, 0)),
                    fixture.launcher.launched
                )
                assertNoOtherActionEffects(fixture, context, allowLauncher = true)
            }
            ExpectedDeviceEffect.TIMER_HANDOFF -> {
                assertEquals(
                    "$context timer payload",
                    listOf(LaunchSpec.SetTimer(600)),
                    fixture.launcher.launched
                )
                assertNoOtherActionEffects(fixture, context, allowLauncher = true)
            }
            ExpectedDeviceEffect.WIFI_SETTINGS_HANDOFF -> {
                assertEquals(
                    "$context Wi-Fi settings hand-off",
                    listOf(LaunchSpec.InternetConnectivityPanel),
                    fixture.launcher.launched
                )
                assertNoOtherActionEffects(fixture, context, allowLauncher = true)
            }
            ExpectedDeviceEffect.BLUETOOTH_SETTINGS_HANDOFF -> {
                assertEquals(
                    "$context Bluetooth settings hand-off",
                    listOf(LaunchSpec.SettingsScreen(SettingsActions.BLUETOOTH)),
                    fixture.launcher.launched
                )
                assertNoOtherActionEffects(fixture, context, allowLauncher = true)
            }
            ExpectedDeviceEffect.LOCATION_SETTINGS_HANDOFF -> {
                assertEquals(
                    "$context location settings hand-off",
                    listOf(LaunchSpec.SettingsScreen(SettingsActions.LOCATION)),
                    fixture.launcher.launched
                )
                assertNoOtherActionEffects(fixture, context, allowLauncher = true)
            }
            ExpectedDeviceEffect.BRIGHTNESS_WRITE -> {
                assertEquals("$context brightness read back", 102, fixture.systemSettings.brightnessLevel)
                assertTrue("$context brightness write", fixture.systemSettings.calls.contains("writeBrightness(102)"))
                assertNoOtherActionEffects(
                    fixture, context, allowSystemSettings = true, allowWriteSettingsCheck = true
                )
            }
            ExpectedDeviceEffect.WRITE_SETTINGS_NOT_GRANTED -> {
                assertEquals("$context no Settings.System access", emptyList<String>(), fixture.systemSettings.calls)
                assertEquals("$context permission check", 1, fixture.writeSettings.checkCount)
                assertNoOtherActionEffects(fixture, context, allowWriteSettingsCheck = true)
            }
            ExpectedDeviceEffect.WRITE_SETTINGS_REFUSED -> {
                assertEquals("$context refused write leaves brightness unchanged", 128, fixture.systemSettings.brightnessLevel)
                assertEquals("$context write attempted", true, fixture.systemSettings.calls.contains("writeBrightness(102)"))
                assertNoOtherActionEffects(
                    fixture, context, allowSystemSettings = true, allowWriteSettingsCheck = true
                )
            }
            ExpectedDeviceEffect.AUTO_ROTATE_WRITE -> {
                assertEquals("$context auto-rotate read back", false, fixture.systemSettings.autoRotateEnabled)
                assertTrue("$context auto-rotate write", fixture.systemSettings.calls.contains("writeAutoRotate(false)"))
                assertNoOtherActionEffects(
                    fixture, context, allowSystemSettings = true, allowWriteSettingsCheck = true
                )
            }
            ExpectedDeviceEffect.SCREEN_TIMEOUT_WRITE -> {
                assertEquals("$context timeout read back", 300_000, fixture.systemSettings.timeoutMillis)
                assertTrue("$context timeout write", fixture.systemSettings.calls.contains("writeTimeout(300000)"))
                assertNoOtherActionEffects(
                    fixture, context, allowSystemSettings = true, allowWriteSettingsCheck = true
                )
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

    private fun assertNoMutatingActionEffects(fixture: Fixture, context: String) {
        assertTrue("$context volume port", fixture.volume.calls.isEmpty())
        assertNoOtherActionEffects(fixture, context)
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

    private fun assertNoOtherActionEffects(
        fixture: Fixture,
        context: String,
        allowLauncher: Boolean = false,
        allowTorch: Boolean = false,
        allowSystemSettings: Boolean = false,
        allowWriteSettingsCheck: Boolean = false,
        allowContacts: Boolean = false,
        allowSms: Boolean = false,
        allowRuntimePermissionChecks: Boolean = false
    ) {
        assertTrue("$context ringer port", fixture.ringer.requestedModes.isEmpty())
        assertTrue("$context media port", fixture.keys.presses.isEmpty())
        if (!allowLauncher) assertTrue("$context launcher port", fixture.launcher.launched.isEmpty())
        if (!allowTorch) assertTrue("$context torch port", fixture.torch.requests.isEmpty())
        if (!allowSystemSettings) assertTrue("$context Settings.System port", fixture.systemSettings.calls.isEmpty())
        if (!allowWriteSettingsCheck) assertEquals("$context WRITE_SETTINGS checker", 0, fixture.writeSettings.checkCount)
        if (!allowContacts) assertTrue("$context contacts provider", fixture.contacts.queries.isEmpty())
        if (!allowSms) assertTrue("$context SMS controller", fixture.sms.sent.isEmpty())
        if (!allowRuntimePermissionChecks) {
            assertTrue("$context runtime permissions", fixture.runtimePermissions.checks.isEmpty())
        }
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

        // V1.4: the consented half of the call/SMS gate. The contract matrix
        // never scripts a NeedsConfirmation result, so this branch is only here
        // for interface completeness — but it records like execute does, so a
        // future matrix case that gates would still be observable.
        override suspend fun executeConfirmed(command: AssistantCommand): ExecutionResult {
            commands += command
            val result = delegate.executeConfirmed(command)
            results += result
            return result
        }
    }
}
