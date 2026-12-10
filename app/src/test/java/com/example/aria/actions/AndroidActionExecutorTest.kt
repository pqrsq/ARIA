package com.example.aria.actions

import com.example.aria.command.AssistantCommand
import com.example.aria.command.UnitType
import com.example.aria.notes.FakeNoteStore
import com.example.aria.notes.NoteEntry
import com.example.aria.permissions.PolicyAccessChecker
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * PHASE 6 — the router, exhaustively, plus the outermost error boundary.
 *
 * WHY THE ROUTER NEEDS ITS OWN TESTS: it is the one place that knows every
 * command. A missing branch would be caught by the compiler, but a *wrong* branch
 * (volume command sent to the sound-mode handler) is perfectly legal Kotlin and
 * silently wrong — so every command is routed here and the effect observed
 * through the shared fakes.
 */
class AndroidActionExecutorTest {

    private val volume = FakeVolumeController()
    private val ringer = FakeRingerController()
    private val policy = FakePolicyAccessChecker(granted = true)
    private val launcher = FakeLauncher()
    private val keys = FakeMediaKeyController()
    private val apps = FakeInstalledAppsProvider(listOf(AppEntry("com.maps", "Maps")))
    private val battery = FakeBatteryProvider()
    private val network = FakeNetworkProvider()
    private val clock = FakeClockProvider()
    private val deviceStatusHandler = DeviceStatusActionHandler(battery, network, clock)
    private val torch = FakeTorchController()
    private val systemSettings = FakeSystemSettingsController()
    private val writeSettings = FakeWriteSettingsChecker(granted = true)
    private val conversionHandler = UnitConverterActionHandler()
    private val noteStore = FakeNoteStore()
    private val noteHandler = NoteActionHandler(noteStore, clockMillis = { 1_000L })
    private val contacts = FakeContactsProvider(listOf(ContactMatch("Alex", "5550100")))
    private val sms = FakeSmsController()
    private val runtimePermissions = FakeRuntimePermissionChecker()
    private val callHandler = CallActionHandler(contacts, launcher, runtimePermissions)
    private val smsHandler = SmsActionHandler(contacts, sms, runtimePermissions)

    private fun executor() = AndroidActionExecutor(
        volumeHandler = VolumeActionHandler(volume),
        soundModeHandler = SoundModeActionHandler(ringer, policy),
        mediaHandler = MediaActionHandler(launcher, keys),
        mapsHandler = MapsActionHandler(launcher),
        appHandler = AppActionHandler(apps, launcher),
        settingsHandler = SettingsActionHandler(launcher),
        deviceStatusHandler = deviceStatusHandler,
        torchHandler = TorchActionHandler(torch),
        alarmHandler = AlarmActionHandler(launcher),
        connectivityHandler = ConnectivityActionHandler(launcher),
        deviceSettingsHandler = DeviceSettingsActionHandler(systemSettings, writeSettings),
        conversionHandler = conversionHandler,
        noteHandler = noteHandler,
        callHandler = callHandler,
        smsHandler = smsHandler,
        unknownHandler = UnknownActionHandler()
    )

    @Test
    fun `volume commands reach the volume controller`() = runTest {
        executor().execute(AssistantCommand.VolumeUp)

        assertTrue(volume.calls.any { it.startsWith("adjust(") })
        assertTrue("No other area should react", ringer.requestedModes.isEmpty())
    }

    @Test
    fun `sound mode commands reach the ringer`() = runTest {
        executor().execute(AssistantCommand.VibrateMode)

        assertEquals(listOf(RingerMode.VIBRATE), ringer.requestedModes)
        assertTrue(volume.calls.isEmpty() || volume.calls.none { it.startsWith("adjust(") })
    }

    @Test
    fun `next transport reaches media keys then play`() = runTest {
        executor().execute(AssistantCommand.NextTrack)

        assertEquals(listOf(MediaKey.NEXT, MediaKey.PLAY), keys.presses)
    }

    @Test
    fun `previous transport reaches media keys then play`() = runTest {
        executor().execute(AssistantCommand.PreviousTrack)

        assertEquals(listOf(MediaKey.PREVIOUS, MediaKey.PLAY), keys.presses)
    }

    @Test
    fun `maps commands reach the launcher`() = runTest {
        executor().execute(AssistantCommand.OpenMaps)

        assertEquals(listOf(LaunchSpec.ViewUri("geo:0,0")), launcher.launched)
    }

    @Test
    fun `app commands reach the package launcher`() = runTest {
        executor().execute(AssistantCommand.OpenApp("Maps"))

        assertEquals(listOf(LaunchSpec.AppPackage("com.maps")), launcher.launched)
    }

