package com.example.aria.actions

import com.example.aria.command.AssistantCommand
import com.example.aria.command.RejectionReason
import com.example.aria.command.UnitType
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * PHASE 6 — [ExecutionResult] itself and the routing/naming tables.
 *
 * WHY THIS FILE EXISTS: the result type is the contract every handler and the
 * ViewModel share. If `isSuccess` were optimistic (true for "not supported"), a
 * failed action would be spoken as a success and no other test would catch it.
 */
class ExecutionResultTest {

    // --- The type's own behaviour -------------------------------------------

    @Test
    fun `only Success reports isSuccess`() {
        assertTrue(ExecutionResult.Success("done").isSuccess)
    }

    @Test
    fun `a failure never reports isSuccess`() {
        assertFalse(ExecutionResult.Failure("nope").isSuccess)
    }

    @Test
    fun `not-understood and not-supported are never successes`() {
        // "Nothing was attempted" and "this device cannot" are both non-successes;
        // conflating either with success is the bug this asserts against.
        assertFalse(ExecutionResult.NotUnderstood("what?").isSuccess)
        assertFalse(ExecutionResult.NotSupported("no map app").isSuccess)
    }

    @Test
    fun `a missing permission is not a success`() {
        val result = ExecutionResult.RequiresPermission("need DND", SettingsActions.NOTIFICATION_POLICY_ACCESS)

        assertFalse(result.isSuccess)
        assertEquals(SettingsActions.NOTIFICATION_POLICY_ACCESS, result.settingsIntentAction)
    }

    // --- A1 — typed failure reasons -----------------------------------------

    @Test
    fun `a failure without a reason is UNKNOWN, so old call sites keep working`() {
        // A1 is deliberately non-breaking: the default is the whole point.
        assertEquals(FailureReason.UNKNOWN, ExecutionResult.Failure("nope").reason)
    }

    @Test
    fun `a typed reason is carried verbatim`() {
        val result = ExecutionResult.Failure("no app", FailureReason.APP_NOT_FOUND)
        assertEquals(FailureReason.APP_NOT_FOUND, result.reason)
    }

    @Test
    fun `the reason does not change the message or isSuccess`() {
        // Metadata only: annotation must never be able to alter what is said.
        val plain = ExecutionResult.Failure("same words")
        val typed = ExecutionResult.Failure("same words", FailureReason.TIMEOUT)

        assertEquals(plain.message, typed.message)
        assertFalse(typed.isSuccess)
    }

    @Test
    fun `the reason enum covers the annotated causes`() {
        val causes = FailureReason.entries.toSet()
        listOf(
            FailureReason.APP_NOT_FOUND,
            FailureReason.LAUNCH_FAILED,
            FailureReason.PERMISSION_DENIED,
            FailureReason.NOT_SUPPORTED,
            FailureReason.INVALID_PARAMETER,
            FailureReason.TIMEOUT,
            FailureReason.UNKNOWN
        ).forEach { assertTrue("$it missing", it in causes) }
    }

    @Test
    fun `a missing permission may carry no settings screen`() {
        // The field is nullable on purpose: not every permission has a screen.
        assertNull(ExecutionResult.RequiresPermission("need something", null).settingsIntentAction)
    }

    @Test
    fun `every outcome carries a non-blank message`() {
        val results = listOf(
            ExecutionResult.Success("ok"),
            ExecutionResult.Failure("failed"),
            ExecutionResult.NotUnderstood(ActionMessages.NOT_UNDERSTOOD),
            ExecutionResult.RequiresPermission(ActionMessages.DO_NOT_DISTURB_REQUIRED, null),
            ExecutionResult.NotSupported(ActionMessages.NO_MAP_APP),
            ExecutionResult.Rejected(ActionMessages.ONE_COMMAND_AT_A_TIME),
            ExecutionResult.NeedsConfirmation(
                ActionMessages.callConfirmationPrompt("Alex", "5550100"),
                contactName = "Alex",
                phoneNumber = "5550100",
                smsText = null
            ),
            ExecutionResult.NeedsChoice(
                message = ActionMessages.appChoicePrompt("chrome", 2, 0),
                spokenName = "chrome",
                options = listOf(
                    AppChoice("com.android.chrome", "Chrome"),
                    AppChoice("com.chrome.beta", "Chrome Beta")
                ),
                remainingCount = 0
            )
        )

        results.forEach { assertTrue("Blank message on $it", it.message.isNotBlank()) }
    }

