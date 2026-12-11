package com.example.aria.actions

import com.example.aria.command.AssistantCommand
import com.example.aria.command.BrightnessDirection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * PHASE A-06 — brightness reports the SETTING and discloses adaptive mode.
 *
 * WHY THESE TESTS EXIST: `DeviceSettingsActionHandler` writes
 * `Settings.System.SCREEN_BRIGHTNESS` and reads that stored value back. When
 * `SCREEN_BRIGHTNESS_MODE` is AUTOMATIC the system scales the stored number against
 * ambient light, so the stored value is **not** the brightness on the screen. The old
 * copy ("Screen brightness is 40%.") therefore claimed an observation ARIA never made.
 *
 * THE FIX IS WORDING PLUS DISCLOSURE — never a mode change. These tests pin all three
 * halves of that claim:
 *
 *  1. the sentence names the *setting*, not the screen;
 *  2. when the mode reads AUTOMATIC, exactly one disclosure sentence is appended to the
 *     same message (so the card and TTS both carry it);
 *  3. when the mode cannot be read, NOTHING is appended — an unknown must never be
 *     rendered as "adaptive is off", which would be a fresh instance of the very
 *     defect this phase removes.
 *
 * The mode read is a pure READ through [SystemSettingsController]. Nothing here writes
 * `SCREEN_BRIGHTNESS_MODE`, and no test would pass if the handler started to.
 */
class BrightnessTruthTest {

    private val auto = SystemSettingsController.BrightnessMode.AUTOMATIC
    private val manual = SystemSettingsController.BrightnessMode.MANUAL
    private val unknown = SystemSettingsController.BrightnessMode.UNKNOWN

    private fun handler(
        settings: FakeSystemSettingsController,
        granted: Boolean = true
    ) = DeviceSettingsActionHandler(settings, FakeWriteSettingsChecker(granted = granted))

    // ── 1. manual mode: new wording, no disclosure ───────────────────────────

    @Test
    fun `manual mode reports the setting and adds no adaptive sentence`() {
        val settings = FakeSystemSettingsController(brightnessLevel = 128, brightnessMode = manual)

        val result = handler(settings).handle(AssistantCommand.SetBrightness(40))

        assertEquals(
            ExecutionResult.Success("Brightness setting is 40%."),
            result
        )
        // The critical negative: a manual device must not be told anything about
        // adaptive brightness. Saying "adaptive is off" would be extra, unrequested
        // speech for every single brightness command.
        assertFalse(
            "manual mode must add nothing",
            result.message.orEmpty().contains("Adaptive", ignoreCase = true)
        )
    }

    @Test
    fun `the old screen-brightness wording is gone, because it claimed what was never observed`() {
        val settings = FakeSystemSettingsController(brightnessLevel = 128, brightnessMode = manual)

        val message = handler(settings)
            .handle(AssistantCommand.SetBrightness(40))
            .message
            .orEmpty()

        // Pinned as a regression: the whole point of A-06 is that this sentence
        // asserted a screen state ARIA cannot observe under adaptive brightness.
        assertFalse("must not claim the screen value", message.startsWith("Screen brightness"))
        assertTrue("must name the setting", message.startsWith("Brightness setting is 40%."))
    }

    // ── 2. automatic mode: new wording + exactly ONE sentence ────────────────

    @Test
    fun `automatic mode appends exactly one adaptive sentence to the same message`() {
        val settings = FakeSystemSettingsController(brightnessLevel = 128, brightnessMode = auto)

        val result = handler(settings).handle(AssistantCommand.SetBrightness(40))

        val message = result.message.orEmpty()
        assertEquals(
            "Brightness setting is 40%." + ActionMessages.BRIGHTNESS_ADAPTIVE_DISCLOSURE,
            message
        )
        // ONE sentence, appended to one message — not a second result and not a second
        // utterance. The ViewModel speaks `result.message` once, so the disclosure is
        // carried by both the card and TTS without any new plumbing.
        assertEquals(
            "exactly one disclosure, not two",
            1,
            Regex("Adaptive brightness is on").findAll(message).count()
        )
        assertEquals(
            "the disclosure says the screen may differ",
            true,
            message.contains("the screen may not match this value")
        )
    }