    @Test
    fun `an ambiguous app command reaches the router as a question`() = runTest {
        // PHASE A-09: through the REAL router, not just the handler — an ambiguous
        // name must come back as a question and never as a launch.
        val ambiguous = FakeInstalledAppsProvider(
            listOf(AppEntry("com.android.chrome", "Chrome"), AppEntry("com.chrome.beta", "Chrome Beta"))
        )
        val executor = AndroidActionExecutor(
            volumeHandler = VolumeActionHandler(volume),
            soundModeHandler = SoundModeActionHandler(ringer, policy),
            mediaHandler = MediaActionHandler(launcher, keys),
            mapsHandler = MapsActionHandler(launcher),
            appHandler = AppActionHandler(ambiguous, launcher),
            settingsHandler = SettingsActionHandler(launcher),
            deviceStatusHandler = deviceStatusHandler,
            torchHandler = TorchActionHandler(torch),
            alarmHandler = AlarmActionHandler(launcher),
            connectivityHandler = ConnectivityActionHandler(launcher),
            deviceSettingsHandler = DeviceSettingsActionHandler(systemSettings, writeSettings),
            conversionHandler = conversionHandler,
            noteHandler = noteHandler,
            callHandler = callHandler,
            smsHandler = smsHandler,
            unknownHandler = UnknownActionHandler()
        )

        val result = executor.execute(AssistantCommand.OpenApp("chro"))

        assertTrue("$result", result is ExecutionResult.NeedsChoice)
        assertEquals(
            listOf("Chrome", "Chrome Beta"),
            (result as ExecutionResult.NeedsChoice).options.map { it.label }
        )
        assertTrue("nothing may be launched", launcher.launched.isEmpty())
    }

    @Test
    fun `a chosen app reaches the router's launch path`() = runTest {
        // PHASE A-09: executeAppChoice is the consented-by-selection half. It must
        // launch the package the user picked, by package, exactly as execute() does.
        val executor = executor()

        val result = executor.executeAppChoice(AppChoice("com.maps", "Maps"))

        assertEquals(
            ExecutionResult.Success("Opening Maps.", Assurance.HANDED_OFF),
            result
        )
        assertEquals(listOf(LaunchSpec.AppPackage("com.maps")), launcher.launched)
    }

    @Test
    fun `settings commands reach the settings launcher`() = runTest {
        executor().execute(AssistantCommand.OpenWifiSettings)

        assertEquals(
            listOf(LaunchSpec.SettingsScreen(SettingsActions.WIFI)),
            launcher.launched
        )
    }

    @Test
    fun `device status command reaches the status handler and read ports`() = runTest {
        battery.levelValue = 73
        battery.chargingValue = true

        val result = executor().execute(AssistantCommand.BatteryLevel)

        assertEquals(
            ExecutionResult.Success("Battery is at 73 percent and charging."),
            result
        )
        assertEquals(listOf("level", "isCharging"), battery.calls)
        assertTrue(network.calls.isEmpty())
        assertTrue(clock.calls.isEmpty())
    }

    @Test
    fun `unit conversion commands reach the pure conversion handler`() = runTest {
        val result = executor().execute(
            AssistantCommand.ConvertUnit(5.0, UnitType.METER, UnitType.FOOT)
        )

        assertEquals(ExecutionResult.Success("5 meters is 16.4 feet."), result)
        assertTrue(volume.calls.isEmpty())
        assertTrue(ringer.requestedModes.isEmpty())
        assertTrue(keys.presses.isEmpty())
        assertTrue(launcher.launched.isEmpty())
    }

    @Test
    fun `note commands reach only the note store`() = runTest {
        val save = executor().execute(AssistantCommand.SaveNote("Call Dad"))
        val read = executor().execute(AssistantCommand.ReadNotes)

        assertEquals("save note result", ExecutionResult.Success("Saved your note."), save)
        assertEquals(
            "read note result",
            ExecutionResult.Success("You have 1 note. The latest three: 1. Call Dad"),
            read
        )
        assertEquals(
            "saved note carries the injected id and timestamp",
            listOf(NoteEntry(1_000L, 1_000L, "Call Dad")),
            noteStore.appended
        )
        assertEquals("read uses the note port once", 1, noteStore.readCalls)
        assertTrue("no volume action", volume.calls.isEmpty())
        assertTrue("no ringer action", ringer.requestedModes.isEmpty())
        assertTrue("no media action", keys.presses.isEmpty())
        assertTrue("no launch action", launcher.launched.isEmpty())
        assertTrue("no torch action", torch.requests.isEmpty())
        assertTrue("no settings action", systemSettings.calls.isEmpty())
        assertEquals("no app lookup", 0, apps.queryCount)
        assertTrue("no battery read", battery.calls.isEmpty())
        assertTrue("no network read", network.calls.isEmpty())
        assertTrue("no clock port read", clock.calls.isEmpty())
    }