    @Test
    fun `an app choice is never a success and never invents a launch`() {
        // PHASE A-09: NeedsChoice means "several apps match, pick one" — nothing
        // has been launched. If it ever reported isSuccess, the card could claim
        // an app was opened that the user never chose.
        val choice = ExecutionResult.NeedsChoice(
            message = ActionMessages.appChoicePrompt("chrome", 3, 2),
            spokenName = "chrome",
            options = listOf(
                AppChoice("com.android.chrome", "Chrome"),
                AppChoice("com.chrome.beta", "Chrome Beta"),
                AppChoice("com.chrome.dev", "Chrome Dev")
            ),
            remainingCount = 2
        )

        assertFalse(choice.isSuccess)
        assertFalse(choice.isVerified)
        assertEquals(3, choice.choicesOffered)
        assertEquals("two further matches are counted, never hidden", 2, choice.remainingCount)
    }

    @Test
    fun `a choice and a confirmation are different outcomes, not one overloaded type`() {
        // The A-09 decision, pinned: picking between apps is not consenting to an
        // irreversible action, so the two questions are separate types.
        //
        // THE ASSERTION IS THE COMPILER'S, NOT OURS: `NeedsChoice` and
        // `NeedsConfirmation` are distinct unrelated classes, so an `is` check
        // between them is a constant — the Kotlin compiler warns "Check for
        // instance is always 'false'", which is exactly the guarantee we want. What
        // this test adds is the part that is NOT free: every other outcome must
        // report `isSuccess == false`, so no future refactor can make a question
        // look like a completed action.
        val choice = ExecutionResult.NeedsChoice(
            message = ActionMessages.appChoicePrompt("chrome", 1, 0),
            spokenName = "chrome",
            options = listOf(AppChoice("com.android.chrome", "Chrome")),
            remainingCount = 0
        )
        val gate = ExecutionResult.NeedsConfirmation(
            message = ActionMessages.callConfirmationPrompt("Alex", "5550100"),
            contactName = "Alex",
            phoneNumber = "5550100",
            smsText = null
        )

        assertEquals(1, choice.choicesOffered)
        listOf(choice, gate).forEach { question ->
            assertFalse("$question must not claim the work was done", question.isSuccess)
            assertFalse("$question must not claim an observed change", question.isVerified)
        }
        // The two questions carry different data: a gate carries a resolved
        // contact, a choice carries ranked candidates. Neither can stand in for
        // the other because the fields do not exist on both.
        assertEquals("5550100", gate.phoneNumber)
        assertEquals(listOf("com.android.chrome"), choice.options.map { it.packageName })
    }

    @Test
    fun `a gate result is never a success and never invents a dispatch`() {
        // V1.4: NeedsConfirmation means "nothing was done yet" — if it ever
        // reported isSuccess, the ViewModel could celebrate an unconsented call.
        val gate = ExecutionResult.NeedsConfirmation(
            message = ActionMessages.smsConfirmationPrompt("Alex", "5550100", "hi"),
            contactName = "Alex",
            phoneNumber = "5550100",
            smsText = "hi"
        )

        assertFalse(gate.isSuccess)
        assertEquals("hi", gate.smsText)
        assertEquals("5550100", gate.phoneNumber)
    }

    @Test
    fun `results compare by value so a test can assert one exactly`() {
        // data classes all the way down: assertEquals on a whole result is the
        // clearest possible assertion in a handler test.
        assertEquals(
            ExecutionResult.Success("Silent mode is on."),
            ExecutionResult.Success("Silent mode is on.")
        )
    }

    // --- Command → history id -----------------------------------------------

