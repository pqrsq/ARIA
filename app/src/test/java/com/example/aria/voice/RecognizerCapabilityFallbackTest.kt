package com.example.aria.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** JVM policy tests; no Android recognizer or SDK is needed for these decisions. */
class RecognizerCapabilityFallbackTest {

    private fun attempt(
        policy: RecognizerCapabilityFallback,
        sessionId: Long = 1L,
        path: RecognizerChoice = RecognizerChoice.ON_DEVICE
    ): RecognizerAttempt = policy.startAttempt(sessionId, path)

    @Test
    fun `on device error 12 permits exactly one system retry in the same session`() {
        val policy = RecognizerCapabilityFallback()
        val sessionId = 41L
        val onDevice = attempt(policy, sessionId)
        var systemAttempts = 0

        val system = checkNotNull(
            if (policy.shouldRetrySystem(sessionId, onDevice, PLATFORM_ERROR_LANGUAGE_NOT_SUPPORTED)) {
                systemAttempts++
                attempt(policy, sessionId, RecognizerChoice.SYSTEM)
            } else {
                null
            }
        )

        assertEquals(1, systemAttempts)
        assertTrue(policy.isCurrentAttempt(sessionId, system))
        assertEquals(RecognizerChoice.SYSTEM, system.path)
        assertTrue(system.id > onDevice.id)
        assertFalse(policy.shouldRetrySystem(sessionId, system, 12))
        assertFalse(policy.shouldRetrySystem(sessionId, onDevice, 12))
        assertEquals(1, systemAttempts)
    }

    @Test
    fun `on device error 13 has the same single retry bound`() {
        val policy = RecognizerCapabilityFallback()
        val onDevice = attempt(policy)

        assertTrue(policy.shouldRetrySystem(1L, onDevice, PLATFORM_ERROR_LANGUAGE_UNAVAILABLE))
        val system = attempt(policy, path = RecognizerChoice.SYSTEM)

        assertFalse(policy.shouldRetrySystem(1L, system, PLATFORM_ERROR_LANGUAGE_UNAVAILABLE))
        assertFalse(policy.shouldRetrySystem(1L, onDevice, PLATFORM_ERROR_LANGUAGE_UNAVAILABLE))
    }

    @Test
    fun `ordinary recognition errors never consume or trigger a retry`() {
        val ordinaryErrors = listOf(1, 2, 3, 4, 6, 7, 8, 9, 14) // NO_MATCH, NETWORK,
            // AUDIO, SERVER, SPEECH_TIMEOUT, RECOGNIZER_BUSY, CLIENT,
            // INSUFFICIENT_PERMISSIONS, NETWORK_TIMEOUT
        ordinaryErrors.forEach { code ->
            val policy = RecognizerCapabilityFallback()
            val onDevice = attempt(policy)

            assertFalse("platform error $code must not retry", policy.shouldRetrySystem(1L, onDevice, code))
            assertTrue(policy.isCurrentAttempt(1L, onDevice))
        }
    }

    @Test
    fun `system path capability errors fail without another fallback`() {
        listOf(12, 13).forEach { code ->
            val policy = RecognizerCapabilityFallback()
            val system = attempt(policy, path = RecognizerChoice.SYSTEM)

            assertFalse(policy.shouldRetrySystem(1L, system, code))
            assertTrue(policy.isCurrentAttempt(1L, system))
        }
    }

    @Test
    fun `system error 12 becomes one truthful terminal failure`() {
        val lifecycle = SpeechSessionLifecycle()
        val stream = SessionSpeechEventStream(lifecycle, extraBufferCapacity = 8)
        val session = lifecycle.startSession()
        val policy = RecognizerCapabilityFallback()
        val system = attempt(policy, session.id, RecognizerChoice.SYSTEM)
        assertTrue(stream.beginAttempt(session.id, system.id))
        val error = speechErrorFromPlatformCode(12)

        assertEquals(SpeechError.LANGUAGE_NOT_SUPPORTED, error)
        assertTrue(stream.dispatchAttempt(session.id, system.id, SpeechEvent.Failure(error)))
        assertFalse(lifecycle.isCurrent(session.id))
        assertEquals(1, lifecycle.consecutiveNonCancelErrors)
        assertFalse(policy.shouldRetrySystem(session.id, system, 12))
    }

    @Test
    fun `a failed system retry emits one failure and cannot cause a third attempt`() {
        val lifecycle = SpeechSessionLifecycle()
        val stream = SessionSpeechEventStream(lifecycle, extraBufferCapacity = 8)
        val session = lifecycle.startSession()
        val policy = RecognizerCapabilityFallback()
        val onDevice = attempt(policy, session.id)
        assertTrue(stream.beginAttempt(session.id, onDevice.id))
        assertTrue(policy.shouldRetrySystem(session.id, onDevice, 12))
        val system = attempt(policy, session.id, RecognizerChoice.SYSTEM)
        assertTrue(stream.beginAttempt(session.id, system.id))
        assertTrue(
            stream.dispatchAttempt(
                session.id,
                system.id,
                SpeechEvent.RecognizerFallback(
                    SpeechError.LANGUAGE_NOT_SUPPORTED,
                    RecognizerChoice.ON_DEVICE,
                    RecognizerChoice.SYSTEM
                )
            )
        )
        assertTrue(lifecycle.isCurrent(session.id))

        assertTrue(
            stream.dispatchAttempt(
                session.id,
                system.id,
                SpeechEvent.Failure(SpeechError.LANGUAGE_UNAVAILABLE)
            )
        )
        assertEquals(1, lifecycle.consecutiveNonCancelErrors)
        assertFalse(lifecycle.isCurrent(session.id))
        assertFalse(stream.dispatchAttempt(session.id, system.id, SpeechEvent.Failure(SpeechError.UNKNOWN)))
        assertFalse(policy.shouldRetrySystem(session.id, system, 13))
        assertFalse(policy.shouldRetrySystem(session.id, onDevice, 12))
    }

    @Test
    fun `a stale attempt cannot spend the next session retry budget`() {
        val policy = RecognizerCapabilityFallback()
        val firstSession = 1L
        val old = attempt(policy, firstSession)
        assertTrue(policy.shouldRetrySystem(firstSession, old, 12))
        attempt(policy, firstSession, RecognizerChoice.SYSTEM)

        val secondSession = 2L
        val current = attempt(policy, secondSession)
        assertFalse(policy.shouldRetrySystem(firstSession, old, 12))
        assertTrue(policy.shouldRetrySystem(secondSession, current, 12))
    }
}
