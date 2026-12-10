package com.example.aria.actions

/**
 * PHASE 6 — the only thing an action handler is allowed to return.
 *
 * ── WHY A SEALED RESULT AND NOT EXCEPTIONS OR A BOOLEAN ──────────────────────
 * A `Boolean` cannot explain itself, and an `Exception` makes the normal
 * agreement of "this did not work, and here is why" look like a crash. Every
 * outcome below is a *sentence the user can be told out loud*, which is the
 * whole point of a voice assistant. The sealed hierarchy also forces the
 * ViewModel to handle every case explicitly — adding a new outcome later breaks
 * the build instead of silently falling through to "success".
 *
 * ── THE OUTCOMES, AND WHY THEY ARE NOT MERELY "OK / NOT OK" ────────────────
 *  - [Success]           the action was performed (verified where Android lets
 *                        us verify it) and [message] says what changed.
 *  - [Failure]           we tried, and it did not work.
 *  - [NotUnderstood]     we never tried: the parser found no command. Kept
 *                        separate from [Failure] because "I did not understand
 *                        that command." is an ordinary outcome of talking to a
 *                        machine, not a malfunction. V1.2 gives it a distinct
 *                        neutral UI status as well.
 *  - [RequiresPermission] a permission the user must grant by hand stands in the
 *                        way. [settingsIntentAction] is the *exact* Settings
 *                        action to offer — it is carried, never launched
 *                        automatically (see the Phase 6 security rules).
 *  - [NotSupported]      this device cannot do it at all (fixed volume, no map
 *                        app, missing settings screen). This is a capability
 *                        limitation, not an exception or claim that the device
 *                        malfunctioned; V1.1 still maps it to
 *                        `AssistantStatus.ERROR` because the request did not
 *                        complete.
 *  - [Rejected]          the words were understood, and ARIA declined on purpose
 *                        ("I can only handle one command at a time."). Phase 6.5.
 *  - [NeedsConfirmation] V1.4: a call/SMS is resolved and ready, but nothing
 *                        was dispatched — the user must consent first. Also not
 *                        a success; see its own KDoc below.
 *
 * HONESTY RULE: a handler returns [Success] only for the part of the work it
 * actually did. Launching an activity returns [Success] for *launching*, and the
 * message says "opening", never "opened" or "playing" or "navigating".
 *
 * ── PHASE A-05: HOW MUCH OF THAT WORK ARIA COULD SEE ([Assurance]) ──────────
 * [Success] used to mean one thing on the outside while three materially
 * different things happened on the inside:
 *  1. a state change ARIA verified by reading it back (volume, ringer, system
 *     settings, a torch callback),
 *  2. a request Android accepted but never confirmed (a torch callback that
 *     timed out),
 *  3. a hand-off to another app (a launch, a media key, an alarm intent).
 * Only the first is a completed action. The other two are now marked with
 * [Assurance] so the UI can say "REQUESTED" or "SENT" instead of "COMPLETED",
 * without changing a single sentence the user hears.
 */
sealed interface ExecutionResult {

    /** One short, speakable sentence. Never null, never a stack trace. */
    val message: String

    /**
     * True for every [Success] — DELIBERATELY, and now narrower in meaning.
     *
     * WHAT IT MEANS: "the handler completed the part of the work ARIA controls".
     * A launch that Android accepted, a torch request awaiting its callback and a
     * verified volume change all satisfy that, so all three stay `isSuccess`.
     * Callers that ask this question (the executor boundary, older tests, any
     * future retry policy) keep the behaviour they had before A-05.
     *
     * WHAT IT DOES NOT MEAN: "the device state changed and ARIA saw it". That is
     * [isVerified], and only a read-back-confirmed outcome answers it. Using
     * `isSuccess` to paint the word "COMPLETED" is exactly the defect A-05 fixes;
     * the ViewModel now asks for [Success.assurance] instead.
     */
    val isSuccess: Boolean
        get() = this is Success

    /**
     * True only when the outcome is a [Success] with [Assurance.VERIFIED].
     *
     * PHASE A-05 — the convenience a caller wants when the question is really
     * "did ARIA confirm the change?", not "did the request leave the device?".
     */
    val isVerified: Boolean
        get() = this is Success && assurance == Assurance.VERIFIED

    /**
     * The action was carried out to the extent ARIA can control; [message]
     * describes what ARIA did, and [assurance] says how much of it was observed.
     *
     * [assurance] defaults to [Assurance.VERIFIED] so every call site that was
     * already backed by a read-back (or by a local computation) keeps its exact
     * meaning and only the genuinely unverified sites are annotated.
     */
    data class Success(
        override val message: String,
        val assurance: Assurance = Assurance.VERIFIED
    ) : ExecutionResult