    @Test
    fun `camel case class names become upper snake case ids`() {
        assertEquals("VOLUME_DOWN", CommandTypeNaming.toUpperSnakeCase("VolumeDown"))
        assertEquals("SET_VOLUME", CommandTypeNaming.toUpperSnakeCase("SetVolume"))
        assertEquals("OPEN_WIFI_SETTINGS", CommandTypeNaming.toUpperSnakeCase("OpenWifiSettings"))
        assertEquals("BATTERY_LEVEL", CommandTypeNaming.toUpperSnakeCase("BatteryLevel"))
        assertEquals("NETWORK_STATUS", CommandTypeNaming.toUpperSnakeCase("NetworkStatus"))
        assertEquals("CURRENT_TIME", CommandTypeNaming.toUpperSnakeCase("CurrentTime"))
        assertEquals("CURRENT_DATE", CommandTypeNaming.toUpperSnakeCase("CurrentDate"))
        assertEquals("save note id", "SAVE_NOTE", CommandTypeNaming.toUpperSnakeCase("SaveNote"))
        assertEquals("read notes id", "READ_NOTES", CommandTypeNaming.toUpperSnakeCase("ReadNotes"))
        assertEquals("call contact id", "CALL_CONTACT", CommandTypeNaming.toUpperSnakeCase("CallContact"))
        assertEquals("send message id", "SEND_MESSAGE", CommandTypeNaming.toUpperSnakeCase("SendMessage"))
        assertEquals("UNKNOWN", CommandTypeNaming.toUpperSnakeCase("Unknown"))
    }

    @Test
    fun `an empty class name falls back instead of producing a blank id`() {
        assertEquals(CommandTypeNaming.FALLBACK, CommandTypeNaming.toUpperSnakeCase(""))
    }

    @Test
    fun `every command gets a non-blank id from its own type`() {
        // PHASE 6.5: ids come from the command's CLASS, not from its value, so
        // two values of one type (SetVolume(10) vs SetVolume(90), the two
        // Rejected reasons) deliberately share an id — they are one command type
        // in the history and the debug log. The assertion is therefore that every
        // id is non-blank and equals its own simple name, not that all ids differ.
        val ids = allCommands().map { CommandTypeNaming.of(it) }

        assertTrue("A command produced a blank id", ids.all { it.isNotBlank() })
        assertEquals(
            "Two different command TYPES share an id",
            ids.distinct().size,
            allCommands().map { it::class.simpleName }.distinct().size
        )
    }

    @Test
    fun `the id is stable and independent of the display name`() {
        // The display name is prose; the id must not change when the wording
        // does. Two different SetVolume values share one type id.
        val quiet = CommandTypeNaming.of(AssistantCommand.SetVolume(10))
        val loud = CommandTypeNaming.of(AssistantCommand.SetVolume(90))

        assertEquals("SET_VOLUME", quiet)
        assertEquals(quiet, loud)
    }

    // --- Command → handler name ---------------------------------------------

    @Test
    fun `every command names an existing handler`() {
        allCommands().forEach { command ->
            val handler = HandlerNames.forCommand(command)
            assertTrue(
                "$command mapped to unknown handler '$handler'",
                handler in HandlerNames.ALL
            )
        }
    }

    @Test
    fun `handler names follow the project convention`() {
        HandlerNames.ALL.forEach { name ->
            assertTrue("'$name' should end in ActionHandler", name.endsWith("ActionHandler"))
        }
    }

    @Test
    fun `each area routes to its own handler`() {
        assertEquals("VolumeActionHandler", HandlerNames.forCommand(AssistantCommand.VolumeUp))
        assertEquals("SoundModeActionHandler", HandlerNames.forCommand(AssistantCommand.SilentMode))
        assertEquals("MediaActionHandler", HandlerNames.forCommand(AssistantCommand.PauseMusic))
        assertEquals("MapsActionHandler", HandlerNames.forCommand(AssistantCommand.OpenMaps))
        assertEquals("AppActionHandler", HandlerNames.forCommand(AssistantCommand.OpenApp("Maps")))
        assertEquals("SettingsActionHandler", HandlerNames.forCommand(AssistantCommand.OpenSettings))
        assertEquals("DeviceStatusActionHandler", HandlerNames.forCommand(AssistantCommand.BatteryLevel))
        assertEquals("DeviceStatusActionHandler", HandlerNames.forCommand(AssistantCommand.NetworkStatus))
        assertEquals("DeviceStatusActionHandler", HandlerNames.forCommand(AssistantCommand.CurrentTime))
        assertEquals("DeviceStatusActionHandler", HandlerNames.forCommand(AssistantCommand.CurrentDate))
        assertEquals("TorchActionHandler", HandlerNames.forCommand(AssistantCommand.SetTorch(true)))
        assertEquals("AlarmActionHandler", HandlerNames.forCommand(AssistantCommand.SetAlarm(7, 0)))
        assertEquals("ConnectivityActionHandler", HandlerNames.forCommand(AssistantCommand.SetWifiEnabled(false)))
        assertEquals("DeviceSettingsActionHandler", HandlerNames.forCommand(AssistantCommand.SetBrightness(50)))
        assertEquals(
            "UnitConverterActionHandler",
            HandlerNames.forCommand(AssistantCommand.ConvertUnit(5.0, UnitType.METER, UnitType.FOOT))
        )
        assertEquals(
            "save note handler",
            "NoteActionHandler",
            HandlerNames.forCommand(AssistantCommand.SaveNote("note"))
        )
        assertEquals(
            "read notes handler",
            "NoteActionHandler",
            HandlerNames.forCommand(AssistantCommand.ReadNotes)
        )
        assertEquals(
            "call contact handler",
            "CallActionHandler",
            HandlerNames.forCommand(AssistantCommand.CallContact("Alex"))
        )
        assertEquals(
            "send message handler",
            "SmsActionHandler",
            HandlerNames.forCommand(AssistantCommand.SendMessage("Alex", "Hello"))
        )
        assertEquals("UnknownActionHandler", HandlerNames.forCommand(AssistantCommand.Unknown("blah")))
    }