    @Test
    fun `the disclosure never claims the screen is known`() {
        val settings = FakeSystemSettingsController(brightnessLevel = 128, brightnessMode = auto)

        val message = handler(settings)
            .handle(AssistantCommand.SetBrightness(40))
            .message
            .orEmpty()

        assertTrue(
            "must hedge, not assert: $message",
            message.contains("may not match", ignoreCase = true)
        )
        assertFalse(
            "must not promise the screen: $message",
            message.contains("screen is", ignoreCase = true)
        )
    }

    // ── 3. fail-safe: unreadable mode appends nothing ─────────────────────────

    @Test
    fun `an UNKNOWN mode appends nothing and never claims adaptive is off`() {
        val settings = FakeSystemSettingsController(brightnessLevel = 128, brightnessMode = unknown)

        val result = handler(settings).handle(AssistantCommand.SetBrightness(40))

        val message = result.message.orEmpty()
        assertEquals("Brightness setting is 40%.", message)
        // THE FAIL-SAFE, stated as an assertion: an unreadable mode is an unknown.
        // Rendering it as "adaptive is off" would be fabricated certainty.
        // Checking for the word "off" would be too weak and too broad at once: it
        // appears inside "off" only, but a substring test on "on" matches "brightness".
        // Asserting on the DISCLOSURE SENTENCE itself is precise.
        assertFalse(
            "an unreadable mode must not claim adaptive is off: $message",
            message.contains("Adaptive", ignoreCase = true)
        )
        assertFalse(
            "and must not claim it is on either: $message",
            message.contains("adaptive brightness", ignoreCase = true)
        )
        assertFalse(
            "nothing beyond the setting sentence: $message",
            message.contains("screen", ignoreCase = true)
        )
    }

    @Test
    fun `a mode read that THROWS is contained and appends nothing`() {
        // The port is an interface with an Android implementation behind it, so a
        // vendor ROM throwing from Settings.System.getInt is a real possibility. The
        // handler must treat a throw exactly like UNKNOWN — and must not let it escape
        // as SYSTEM_SETTINGS_UNAVAILABLE, which would turn a brightness write that
        // actually succeeded into an error card.
        val settings = FakeSystemSettingsController(
            brightnessLevel = 128,
            brightnessModeFailure = IllegalStateException("ROM refused the read")
        )

        val result = handler(settings).handle(AssistantCommand.SetBrightness(40))

        assertEquals(ExecutionResult.Success("Brightness setting is 40%."), result)
        // The write really happened; the unreadable mode did not undo it.
        assertEquals(102, settings.brightnessLevel)
    }

    @Test
    fun `a mode read that throws does not degrade the result to a failure`() {
        val settings = FakeSystemSettingsController(
            brightnessLevel = 128,
            brightnessModeFailure = SecurityException("no read access")
        )

        val result = handler(settings).handle(AssistantCommand.SetBrightness(40))

        // A SecurityException on the MODE read must not be mistaken for a failed
        // WRITE. The write was verified by read-back and stands.
        assertFalse(
            "a mode-read failure is not a write failure",
            result is ExecutionResult.Failure
        )
    }

    // ── 4. AdjustBrightness obeys the same rule ──────────────────────────────

    @Test
    fun `adjust brightness discloses adaptive mode in automatic mode`() {
        val settings = FakeSystemSettingsController(brightnessLevel = 128, brightnessMode = auto)

        val result = handler(settings).handle(AssistantCommand.AdjustBrightness(BrightnessDirection.UP))

        assertEquals(
            ExecutionResult.Success(
                "Brightness setting is 60%." + ActionMessages.BRIGHTNESS_ADAPTIVE_DISCLOSURE
            ),
            result
        )
    }

    @Test
    fun `adjust brightness adds nothing in manual mode`() {
        val settings = FakeSystemSettingsController(brightnessLevel = 128, brightnessMode = manual)

        val result = handler(settings).handle(AssistantCommand.AdjustBrightness(BrightnessDirection.DOWN))

        assertEquals(ExecutionResult.Success("Brightness setting is 40%."), result)
    }

    @Test
    fun `adjust brightness AT A BOUND discloses too, because it also reports a read value`() {
        // The at-bound branch returns Success WITHOUT writing: it reports the value it
        // just read. That is still a stored setting observed under a possibly-automatic
        // mode, so the disclosure applies exactly as it does to a written value.
        val settings = FakeSystemSettingsController(brightnessLevel = 255, brightnessMode = auto)

        val result = handler(settings).handle(AssistantCommand.AdjustBrightness(BrightnessDirection.UP))

        assertEquals(
            ExecutionResult.Success(
                "Brightness setting is 100%." + ActionMessages.BRIGHTNESS_ADAPTIVE_DISCLOSURE
            ),
            result
        )
        assertTrue(
            "still no write at the bound",
            settings.calls.none { it.startsWith("writeBrightness") }
        )
    }

