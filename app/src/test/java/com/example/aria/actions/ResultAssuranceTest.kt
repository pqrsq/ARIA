package com.example.aria.actions

import com.example.aria.command.AssistantCommand
import com.example.aria.command.BrightnessDirection
import com.example.aria.command.UnitType
import com.example.aria.notes.FakeNoteStore
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * PHASE A-05 — which handlers are allowed to say "done", and which ones can only
 * say "requested" or "sent".
 *
 * WHY THIS FILE EXISTS, IN ONE SENTENCE: [ExecutionResult.Success] used to mean
 * three different things (verified, accepted-but-unobserved, handed to another
 * app) and every one of them reached the UI as COMPLETED. These tests pin the
 * [Assurance] each family carries, so a future handler cannot quietly join the
 * verified group without evidence.
 *
 * WHAT IS DELIBERATELY NOT TESTED HERE: whether the wording reads well. This
 * class asserts the contract; every sentence stays pinned by the handler tests
 * that already existed (a wording change is out of scope for A-05).
 */
class ResultAssuranceTest {

    // ── 1 & 2 — torch: the only REQUESTED family today ───────────────────────

    @Test
    fun `a torch request whose callback never arrived is REQUESTED, not verified`() = runTest {
        val timer = FakeTorchController(callbackAvailable = false)

        val result = TorchActionHandler(timer).handle(AssistantCommand.SetTorch(true))

        assertTrue("the handler still did its part: $result", result is ExecutionResult.Success)
        val success = result as ExecutionResult.Success
        assertEquals(Assurance.REQUESTED, success.assurance)
        // The sentence must not have changed: A-05 is a status change, not a
        // wording change.
        assertEquals(ActionMessages.flashlightRequest(true), success.message)
        assertFalse("unobserved is not verified", success.isVerified)
        assertTrue("unobserved is still a Success for callers", success.isSuccess)
        assertEquals(listOf(true), timer.requests)
    }

    @Test
    fun `a torch read-back stays VERIFIED and keeps the verified wording`() = runTest {
        val verified = FakeTorchController()

        val result = TorchActionHandler(verified).handle(AssistantCommand.SetTorch(true))

        assertEquals(
            ExecutionResult.Success("Flashlight is on.", Assurance.VERIFIED),
            result
        )
        val success = result as ExecutionResult.Success
        assertEquals(Assurance.VERIFIED, success.assurance)
        assertTrue(success.isVerified)
    }

    @Test
    fun `the default assurance is VERIFIED for any plain Success`() {
        // The compatibility promise: constructing Success with one argument is
        // still a VERIFIED success. Without this, every old call site would have
        // silently changed meaning.
        assertEquals(Assurance.VERIFIED, ExecutionResult.Success("anything").assurance)
        assertEquals(Assurance.VERIFIED, ExecutionResult.Success("done").assurance)
    }

    // ── 3 — app launch versus a real read-back ────────────────────────────────

    @Test
    fun `an accepted app launch is HANDED_OFF while a volume read-back is VERIFIED`() = runTest {
        val apps = FakeInstalledAppsProvider(listOf(AppEntry("com.spotify.music", "Spotify")))
        val launch = AppActionHandler(apps, FakeLauncher()).handle(AssistantCommand.OpenApp("Spotify"))

        val volume = VolumeActionHandler(FakeVolumeController(), sleeper = {})
            .handle(AssistantCommand.VolumeUp)

        assertEquals(Assurance.HANDED_OFF, (launch as ExecutionResult.Success).assurance)
        assertEquals("Opening Spotify.", launch.message)
        // The same sentence would be a lie with a green COMPLETED next to it.
        assertEquals(Assurance.VERIFIED, (volume as ExecutionResult.Success).assurance)
    }

    @Test
    fun `a refused launch is still a failure, not a hedged success`() = runTest {
        val apps = FakeInstalledAppsProvider(listOf(AppEntry("com.spotify.music", "Spotify")))

        val result = AppActionHandler(apps, FakeLauncher(accepts = false))
            .handle(AssistantCommand.OpenApp("Spotify"))

        assertTrue("$result", result is ExecutionResult.Failure)
        assertFalse(result.isSuccess)
        assertFalse(result.isVerified)
    }

    // ── 4 — media keys, maps, alarm, connectivity ─────────────────────────────

    @Test
    fun `every media key dispatch is HANDED_OFF`() = runTest {
        val keys = FakeMediaKeyController()
        val handler = MediaActionHandler(FakeLauncher(), keys)

        listOf(
            AssistantCommand.PauseMusic,
            AssistantCommand.ResumeMusic,
            AssistantCommand.NextTrack,
            AssistantCommand.PreviousTrack,
            AssistantCommand.PlayMusic("")
        ).forEach { command ->
            val result = handler.handle(command)
            assertEquals(
                "$command must be a hand-off",
                Assurance.HANDED_OFF,
                (result as ExecutionResult.Success).assurance
            )
        }
        assertEquals(
            listOf(
                MediaKey.PAUSE,
                MediaKey.PLAY,
                MediaKey.NEXT, MediaKey.PLAY,
                MediaKey.PREVIOUS, MediaKey.PLAY,
                MediaKey.PLAY
            ),
            keys.presses
        )
    }

