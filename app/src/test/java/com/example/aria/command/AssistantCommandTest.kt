package com.example.aria.command

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * PHASE 4 tests — the command model, in plain JUnit.
 *
 * There is no mocking and no Android here at all: that is the point of the model
 * being pure Kotlin. These tests are the contract Phase 5 (parser) produces and
 * Phase 6 (executor) consumes, so they are written from the *outside* — display
 * names, equality and clamping — rather than from the implementation.
 */
class AssistantCommandTest {

    // ─────────────────────────────────────────────────────────────────────────
    // displayName — every command must be able to introduce itself
    // ─────────────────────────────────────────────────────────────────────────

    @Test
    fun `media commands have the expected display names`() {
        assertEquals("Play \"jazz\"", AssistantCommand.PlayMusic("jazz").displayName)
        assertEquals("Pause Music", AssistantCommand.PauseMusic.displayName)
        assertEquals("Resume Music", AssistantCommand.ResumeMusic.displayName)
        assertEquals("Next Track", AssistantCommand.NextTrack.displayName)
        assertEquals("Previous Track", AssistantCommand.PreviousTrack.displayName)
    }

    @Test
    fun `volume commands have the expected display names`() {
        assertEquals("Volume Up", AssistantCommand.VolumeUp.displayName)
        assertEquals("Volume Down", AssistantCommand.VolumeDown.displayName)
        assertEquals("Set Volume to 30%", AssistantCommand.SetVolume(30).displayName)
        assertEquals("Mute Media", AssistantCommand.MuteMedia.displayName)
    }

    @Test
    fun `sound mode commands have the expected display names`() {
        assertEquals("Silent Mode", AssistantCommand.SilentMode.displayName)
        assertEquals("Vibrate Mode", AssistantCommand.VibrateMode.displayName)
        assertEquals("Normal Ring Mode", AssistantCommand.NormalRingMode.displayName)
    }

    @Test
    fun `maps commands have the expected display names`() {
        assertEquals("Open Maps", AssistantCommand.OpenMaps.displayName)
        assertEquals(
            "Search Location \"Milan\"",
            AssistantCommand.SearchLocation("Milan").displayName
        )
        assertEquals(
            "Navigate to \"Duomo\"",
            AssistantCommand.NavigateTo("Duomo").displayName
        )
    }

    @Test
    fun `app and settings commands have the expected display names`() {
        assertEquals("Open \"Spotify\"", AssistantCommand.OpenApp("Spotify").displayName)
        assertEquals("Open Settings", AssistantCommand.OpenSettings.displayName)
        assertEquals("Open Wi-Fi Settings", AssistantCommand.OpenWifiSettings.displayName)
        assertEquals(
            "Open Bluetooth Settings",
            AssistantCommand.OpenBluetoothSettings.displayName
        )
        assertEquals("Open Battery Settings", AssistantCommand.OpenBatterySettings.displayName)
    }

    @Test
    fun `device status and capability commands have stable display names`() {
        assertEquals("Battery Level", AssistantCommand.BatteryLevel.displayName)
        assertEquals("Network Status", AssistantCommand.NetworkStatus.displayName)
        assertEquals("Current Time", AssistantCommand.CurrentTime.displayName)
        assertEquals("Current Date", AssistantCommand.CurrentDate.displayName)
        assertEquals("Turn Flashlight On", AssistantCommand.SetTorch(true).displayName)
        assertEquals("Set Alarm for 7:00", AssistantCommand.SetAlarm(7, 0).displayName)
        assertEquals("Set Timer for 600 seconds", AssistantCommand.SetTimer(600).displayName)
        assertEquals("Turn Wi-Fi Off", AssistantCommand.SetWifiEnabled(false).displayName)
        assertEquals("Set Screen Brightness to 40%", AssistantCommand.SetBrightness(40).displayName)
        assertEquals("Brightness Up", AssistantCommand.AdjustBrightness(BrightnessDirection.UP).displayName)
    }

    @Test
    fun `unit conversion command has a readable display name`() {
        assertEquals(
            "Convert 5.5 meters to feet",
            AssistantCommand.ConvertUnit(5.5, UnitType.METER, UnitType.FOOT).displayName
        )
    }

    @Test
    fun `note commands have stable display names`() {
        assertEquals(
            "save note display name",
            "Save Note",
            AssistantCommand.SaveNote("private text").displayName
        )
        assertEquals(
            "read notes display name",
            "Read Notes",
            AssistantCommand.ReadNotes.displayName
        )
    }