    @Test
    fun `adjust brightness at a bound adds nothing in manual mode`() {
        val settings = FakeSystemSettingsController(brightnessLevel = 0, brightnessMode = manual)

        val result = handler(settings).handle(AssistantCommand.AdjustBrightness(BrightnessDirection.DOWN))

        assertEquals(ExecutionResult.Success("Brightness setting is 0%."), result)
    }

    // ── 5. WRITE_SETTINGS gate unchanged, and no mode read before the grant ──

    @Test
    fun `no mode read is attempted before WRITE_SETTINGS is granted`() {
        // The permission check must stay FIRST. Reading the mode before the grant would
        // touch Settings.System without access — a privacy and a correctness failure.
        val settings = FakeSystemSettingsController(brightnessLevel = 128, brightnessMode = auto)

        val result = handler(settings, granted = false).handle(AssistantCommand.SetBrightness(40))

        assertEquals(
            ExecutionResult.RequiresPermission(
                ActionMessages.WRITE_SETTINGS_REQUIRED,
                SettingsActions.MANAGE_WRITE_SETTINGS
            ),
            result
        )
        assertTrue(
            "no Settings.System access at all before the grant",
            settings.calls.isEmpty()
        )
        assertFalse(
            "specifically, no mode read",
            settings.calls.contains("readBrightnessMode")
        )
    }

    // ── 6. read-back mismatch keeps naming the actual value, no disclosure ───

    @Test
    fun `a read back mismatch still names the actual value and adds no disclosure`() {
        val settings = FakeSystemSettingsController(
            brightnessLevel = 128,
            honoursWrites = false,
            brightnessMode = auto
        )

        val result = handler(settings).handle(AssistantCommand.SetBrightness(40))

        // The failure wording is preserved semantically: it names what the device
        // actually holds (50%), not what was requested (40%).
        assertEquals(
            ExecutionResult.Failure(
                "${ActionMessages.WRITE_SETTINGS_NOT_VERIFIED} Brightness setting is 50%."
            ),
            result
        )
        // The disclosure is deliberately NOT appended to a failure: this message is
        // about a write that did not take effect, and tacking a brightness caveat onto
        // it would bolt an unrelated observation onto an error.
        assertFalse(
            "no disclosure on a failure",
            result.message.orEmpty().contains("Adaptive", ignoreCase = true)
        )
    }

    @Test
    fun `a refused write keeps its failure wording and adds no disclosure`() {
        val settings = FakeSystemSettingsController(
            brightnessLevel = 128,
            writeAccepted = false,
            brightnessMode = auto
        )

        val result = handler(settings).handle(AssistantCommand.SetBrightness(40))

        assertEquals(
            ExecutionResult.Failure(
                "${ActionMessages.WRITE_SETTINGS_WRITE_REFUSED} Brightness setting is 50%."
            ),
            result
        )
        assertFalse(
            "no disclosure on a refusal",
            result.message.orEmpty().contains("Adaptive", ignoreCase = true)
        )
    }

    @Test
    fun `a failed brightness write performs NO mode read, because the mode cannot be used`() {
        // REGRESSION PIN, found by an owner run. An earlier revision built the
        // disclosure-carrying message BEFORE deciding whether the write had succeeded,
        // then stripped the disclosure back off the failure text. That read the mode on
        // every path, including failures where the result is discarded — and it changed
        // the observable call sequence: a refused write ended with a `readBrightnessMode`
        // that existed only to be thrown away.
        //
        // A failure message is not an observation of the setting, so the mode has no
        // bearing on it. Reading it only on success is both cheaper and more honest.
        val refused = FakeSystemSettingsController(
            brightnessLevel = 128,
            writeAccepted = false,
            brightnessMode = auto
        )

        handler(refused).handle(AssistantCommand.SetBrightness(40))

        assertEquals(
            "only the write and its read-back",
            listOf("writeBrightness(102)", "readBrightness"),
            refused.calls
        )
        assertFalse(
            "no mode read on a failure: ${refused.calls}",
            refused.calls.contains("readBrightnessMode")
        )
    }

