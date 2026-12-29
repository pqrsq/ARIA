package com.example.aria.ui

import com.example.aria.DEFAULT_LANGUAGE_TAG
import com.example.aria.PERSIAN_LANGUAGE_TAG
import com.example.aria.command.AssistantCommand
import com.example.aria.command.TextNormalizer

/**
 * V1.4 — fail-closed confirmation for calls and SMS.
 *
 * ── WHY THIS EXISTS ─────────────────────────────────────────────────────────
 * A call or a text message leaves the device. The gate ensures the user sees
 * the resolved contact (name + number) and, for SMS, the exact message text
 * BEFORE anything is dispatched, and that dispatch happens only after an
 * explicit yes — never by default, never by timeout, never by a stale callback.
 *
 * ── THE RULES, STATED ONCE ──────────────────────────────────────────────────
 *  - Permission and ambiguity checks run BEFORE the gate opens (in the
 *    handlers); a missing permission or an ambiguous name never reaches here.
 *  - The gate is resolved by an explicit answer: a Confirm/Cancel button, or a
 *    spoken/typed "yes"/"no" that [com.example.aria.ui.AssistantViewModel]
 *    resolves through the SAME `runCommand` pipeline while a gate is pending.
 *  - Anything that is not an explicit yes dismisses the gate (fail-closed):
 *    a new command, a speech failure, ON_STOP, or the 20-second timeout.
 *  - Every dismissal writes ONE truthful history row (status [AssistantStatus.REJECTED])
 *    saying what was cancelled and that nothing was dispatched; a confirmation
 *    writes the normal dispatch row instead. Dispatch happens exactly once.
 */

/** Which kind of gated action is pending; picks the wording of prompts/rows. */
enum class ConfirmationKind {
    CALL,
    SMS
}

/**
 * One pending call/SMS confirmation, as carried by [AssistantUiState].
 *
 * Pure data, no Android types: the UI renders it, the ViewModel consumes it.
 * The original command and transcript travel with it so the eventual dispatch
 * (or the cancelled row) is attributed to the attempt that opened the gate.
 */
data class PendingConfirmation(
    /** Monotonic id; a callback carrying an older id must never resolve a newer gate. */
    val id: Long,
    val kind: ConfirmationKind,
    /** The original [AssistantCommand.CallContact] or [AssistantCommand.SendMessage]. */
    val command: AssistantCommand,
    /** The resolved contact name shown to the user (not the raw spoken form). */
    val contactName: String,
    /** The resolved phone number shown to the user. */
    val phoneNumber: String,
    /** The EXACT SMS text for a message gate; null for a call gate. */
    val smsText: String?,
    /** Transcript that opened the gate, for the eventual history row. */
    val rawSpeech: String,
    val normalizedText: String,
    val commandType: String,
    val source: InputSource,
    /** Language in which this question was opened; answers stay pinned to it. */
    val languageTag: String = DEFAULT_LANGUAGE_TAG
)

/**
 * Port over the 20-second confirmation window.
 *
 * WHY A PORT AND NOT A BARE `delay`: the auto-cancel must be asserted exactly,
 * not by sleeping — the same reasoning as `clockMillis` for the duplicate
 * window. Production waits the real timeout; tests inject a controllable
 * awaiter and complete (or drop) it deterministically.
 */
fun interface ConfirmationWindow {
    /** Suspends until the confirmation window for one gate elapses (or is cancelled). */
    suspend fun waitForConfirmation(timeoutMillis: Long)
}

/**
 * The explicit yes/cancel vocabulary, recognised ONLY while a gate is pending.
 *
 * ── WHY THIS IS NOT IN THE PARSER ───────────────────────────────────────────
 * "yes" is not a command in itself: with no gate pending it must keep behaving
 * exactly as before this feature (an unrecognised utterance), and a phrase that
 * means nothing must never be able to dispatch anything. The vocabulary is
 * therefore consulted inside `runCommand` only when a gate exists; everything
 * else falls through to the ordinary parse. Matching is fail-closed: an answer
 * that is not recognised here is treated as a NEW command, which dismisses the
 * gate rather than confirming it.
 */
object ConfirmationAnswers {

    enum class Answer {
        /** Explicit consent: dispatch the gated action exactly once. */
        CONFIRM,

        /** Explicit refusal: dismiss the gate with a truthful cancelled row. */
        CANCEL
    }

    private val CONFIRM_WORDS = setOf(
        "yes", "yeah", "yep", "yup", "yes please", "confirm", "confirmed"
    )
    private val CANCEL_WORDS = setOf(
        "no", "nope", "cancel", "no thanks", "no thank you"
    )
    private val PERSIAN_CONFIRM_WORDS = setOf("بله")
    private val PERSIAN_CANCEL_WORDS = setOf("لغو")

    /**
     * The explicit answer in [text], or null when it is not one.
     *
     * Normalisation matches the parser's: case, punctuation and leading
     * politeness fillers must not decide whether "Yes!" counts as consent.
     * Persian Phase 1 accepts only the measured Persian vocabulary and only in
     * an fa-IR session; cross-language answers are deliberately not accepted.
     */
    fun of(text: String, languageTag: String = DEFAULT_LANGUAGE_TAG): Answer? {
        val normalized = TextNormalizer.normalize(text).normalized
        if (languageTag == PERSIAN_LANGUAGE_TAG) {
            return when {
                normalized in PERSIAN_CONFIRM_WORDS -> Answer.CONFIRM
                normalized in PERSIAN_CANCEL_WORDS -> Answer.CANCEL
                else -> null
            }
        }
        return when {
            normalized in CONFIRM_WORDS -> Answer.CONFIRM
            normalized in CANCEL_WORDS -> Answer.CANCEL
            else -> null
        }
    }
}
