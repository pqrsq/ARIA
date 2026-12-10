package com.example.aria.actions

import com.example.aria.command.AssistantCommand

/**
 * PHASE 6 — turns a parsed [AssistantCommand] into a real Android action.
 *
 * ── WHY AN INTERFACE ─────────────────────────────────────────────────────────
 * [com.example.aria.ui.AssistantViewModel] must stay Android-free so its whole
 * flow can be unit-tested on the JVM. It only knows "somebody can execute this
 * command"; [AndroidActionExecutor] is the one implementation that touches
 * `AudioManager`, `PackageManager` and `Intent`s.
 *
 * ── CONTRACT ─────────────────────────────────────────────────────────────────
 *  - **Suspending:** execution is I/O against system services, so callers must
 *    not be forced onto the main thread.
 *  - **Total:** every command returns a result. A handler that throws is a bug;
 *    the ViewModel still guards the boundary (see `AssistantViewModel`), but an
 *    implementation should not rely on that.
 *  - **Never invents success:** the returned [ExecutionResult] describes what
 *    really happened, including "I could not do this".
 *  - **No state:** one call must not depend on the previous one, apart from what
 *    the device itself remembers.
 */
interface ActionExecutor {

    /** Executes [command] and reports honestly what happened. */
    suspend fun execute(command: AssistantCommand): ExecutionResult

    /**
     * V1.4 — dispatches a call/SMS command AFTER the user explicitly consented
     * to the confirmation gate that [execute] opened.
     *
     * The handler re-runs its permission and ambiguity checks here (fail-closed:
     * a grant revoked between gate and consent must block the dispatch), then
     * performs the action exactly once. For any non-gated command this behaves
     * like [execute]. The ViewModel calls this only while consuming a pending
     * gate, and consumes the gate BEFORE calling, so a double tap or a racing
     * voice answer can never dispatch twice.
     */
    suspend fun executeConfirmed(command: AssistantCommand): ExecutionResult

    /**
     * PHASE A-09 — launches the ONE app the user picked from a
     * [ExecutionResult.NeedsChoice] prompt.
     *
     * ── WHY THIS IS A THIRD METHOD AND NOT `execute` ─────────────────────────
     * The user's answer was a *choice*, not a command: "2" is not a sentence the
     * parser understands, and re-parsing the label would re-run the ambiguity
     * check that produced the question (and could legitimately produce it again).
     * The decision is therefore carried as data — the exact [AppEntry]-shaped
     * [AppChoice] that was offered — and this method launches that package once.
     *
     * The handler re-checks that the package is still installed before launching
     * (a user can uninstall an app inside the 20-second window), failing closed
     * with the ordinary "could not find" wording rather than throwing.
     *
     * The default implementation reports [ActionMessages.UNEXPECTED] as a
     * [ExecutionResult.NotSupported] so implementations that predate A-09 keep
     * compiling — but this is the ONLY method with such a default, because the
     * ViewModel must never have to guess whether a choice can be honoured. The
     * production executor implements it.
     */
    suspend fun executeAppChoice(choice: AppChoice): ExecutionResult =
        ExecutionResult.NotSupported(ActionMessages.UNEXPECTED)
}
