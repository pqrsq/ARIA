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
 */
sealed interface ExecutionResult {

    /** One short, speakable sentence. Never null, never a stack trace. */
    val message: String

    /** True only for a verified [Success]. Convenience for the ViewModel. */
    val isSuccess: Boolean
        get() = this is Success

    /** The action was carried out; [message] describes the visible effect. */
    data class Success(override val message: String) : ExecutionResult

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