    @Test
    fun `call and SMS commands gate on execute and dispatch only on executeConfirmed`() = runTest {
        val dispatcher = executor()

        // V1.4: execute() resolves and gates — nothing leaves the device.
        val call = dispatcher.execute(AssistantCommand.CallContact("Alex"))
        val message = dispatcher.execute(AssistantCommand.SendMessage("Alex", "Hello there"))

        assertTrue("call gates", call is ExecutionResult.NeedsConfirmation)
        assertTrue("message gates", message is ExecutionResult.NeedsConfirmation)
        assertEquals("no dial before consent", emptyList<LaunchSpec>(), launcher.launched)
        assertEquals("no send before consent", emptyList<FakeSmsController.SentMessage>(), sms.sent)

        // V1.4: executeConfirmed() is the consented half — same ports, once.
        val confirmedCall = dispatcher.executeConfirmed(AssistantCommand.CallContact("Alex"))
        val confirmedMessage = dispatcher.executeConfirmed(AssistantCommand.SendMessage("Alex", "Hello there"))

        // PHASE A-05: consented dispatch is a hand-off, never a verified connection
        // or a confirmed delivery.
        assertEquals(
            "call result",
            ExecutionResult.Success("Calling Alex.", Assurance.HANDED_OFF),
            confirmedCall
        )
        assertEquals(
            "message result",
            ExecutionResult.Success("Sent your message to Alex.", Assurance.HANDED_OFF),
            confirmedMessage
        )
        assertEquals("call uses the dial launcher", listOf(LaunchSpec.Call("5550100")), launcher.launched)
        assertEquals(
            "message is dispatched through SMS",
            listOf(FakeSmsController.SentMessage("5550100", "Hello there")),
            sms.sent
        )
        assertEquals(
            "each command checks its permissions for the gate AND the dispatch",
            listOf(
                "READ_CONTACTS", "CALL_PHONE",
                "READ_CONTACTS", "SEND_SMS",
                "READ_CONTACTS", "CALL_PHONE",
                "READ_CONTACTS", "SEND_SMS"
            ),
            runtimePermissions.checks
        )
        assertTrue("no volume action", volume.calls.isEmpty())
        assertTrue("no ringer action", ringer.requestedModes.isEmpty())
        assertTrue("no media action", keys.presses.isEmpty())
        assertTrue("no torch action", torch.requests.isEmpty())
        assertTrue("no settings action", systemSettings.calls.isEmpty())
        assertEquals("no app lookup", 0, apps.queryCount)
        assertTrue("no battery read", battery.calls.isEmpty())
        assertTrue("no network read", network.calls.isEmpty())
        assertTrue("no device clock read", clock.calls.isEmpty())
    }

    @Test
    fun `torch commands reach only the torch controller`() = runTest {
        executor().execute(AssistantCommand.SetTorch(true))

        assertEquals(listOf(true), torch.requests)
        assertTrue(launcher.launched.isEmpty())
    }

    @Test
    fun `alarm and connectivity commands reach their explicit handoff ports`() = runTest {
        executor().execute(AssistantCommand.SetAlarm(7, 0))
        executor().execute(AssistantCommand.SetWifiEnabled(false))

        assertEquals(
            listOf(LaunchSpec.SetAlarm(7, 0), LaunchSpec.InternetConnectivityPanel),
            launcher.launched
        )
        assertTrue("No direct settings writes for a radio hand-off", systemSettings.calls.isEmpty())
    }

    @Test
    fun `system setting commands reach the gated Settings System handler`() = runTest {
        executor().execute(AssistantCommand.SetAutoRotateEnabled(false))

        assertEquals(false, systemSettings.autoRotateEnabled)
        assertEquals(1, writeSettings.checkCount)
        assertTrue(launcher.launched.isEmpty())
    }

    @Test
    fun `an unknown command is NotUnderstood and touches nothing`() = runTest {
        val result = executor().execute(AssistantCommand.Unknown("make me a sandwich"))

        assertEquals(ExecutionResult.NotUnderstood(ActionMessages.NOT_UNDERSTOOD), result)
        assertTrue(volume.calls.isEmpty())
        assertTrue(ringer.requestedModes.isEmpty())
        assertTrue(keys.presses.isEmpty())
        assertTrue(launcher.launched.isEmpty())
    }

