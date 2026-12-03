package com.example.aria.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SpeechSessionLifecycleTest {

    @Test
    fun `cancel drops a late client error before another session starts`() {
        val lifecycle = SpeechSessionLifecycle()
        val first = lifecycle.startSession()
        val delivered = mutableListOf<SpeechEvent>()

        assertTrue(lifecycle.cancel(first.id))
        assertFalse(
            lifecycle.dispatch(first.id, SpeechEvent.Failure(SpeechError.UNKNOWN), { delivered.add(it) })
        )

        assertTrue(delivered.isEmpty())
        assertEquals(0, lifecycle.consecutiveNonCancelErrors)
    }

    @Test
    fun `cancelled client error stays silent after a new session starts`() {
        val lifecycle = SpeechSessionLifecycle()
        val cancelled = lifecycle.startSession()
        lifecycle.cancel(cancelled.id)
        val current = lifecycle.startSession()
        val delivered = mutableListOf<SpeechEvent>()

        assertFalse(
            lifecycle.dispatch(
                cancelled.id,
                SpeechEvent.Failure(SpeechError.UNKNOWN),
                { delivered.add(it) }
            )
        )
        assertTrue(lifecycle.dispatch(current.id, SpeechEvent.ReadyForSpeech, { delivered.add(it) }))

        assertEquals(listOf(SpeechEvent.ReadyForSpeech), delivered)
        assertEquals(0, lifecycle.consecutiveNonCancelErrors)
        assertTrue(lifecycle.isCurrent(current.id))
    }

    @Test
    fun `old partial and final are rejected while current final is accepted`() {
        val lifecycle = SpeechSessionLifecycle()
        val old = lifecycle.startSession()
        val delivered = mutableListOf<SpeechEvent>()
        assertTrue(lifecycle.dispatch(old.id, SpeechEvent.ReadyForSpeech, { delivered.add(it) }))
        assertTrue(lifecycle.isDeliverable(old.id))
        delivered.clear() // Models the event being queued before a collector resumes.
        lifecycle.cancel(old.id)
        val current = lifecycle.startSession()
        assertTrue(current.id > old.id)
        assertFalse(lifecycle.isDeliverable(old.id))

        assertFalse(
            lifecycle.dispatch(old.id, SpeechEvent.PartialResult("stale"), { delivered.add(it) })
        )
        assertFalse(
            lifecycle.dispatch(old.id, SpeechEvent.FinalResult("stale command"), { delivered.add(it) })
        )
        assertTrue(
            lifecycle.dispatch(current.id, SpeechEvent.FinalResult("current command"), { delivered.add(it) })
        )

        assertEquals(listOf(SpeechEvent.FinalResult("current command")), delivered)
        assertFalse(lifecycle.isCurrent(current.id))
    }

    @Test
    fun `stop preserves its own session so its final transcript is delivered`() {
        val lifecycle = SpeechSessionLifecycle()
        val session = lifecycle.startSession()
        val delivered = mutableListOf<SpeechEvent>()

        assertTrue(lifecycle.stop(session.id))
        assertTrue(
            lifecycle.dispatch(session.id, SpeechEvent.FinalResult("stop final"), { delivered.add(it) })
        )

        assertEquals(listOf(SpeechEvent.FinalResult("stop final")), delivered)
    }

    @Test
    fun `third consecutive non-cancel error requests one recovery on the next start`() {
        var destroyCount = 0
        var createCount = 0
        val lifecycle = SpeechSessionLifecycle(
            onRecognizerRecovery = {
                destroyCount++
                createCount++
            }
        )

        repeat(SpeechSessionLifecycle.RECOVERY_FAILURE_THRESHOLD) {
            val session = lifecycle.startSession()
            assertFalse(session.recreatedRecognizer)
            assertTrue(
                lifecycle.dispatch(
                    session.id,
                    SpeechEvent.Failure(SpeechError.UNKNOWN),
                    {}
                )
            )
        }

        assertEquals(0, destroyCount)
        assertEquals(0, createCount)
        val recovered = lifecycle.startSession()
        assertTrue(recovered.recreatedRecognizer)
        assertEquals(1, destroyCount)
        assertEquals(1, createCount)

        val delivered = mutableListOf<SpeechEvent>()
        assertTrue(lifecycle.dispatch(recovered.id, SpeechEvent.ReadyForSpeech, { delivered.add(it) }))
        assertTrue(
            lifecycle.dispatch(recovered.id, SpeechEvent.FinalResult("works after recovery"), { delivered.add(it) })
        )
        assertEquals(
            listOf(SpeechEvent.ReadyForSpeech, SpeechEvent.FinalResult("works after recovery")),
            delivered
        )

        val ordinaryNextStart = lifecycle.startSession()
        assertFalse(ordinaryNextStart.recreatedRecognizer)
        assertEquals(1, destroyCount)
        assertEquals(1, createCount)
    }

    @Test
    fun `accepted final result resets the consecutive error count`() {
        val lifecycle = SpeechSessionLifecycle()
        repeat(2) {
            val failed = lifecycle.startSession()
            lifecycle.dispatch(failed.id, SpeechEvent.Failure(SpeechError.UNKNOWN), {})
        }

        val successful = lifecycle.startSession()
        assertTrue(lifecycle.dispatch(successful.id, SpeechEvent.FinalResult("ok"), {}))
        assertEquals(0, lifecycle.consecutiveNonCancelErrors)

        val afterSuccess = lifecycle.startSession()
        assertFalse(afterSuccess.recreatedRecognizer)
    }
}
