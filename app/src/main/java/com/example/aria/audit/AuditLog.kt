package com.example.aria.audit

import com.example.aria.actions.Assurance
import com.example.aria.ui.InputSource
import com.example.aria.voice.SpeechError
import com.example.aria.voice.TtsError

/**
 * The durable record of a decision or dispatch made by ARIA itself.
 *
 * This is deliberately not a security/audit trail for the device. It contains
 * only facts already present in the assistant pipeline; it does not inspect
 * other apps, packages, permissions, network traffic, or files outside ARIA's
 * app-private sandbox.
 */
data class AuditEntry(
    /** Assigned by [AuditLog.append]; zero is the caller's placeholder. */
    val id: Long,
    val timestampMillis: Long,
    val event: AuditEvent,
    val source: InputSource,
    /** The original transcript/typed text, or the existing no-speech sentinel. */
    val rawText: String,
    val commandType: String = AuditEntry.NO_COMMAND,
    val resultType: AuditResultType? = null,
    val assurance: Assurance? = null,
    /**
     * True when ARIA entered the action-executor dispatch path for a command
     * capable of a side effect. It is an attempt marker, never proof that
     * another app completed an effect or that a downstream result occurred.
     */
    val sideEffectDispatched: Boolean = false,
    val message: String = "",
    /** The actual gate/choice answer when it came from voice or text; null for a button/timeout. */
    val decisionText: String? = null,
    val speechError: SpeechError? = null,
    val ttsError: TtsError? = null,
    val boundaryContained: Boolean = false
) {
    /** Alias matching the existing history vocabulary. */
    val rawSpeech: String get() = rawText

    /** The gate/choice decision represented by [event], or NONE for other events. */
    val decision: AuditDecision
        get() = when (event) {
            AuditEvent.GATE_OPENED, AuditEvent.CHOICE_OPENED -> AuditDecision.OPENED
            AuditEvent.GATE_CONFIRMED -> AuditDecision.CONFIRMED
            AuditEvent.GATE_CANCELLED, AuditEvent.CHOICE_CANCELLED -> AuditDecision.CANCELLED
            AuditEvent.GATE_TIMED_OUT, AuditEvent.CHOICE_TIMED_OUT -> AuditDecision.TIMED_OUT
            AuditEvent.GATE_SUPERSEDED, AuditEvent.CHOICE_SUPERSEDED -> AuditDecision.SUPERSEDED
            AuditEvent.CHOICE_SELECTED -> AuditDecision.SELECTED
            else -> AuditDecision.NONE
        }

    companion object {
        const val NO_COMMAND: String = "NO_COMMAND_YET"
    }
}

/** One decision/dispatch event. A gate or choice can have several events over its lifetime. */
enum class AuditEvent {
    COMMAND,
    GATE_OPENED,
    GATE_CONFIRMED,
    GATE_CANCELLED,
    GATE_TIMED_OUT,
    GATE_SUPERSEDED,
    CHOICE_OPENED,
    CHOICE_SELECTED,
    CHOICE_CANCELLED,
    CHOICE_TIMED_OUT,
    CHOICE_SUPERSEDED,
    SPEECH_FAILURE,
    BOUNDARY_FAILURE,
    SPEECH_RECOGNIZER_FALLBACK
}

/** The subset of gate/choice outcomes that the audit schema exposes. */
enum class AuditDecision {
    NONE,
    OPENED,
    CONFIRMED,
    CANCELLED,
    TIMED_OUT,
    SUPERSEDED,
    SELECTED
}

/** Result vocabulary is stored as data, not as a user-facing sentence. */
enum class AuditResultType {
    SUCCESS,
    FAILURE,
    NOT_UNDERSTOOD,
    REJECTED,
    REQUIRES_PERMISSION,
    NEEDS_CONFIRMATION,
    NEEDS_CHOICE,
    NOT_SUPPORTED,
    CANCELLED
}

/**
 * Android-free storage port for ARIA's own decision log.
 *
 * [append] returns the canonical entry, including the storage-assigned positive
 * id. Callers pass `id = 0` for a new entry; an adapter must not trust a caller
 * supplied id, because another ViewModel or a previous process may already have
 * used it. [load] returns entries in append/file order (oldest to newest), not
 * the newest-first order used by the history UI.
 *
 * Implementations may throw an I/O exception. The audit coordinator guards that
 * boundary and continues the command; [kotlinx.coroutines.CancellationException]
 * must be rethrown rather than swallowed.
 */
interface AuditLog {
    suspend fun append(entry: AuditEntry): AuditEntry
    suspend fun load(): List<AuditEntry>

    companion object {
        /** Source-compatibility default for old JVM fixtures; production wires FileAuditLog. */
        val NO_OP: AuditLog = object : AuditLog {
            override suspend fun append(entry: AuditEntry): AuditEntry = entry
            override suspend fun load(): List<AuditEntry> = emptyList()
        }
    }
}
