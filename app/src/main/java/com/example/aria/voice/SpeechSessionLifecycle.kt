package com.example.aria.voice

/**
 * Android-free identity and recovery policy for the application's recognizer.
 *
 * One monotonically increasing id is allocated for every user start, regardless
 * of build type. A callback may reach the event stream only while its id is the
 * active session. Cancellation invalidates that id immediately; stop deliberately
 * leaves it active so the recognizer's own final result can still be delivered.
 *
 * Three consecutive, non-cancel failure events request exactly one recognizer
 * recreation on the next call to [startSession]. No retry is scheduled here.
 */
internal class SpeechSessionLifecycle(
    private val onRecognizerRecovery: () -> Unit = {},
    private val recoveryFailureThreshold: Int = RECOVERY_FAILURE_THRESHOLD
) {

    init {
        require(recoveryFailureThreshold > 0) { "Recovery threshold must be positive" }
    }

    internal data class StartedSession(
        val id: Long,
        val recreatedRecognizer: Boolean
    )

    private var sessionCounter = 0L

    var activeSessionId: Long? = null
        private set

    /** Session whose already-queued events are still eligible for collection. */
    private var deliverableSessionId: Long? = null

    /**
     * Session owed one A-08 terminal report after its callbacks were frozen.
     * This is separate from [deliverableSessionId], which is consumed when the
     * report is queued; the report must remain collectable without making any
     * platform callback current again.
     */
    private var terminalReportSessionId: Long? = null

    var consecutiveNonCancelErrors: Int = 0
        private set

    /** Begins a new session and consumes a pending recovery exactly once. */
    fun startSession(): StartedSession {
        // A newer user session supersedes any undelivered report from the old one.
        terminalReportSessionId = null
        val recreate = consecutiveNonCancelErrors >= recoveryFailureThreshold
        if (recreate) consecutiveNonCancelErrors = 0

        val id = ++sessionCounter
        activeSessionId = id
        deliverableSessionId = id
        if (recreate) onRecognizerRecovery()
        return StartedSession(id = id, recreatedRecognizer = recreate)
    }

    fun isCurrent(sessionId: Long): Boolean = activeSessionId == sessionId

    /** Invalidates callbacks before the platform cancel call can post a late error. */
    fun cancel(sessionId: Long): Boolean {
        if (
            activeSessionId != sessionId &&
            deliverableSessionId != sessionId &&
            terminalReportSessionId != sessionId
        ) {
            return false
        }
        if (activeSessionId == sessionId) activeSessionId = null
        if (deliverableSessionId == sessionId) deliverableSessionId = null
        if (terminalReportSessionId == sessionId) terminalReportSessionId = null
        return true
    }

    /** Stop requests a final result; unlike cancel, it must retain session identity. */
    fun stop(sessionId: Long): Boolean = isCurrent(sessionId)

    /** Filter point for values that were queued before cancellation or a newer start. */
    fun isDeliverable(sessionId: Long): Boolean = deliverableSessionId == sessionId

    /** Whether one queued A-08 terminal report still belongs to a live report generation. */
    fun isTerminalReportDeliverable(sessionId: Long): Boolean = terminalReportSessionId == sessionId

    /**
     * Routes a callback only if it belongs to the current session. Terminal events
     * close the session before the sink is called, so any subsequent callback from
     * that listener is rejected.
     */
    fun dispatch(
        sessionId: Long,
        event: SpeechEvent,
        sink: (SpeechEvent) -> Unit
    ): Boolean {
        if (!isCurrent(sessionId)) return false

        when (event) {
            is SpeechEvent.Failure -> {
                activeSessionId = null
                consecutiveNonCancelErrors++
            }
            is SpeechEvent.FinalResult -> {
                activeSessionId = null
                consecutiveNonCancelErrors = 0
            }
            else -> Unit
        }

        sink(event)
        return true
    }

    /**
     * PHASE A-08 — freezes a LIVE session so its one terminal failure can be
     * reported, and counts that failure.
     *
     * WHY THIS REPLACED A simpler "invalidate, then mark deliverable" pair: those
     * two steps inspect ids that are ALSO what cancellation clears, so the pair
     * could not tell "invalidated a moment ago by the boundary" from "the user
     * cancelled this session earlier". A late report could therefore resurrect a
     * session the user had deliberately abandoned.
     *
     * Requiring `activeSessionId == sessionId` makes the transition atomic and
     * unambiguous: only a session that is still live can be frozen. Cancellation
     * already cleared `activeSessionId`, so a cancelled session can never be
     * frozen, and the report is silently dropped — which is the pre-A-08
     * `isCurrent` guard's exact behaviour.
     *
     * The session is deliberately NOT made current again: `isCurrent` stays false,
     * so every platform callback from a half-created recognizer is still rejected.
     * Only the deliverable slot is opened, and [consumeDeliverable] closes it as
     * soon as the report is taken.
     *
     * @return false when the session is not the live one, so a stale caller cannot
     *   resurrect a session or double-count it.
     */
    fun freezeForTerminalFailureReport(sessionId: Long): Boolean {
        if (activeSessionId != sessionId) return false
        activeSessionId = null
        deliverableSessionId = sessionId
        terminalReportSessionId = sessionId
        consecutiveNonCancelErrors++
        return true
    }

    /**
     * PHASE A-08 — takes the single terminal report a frozen session is owed.
     *
     * Exactly-once by construction: the slot is cleared as it is read, so a second
     * report for the same session finds nothing. This is what makes "one failure →
     * one history row" structural rather than a promise.
     */
    fun consumeDeliverable(sessionId: Long): Boolean {
        if (deliverableSessionId != sessionId) return false
        deliverableSessionId = null
        return true
    }

    /** Application teardown invalidates any callback still in flight. */
    fun invalidateCurrent() {
        activeSessionId = null
        deliverableSessionId = null
        terminalReportSessionId = null
    }

    companion object {
        const val RECOVERY_FAILURE_THRESHOLD = 3
    }
}
