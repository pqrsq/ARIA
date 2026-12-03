package com.example.aria.voice

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SessionSpeechEventStreamTest {

    @Test
    fun `queued old callbacks are filtered after cancel and a new start`() = runTest {
        val lifecycle = SpeechSessionLifecycle()
        val stream = SessionSpeechEventStream(lifecycle, extraBufferCapacity = 8)
        val collected = mutableListOf<SpeechEvent>()
        val resumeCollector = CompletableDeferred<Unit>()
        val collector = launch(UnconfinedTestDispatcher(testScheduler)) {
            stream.events.collect { event ->
                collected += event
                if (event == SpeechEvent.ReadyForSpeech) resumeCollector.await()
            }
        }

        val cancelled = lifecycle.startSession()
        assertTrue(stream.dispatch(cancelled.id, SpeechEvent.ReadyForSpeech))
        assertTrue(stream.dispatch(cancelled.id, SpeechEvent.PartialResult("stale partial")))
        assertTrue(stream.dispatch(cancelled.id, SpeechEvent.FinalResult("stale final")))

        // A final callback may already be queued when the owner cancels. It must
        // still be discarded if collection resumes only after cancellation.
        assertTrue(lifecycle.cancel(cancelled.id))
        assertFalse(stream.dispatch(cancelled.id, SpeechEvent.Failure(SpeechError.UNKNOWN)))
        val current = lifecycle.startSession()
        assertFalse(stream.dispatch(cancelled.id, SpeechEvent.Failure(SpeechError.UNKNOWN)))
        assertTrue(stream.dispatch(current.id, SpeechEvent.FinalResult("current final")))

        resumeCollector.complete(Unit)
        runCurrent()

        assertEquals(
            listOf(
                SpeechEvent.ReadyForSpeech,
                SpeechEvent.FinalResult("current final")
            ),
            collected
        )
        assertEquals(0, lifecycle.consecutiveNonCancelErrors)
        collector.cancel()
    }
}
