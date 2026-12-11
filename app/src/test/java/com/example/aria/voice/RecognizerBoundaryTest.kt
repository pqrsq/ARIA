package com.example.aria.voice

import kotlin.coroutines.cancellation.CancellationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * PHASE A-08 — the containment contract at the Android recogniser boundary.
 *
 * WHY THESE RUN ON THE JVM: there is no Robolectric in this project, so nothing
 * written directly against `SpeechRecognizer` can be executed here. The manager
 * keeps only the mechanical platform call; the DECISION — which exceptions are
 * contained, which [SpeechError] each becomes, and the one exception that must
 * never be contained — lives in [containRecognizerBoundary], which is plain
 * Kotlin. That split is what makes the A-08 guarantee provable rather than
 * merely asserted.
 *
 * WHAT IS PROVEN HERE vs. ON A DEVICE: these tests prove the in-process contract
 * (throw → invalidate → exactly one typed event → no propagation). They cannot
 * prove that a real vendor service throws the way the tests script it; the owner
 * device script covers the observable half.
 */
class RecognizerBoundaryTest {

    /** Records what the containment did, in order, so ordering can be asserted. */
    private class Recorder {
        val log = mutableListOf<String>()
        val failures = mutableListOf<Pair<Long, SpeechError>>()

        fun freeze(sessionId: Long) {
            log += "freeze:$sessionId"
        }

        fun emit(sessionId: Long, error: SpeechError) {
            log += "emit:$sessionId:${error.name}"
            failures += sessionId to error
        }

        fun logs(sessionId: Long) {
            log += "log:$sessionId"
        }
    }

    private val sessionId = 7L

    /**
     * Runs the containment and returns the error it EMITTED, or null when it
     * emitted none.
     *
     * WHY IT READS THE RECORDING rather than the call's return value: the function
     * under test returns `T?` (null means "contained"), which for a `Unit` block is
     * `Unit?` — not the `SpeechError?` the assertions here care about. Deriving the
     * answer from what was actually emitted is also the stronger assertion: it
     * proves the event reached the sink, not merely that the call reported failure.
     */
    private fun Recorder.contain(
        call: RecognizerBoundaryCall,
        block: () -> Unit
    ): SpeechError? {
        val before = failures.size
        containRecognizerBoundary(
            call = call,
            sessionId = sessionId,
            freezeSession = ::freeze,
            emitFailure = ::emit,
            logContained = { _, _ -> logs(sessionId) },
            block = {
                block()
                true
            }
        )
        return failures.drop(before).singleOrNull()?.second
    }

    private val create = RecognizerBoundaryCall.Create(detail = "test")
    private val start = RecognizerBoundaryCall.Start(detail = "test")

    // ── A. containment, per boundary call ────────────────────────────────────

    @Test
    fun `a SecurityException while creating the recognizer becomes one permission error, never propagates`() {
        // THE DOCUMENTED RACE: the VM checks RECORD_AUDIO, and the grant is revoked
        // before the platform call. Nothing in the old code caught this at the
        // create site, so it unwound into the main looper and killed the process.
        val recorder = Recorder()

        val contained = recorder.contain(create) { throw SecurityException("RECORD_AUDIO revoked") }

        assertEquals(
            "a revoked grant is truthfully reported as the permission error",
            SpeechError.PERMISSION_DENIED,
            contained
        )
        assertEquals("exactly one typed event", 1, recorder.failures.size)
        assertEquals(sessionId to SpeechError.PERMISSION_DENIED, recorder.failures.single())
        assertEquals(
            "freeze FIRST, then emit — otherwise a late callback could add a second row",
            listOf("log:$sessionId", "freeze:$sessionId", "emit:$sessionId:PERMISSION_DENIED"),
            recorder.log
        )
    }

    @Test
    fun `an IllegalStateException while creating becomes the new start-failed error`() {
        // NOT RECOGNIZER_BUSY: nothing is busy, the handle could not be built. The
        // busy value is reserved for a start on a live-but-occupied recogniser.
        val recorder = Recorder()

        val contained = recorder.contain(create) { throw IllegalStateException("destroyed") }

        assertEquals(SpeechError.RECOGNIZER_START_FAILED, contained)
        assertEquals(1, recorder.failures.size)
    }