    @Test
    fun `the settings actions carry the platform values exactly`() {
        // These strings are what makes the screen open; a typo is silent at
        // runtime, so they are pinned here.
        assertEquals("android.settings.SETTINGS", SettingsActions.SETTINGS)
        assertEquals("android.settings.WIFI_SETTINGS", SettingsActions.WIFI)
        assertEquals("android.settings.BLUETOOTH_SETTINGS", SettingsActions.BLUETOOTH)
        assertEquals("android.settings.POWER_USAGE_SUMMARY", SettingsActions.BATTERY)
        assertEquals(
            "android.settings.NOTIFICATION_POLICY_ACCESS_SETTINGS",
            SettingsActions.NOTIFICATION_POLICY_ACCESS
        )
        assertEquals(
            "android.settings.MANAGE_WRITE_SETTINGS",
            SettingsActions.MANAGE_WRITE_SETTINGS
        )
        assertEquals("android.settings.LOCATION_SOURCE_SETTINGS", SettingsActions.LOCATION)
        assertEquals(
            "app details settings action",
            "android.settings.APPLICATION_DETAILS_SETTINGS",
            SettingsActions.APPLICATION_DETAILS_SETTINGS
        )
    }

    @Test
    fun `the shared message table is used rather than duplicated literals`() {
        // A regression guard: the spec fixes this sentence, so it is asserted once
        // here and referenced by the handler tests.
        assertEquals("I didn't understand that command.", ActionMessages.NOT_UNDERSTOOD)
        assertEquals("No map app is installed", ActionMessages.NO_MAP_APP)
        assertEquals(
            "ARIA needs Do Not Disturb access to change sound modes.",
            ActionMessages.DO_NOT_DISTURB_REQUIRED
        )
        assertEquals(
            "Could not find an app named \"Spotify\".",
            ActionMessages.appNotFound("Spotify")
        )
        assertEquals(
            "Opening navigation to Milan in your map app.",
            ActionMessages.navigation("Milan")
        )
        assertEquals("This device has no flash unit.", ActionMessages.NO_FLASH_UNIT)
        assertEquals(
            "Setting an alarm for 7:00 in your clock app.",
            ActionMessages.alarmHandoff(7, 0)
        )
        assertEquals(
            "Opening Bluetooth settings — flip it there.",
            ActionMessages.connectivityHandoff("Bluetooth settings", "it")
        )
        assertEquals(
            "ARIA needs Write Settings access to change screen settings.",
            ActionMessages.WRITE_SETTINGS_REQUIRED
        )
        assertEquals("note success wording", "Saved your note.", ActionMessages.NOTE_SAVED)
        assertEquals("note failure wording", "Could not save your note.", ActionMessages.NOTE_SAVE_FAILED)
        assertEquals("empty notes wording", "You have no notes yet.", ActionMessages.NO_NOTES_YET)
        assertEquals(
            "ambiguous contact wording",
            "Several contacts match \"Alex\". Please say the full name.",
            ActionMessages.ambiguousContact("Alex")
        )
        assertEquals(
            "not-found contact wording",
            "I couldn't find a contact named \"Alex\".",
            ActionMessages.contactNotFound("Alex")
        )
        assertEquals("call success wording", "Calling Alex.", ActionMessages.callingContact("Alex"))
        assertEquals("SMS success wording", "Sent your message to Alex.", ActionMessages.messageSent("Alex"))
        assertEquals(
            "READ_CONTACTS missing wording",
            "ARIA needs Contacts access to look up a contact.",
            ActionMessages.READ_CONTACTS_REQUIRED
        )
        assertEquals(
            "CALL_PHONE missing wording",
            "ARIA needs Phone permission to place this call.",
            ActionMessages.CALL_PHONE_REQUIRED
        )
        assertEquals(
            "SEND_SMS missing wording",
            "ARIA needs SMS permission to send this message.",
            ActionMessages.SEND_SMS_REQUIRED
        )
    }