    @Test
    fun `a media search launch and its app fallback are both HANDED_OFF`() = runTest {
        val search = MediaActionHandler(FakeLauncher(), FakeMediaKeyController())
            .handle(AssistantCommand.PlayMusic("jazz"))
        val fallback = MediaActionHandler(
            FakeLauncher(
                launchOutcomes = mutableListOf(LaunchOutcome.ACTIVITY_NOT_FOUND, LaunchOutcome.ACCEPTED)
            ),
            FakeMediaKeyController()
        ).handle(AssistantCommand.PlayMusic("jazz"))

        assertEquals(Assurance.HANDED_OFF, (search as ExecutionResult.Success).assurance)
        assertEquals(Assurance.HANDED_OFF, (fallback as ExecutionResult.Success).assurance)
    }

    @Test
    fun `maps alarm timer and connectivity hand-offs are HANDED_OFF`() = runTest {
        val launcher = FakeLauncher()
        val maps = MapsActionHandler(launcher)
        val alarm = AlarmActionHandler(launcher)
        val connectivity = ConnectivityActionHandler(launcher)
        val results = listOf(
            maps.handle(AssistantCommand.OpenMaps),
            maps.handle(AssistantCommand.SearchLocation("cafe")),
            maps.handle(AssistantCommand.NavigateTo("Milan")),
            alarm.handle(AssistantCommand.SetAlarm(7, 0)),
            alarm.handle(AssistantCommand.SetTimer(600)),
            connectivity.handle(AssistantCommand.SetWifiEnabled(true)),
            connectivity.handle(AssistantCommand.SetBluetoothEnabled(false)),
            connectivity.handle(AssistantCommand.SetLocationEnabled(true))
        )

        results.forEach { result ->
            val success = result as ExecutionResult.Success
            assertEquals(
                "hand-off expected from ${success.message}",
                Assurance.HANDED_OFF,
                success.assurance
            )
            assertFalse("a hand-off is not verified", success.isVerified)
        }
    }

    @Test
    fun `every settings screen launch is HANDED_OFF`() = runTest {
        val handler = SettingsActionHandler(FakeLauncher())

        listOf(
            AssistantCommand.OpenSettings,
            AssistantCommand.OpenWifiSettings,
            AssistantCommand.OpenBluetoothSettings,
            AssistantCommand.OpenBatterySettings
        ).forEach { command ->
            assertEquals(
                "$command must be a hand-off",
                Assurance.HANDED_OFF,
                (handler.handle(command) as ExecutionResult.Success).assurance
            )
        }
    }

    // ── 5 — consented call/SMS dispatch (gate behaviour untouched) ────────────

    @Test
    fun `a consented call dispatch is HANDED_OFF and still gates first`() = runTest {
        val contacts = FakeContactsProvider(listOf(ContactMatch("Alex", "5550100")))
        val launcher = FakeLauncher()
        val handler = CallActionHandler(contacts, launcher, FakeRuntimePermissionChecker())

        // The gate itself is unchanged: nothing dispatched, nothing claimed.
        val gate = handler.handle(AssistantCommand.CallContact("Alex"))
        assertTrue(gate is ExecutionResult.NeedsConfirmation)
        assertTrue("no dial before consent", launcher.launched.isEmpty())

        val dispatched = handler.dispatch(AssistantCommand.CallContact("Alex"))

        assertEquals(Assurance.HANDED_OFF, (dispatched as ExecutionResult.Success).assurance)
        assertEquals("Calling Alex.", dispatched.message)
        assertEquals(listOf(LaunchSpec.Call("5550100")), launcher.launched)
    }

    @Test
    fun `a consented SMS dispatch is HANDED_OFF and never claims delivery`() = runTest {
        val contacts = FakeContactsProvider(listOf(ContactMatch("Alex", "5550100")))
        val sms = FakeSmsController()
        val handler = SmsActionHandler(contacts, sms, FakeRuntimePermissionChecker())

        val gate = handler.handle(AssistantCommand.SendMessage("Alex", "hi"))
        assertTrue(gate is ExecutionResult.NeedsConfirmation)
        assertTrue("no send before consent", sms.sent.isEmpty())

        val dispatched = handler.dispatch(AssistantCommand.SendMessage("Alex", "hi"))

        assertEquals(Assurance.HANDED_OFF, (dispatched as ExecutionResult.Success).assurance)
        assertEquals("Sent your message to Alex.", dispatched.message)
        assertEquals(listOf(FakeSmsController.SentMessage("5550100", "hi")), sms.sent)
    }