    @Test
    fun `an arbitrary vendor RuntimeException while creating is contained, not just the named ones`() {
        // A third-party engine throwing IllegalArgumentException from its
        // constructor is a real device, not a hypothetical.
        val recorder = Recorder()

        val contained = recorder.contain(create) {
            throw IllegalArgumentException("vendor exploded")
        }

        assertEquals(SpeechError.RECOGNIZER_START_FAILED, contained)
        assertEquals(1, recorder.failures.size)
    }

    @Test
    fun `a SecurityException while starting becomes the permission error`() {
        val recorder = Recorder()

        val contained = recorder.contain(start) { throw SecurityException("no RECORD_AUDIO") }

        assertEquals(SpeechError.PERMISSION_DENIED, contained)
        assertEquals(sessionId to SpeechError.PERMISSION_DENIED, recorder.failures.single())
    }

    @Test
    fun `an IllegalStateException while starting keeps the pre-existing busy mapping`() {
        // REGRESSION PIN. The manager caught exactly this before A-08 and emitted
        // RECOGNIZER_BUSY. Containment must be a strict superset of that
        // behaviour: same exception in, same error and same copy out.
        val recorder = Recorder()

        val contained = recorder.contain(start) { throw IllegalStateException("busy") }

        assertEquals(SpeechError.RECOGNIZER_BUSY, contained)
        assertEquals(
            "the user-facing copy for the busy case is unchanged",
            "The speech service is busy. Wait a moment and tap the microphone again.",
            SpeechMessages.forError(SpeechError.RECOGNIZER_BUSY)
        )
    }

    @Test
    fun `an arbitrary RuntimeException while starting becomes the start-failed error`() {
        val recorder = Recorder()

        val contained = recorder.contain(start) { throw RuntimeException("vendor exploded") }

        assertEquals(SpeechError.RECOGNIZER_START_FAILED, contained)
    }

    // ── B. what must NOT be contained ────────────────────────────────────────

    @Test
    fun `CancellationException is rethrown, never converted into an error event`() {
        // PROJECT RULE, and a sharp one: kotlinx's CancellationException extends
        // IllegalStateException on the JVM, so a bare `catch (IllegalStateException)`
        // would silently turn coroutine cancellation into a user-facing error card.
        // This is the test that fails if someone "simplifies" the catch clauses.
        listOf(start, create).forEach { call ->
            val recorder = Recorder()
            var propagated: Throwable? = null

            try {
                recorder.contain(call) { throw CancellationException("session torn down") }
            } catch (cancellation: CancellationException) {
                propagated = cancellation
            }

            assertTrue("$call must rethrow cancellation", propagated is CancellationException)
            assertTrue("no error event for cancellation: ${recorder.failures}", recorder.failures.isEmpty())
            assertTrue("and no session freeze: ${recorder.log}", recorder.log.isEmpty())
        }
    }

    @Test
    fun `Error is not contained, because a broken process must not look recoverable`() {
        // OutOfMemoryError / StackOverflowError / LinkageError are not "the
        // recognizer was unavailable". Turning them into a friendly card would hide
        // a broken process and advertise a retry that cannot work.
        listOf(
            OutOfMemoryError("java heap space"),
            StackOverflowError(),
            NoClassDefFoundError("android/speech/SpeechRecognizer")
        ).forEach { error ->
            val recorder = Recorder()
            var propagated: Throwable? = null

            try {
                recorder.contain(create) { throw error }
            } catch (thrown: Throwable) {
                propagated = thrown
            }

            assertEquals("$error must propagate unchanged", error, propagated)
            assertTrue("no error event for $error", recorder.failures.isEmpty())
        }
    }

    @Test
    fun `a contained failure for a superseded session is silent but still not propagated`() {
        // PRE-A-08 PARITY. The old start catch checked `isCurrent` before emitting,
        // so a platform failure arriving after the user cancelled did not pop an
        // error card for a session that was deliberately abandoned. Containment
        // must keep that: caught, silent, no invalidation of the newer session.
        val recorder = Recorder()
        var current = false

        // Explicit T: a `{ throw }` block has type Nothing, and leaving T to
        // inference there is needlessly clever.
        val contained = containRecognizerBoundary<Boolean>(
            call = start,
            sessionId = sessionId,
            freezeSession = recorder::freeze,
            emitFailure = recorder::emit,
            shouldReport = { current },
            block = { throw SecurityException("too late") }
        )

        assertNull("still reported as contained (not rethrown)", contained)
        assertTrue("but silent: ${recorder.log}", recorder.log.isEmpty())
        assertTrue("and nothing to emit", recorder.failures.isEmpty())
    }