    @Test
    fun `a rejected command is classified and touches no device-action ports`() = runTest {
        val dispatcher = executor()
        val rejected = listOf(
            AssistantCommand.Rejected(com.example.aria.command.RejectionReason.COMPOUND_SENTENCE) to
                ActionMessages.ONE_COMMAND_AT_A_TIME,
            AssistantCommand.Rejected(com.example.aria.command.RejectionReason.VOLUME_OUT_OF_RANGE) to
                ActionMessages.VOLUME_OUT_OF_RANGE
        )

        rejected.forEach { (command, message) ->
            assertEquals(ExecutionResult.Rejected(message), dispatcher.execute(command))
        }

        assertTrue("No volume port call", volume.calls.isEmpty())
        assertTrue("No ringer request", ringer.requestedModes.isEmpty())
        assertTrue("No media-key dispatch", keys.presses.isEmpty())
        assertTrue("No launcher request", launcher.launched.isEmpty())
        assertEquals("No installed-app lookup", 0, apps.queryCount)
    }

    @Test
    fun `the routing table covers every command without throwing`() = runTest {
        // The whole sealed hierarchy, one at a time. Any command that fell through
        // to a default would surface here as an Unexpected NotSupported.
        val dispatcher = executor()

        everyCommand().forEach { command ->
            val result = dispatcher.execute(command)
            assertFalse(
                "$command was not routed to a real handler: ${result.message}",
                result.message == ActionMessages.UNEXPECTED
            )
            // PHASE 6.5: a Rejected command must reach its own outcome, never a
            // generic failure and never a success.
            if (command is AssistantCommand.Rejected) {
                assertTrue("$command -> $result", result is ExecutionResult.Rejected)
            }
        }
    }

    @Test
    fun `an exception from a handler becomes a failure, not a crash`() = runTest {
        // A vendor PackageManager throwing mid-execution is the realistic case.
        val exploding = AndroidActionExecutor(
            volumeHandler = VolumeActionHandler(object : AudioVolumeController {
                override fun isVolumeFixed(): Boolean = throw IllegalStateException("boom")
                override fun maxIndex(stream: Int): Int = 15
                override fun currentIndex(stream: Int): Int = 0
                override fun adjust(stream: Int, direction: VolumeDirection) = Unit
                override fun set(stream: Int, index: Int) = Unit
            }),
            soundModeHandler = SoundModeActionHandler(ringer, policy),
            mediaHandler = MediaActionHandler(launcher, keys),
            mapsHandler = MapsActionHandler(launcher),
            appHandler = AppActionHandler(apps, launcher),
            settingsHandler = SettingsActionHandler(launcher),
            deviceStatusHandler = deviceStatusHandler,
            torchHandler = TorchActionHandler(torch),
            alarmHandler = AlarmActionHandler(launcher),
            connectivityHandler = ConnectivityActionHandler(launcher),
            deviceSettingsHandler = DeviceSettingsActionHandler(systemSettings, writeSettings),
            conversionHandler = UnitConverterActionHandler(),
            noteHandler = NoteActionHandler(FakeNoteStore(), clockMillis = { 1_000L }),
            callHandler = CallActionHandler(
                FakeContactsProvider(),
                launcher,
                FakeRuntimePermissionChecker()
            ),
            smsHandler = SmsActionHandler(
                FakeContactsProvider(),
                FakeSmsController(),
                FakeRuntimePermissionChecker()
            ),
            unknownHandler = UnknownActionHandler()
        )

        val result = exploding.execute(AssistantCommand.VolumeUp)

        assertEquals(ExecutionResult.Failure(ActionMessages.UNEXPECTED), result)
    }

    @Test
    fun `a permission result keeps its settings action through the router`() = runTest {
        policy.granted = false

        val result = executor().execute(AssistantCommand.SilentMode)

        assertEquals(
            SettingsActions.NOTIFICATION_POLICY_ACCESS,
            (result as ExecutionResult.RequiresPermission).settingsIntentAction
        )
    }

    @Test
    fun `the real factory is not needed by tests, which is the point of the ports`() {
        // Documents the design: production wiring is a Context-bound function, and
        // every branch above was exercised with fakes instead.
        val policyPort: PolicyAccessChecker = FakePolicyAccessChecker()
        assertTrue(policyPort.canChangeSoundModes())
    }

    private fun everyCommand(): List<AssistantCommand> = listOf(
        AssistantCommand.VolumeUp,
        AssistantCommand.VolumeDown,
        AssistantCommand.SetVolume(40),
        AssistantCommand.SetVolume(40, com.example.aria.command.AudioStream.RING),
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
        AssistantCommand.Rejected(com.example.aria.command.RejectionReason.COMPOUND_SENTENCE)
    )
}
