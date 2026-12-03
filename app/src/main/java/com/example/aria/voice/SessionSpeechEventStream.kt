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
}