    @Test
    fun `a contained failure for a still-current session is reported`() {
        val recorder = Recorder()

        val contained = containRecognizerBoundary<Boolean>(
            call = start,
            sessionId = sessionId,
            freezeSession = recorder::freeze,
            emitFailure = recorder::emit,
            shouldReport = { true },
            block = { throw SecurityException("right now") }
        )

        assertNull(contained)
        assertEquals(sessionId to SpeechError.PERMISSION_DENIED, recorder.failures.single())
    }

    // ── C. success path is untouched ─────────────────────────────────────────

    @Test
    fun `a call that does not throw produces no event and reports no failure`() {
        val recorder = Recorder()

        val contained = containRecognizerBoundary(
            call = start,
            sessionId = sessionId,
            freezeSession = recorder::freeze,
            emitFailure = recorder::emit,
            block = { true }
        )

        assertEquals(true, contained)
        assertTrue("nothing to report", recorder.failures.isEmpty())
        assertTrue("nothing touched", recorder.log.isEmpty())
    }

    // ── D. the taxonomy decision, stated as a table ──────────────────────────

    @Test
    fun `boundary failure taxonomy is deliberate for every call and throwable pair`() {
        val security = SecurityException("revoked")
        val illegalState = IllegalStateException("busy")
        val vendor = IllegalArgumentException("vendor")

        // SecurityException is a permission truth wherever it happens.
        assertEquals(SpeechError.PERMISSION_DENIED, boundaryFailureFor(create, security))
        assertEquals(SpeechError.PERMISSION_DENIED, boundaryFailureFor(start, security))

        // IllegalStateException means "already running" on START, and "could not be
        // built" on CREATE. Those are different truths and get different values.
        assertEquals(SpeechError.RECOGNIZER_BUSY, boundaryFailureFor(start, illegalState))
        assertEquals(SpeechError.RECOGNIZER_START_FAILED, boundaryFailureFor(create, illegalState))

        // Everything else at the boundary is "the service would not open".
        assertEquals(SpeechError.RECOGNIZER_START_FAILED, boundaryFailureFor(start, vendor))
        assertEquals(SpeechError.RECOGNIZER_START_FAILED, boundaryFailureFor(create, vendor))
    }

    @Test
    fun `the new error has user-facing copy that does not claim the service is missing`() {
        val copy = SpeechMessages.forError(SpeechError.RECOGNIZER_START_FAILED)

        assertTrue("never technical: $copy", !copy.contains("Exception"))
        assertTrue("offers the next step: $copy", copy.contains("try again", ignoreCase = true))
        assertTrue(
            "must NOT claim no service exists — the VM already proved one does: $copy",
            !copy.contains("No speech recognition service")
        )
        assertNotEquals(
            "and it is distinct from the service-unavailable sentence",
            SpeechMessages.forError(SpeechError.SERVICE_UNAVAILABLE),
            copy
        )
    }

    @Test
    fun `describeBoundaryFailure never returns an empty detail and never leaks nothing useful`() {
        assertEquals("SecurityException: revoked", describeBoundaryFailure(SecurityException("revoked")))
        assertEquals(
            "a message-less exception still names its type",
            "IllegalStateException",
            describeBoundaryFailure(IllegalStateException())
        )
    }

    // ── E. lifecycle: delivery survives invalidation, callbacks do not ───────