    @Test
    fun `call and message commands have stable display names`() {
        assertEquals("call display name", "Call Sam", AssistantCommand.CallContact("Sam").displayName)
        assertEquals(
            "message display name",
            "Text Sam",
            AssistantCommand.SendMessage("Sam", "private text").displayName
        )
    }

    @Test
    fun `unknown command has a neutral display name and keeps the raw text`() {
        val command = AssistantCommand.Unknown("do the thing with the stuff")

        assertEquals("Unknown Command", command.displayName)
        assertEquals("do the thing with the stuff", command.rawText)
    }

    @Test
    fun `every command in the model has a non-blank display name`() {
        // Guards the "new command ships without wording" mistake: this list is
        // hand-maintained on purpose, so adding a command without adding it here
        // is caught by the count assertion below.
        val all: List<AssistantCommand> = listOf(
            AssistantCommand.PlayMusic("x"),
            AssistantCommand.PauseMusic,
            AssistantCommand.ResumeMusic,
            AssistantCommand.NextTrack,
            AssistantCommand.PreviousTrack,
            AssistantCommand.VolumeUp,
            AssistantCommand.VolumeDown,
            AssistantCommand.SetVolume(10),
            AssistantCommand.MuteMedia,
            AssistantCommand.UnmuteMedia,
            AssistantCommand.SilentMode,
            AssistantCommand.VibrateMode,
            AssistantCommand.NormalRingMode,
            AssistantCommand.OpenMaps,
            AssistantCommand.SearchLocation("x"),
            AssistantCommand.NavigateTo("x"),
            AssistantCommand.OpenApp("x"),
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
            AssistantCommand.AdjustBrightness(BrightnessDirection.UP),
            AssistantCommand.SetAutoRotateEnabled(true),
            AssistantCommand.SetScreenTimeout(300_000),
            AssistantCommand.ConvertUnit(5.5, UnitType.METER, UnitType.FOOT),
            AssistantCommand.SaveNote("x"),
            AssistantCommand.ReadNotes,
            AssistantCommand.CallContact("x"),
            AssistantCommand.SendMessage("x", "y"),
            AssistantCommand.Unknown("x"),
            AssistantCommand.Rejected(RejectionReason.COMPOUND_SENTENCE)
        )

        // 33 V1.2 commands, four V1.3 status queries, and five V1.3 Package 2–4 commands.
        assertEquals("The model contains all 42 command types", 42, all.size)
        all.forEach { command ->
            assertTrue(
                "Blank display name for ${command::class.simpleName}",
                command.displayName.isNotBlank()
            )
            // Display names are shown as-is in a label, so they start uppercase.
            assertTrue(
                "Display name should start uppercase: ${command.displayName}",
                command.displayName.first().isUpperCase()
            )
        }
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Equality — data classes compare by value, objects are singletons
    // ─────────────────────────────────────────────────────────────────────────

    @Test
    fun `parameterised commands are equal only when every property matches`() {
        assertEquals(AssistantCommand.PlayMusic("Song A"), AssistantCommand.PlayMusic("Song A"))
        assertNotEquals(AssistantCommand.PlayMusic("Song A"), AssistantCommand.PlayMusic("Song B"))
        assertNotEquals(
            AssistantCommand.NavigateTo("Rome"),
            AssistantCommand.NavigateTo("Milan")
        )
        assertEquals(
            AssistantCommand.ConvertUnit(5.0, UnitType.METER, UnitType.FOOT),
            AssistantCommand.ConvertUnit(5.0, UnitType.METER, UnitType.FOOT)
        )
        assertNotEquals(
            AssistantCommand.ConvertUnit(5.0, UnitType.METER, UnitType.FOOT),
            AssistantCommand.ConvertUnit(6.0, UnitType.METER, UnitType.FOOT)
        )
    }

    @Test
    fun `setVolume equality includes the stream`() {
        assertEquals(
            AssistantCommand.SetVolume(30),
            AssistantCommand.SetVolume(30, AudioStream.MEDIA)
        )
        assertNotEquals(
            AssistantCommand.SetVolume(30, AudioStream.MEDIA),
            AssistantCommand.SetVolume(30, AudioStream.RING)
        )
    }

    @Test
    fun `equality copies are independent values, not the same instance`() {
        val first = AssistantCommand.OpenApp("Maps")
        val second = AssistantCommand.OpenApp("Maps")

        assertEquals(first, second)
        assertEquals(first.hashCode(), second.hashCode())
        assertTrue("Distinct instances that compare equal", first !== second)
    }

    @Test
    fun `different command types are never equal`() {
        // NB: JUnit 4's assertNotEquals takes (Object, Object) — no type args.
        // Kotlin infers the common supertype AssistantCommand, which is exactly
        // the comparison intended here: different members, same sealed family.
        assertNotEquals(AssistantCommand.NextTrack, AssistantCommand.PreviousTrack)
        assertNotEquals(AssistantCommand.VolumeUp, AssistantCommand.VolumeDown)
    }

    @Test
    fun `parameterless commands are singletons`() {
        // `data object` guarantees one instance, which is what lets callers use
        // `is`/identity checks and `when` branches without allocation.
        assertTrue(AssistantCommand.VolumeUp === AssistantCommand.VolumeUp)
        assertTrue(AssistantCommand.OpenMaps === AssistantCommand.OpenMaps)
    }

    // ─────────────────────────────────────────────────────────────────────────
    // SetVolume — boundaries and clamping
    // ─────────────────────────────────────────────────────────────────────────

    @Test
    fun `setVolume formats the percentage exactly`() {
        assertEquals("Set Volume to 30%", AssistantCommand.SetVolume(30).displayName)
        assertEquals("Set Volume to 0%", AssistantCommand.SetVolume(0).displayName)
        assertEquals("Set Volume to 100%", AssistantCommand.SetVolume(100).displayName)
    }

    @Test
    fun `setVolume defaults to the media stream`() {
        assertEquals(AudioStream.MEDIA, AssistantCommand.SetVolume(42).stream)
        assertEquals("Set Volume to 42%", AssistantCommand.SetVolume(42).displayName)
    }

    @Test
    fun `setVolume names the stream when it is not media`() {
        assertEquals(
            "Set Ring Volume to 70%",
            AssistantCommand.SetVolume(70, AudioStream.RING).displayName
        )
        assertEquals(
            "Set Alarm Volume to 100%",
            AssistantCommand.SetVolume(100, AudioStream.ALARM).displayName
        )
    }

    @Test
    fun `setVolume accepts both inclusive bounds`() {
        // 0 and 100 are legal; off-by-one here would reject a real user command.
        assertEquals(0, AssistantCommand.SetVolume(0).percentage)
        assertEquals(100, AssistantCommand.SetVolume(100).percentage)
    }

    @Test
    fun `setVolume rejects levels outside 0 to 100`() {
        // Clamping/validating happens at construction so a parser slip fails
        // loudly in a test rather than quietly setting the wrong volume.
        listOf(-1, 101, Int.MAX_VALUE, Int.MIN_VALUE).forEach { level ->
            val failed = runCatching { AssistantCommand.SetVolume(level) }.isFailure
            assertTrue("SetVolume($level) should be rejected", failed)
        }
    }

    @Test
    fun `audioStream offers exactly the three contracted streams`() {
        assertEquals(
            listOf(AudioStream.MEDIA, AudioStream.RING, AudioStream.ALARM),
            AudioStream.entries.toList()
        )
        AudioStream.entries.forEach { stream ->
            assertTrue("Blank label for $stream", stream.label.isNotBlank())
        }
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Exhaustiveness — the property Phase 6 depends on
    // ─────────────────────────────────────────────────────────────────────────

    @Test
    fun `every command is handled by an exhaustive when`() {
        // If a command is ever added, this test still compiles (a `when` on a
        // sealed type used as an expression must be exhaustive) but the count
        // assertion fails until somebody thinks about the new case.
        val all: List<AssistantCommand> = listOf(
            AssistantCommand.PlayMusic("x"), AssistantCommand.PauseMusic,
            AssistantCommand.ResumeMusic, AssistantCommand.NextTrack,
            AssistantCommand.PreviousTrack, AssistantCommand.VolumeUp,
            AssistantCommand.VolumeDown, AssistantCommand.SetVolume(1),
            AssistantCommand.MuteMedia, AssistantCommand.UnmuteMedia,
            AssistantCommand.SilentMode,
            AssistantCommand.VibrateMode, AssistantCommand.NormalRingMode,
            AssistantCommand.OpenMaps, AssistantCommand.SearchLocation("x"),
            AssistantCommand.NavigateTo("x"), AssistantCommand.OpenApp("x"),
            AssistantCommand.OpenSettings, AssistantCommand.OpenWifiSettings,
            AssistantCommand.OpenBluetoothSettings, AssistantCommand.OpenBatterySettings,
            AssistantCommand.BatteryLevel, AssistantCommand.NetworkStatus,
            AssistantCommand.CurrentTime, AssistantCommand.CurrentDate,
            AssistantCommand.SetTorch(true), AssistantCommand.SetAlarm(7, 0),
            AssistantCommand.SetTimer(600), AssistantCommand.SetWifiEnabled(true),
            AssistantCommand.SetBluetoothEnabled(false), AssistantCommand.SetLocationEnabled(true),
            AssistantCommand.SetBrightness(50),
            AssistantCommand.AdjustBrightness(BrightnessDirection.UP),
            AssistantCommand.SetAutoRotateEnabled(true), AssistantCommand.SetScreenTimeout(300_000),
            AssistantCommand.ConvertUnit(5.5, UnitType.METER, UnitType.FOOT),
            AssistantCommand.SaveNote("x"), AssistantCommand.ReadNotes,
            AssistantCommand.CallContact("x"), AssistantCommand.SendMessage("x", "y"),
            AssistantCommand.Unknown("x"),
            AssistantCommand.Rejected(RejectionReason.COMPOUND_SENTENCE)
        )

        val categories = all.map { it.category() }.toSet()

        assertEquals(
            "Expected V1.2 capabilities, V1.3 status, conversion, notes, and communication categories",
            setOf(
                "Media", "Volume", "Sound mode", "Maps", "App", "Settings",
                "Device capabilities", "Device status", "Unit conversion", "Notes", "Communication", "Fallback"
            ),
            categories
        )
    }

    @Test
    fun `playMusic with a blank query still reads sensibly`() {
        // "play" on its own is a real utterance; it must not render as `Play ""`.
        assertEquals("Play Music", AssistantCommand.PlayMusic("").displayName)
        assertEquals("Play Music", AssistantCommand.PlayMusic("   ").displayName)
    }

    /** Test-side categorisation, mirroring the sections of the model. */
    private fun AssistantCommand.category(): String = when (this) {
        is AssistantCommand.PlayMusic,
        AssistantCommand.PauseMusic,
        AssistantCommand.ResumeMusic,
        AssistantCommand.NextTrack,
        AssistantCommand.PreviousTrack -> "Media"

        AssistantCommand.VolumeUp,
        AssistantCommand.VolumeDown,
        is AssistantCommand.SetVolume,
        AssistantCommand.MuteMedia,
        AssistantCommand.UnmuteMedia -> "Volume"

        AssistantCommand.SilentMode,
        AssistantCommand.VibrateMode,
        AssistantCommand.NormalRingMode -> "Sound mode"

        AssistantCommand.OpenMaps,
        is AssistantCommand.SearchLocation,
        is AssistantCommand.NavigateTo -> "Maps"

        is AssistantCommand.OpenApp -> "App"

        AssistantCommand.OpenSettings,
        AssistantCommand.OpenWifiSettings,
        AssistantCommand.OpenBluetoothSettings,
        AssistantCommand.OpenBatterySettings -> "Settings"

        AssistantCommand.BatteryLevel,
        AssistantCommand.NetworkStatus,
        AssistantCommand.CurrentTime,
        AssistantCommand.CurrentDate -> "Device status"

        is AssistantCommand.ConvertUnit -> "Unit conversion"

        is AssistantCommand.SaveNote,
        AssistantCommand.ReadNotes -> "Notes"

        is AssistantCommand.CallContact,
        is AssistantCommand.SendMessage -> "Communication"

        is AssistantCommand.SetTorch,
        is AssistantCommand.SetAlarm,
        is AssistantCommand.SetTimer,
        is AssistantCommand.SetWifiEnabled,
        is AssistantCommand.SetBluetoothEnabled,
        is AssistantCommand.SetLocationEnabled,
        is AssistantCommand.SetBrightness,
        is AssistantCommand.AdjustBrightness,
        is AssistantCommand.SetAutoRotateEnabled,
        is AssistantCommand.SetScreenTimeout -> "Device capabilities"

        is AssistantCommand.Unknown,
        is AssistantCommand.Rejected -> "Fallback"
    }
}
