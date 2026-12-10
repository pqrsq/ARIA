package com.example.aria.voice

import kotlinx.coroutines.flow.Flow

/**
 * Test double for [SpeechRecognizerManager].
 *
 * This fake uses the same Android-free session gate as the production manager,
 * so tests can deliver a callback from an earlier session after cancel/restart.
 */
class FakeSpeechRecognizerManager : SpeechRecognizerManager {

    private val sessionLifecycle = SpeechSessionLifecycle()
    private val sessionEvents = SessionSpeechEventStream(sessionLifecycle, extraBufferCapacity = 16)
    override val events: Flow<SpeechEvent> = sessionEvents.events

    private var released = false

    /** Flip to simulate a device with no speech service installed. */
    var recognitionAvailable: Boolean = true

    var startCount: Int = 0
        private set
    var stopCount: Int = 0
        private set
    var cancelCount: Int = 0
        private set
    var releaseCount: Int = 0
        private set

    val currentSessionId: Long?
        get() = sessionLifecycle.activeSessionId

    override fun isRecognitionAvailable(): Boolean = recognitionAvailable

    /**
     * PHASE A-11 — see [FakeTextToSpeechManager.callLog]: the same list instance is
     * shared by both fakes so a test can assert that TTS was stopped *before* the
     * recogniser started, rather than checking two counters and hoping.
     */
    var callLog: MutableList<String>? = null

    override fun startListening() {
        if (released) return
        sessionLifecycle.startSession()
        startCount++
        callLog?.add("speech.start")
    }

    override fun stopListening() {
        if (released) return
        val sessionId = sessionLifecycle.activeSessionId ?: return
        if (sessionLifecycle.stop(sessionId)) stopCount++
    }

    override fun cancel() {
        if (released) return
        cancelCount++
        val activeSessionId = sessionLifecycle.activeSessionId
        if (activeSessionId == null) sessionLifecycle.invalidateCurrent()
        else sessionLifecycle.cancel(activeSessionId)
    }

    override fun release() {
        releaseCount++
        released = true
        sessionLifecycle.invalidateCurrent()
    }

    /** Plays an event for the active session, as if it came from the platform. */
    fun emit(event: SpeechEvent) {
        val sessionId = checkNotNull(sessionLifecycle.activeSessionId) {
            "Start a test session before emitting $event"
        }
        emitForSession(sessionId, event)
    }

    /** Delivers a callback only if the supplied recognition generation is current. */
    fun emitForSession(sessionId: Long, event: SpeechEvent): Boolean =
        sessionEvents.dispatch(sessionId, event)

    /** Plays a complete, successful session. */
    fun emitSuccessfulSession(transcript: String) {
        emit(SpeechEvent.ReadyForSpeech)
        emit(SpeechEvent.PartialResult(transcript.take(transcript.length / 2)))
        emit(SpeechEvent.PartialResult(transcript))
        emit(SpeechEvent.EndOfSpeech)
        emit(SpeechEvent.FinalResult(transcript))
    }
}
