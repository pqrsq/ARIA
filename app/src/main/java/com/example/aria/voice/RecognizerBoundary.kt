package com.example.aria.voice

import kotlin.coroutines.cancellation.CancellationException

/**
 * PHASE A-08 — the exception-containment contract at the Android recogniser boundary.
 *
 * WHY THIS FILE EXISTS (and why it is Android-free):
 * `SpeechRecognizer` is a bound system service. Its constructors and its
 * `startListening(Intent)` are ordinary Java methods that can throw:
 *
 *  - `SecurityException` — `RECORD_AUDIO` was revoked between the ViewModel's
 *    permission check and the platform call. The check is not atomic with the
 *    call, so this window genuinely exists. The platform is entitled to throw
 *    here and does.
 *  - `IllegalStateException` — the recogniser is already busy, or was destroyed
 *    by a vendor ROM while we still held the handle.
 *  - `RuntimeException` — vendor implementations ship their own behaviour. A
 *    third-party engine that throws an `IllegalArgumentException` from
 *    `startListening` is a real device, not a hypothetical.
 *
 * Uncaught, any of those escapes `startListening()` and unwinds through
 * `runOnMain`, which has already returned for the posted (normal) case and is
 * on the main looper. An exception on the main looper is not an error state, it
 * is a crash — the user sees ARIA close, with no card, no history row, and no
 * explanation. That is the A-08 defect.
 *
 * WHY THE POLICY LIVES HERE RATHER THAN IN THE MANAGER:
 * there is no Robolectric in this project, so anything written directly against
 * `SpeechRecognizer` cannot be executed on the JVM. The manager keeps only the
 * mechanical call; the *decision* — which exceptions are contained, which error
 * each becomes, and the one exception that must never be contained — is here,
 * where ordinary JVM tests can prove it. This is the same split the project
 * already uses for `chooseRecognizer` and `SpeechSessionLifecycle`.
 */

/**
 * PHASE A-08 — where the platform throw happened.
 *
 * WHY THE DISTINCTION MATTERS: creation and start fail for different reasons and
 * are recoverable in different ways, and the audit's finding was that the two
 * were guarded very unequally. Keeping the site typed means a test can prove
 * each one is contained, instead of proving "some" exception is caught
 * "somewhere".
 *
 * [detail] exists only for the debug-gated diagnostic log. It is never shown to
 * the user and never reaches the ViewModel.
 */
internal sealed interface RecognizerBoundaryCall {

    /**
     * `SpeechRecognizer.createSpeechRecognizer` / `createOnDeviceSpeechRecognizer`.
     *
     * The chosen path is deliberately NOT part of this type: on a failed create
     * the manager has not recorded which path it took, and re-deriving it here
     * would duplicate the availability probe that `createRecognizer` already owns.
     * The existing on-device-create log line reports the fallback when it happens.
     */
    data class Create(val detail: String) : RecognizerBoundaryCall

    /** `SpeechRecognizer.startListening(Intent)`. */
    data class Start(val detail: String) : RecognizerBoundaryCall
}

/**
 * PHASE A-08 — the taxonomy decision, stated once.
 *
 * WHAT IS REUSED, AND WHY:
 *  - `SecurityException` → [SpeechError.PERMISSION_DENIED]. The permission really
 *    is not held; the ViewModel's check was merely stale by microseconds. Its
 *    existing copy already tells the user to tap again to grant access, which is
 *    exactly the repair. Inventing a parallel "permission revoked" value would
 *    duplicate a truth the app already speaks.
 *  - `IllegalStateException` on START → [SpeechError.RECOGNIZER_BUSY]. This is
 *    the pre-existing mapping (audit: "catches only IllegalStateException") and
 *    it is correct: `IllegalStateException` from `startListening` means the
 *    recogniser is already running or has been torn down under us. Keeping it
 *    also makes the A-08 change a strict superset of the old behaviour — no
 *    existing pinned test changes meaning.
 *  - `IllegalStateException` / `RuntimeException` on CREATE → [new
 *    SpeechError.RECOGNIZER_START_FAILED]. This is the ONE value A-08 adds, and
 *    it is added because nothing existing is truthful here:
 *      · `SERVICE_UNAVAILABLE` is a lie — the VM has already established that a
 *        recognition service *is* available (`isRecognitionAvailable()` passed).
 *        Telling the user "no speech recognition service is available on this
 *        device" would be false and unactionable.
 *      · `RECOGNIZER_BUSY` is a lie — nothing is busy; the handle could not be
 *        constructed at all.
 *      · `UNKNOWN` is honest but useless: it says "try again" without telling
 *        the user that the service failed to open, which is precisely the fact
 *        worth surfacing for a vendor bug report.
 *
 * NO PARALLEL ERROR CHANNEL: the result is an ordinary `SpeechEvent.Failure`,
 * delivered through the existing session-filtered stream, consumed by the
 * existing `onFailure` path. A-08 adds a value to the existing taxonomy, not a
 * second way of reporting things.
 */
internal fun boundaryFailureFor(
    call: RecognizerBoundaryCall,
    throwable: Throwable
): SpeechError = when {
    throwable is SecurityException -> SpeechError.PERMISSION_DENIED
    call is RecognizerBoundaryCall.Start && throwable is IllegalStateException ->
        SpeechError.RECOGNIZER_BUSY
    else -> SpeechError.RECOGNIZER_START_FAILED
}