    // ── The VERIFIED families that must NOT be re-labelled ────────────────────

    @Test
    fun `settings that report a value they read stay VERIFIED`() = runTest {
        // DeviceSettingsActionHandler's at-bound brightness branch returns Success
        // WITHOUT writing — it reports the value it just read, so it is a verified
        // observation, not an assumed one. Pinned because it is the one Success in
        // that handler that skips a write.
        val settings = FakeSystemSettingsController(brightnessLevel = 255)
        val result = DeviceSettingsActionHandler(settings, FakeWriteSettingsChecker())
            .handle(AssistantCommand.AdjustBrightness(BrightnessDirection.UP))

        assertEquals(
            ExecutionResult.Success("Brightness setting is 100%.", Assurance.VERIFIED),
            result
        )
        assertFalse(
            "no write may be attempted at the bound",
            settings.calls.any { it.startsWith("writeBrightness") }
        )
    }

    @Test
    fun `read-back and local-computation handlers stay VERIFIED`() = runTest {
        val verified: List<ExecutionResult> = listOf(
            VolumeActionHandler(FakeVolumeController(), sleeper = {})
                .handle(AssistantCommand.VolumeDown),
            SoundModeActionHandler(FakeRingerController(), FakePolicyAccessChecker())
                .handle(AssistantCommand.SilentMode),
            DeviceSettingsActionHandler(
                FakeSystemSettingsController(),
                FakeWriteSettingsChecker()
            ).handle(AssistantCommand.SetBrightness(40)),
            UnitConverterActionHandler().handle(
                AssistantCommand.ConvertUnit(5.0, UnitType.METER, UnitType.FOOT)
            ),
            NoteActionHandler(FakeNoteStore(), clockMillis = { 1_000L })
                .handle(AssistantCommand.SaveNote("buy milk")),
            DeviceStatusActionHandler(
                FakeBatteryProvider(),
                FakeNetworkProvider(),
                FakeClockProvider()
            ).handle(AssistantCommand.BatteryLevel)
        )

        verified.forEach { result ->
            val success = result as ExecutionResult.Success
            assertEquals(
                "read-back / local computation must stay VERIFIED: ${success.message}",
                Assurance.VERIFIED,
                success.assurance
            )
            assertTrue(success.isVerified)
        }
    }

    // ── 6 — isSuccess semantics, decided and pinned ───────────────────────────

    @Test
    fun `every assurance level is a Success for callers, only VERIFIED is verified`() {
        // THE DECISION: `isSuccess` answers "did the handler complete the part of
        // the work ARIA controls?" — so all three levels are true. `isVerified`
        // answers "did ARIA observe the resulting state?" — so only VERIFIED is.
        //
        // WHY NOT MAKE isSuccess FALSE FOR REQUESTED/HANDED_OFF: that would
        // silently reclassify an accepted launch as a failure at every existing
        // call site (the executor boundary, retry policies, older tests), which is
        // a behavioural change to execution, not a presentation change. A-05 is a
        // UI-truth phase; the UI asks for `assurance`, and the result type keeps
        // its old external meaning.
        val requested = ExecutionResult.Success("Requested the flashlight on.", Assurance.REQUESTED)
        val handedOff = ExecutionResult.Success("Opening Spotify.", Assurance.HANDED_OFF)

        assertTrue(requested.isSuccess)
        assertTrue(handedOff.isSuccess)
        assertFalse(requested.isVerified)
        assertFalse(handedOff.isVerified)

        // Everything that is not a Success remains neither.
        listOf(
            ExecutionResult.Failure("nope"),
            ExecutionResult.NotUnderstood("what?"),
            ExecutionResult.NotSupported("no map app"),
            ExecutionResult.Rejected("one command at a time"),
            ExecutionResult.RequiresPermission("need DND", null)
        ).forEach {
            assertFalse("$it must not be a success", it.isSuccess)
            assertFalse("$it must not be verified", it.isVerified)
        }
    }

    @Test
    fun `assurance is part of equality, so a one-argument assertion means VERIFIED`() {
        // Records compare by value including a new field; this pins the fact that
        // the default is part of that value, so a VERIFIED success is NOT equal to
        // an otherwise identical REQUESTED one. (A test asserting equality with a
        // one-argument constructor is asserting VERIFIED.)
        assertEquals(
            ExecutionResult.Success("same words"),
            ExecutionResult.Success("same words", Assurance.VERIFIED)
        )
        assertNotEquals(
            "a REQUESTED outcome must not compare equal to a verified one",
            ExecutionResult.Success("same words"),
            ExecutionResult.Success("same words", Assurance.REQUESTED)
        )
    }
}