    /**
     * The action was attempted and did not take effect.
     *
     * [reason] is METADATA (Phase 6.5, A1): it exists so callers can react to a
     * *class* of failure later (analytics, retry, a different hint) without
     * parsing the sentence. It has no effect on behaviour today, and it defaults
     * to [FailureReason.UNKNOWN] so every existing call site still compiles.
     */
    data class Failure(
        override val message: String,
        val reason: FailureReason = FailureReason.UNKNOWN
    ) : ExecutionResult

    /**
     * Speech was understood but deliberately not carried out.
     *
     * Distinct from [Failure] (nothing was attempted, so nothing failed) and from
     * [NotUnderstood] (the words *were* understood). The UI gives it a distinct
     * neutral status and label, neither the green of success nor the red of failure.
     */
    data class Rejected(override val message: String) : ExecutionResult

    /** No command was recognised, so nothing was attempted; the UI marks this neutrally. */
    data class NotUnderstood(override val message: String) : ExecutionResult

    /**
     * A user-granted permission is missing.
     *
     * @param settingsIntentAction the `Settings.ACTION_*` constant for the screen
     *   the user needs, or null when there is no such screen. Carried for the UI
     *   layer; never launched by the executor.
     */
    data class RequiresPermission(
        override val message: String,
        val settingsIntentAction: String?
    ) : ExecutionResult

    /**
     * V1.4 — the action is resolved and ready, but dispatch needs explicit
     * consent first (the call/SMS confirmation gate).
     *
     * Returned ONLY after the handler's permission and ambiguity checks have
     * already passed: [contactName] and [phoneNumber] are the resolved values
     * the user must see, and [smsText] is the exact message text (null for a
     * call). Nothing has been dispatched when this is returned — dispatch
     * happens through `executeConfirmed` exactly once after the user says yes.
     *
     * Never a success: [isSuccess] stays false, because no action was taken.
     */
    data class NeedsConfirmation(
        override val message: String,
        val contactName: String,
        val phoneNumber: String,
        val smsText: String?
    ) : ExecutionResult

    /**
     * The requested action is unavailable on this device. In V1.1 the ViewModel
     * maps this to `AssistantStatus.ERROR`: the request did not complete, not
     * that the device necessarily malfunctioned.
     */
    data class NotSupported(override val message: String) : ExecutionResult
}

/**
 * PHASE A-05 — how much of a [ExecutionResult.Success] ARIA could actually see.
 *
 * WHY THREE LEVELS, AND WHY THIS IS NOT A NEW RESULT TYPE:
 * replacing [ExecutionResult.Success] would have forced every existing call site
 * to pick a level on the day it was written, including the ones that genuinely
 * are verified. Metadata with a default of [VERIFIED] keeps all of those
 * untouched and makes the three unverified families explicit instead.
 *
 * The levels are ordered by how much ARIA knows, and the UI words them
 * differently on purpose (see `StatusCard.statusLabel` / `HistoryList.resultPillText`):
 *
 *  - [VERIFIED]    ARIA performed the change AND observed the result: a volume
 *                  or ringer read-back, a `Settings.System` read after the write,
 *                  a torch callback reporting the state, or a local computation
 *                  with no device state at all (unit conversion, a note append).
 *                  This is the only level the card may call "COMPLETED".
 *  - [REQUESTED]   Android ACCEPTED the request, but the resulting state was not
 *                  observed (the torch callback timed out). The state *may* now
 *                  be different; ARIA has no evidence either way, so it says the
 *                  request was made, never that it worked.
 *  - [HANDED_OFF]  the request left ARIA for another app or the system UI: an
 *                  activity launch, a media key dispatch, an alarm/maps/settings
 *                  intent, a dial intent, an SMS handed to `SmsManager`. The
 *                  downstream effect is outside ARIA's control and visibility.
 */
enum class Assurance {
    /** Performed and observed: a read-back, a callback, or a local computation. */
    VERIFIED,

    /** Accepted by Android, but the resulting state was never observed. */
    REQUESTED,

    /** Passed to another app or the system UI; the outcome is not ARIA's to see. */
    HANDED_OFF
}

/**
 * PHASE 6.5 (A1) — the *kind* of failure, for callers that want more than prose.
 *
 * WHY THIS IS METADATA ONLY: the user-facing sentence stays in
 * [com.example.aria.actions.ActionMessages] and remains the source of truth for
 * what is said. This enum is for code: a future retry policy, a permission hint,
 * or a bug report that groups failures by cause instead of by wording.
 *
 * [UNKNOWN] is the default so that adding a reason is never a breaking change.
 */
enum class FailureReason {
    /** No better classification was supplied. */
    UNKNOWN,

    /** No installed app matched the spoken name. */
    APP_NOT_FOUND,

    /** Something accepted the name but nothing opened. */
    LAUNCH_FAILED,

    /** A permission the user must grant stands in the way. */
    PERMISSION_DENIED,

    /** The device cannot do this. */
    NOT_SUPPORTED,

    /** The request was well-formed but invalid (range, empty entity…). */
    INVALID_PARAMETER,

    /** A system service did not answer in time. */
    TIMEOUT
}