    @Test
    fun `a read-back mismatch performs no mode read either`() {
        val ignored = FakeSystemSettingsController(
            brightnessLevel = 128,
            honoursWrites = false,
            brightnessMode = auto
        )

        handler(ignored).handle(AssistantCommand.SetBrightness(40))

        assertEquals(
            listOf("writeBrightness(102)", "readBrightness"),
            ignored.calls
        )
    }

    // ── 7. assurance and status mapping unchanged ─────────────────────────────

    @Test
    fun `every brightness success stays VERIFIED, with and without the disclosure`() {
        // A-05's VERIFIED means "the stored setting really was written and read back".
        // That is still exactly true — A-06 changes the WORDING, not what was observed.
        // Downgrading here would be a lie in the opposite direction.
        listOf(auto, manual, unknown).forEach { mode ->
            val settings = FakeSystemSettingsController(brightnessLevel = 128, brightnessMode = mode)
            val result = handler(settings).handle(AssistantCommand.SetBrightness(40))

            assertTrue("$mode must stay a Success", result is ExecutionResult.Success)
            assertEquals(
                "$mode must stay VERIFIED",
                Assurance.VERIFIED,
                (result as ExecutionResult.Success).assurance
            )
        }
    }

    @Test
    fun `the at-bound success also stays VERIFIED`() {
        val settings = FakeSystemSettingsController(brightnessLevel = 255, brightnessMode = auto)

        val result = handler(settings).handle(AssistantCommand.AdjustBrightness(BrightnessDirection.UP))

        assertEquals(Assurance.VERIFIED, (result as ExecutionResult.Success).assurance)
    }

    // ── 8. other settings wording untouched (regression pin) ─────────────────

    @Test
    fun `auto rotate and screen timeout wording is untouched and never discloses`() {
        val settings = FakeSystemSettingsController(
            autoRotateEnabled = true,
            timeoutMillis = 60_000,
            brightnessMode = auto
        )
        val handler = handler(settings)

        val rotate = handler.handle(AssistantCommand.SetAutoRotateEnabled(false))
        val timeout = handler.handle(AssistantCommand.SetScreenTimeout(300_000))

        assertEquals(ExecutionResult.Success("Auto-rotate is off."), rotate)
        assertEquals(ExecutionResult.Success("Screen timeout is 5 minutes."), timeout)
        // A-06 is a brightness fix. The adaptive disclosure belongs to brightness only
        // and must not leak into unrelated settings confirmations.
        assertFalse(rotate.message.orEmpty().contains("Adaptive", ignoreCase = true))
        assertFalse(timeout.message.orEmpty().contains("Adaptive", ignoreCase = true))
    }

    @Test
    fun `the brightness mode is READ and never written`() {
        val settings = FakeSystemSettingsController(brightnessLevel = 128, brightnessMode = auto)

        handler(settings).handle(AssistantCommand.SetBrightness(40))

        // Owner decision, pinned: disclose the mode, never switch it. A silent mode
        // change would be a system side effect the user did not ask for.
        assertTrue(
            "the mode must be read",
            settings.calls.contains("readBrightnessMode")
        )
        assertTrue(
            "nothing may write a mode: ${settings.calls}",
            settings.calls.none { it.contains("Mode", ignoreCase = true) && it.startsWith("write") }
        )
    }

    // ── 9. TTS carries the same single message ───────────────────────────────

    @Test
    fun `the disclosure is part of the ONE message the ViewModel speaks`() {
        // The ViewModel speaks `result.message` once (AssistantViewModel.speak). Asserting
        // it here pins the contract the TTS requirement depends on: the disclosure is
        // inside that one string, so the card and the spoken reply cannot diverge and no
        // second utterance is introduced.
        val settings = FakeSystemSettingsController(brightnessLevel = 128, brightnessMode = auto)

        val result = handler(settings).handle(AssistantCommand.SetBrightness(40))

        val message = result.message.orEmpty()
        assertEquals(
            "one message, carrying both sentences",
            "Brightness setting is 40%." + ActionMessages.BRIGHTNESS_ADAPTIVE_DISCLOSURE,
            message
        )
        assertTrue(
            "the disclosure is inside the message, so TTS carries it",
            message.contains("Adaptive brightness is on")
        )
    }
}