    @Test
    fun `an unexpected handler result is a NotSupported rather than a silent success`() = runTest {
        // Each handler is fed a command it does not own. The defensive branch must
        // never claim success, because that would be an invented answer.
        val volume = VolumeActionHandler(FakeVolumeController()).handle(AssistantCommand.OpenMaps)
        val sound = SoundModeActionHandler(FakeRingerController(), FakePolicyAccessChecker())
            .handle(AssistantCommand.VolumeUp)
        val unknown = UnknownActionHandler().handle(AssistantCommand.OpenMaps)
        val settings = SettingsActionHandler(FakeLauncher())
            .handle(AssistantCommand.VolumeUp) as ExecutionResult

        listOf(volume, sound, unknown, settings).forEach {
            assertTrue("$it should not claim success", it is ExecutionResult.NotSupported)
            assertEquals(ActionMessages.UNEXPECTED, it.message)
        }
    }

    /** One instance of every command, so the tables can be checked exhaustively. */
    private fun allCommands(): List<AssistantCommand> = listOf(
        AssistantCommand.VolumeUp,
        AssistantCommand.VolumeDown,
        AssistantCommand.SetVolume(50),
        AssistantCommand.MuteMedia,
        AssistantCommand.UnmuteMedia,
        AssistantCommand.SilentMode,
        AssistantCommand.VibrateMode,
        AssistantCommand.NormalRingMode,
        AssistantCommand.PlayMusic("jazz"),
        AssistantCommand.PauseMusic,
        AssistantCommand.ResumeMusic,
        AssistantCommand.NextTrack,
        AssistantCommand.PreviousTrack,
        AssistantCommand.OpenMaps,
        AssistantCommand.SearchLocation("cafe"),
        AssistantCommand.NavigateTo("Milan"),
        AssistantCommand.OpenApp("Maps"),
        AssistantCommand.OpenSettings,
        AssistantCommand.OpenWifiSettings,
        AssistantCommand.OpenBluetoothSettings,
        AssistantCommand.OpenBatterySettings,
        AssistantCommand.BatteryLevel,
        AssistantCommand.NetworkStatus,
        AssistantCommand.CurrentTime,
        AssistantCommand.CurrentDate,
        AssistantCommand.SetTorch(true),
        AssistantCommand.SetAlarm(7, 0),
        AssistantCommand.SetTimer(600),
        AssistantCommand.SetWifiEnabled(true),
        AssistantCommand.SetBluetoothEnabled(false),
        AssistantCommand.SetLocationEnabled(true),
        AssistantCommand.SetBrightness(50),
        AssistantCommand.AdjustBrightness(com.example.aria.command.BrightnessDirection.UP),
        AssistantCommand.SetAutoRotateEnabled(true),
        AssistantCommand.SetScreenTimeout(300_000),
        AssistantCommand.ConvertUnit(5.0, UnitType.METER, UnitType.FOOT),
        AssistantCommand.SaveNote("note"),
        AssistantCommand.ReadNotes,
        AssistantCommand.CallContact("Alex"),
        AssistantCommand.SendMessage("Alex", "Hello"),
        AssistantCommand.Unknown("blah"),
        AssistantCommand.Rejected(RejectionReason.COMPOUND_SENTENCE),
        AssistantCommand.Rejected(RejectionReason.VOLUME_OUT_OF_RANGE)
    )
}
