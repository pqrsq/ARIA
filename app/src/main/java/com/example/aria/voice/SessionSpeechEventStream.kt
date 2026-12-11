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

    private data class QueuedEvent(val sessionId: Long, val event: SpeechEvent)

    private val mutableEvents = MutableSharedFlow<QueuedEvent>(
        extraBufferCapacity = extraBufferCapacity,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )

    val events: Flow<SpeechEvent> = mutableEvents.asSharedFlow()
        .filter { lifecycle.isDeliverable(it.sessionId) }
        .map { it.event }

    /** Dispatches only current-session callbacks while preserving identity in the queue. */
    fun dispatch(sessionId: Long, event: SpeechEvent): Boolean =
        lifecycle.dispatch(sessionId, event) { accepted ->
            mutableEvents.tryEmit(QueuedEvent(sessionId, accepted))
        }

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
     * WHY THIS IS STILL SAFE: it marks the session deliverable without making it
     * current, so `isCurrent` stays false and every platform callback from the
     * failed handle is still rejected by [SpeechSessionLifecycle.dispatch]. Only
     * the terminal `Failure` takes this path, and the manager emits it exactly
     * once per failed start. The lifecycle's non-cancel error counter is bumped
     * explicitly, so A-08 failures count towards the existing bounded-recovery
     * policy exactly as a platform-reported failure does.
     */
    fun dispatchDeliverable(sessionId: Long, event: SpeechEvent): Boolean {
        if (!lifecycle.markDeliverableAndCountFailure(sessionId)) return false
        mutableEvents.tryEmit(QueuedEvent(sessionId, event))
        return true
    }
}
