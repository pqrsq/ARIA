package com.example.aria.voice

/**
 * Android platform error values used by the narrow capability fallback.
 *
 * These are numeric values rather than references to API-33 fields so the
 * runtime mapping remains safe on every supported API level (minSdk 26).
 * ERROR_LANGUAGE_NOT_SUPPORTED was added in API 33; ERROR_LANGUAGE_UNAVAILABLE
 * is handled by the same numeric mapping when a vendor reports it.
 */
internal const val PLATFORM_ERROR_LANGUAGE_NOT_SUPPORTED = 12
internal const val PLATFORM_ERROR_LANGUAGE_UNAVAILABLE = 13

/** One recognizer attempt inside a user-initiated speech session. */
internal data class RecognizerAttempt(
    val id: Long,
    val path: RecognizerChoice
)

/**
 * The complete, deliberately narrow runtime capability-error policy.
 *
 * A user start owns one session id. An attempt id additionally identifies the
 * recognizer handle used for that start, so a late callback from the old
 * on-device handle cannot trigger another fallback. Only an active on-device
 * attempt reporting platform error 12 or 13 may request one system attempt.
 * The request is consumed before any platform call is made; a second error,
 * including one from the system attempt, can never request another fallback.
 *
 * This class makes no Android calls and does not itself restart recognition.
 * The manager remains responsible for containment, cancellation, listener
 * registration, and delivery of the resulting typed events.
 */
internal class RecognizerCapabilityFallback {

    private var sessionId: Long? = null
    private var currentAttemptId: Long? = null
    private var currentPath: RecognizerChoice? = null
    private var systemRetryUsed = false
    private var nextAttemptId = 0L

    /** Starts an attempt and resets the one-retry budget only for a new user session. */
    fun startAttempt(sessionId: Long, path: RecognizerChoice): RecognizerAttempt {
        if (this.sessionId != sessionId) {
            this.sessionId = sessionId
            systemRetryUsed = false
        }
        val attempt = RecognizerAttempt(++nextAttemptId, path)
        currentAttemptId = attempt.id
        currentPath = path
        return attempt
    }

    /** Whether both the user session and the recognizer attempt are still current. */
    fun isCurrentAttempt(sessionId: Long, attempt: RecognizerAttempt): Boolean =
        this.sessionId == sessionId && currentAttemptId == attempt.id

    /**
     * Returns true exactly once for an active on-device 12/13 failure.
     * All other codes, the system path, stale attempts, and a used retry budget
     * return false without changing the policy state.
     */
    fun shouldRetrySystem(
        sessionId: Long,
        attempt: RecognizerAttempt,
        platformErrorCode: Int
    ): Boolean {
        if (!isCurrentAttempt(sessionId, attempt)) return false
        if (currentPath != RecognizerChoice.ON_DEVICE || systemRetryUsed) return false
        if (platformErrorCode != PLATFORM_ERROR_LANGUAGE_NOT_SUPPORTED &&
            platformErrorCode != PLATFORM_ERROR_LANGUAGE_UNAVAILABLE
        ) {
            return false
        }
        systemRetryUsed = true
        return true
    }
}
