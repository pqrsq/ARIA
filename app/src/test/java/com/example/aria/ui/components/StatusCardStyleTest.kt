package com.example.aria.ui.components

import com.example.aria.ui.AssistantStatus
import com.example.aria.ui.theme.AriaColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/**
 * PHASE A-05 — the colour half of the status mapping, on the JVM.
 *
 * WHY THIS CAN BE A JVM TEST: [AssistantStatus.accentColor] and
 * [statusLabel] / [resultPillText] are pure functions of the enum, kept free of
 * Compose so the "never green, never red" rule can be asserted without a device.
 * The rendered labels are additionally pinned on a device in `StatusCardTest`.
 */
class StatusCardStyleTest {

    @Test
    fun notUnderstood_usesNeutralAccentRatherThanSuccessOrFailure() {
        val accent = AssistantStatus.NOT_UNDERSTOOD.accentColor()

        assertEquals(AriaColors.TextSecondary, accent)
        assertNotEquals(AriaColors.Success, accent)
        assertNotEquals(AriaColors.Error, accent)
    }

    // ── PHASE A-05 — the two unverified statuses ─────────────────────────────

    @Test
    fun requestedAndHandedOff_areNeverGreenAndNeverRed() {
        listOf(AssistantStatus.REQUESTED, AssistantStatus.HANDED_OFF).forEach { status ->
            val accent = status.accentColor()

            assertNotEquals("$status must not claim success", AriaColors.Success, accent)
            assertNotEquals("$status must not claim failure", AriaColors.Error, accent)
            assertEquals("$status is neutral", AriaColors.Accent, accent)
        }
    }

    @Test
    fun theNewStatuses_haveTheirOwnLabelsAndTheVerifiedOneKeepsCompleted() {
        assertEquals("REQUESTED", AssistantStatus.REQUESTED.statusLabel())
        assertEquals("SENT", AssistantStatus.HANDED_OFF.statusLabel())
        // Only an observed change reaches SUCCESS, so COMPLETED stays truthful.
        assertEquals("COMPLETED", AssistantStatus.SUCCESS.statusLabel())
    }

    @Test
    fun historyPills_distinguishRequestedHandedOffAndSpeaking() {
        assertEquals("REQ", AssistantStatus.REQUESTED.resultPillText())
        assertEquals("SENT", AssistantStatus.HANDED_OFF.resultPillText())
        assertEquals("OK", AssistantStatus.SUCCESS.resultPillText())

        // THE EXTRA DEFECT A-05 FIXES: SPEAKING used to render a green "OK" — a
        // success pill for a row whose audio was still playing. It is an
        // in-progress state now, sharing LISTENING/PROCESSING's neutral ellipsis.
        assertEquals("…", AssistantStatus.SPEAKING.resultPillText())
        assertEquals(AssistantStatus.LISTENING.resultPillText(), AssistantStatus.SPEAKING.resultPillText())
        assertEquals(AssistantStatus.PROCESSING.resultPillText(), AssistantStatus.SPEAKING.resultPillText())
        assertNotEquals(AriaColors.Success, AssistantStatus.SPEAKING.accentColor())
    }

    @Test
    fun everyStatusHasALabelAndAPill() {
        // Exhaustiveness guard: a future status must be given wording, not fall
        // through a `when` that quietly compiles because of an `else`.
        AssistantStatus.entries.forEach { status ->
            assert(status.statusLabel().isNotBlank()) { "$status has no label" }
            assert(status.resultPillText().isNotBlank()) { "$status has no pill" }
        }
    }
}