    @Test
    fun `an invalidated session can still report its one failure while its callbacks stay rejected`() {
        // THE ORDERING PROBLEM the manager actually has: it invalidates the session
        // BEFORE reporting, so a half-created recognizer cannot post a late
        // callback — but the report itself must still get out. If this breaks, the
        // user gets a silently dead microphone with no card at all.
        val lifecycle = SpeechSessionLifecycle()
        val stream = SessionSpeechEventStream(lifecycle, extraBufferCapacity = 8)
        val session = lifecycle.startSession()
        // The production ordering: the manager FREEZES the session (not a bare
        // invalidate), which is what opens the one deliverable report.
        assertTrue(lifecycle.freezeForTerminalFailureReport(session.id))
        assertFalse("frozen, so not current", lifecycle.isCurrent(session.id))

        // A late platform callback from the broken handle must be dropped.
        assertFalse(
            stream.dispatch(session.id, SpeechEvent.Failure(SpeechError.UNKNOWN))
        )

        // The manager's own report must not be.
        assertTrue(
            stream.dispatchDeliverable(
                session.id,
                SpeechEvent.Failure(SpeechError.RECOGNIZER_START_FAILED)
            )
        )
        assertFalse("and it stays non-current", lifecycle.isCurrent(session.id))

        assertEquals("counted once, like a platform error", 1, lifecycle.consecutiveNonCancelErrors)
    }

    @Test
    fun `a contained boundary failure feeds the bounded recovery policy exactly like a platform error`() {
        // A-08 must not create a second, invisible recovery path. Three contained
        // failures then one explicit start has to behave exactly like three
        // platform-reported failures: one recreation, consumed once.
        var recoveries = 0
        val lifecycle = SpeechSessionLifecycle(onRecognizerRecovery = { recoveries++ })
        val stream = SessionSpeechEventStream(lifecycle, extraBufferCapacity = 8)

        repeat(SpeechSessionLifecycle.RECOVERY_FAILURE_THRESHOLD) {
            val session = lifecycle.startSession()
            lifecycle.freezeForTerminalFailureReport(session.id)
            stream.dispatchDeliverable(
                session.id,
                SpeechEvent.Failure(SpeechError.RECOGNIZER_START_FAILED)
            )
        }

        assertEquals(
            "threshold reached, so the next start recreates",
            SpeechSessionLifecycle.RECOVERY_FAILURE_THRESHOLD,
            lifecycle.consecutiveNonCancelErrors
        )

        val recovered = lifecycle.startSession()
        assertTrue("the next explicit start recreates once", recovered.recreatedRecognizer)
        assertEquals(1, recoveries)
        assertEquals("and the counter resets", 0, lifecycle.consecutiveNonCancelErrors)

        val after = lifecycle.startSession()
        assertFalse("recovery is consumed exactly once", after.recreatedRecognizer)
        assertEquals(1, recoveries)
    }

    @Test
    fun `a contained failure cannot be reported twice for the same session`() {
        // "One failure -> exactly one history row" starts here: the stream refuses a
        // second terminal report for a session it has already served, so a
        // double-emit bug in the manager cannot become a duplicate row.
        val lifecycle = SpeechSessionLifecycle()
        val stream = SessionSpeechEventStream(lifecycle, extraBufferCapacity = 8)

        val session = lifecycle.startSession()
        lifecycle.freezeForTerminalFailureReport(session.id)

        assertTrue(stream.dispatchDeliverable(session.id, SpeechEvent.Failure(SpeechError.RECOGNIZER_START_FAILED)))
        assertFalse(
            "a second report for the same session is refused",
            stream.dispatchDeliverable(session.id, SpeechEvent.Failure(SpeechError.RECOGNIZER_START_FAILED))
        )
        assertEquals("and it was counted once", 1, lifecycle.consecutiveNonCancelErrors)
    }

    @Test
    fun `a creation failure inside the recovery callback is captured, not propagated`() {
        // THE THIRD GUARDED SITE. Once the threshold trips, the next explicit start
        // runs the recreation inside `startSession()`, before any containment in
        // `startListening`. The callback must therefore capture the exception
        // instead of letting it escape — otherwise a device that fails three times
        // crashes on the fourth tap, exactly when the safety net should engage.
        var creationAttempts = 0
        val captured = mutableListOf<RuntimeException>()
        val lifecycle = SpeechSessionLifecycle(
            onRecognizerRecovery = {
                creationAttempts++
                try {
                    throw IllegalStateException("vendor refused to rebind")
                } catch (vendorFailure: RuntimeException) {
                    captured += vendorFailure
                }
            }
        )

        repeat(SpeechSessionLifecycle.RECOVERY_FAILURE_THRESHOLD) {
            val session = lifecycle.startSession()
            lifecycle.freezeForTerminalFailureReport(session.id)
        }

        val recovered = lifecycle.startSession()

        assertTrue("the threshold really did trigger a recreation", recovered.recreatedRecognizer)
        assertEquals(1, creationAttempts)
        assertEquals("the vendor failure was captured, not thrown", 1, captured.size)
        assertEquals(
            "and it classifies as a start failure, not 'service unavailable'",
            SpeechError.RECOGNIZER_START_FAILED,
            boundaryFailureFor(RecognizerBoundaryCall.Create(detail = "recovery"), captured.single())
        )
    }

