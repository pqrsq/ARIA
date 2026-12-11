package com.example.aria.actions

import com.example.aria.command.AssistantCommand
import com.example.aria.command.BrightnessDirection
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Contract tests for the V1.2 Package 2 handlers, all driven through pure ports. */
class Package2ActionHandlersTest {

    @Test
    fun `torch read back is reported and a callback timeout uses request wording`() = runTest {
        val verified = FakeTorchController()
        val result = TorchActionHandler(verified).handle(AssistantCommand.SetTorch(true))

        assertEquals(listOf(true), verified.requests)
        assertEquals(ExecutionResult.Success("Flashlight is on."), result)

        val unverified = FakeTorchController(callbackAvailable = false)
        val requestResult = TorchActionHandler(unverified).handle(AssistantCommand.SetTorch(false))

        assertEquals(listOf(false), unverified.requests)
        // PHASE A-05: the sentence is unchanged, but the outcome is marked
        // REQUESTED — Android accepted the call and no callback ever confirmed it.
        assertEquals(
            ExecutionResult.Success(
                ActionMessages.flashlightRequest(false),
                Assurance.REQUESTED
            ),
            requestResult
        )
    }

    @Test
    fun `torch without flash hardware is NotSupported and a mismatched read back fails`() = runTest {
        val absent = FakeTorchController(flashAvailable = false)
        val unsupported = TorchActionHandler(absent).handle(AssistantCommand.SetTorch(true))

        assertEquals(ExecutionResult.NotSupported(ActionMessages.NO_FLASH_UNIT), unsupported)
        assertEquals(listOf(true), absent.requests)

        val stuck = FakeTorchController(enabled = false, honoursRequests = false)
        val refused = TorchActionHandler(stuck).handle(AssistantCommand.SetTorch(true))

        assertEquals(ExecutionResult.Failure(ActionMessages.flashlightFailure(true)), refused)
    }

    @Test
    fun `alarm and timer hand off exact payloads to the clock app`() = runTest {
        val launcher = FakeLauncher()
        val handler = AlarmActionHandler(launcher)

        val alarm = handler.handle(AssistantCommand.SetAlarm(7, 0))
        val timer = handler.handle(AssistantCommand.SetTimer(600))

        assertEquals(
            listOf(LaunchSpec.SetAlarm(7, 0), LaunchSpec.SetTimer(600)),
            launcher.launched
        )
        // PHASE A-05: an accepted intent is a hand-off, not a set alarm.
        assertEquals(
            ExecutionResult.Success(
                "Setting an alarm for 7:00 in your clock app.",
                Assurance.HANDED_OFF
            ),
            alarm
        )
        assertEquals(
            ExecutionResult.Success(
                "Setting a timer for 10 minutes in your clock app.",
                Assurance.HANDED_OFF
            ),
            timer
        )
    }

    @Test
    fun `alarm handoff failure never claims that the clock accepted it`() = runTest {
        val launcher = FakeLauncher(accepts = false)

        val result = AlarmActionHandler(launcher).handle(AssistantCommand.SetAlarm(6, 30))

        assertEquals(ExecutionResult.NotSupported(ActionMessages.NO_CLOCK_APP), result)
    }

    @Test
    fun `connectivity changes only open settings and never claim a radio toggle`() = runTest {
        val launcher = FakeLauncher()
        val handler = ConnectivityActionHandler(launcher)

        val wifi = handler.handle(AssistantCommand.SetWifiEnabled(true))
        val bluetooth = handler.handle(AssistantCommand.SetBluetoothEnabled(false))
        val location = handler.handle(AssistantCommand.SetLocationEnabled(true))

        assertEquals(
            listOf(
                LaunchSpec.InternetConnectivityPanel,
                LaunchSpec.SettingsScreen(SettingsActions.BLUETOOTH),
                LaunchSpec.SettingsScreen(SettingsActions.LOCATION)
            ),
            launcher.launched
        )
        // PHASE A-05: opening a panel is a hand-off; ARIA never toggles a radio.
        assertEquals(
            ExecutionResult.Success(
                ActionMessages.connectivityHandoff("internet connectivity settings", "Wi-Fi"),
                Assurance.HANDED_OFF
            ),
            wifi
        )
        assertEquals(
            ExecutionResult.Success(
                ActionMessages.connectivityHandoff("Bluetooth settings", "it"),
                Assurance.HANDED_OFF
            ),
            bluetooth
        )
        assertEquals(
            ExecutionResult.Success(
                ActionMessages.connectivityHandoff("location settings", "it"),
                Assurance.HANDED_OFF
            ),
            location
        )
        listOf(wifi, bluetooth, location).forEach { result ->
            assertTrue("Must describe a hand-off, not a completed toggle: ${result.message}",
                !result.message.contains("is on") && !result.message.contains("is off"))
        }
    }