/**
 * PHASE A-08 — runs one platform call and converts a platform failure into a
 * typed [SpeechError].
 *
 * WHAT THIS CONTAINS: `SecurityException`, `IllegalStateException` and
 * `RuntimeException` — all subclasses of [RuntimeException] except
 * `SecurityException`, which is deliberately listed because it is the specific,
 * expected failure when the microphone grant is revoked mid-flight, and naming it
 * documents that the window is known rather than tolerated.
 *
 * WHAT THIS MUST NOT CONTAIN, and the reason it is spelled out:
 *  - **[CancellationException] is rethrown untouched.** It is project rule, and
 *    it is also a genuine incompatibility: `kotlinx.coroutines.CancellationException`
 *    extends `IllegalStateException` on the JVM, so a bare
 *    `catch (e: IllegalStateException)` inside a coroutine silently converts
 *    cancellation into a user-facing error. Containing it would break structured
 *    concurrency in a way that is very hard to see. The test suite pins this.
 *  - **`Throwable` / `Error` are NOT caught.** `OutOfMemoryError`,
 *    `StackOverflowError` and `LinkageError` are not "the recogniser was
 *    unavailable"; converting them into a friendly card would hide a broken
 *    process state and make the failure look recoverable when it is not.
 *
 * WHY IT TAKES A `sessionId` AND EMITS THROUGH [emitFailure]: on a contained failure the
 * caller must (a) invalidate the session so a half-created recogniser cannot
 * deliver a late callback, and (b) emit exactly ONE typed error. Doing both in
 * one place is what makes "never propagated, never silent" true for every
 * contained exception rather than being re-implemented per call site.
 *
 * @param shouldReport consulted on a contained failure, BEFORE anything is
 *   frozen or emitted. It preserves the pre-A-08 guard on the start path:
 *   if the session is no longer current by the time the platform throws, the user
 *   has already cancelled or a newer session has begun, and reporting this
 *   failure would resurrect a session that was deliberately abandoned. Defaults
 *   to always reporting, which is right for the creation path (the session was
 *   started microseconds earlier and nothing can have superseded it).
 * @return whatever [block] returned, or **null** when a platform exception was
 *   contained. A null return is the single signal that this call failed; the
 *   error itself is delivered to [emitFailure] exactly once, UNLESS
 *   [shouldReport] said no — in which case the failure is still contained (never
 *   propagated) but deliberately silent, because the session it belonged to is
 *   already gone and the user has already been told why.
 *
 * WHY THIS IS NOT `inline`. It was, and it did not compile: `freezeSession` and
 * `emitFailure` are function-typed parameters that get passed as VALUES into
 * [onContainedBoundaryFailure], which is not inline, and Kotlin forbids using an
 * inline parameter as a value ("add 'noinline'"). Adding `noinline` would have
 * made the `inline` keyword do nothing useful, so the honest fix was to drop it.
 * There is no cost: this runs at most once per microphone tap, and `block` is a
 * plain lambda the JIT handles fine.
 */
internal fun <T : Any> containRecognizerBoundary(
    call: RecognizerBoundaryCall,
    sessionId: Long,
    freezeSession: (Long) -> Unit,
    emitFailure: (Long, SpeechError) -> Unit,
    logContained: (RecognizerBoundaryCall, Throwable) -> Unit = { _, _ -> },
    shouldReport: () -> Boolean = { true },
    block: () -> T
): T? {
    return try {
        block()
    } catch (cancellation: CancellationException) {
        // Project rule: cancellation is control flow, never a user-facing error.
        throw cancellation
    } catch (contained: RuntimeException) {
        logContained(call, contained)
        if (shouldReport()) {
            onContainedBoundaryFailure(call, sessionId, contained, freezeSession, emitFailure)
        }
        null
    }
}

/**
 * The failure half of [containRecognizerBoundary], extracted so the
 * freeze-then-emit ordering is stated once and remains readable.
 *
 * ORDER IS LOAD-BEARING: the session is frozen BEFORE the event is emitted.
 * [SpeechSessionLifecycle.freezeForTerminalFailureReport] drops the session's
 * "current" status (so a late callback from the broken handle is rejected) while
 * opening its deliverable slot for exactly one terminal report. Emitting first
 * would leave a window in which that late `onError` is still current and could
 * produce a SECOND error row.
 *
 * WHY FREEZE RATHER THAN `invalidateCurrent()` + "make deliverable": those are the
 * same ids cancellation clears, so the pair could not distinguish a session the
 * boundary just failed from one the user cancelled earlier — and a late report
 * could then resurrect an abandoned session. Freezing requires the session to
 * still be live, which is the pre-A-08 `isCurrent` guard expressed atomically.
 */
internal fun onContainedBoundaryFailure(
    call: RecognizerBoundaryCall,
    sessionId: Long,
    throwable: RuntimeException,
    freezeSession: (Long) -> Unit,
    emitFailure: (Long, SpeechError) -> Unit
): SpeechError {
    val error = boundaryFailureFor(call, throwable)
    freezeSession(sessionId)
    emitFailure(sessionId, error)
    return error
}

/**
 * PHASE A-08 — the diagnostic detail for a contained failure.
 *
 * Kept separate from the event because transcripts and exception messages are
 * debug-only surface: this string goes to the same `debuggable`-gated log as the
 * existing lifecycle trace, and never into `SpeechEvent` (which the ViewModel can
 * see and could accidentally render). Mirrors the on-device-create failure log
 * that already exists, so both failure sites read the same way in Logcat.
 */
internal fun describeBoundaryFailure(throwable: Throwable): String {
    val message = throwable.message
    return if (message == null) throwable.javaClass.simpleName
    else "${throwable.javaClass.simpleName}: $message"
}