    @Test
    fun `cancellation thrown by a recovery callback is still propagated`() {
        // The recovery path must obey the same project rule as the main one.
        val lifecycle = SpeechSessionLifecycle(
            onRecognizerRecovery = { throw CancellationException("teardown") }
        )
        repeat(SpeechSessionLifecycle.RECOVERY_FAILURE_THRESHOLD) {
            val session = lifecycle.startSession()
            lifecycle.freezeForTerminalFailureReport(session.id)
        }

        var propagated: Throwable? = null
        try {
            lifecycle.startSession()
        } catch (cancellation: CancellationException) {
            propagated = cancellation
        }
        assertTrue(propagated is CancellationException)
    }

    @Test
    fun `a report for a session the user CANCELLED stays silent`() {
        // A defect found while auditing this very change, now pinned. The first
        // version of this feature invalidated the session and then re-opened its
        // deliverable slot. Those two steps inspect the ids that CANCELLATION also
        // clears, so they could not tell "the boundary just failed this live
        // session" from "the user cancelled this session earlier" — and a late
        // report resurrected a session the user had deliberately abandoned.
        // Freezing requires the session to still be live, which is the pre-A-08
        // isCurrent guard, expressed atomically.
        val lifecycle = SpeechSessionLifecycle()
        val stream = SessionSpeechEventStream(lifecycle, extraBufferCapacity = 8)

        val session = lifecycle.startSession()
        assertTrue(lifecycle.cancel(session.id))

        assertFalse(
            "a cancelled session must not be frozen for a report",
            lifecycle.freezeForTerminalFailureReport(session.id)
        )
        assertFalse(
            "and nothing may be delivered for it",
            stream.dispatchDeliverable(session.id, SpeechEvent.Failure(SpeechError.UNKNOWN))
        )
        assertEquals("a cancelled session is not a failure", 0, lifecycle.consecutiveNonCancelErrors)
    }

    @Test
    fun `reporting a boundary failure does not block the NEXT session's report`() {
        // The second defect found while auditing this change. The original check
        // demanded `activeSessionId == null || activeSessionId == sessionId`, so a
        // previous failure's leftover deliverable id could refuse the next live
        // session's report — the second consecutive failure would have been silent,
        // which is exactly when the user most needs to be told.
        val lifecycle = SpeechSessionLifecycle()
        val stream = SessionSpeechEventStream(lifecycle, extraBufferCapacity = 8)

        repeat(2) { attempt ->
            val session = lifecycle.startSession()
            assertTrue(
                "attempt ${attempt + 1} must be reportable",
                lifecycle.freezeForTerminalFailureReport(session.id)
            )
            assertTrue(
                "attempt ${attempt + 1} must deliver",
                stream.dispatchDeliverable(
                    session.id,
                    SpeechEvent.Failure(SpeechError.RECOGNIZER_START_FAILED)
                )
            )
        }

        assertEquals("both counted", 2, lifecycle.consecutiveNonCancelErrors)
    }

    @Test
    fun `a stale report for an unrelated session is refused`() {
        val lifecycle = SpeechSessionLifecycle()
        val stream = SessionSpeechEventStream(lifecycle, extraBufferCapacity = 8)

        val live = lifecycle.startSession()
        assertFalse(
            "a different session must not hijack delivery",
            stream.dispatchDeliverable(live.id + 99, SpeechEvent.Failure(SpeechError.UNKNOWN))
        )
        assertTrue("the live session is untouched", lifecycle.isCurrent(live.id))
        assertEquals(0, lifecycle.consecutiveNonCancelErrors)
    }
}
