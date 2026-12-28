package com.example.aria.voice

import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map

/**
 * The recognizer's internal, session-tagged event queue.
 *
 * Session identity never enters the public [SpeechEvent] contract. It is retained
 * in the bounded buffer and checked again when each subscriber collects, which
 * drops a callback that was queued before cancellation or before a newer start.
 */
internal class SessionSpeechEventStream(
    private val lifecycle: SpeechSessionLifecycle,
    extraBufferCapacity: Int
) {

    private data class QueuedEvent(
        val sessionId: Long,
        val attemptId: Long?,
        val event: SpeechEvent,
        val terminalReport: Boolean = false
    )

    private val mutableEvents = MutableSharedFlow<QueuedEvent>(
        extraBufferCapacity = extraBufferCapacity,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )

    /*
     * A fallback keeps the user session id but replaces the recognizer attempt.
     * These two ids let the collection-time filter reject events that were
     * queued before that replacement, not just callbacks arriving afterwards.
     */
    private var attemptSessionId: Long? = null
    private var currentAttemptId: Long? = null
    private var deliverableAttemptId: Long? = null

    val events: Flow<SpeechEvent> = mutableEvents.asSharedFlow()
        .filter { queued ->
            if (queued.terminalReport) {
                // A-08 freezes callbacks before queuing its one report. The
                // report generation, not the consumed callback slot, gates it.
                lifecycle.isTerminalReportDeliverable(queued.sessionId)
            } else {
                val attemptId = queued.attemptId
                lifecycle.isDeliverable(queued.sessionId) &&
                    (attemptId == null || isAttemptDeliverable(queued.sessionId, attemptId))
            }
        }
        .map { it.event }

    /**
     * Starts the recognizer-attempt generation for a current user session.
     * Existing callers that do not use attempts retain the original behavior.
     */
    fun beginAttempt(sessionId: Long, attemptId: Long): Boolean {
        if (!lifecycle.isCurrent(sessionId)) return false
        if (attemptSessionId != sessionId) {
            attemptSessionId = sessionId
            currentAttemptId = null
            deliverableAttemptId = null
        }
        currentAttemptId = attemptId
        deliverableAttemptId = attemptId
        return true
    }

    /** Dispatches only current-session, current-attempt callbacks. */
    fun dispatchAttempt(sessionId: Long, attemptId: Long, event: SpeechEvent): Boolean {
        if (!lifecycle.isCurrent(sessionId)) return false
        if (attemptSessionId != sessionId || currentAttemptId != attemptId) return false
        return dispatch(sessionId, attemptId, event)
    }

    /** Dispatches only current-session callbacks while preserving identity in the queue. */
    fun dispatch(sessionId: Long, event: SpeechEvent): Boolean =
        dispatch(sessionId, attemptId = null, event = event)

    private fun dispatch(sessionId: Long, attemptId: Long?, event: SpeechEvent): Boolean =
        lifecycle.dispatch(sessionId, event) { accepted ->
            mutableEvents.tryEmit(QueuedEvent(sessionId, attemptId, accepted))
        }

    private fun isAttemptDeliverable(sessionId: Long, attemptId: Long): Boolean =
        attemptSessionId == sessionId && deliverableAttemptId == attemptId

    /**
     * PHASE A-08 — dispatches a terminal report for a session that has just been
     * invalidated on purpose.
     *
     * WHY A SEPARATE ENTRY POINT: when the platform throws while opening or
     * starting the recognizer, the manager invalidates the session FIRST so that
     * a half-created recognizer cannot deliver a late callback, and only then
     * reports what happened. Routing that report through [dispatch] would fail —
     * it requires a *current* session, and there deliberately is none any more —
     * so the one event that explains the failure would be dropped and the user
     * would get a silently dead microphone.
     *
     * WHY THIS IS STILL SAFE: the lifecycle freezes the session WITHOUT making it
     * current, so `isCurrent` stays false and every platform callback from the
     * failed handle is still rejected by [SpeechSessionLifecycle.dispatch]. Only
     * the terminal `Failure` takes this path, the freeze requires the session to
     * still be live (so a user-cancelled session stays silent), and the deliverable
     * slot is consumed as it is taken — so the manager cannot emit it twice. The
     * non-cancel error counter is bumped by the freeze, so A-08 failures count
     * towards the existing bounded-recovery policy exactly as a platform failure
     * does.
     *
     * @return false when the session was already cancelled (silent by design) or
     *   its one report has already been taken.
     */
    fun dispatchDeliverable(sessionId: Long, event: SpeechEvent): Boolean {
        if (!lifecycle.consumeDeliverable(sessionId)) return false
        mutableEvents.tryEmit(
            QueuedEvent(
                sessionId = sessionId,
                attemptId = null,
                event = event,
                terminalReport = true
            )
        )
        return true
    }
}
