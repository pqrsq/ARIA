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

    var consecutiveNonCancelErrors: Int = 0
        private set

    /** Begins a new session and consumes a pending recovery exactly once. */
    fun startSession(): StartedSession {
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
        if (activeSessionId != sessionId && deliverableSessionId != sessionId) return false
        if (activeSessionId == sessionId) activeSessionId = null
        if (deliverableSessionId == sessionId) deliverableSessionId = null
        return true
    }

    /** Stop requests a final result; unlike cancel, it must retain session identity. */
    fun stop(sessionId: Long): Boolean = isCurrent(sessionId)

    /** Filter point for values that were queued before cancellation or a newer start. */
    fun isDeliverable(sessionId: Long): Boolean = deliverableSessionId == sessionId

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
     * PHASE A-08 — re-opens delivery for a session that was invalidated on
     * purpose so its ONE terminal failure can be reported, while keeping the
     * session non-current.
     *
     * WHY BOTH HALVES: `isCurrent` must stay false, because a half-created
     * recognizer may still post callbacks and every one of them has to be
     * rejected. But the failure itself is not a callback — it is the manager
     * explaining why the microphone never opened — so it has to remain
     * deliverable. The failure is also counted here, so A-08 containment feeds
     * the same consecutive-failure recovery as a platform-reported error and
     * does not create a second, invisible recovery path.
     *
     * @return false when the session is not the one that just failed, so a
     *   stale caller cannot resurrect a session or double-count it.
     */
    fun markDeliverableAndCountFailure(sessionId: Long): Boolean {
        if (deliverableSessionId == sessionId) return false
        if (activeSessionId != null && activeSessionId != sessionId) return false
        deliverableSessionId = sessionId
        consecutiveNonCancelErrors++
        return true
    }

    /** Application teardown invalidates any callback still in flight. */
    fun invalidateCurrent() {
        activeSessionId = null
        deliverableSessionId = null
    }

    companion object {
        const val RECOVERY_FAILURE_THRESHOLD = 3
    }
}
