package com.example.aria.voice

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.onStart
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

    @Test
    fun `a fallback attempt filters queued old callbacks without changing the user session`() = runTest {
        val lifecycle = SpeechSessionLifecycle()
        val stream = SessionSpeechEventStream(lifecycle, extraBufferCapacity = 8)
        val session = lifecycle.startSession()
        val collected = mutableListOf<SpeechEvent>()
        val subscribed = CompletableDeferred<Unit>()
        val collector = launch {
            stream.events.onStart { subscribed.complete(Unit) }.collect { collected += it }
        }
        runCurrent()
        assertTrue(subscribed.isCompleted)

        assertTrue(stream.beginAttempt(session.id, attemptId = 1L))
        assertTrue(stream.dispatchAttempt(session.id, 1L, SpeechEvent.PartialResult("old attempt")))
        assertTrue(stream.beginAttempt(session.id, attemptId = 2L))
        assertTrue("the fallback retains the user session id", lifecycle.isCurrent(session.id))
        assertFalse(stream.dispatchAttempt(session.id, 1L, SpeechEvent.FinalResult("stale")))
        assertTrue(stream.dispatchAttempt(session.id, 2L, SpeechEvent.FinalResult("current")))
        runCurrent()

        assertEquals(listOf(SpeechEvent.FinalResult("current")), collected)
        collector.cancel()
    }

    @Test
    fun `a frozen boundary report is delivered once after its callbacks are invalidated`() = runTest {
        val lifecycle = SpeechSessionLifecycle()
        val stream = SessionSpeechEventStream(lifecycle, extraBufferCapacity = 8)
        val session = lifecycle.startSession()
        val collected = mutableListOf<SpeechEvent>()
        val subscribed = CompletableDeferred<Unit>()
        val collector = launch {
            stream.events.onStart { subscribed.complete(Unit) }.collect { collected += it }
        }
        runCurrent()
        assertTrue(subscribed.isCompleted)
        val failure = SpeechEvent.Failure(
            SpeechError.RECOGNIZER_START_FAILED,
            boundaryContained = true
        )

        assertTrue(lifecycle.freezeForTerminalFailureReport(session.id))
        assertTrue(stream.dispatchDeliverable(session.id, failure))
        runCurrent()

        assertEquals(listOf(failure), collected)
        assertFalse(stream.dispatchDeliverable(session.id, failure))
        collector.cancel()
    }

    @Test
    fun `a queued boundary report is filtered when its session is cancelled`() = runTest {
        val lifecycle = SpeechSessionLifecycle()
        val stream = SessionSpeechEventStream(lifecycle, extraBufferCapacity = 8)
        val session = lifecycle.startSession()
        val collected = mutableListOf<SpeechEvent>()
        val subscribed = CompletableDeferred<Unit>()
        val collector = launch {
            stream.events.onStart { subscribed.complete(Unit) }.collect { collected += it }
        }
        runCurrent()
        assertTrue(subscribed.isCompleted)
        assertTrue(lifecycle.freezeForTerminalFailureReport(session.id))
        assertTrue(
            stream.dispatchDeliverable(
                session.id,
                SpeechEvent.Failure(SpeechError.RECOGNIZER_START_FAILED, boundaryContained = true)
            )
        )

        assertTrue(lifecycle.cancel(session.id))
        runCurrent()

        assertTrue(collected.isEmpty())
        collector.cancel()
    }
}