    @Test
    fun `missing write settings grant requests the access screen before any system read or write`() {
        val settings = FakeSystemSettingsController()
        val checker = FakeWriteSettingsChecker(granted = false)

        val result = DeviceSettingsActionHandler(settings, checker)
            .handle(AssistantCommand.SetBrightness(40))

        assertEquals(
            ExecutionResult.RequiresPermission(
                ActionMessages.WRITE_SETTINGS_REQUIRED,
                SettingsActions.MANAGE_WRITE_SETTINGS
            ),
            result
        )
        assertEquals(1, checker.checkCount)
        assertTrue("No Settings.System access before the user grant", settings.calls.isEmpty())
    }

    @Test
    fun `granted brightness write is verified and reports the read back percentage`() {
        val settings = FakeSystemSettingsController(brightnessLevel = 128)
        val handler = DeviceSettingsActionHandler(settings, FakeWriteSettingsChecker(granted = true))

        val result = handler.handle(AssistantCommand.SetBrightness(40))

        assertEquals(102, settings.brightnessLevel)
        assertEquals(ExecutionResult.Success("Brightness setting is 40%."), result)
        // Absolute set needs no pre-read; AdjustBrightness reads first. PHASE A-06
        // adds exactly one trailing read — the brightness MODE, which decides whether
        // the adaptive disclosure is appended. It reads a different setting and never
        // writes, so the write-then-read-back contract above is unchanged.
        assertEquals(
            listOf("writeBrightness(102)", "readBrightness", "readBrightnessMode"),
            settings.calls
        )
    }

    @Test
    fun `brightness direction uses a bounded step and read back`() {
        val settings = FakeSystemSettingsController(brightnessLevel = 128)

        val result = DeviceSettingsActionHandler(settings, FakeWriteSettingsChecker())
            .handle(AssistantCommand.AdjustBrightness(BrightnessDirection.UP))

        assertEquals(154, settings.brightnessLevel)
        assertEquals(ExecutionResult.Success("Brightness setting is 60%."), result)
    }

    @Test
    fun `auto rotate and screen timeout are written and verified`() {
        val settings = FakeSystemSettingsController(autoRotateEnabled = true, timeoutMillis = 60_000)
        val handler = DeviceSettingsActionHandler(settings, FakeWriteSettingsChecker())

        val rotate = handler.handle(AssistantCommand.SetAutoRotateEnabled(false))
        val timeout = handler.handle(AssistantCommand.SetScreenTimeout(300_000))

        assertEquals(false, settings.autoRotateEnabled)
        assertEquals(300_000, settings.timeoutMillis)
        assertEquals(ExecutionResult.Success("Auto-rotate is off."), rotate)
        assertEquals(ExecutionResult.Success("Screen timeout is 5 minutes."), timeout)
    }

    @Test
    fun `a refused system settings write reports the read back value as failure`() {
        val settings = FakeSystemSettingsController(brightnessLevel = 128, writeAccepted = false)

        val result = DeviceSettingsActionHandler(settings, FakeWriteSettingsChecker())
            .handle(AssistantCommand.SetBrightness(40))

        assertEquals(
            ExecutionResult.Failure(
                "${ActionMessages.WRITE_SETTINGS_WRITE_REFUSED} Brightness setting is 50%."
            ),
            result
        )
        assertEquals(128, settings.brightnessLevel)
        // Absolute set needs no pre-read; AdjustBrightness reads first.
        assertEquals("writeBrightness(102)", settings.calls.first())
        assertEquals("readBrightness", settings.calls.last())
    }

    @Test
    fun `an accepted but ignored settings write is not reported as success`() {
        val settings = FakeSystemSettingsController(brightnessLevel = 128, honoursWrites = false)

        val result = DeviceSettingsActionHandler(settings, FakeWriteSettingsChecker())
            .handle(AssistantCommand.SetBrightness(40))

        assertEquals(
            ExecutionResult.Failure(
                "${ActionMessages.WRITE_SETTINGS_NOT_VERIFIED} Brightness setting is 50%."
            ),
            result
        )
        assertEquals(128, settings.brightnessLevel)
    }
}
