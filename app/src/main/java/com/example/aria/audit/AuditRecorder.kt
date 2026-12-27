package com.example.aria.audit

import com.example.aria.actions.CommandTypeNaming
import com.example.aria.actions.ExecutionResult
import com.example.aria.actions.FailureReason
import com.example.aria.command.AssistantCommand
import com.example.aria.ui.InputSource
import com.example.aria.voice.SpeechError
import com.example.aria.voice.TtsError
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Android-free coordinator for constructing ARIA audit entries and writing them.
 *
 * The ViewModel owns every decision point and its once-only/cancellation markers. This
 * class receives those facts through intent-named methods, builds the corresponding
 * [AuditEntry], and performs the existing non-blocking guarded write. It deliberately
 * does not own gate/choice state, publication, speech ordering, history rows, or the
 * A-12 allocator.
 *
 * This extraction preserves the existing ordering: entry construction happens before
 * [recordAudit] checks [AuditLog.NO_OP]. Whether that eager construction is necessary is
 * a follow-up; A-10 step 1 does not resolve it.
 *
 * The wire-format `schemaVersion: 1` remains FileAuditLog's serializer field. It was not
 * an AuditEntry or ViewModel field, so this extraction does not alter the JSON schema.
 */
class AuditRecorder(
    private val auditLog: AuditLog,
    private val clockMillis: () -> Long,
    private val ioDispatcher: CoroutineDispatcher,
    private val scope: CoroutineScope
) {

    /** Serialises this recorder's writes without joining them to a card or spoken reply. */
    private val auditWriteMutex = Mutex()

    /** Normalizes the command-type field without changing the history naming function. */
    fun normalizeCommandType(commandType: String?): String = when (commandType) {
        null,
        AuditEntry.NO_COMMAND,
        CommandTypeNaming.FALLBACK,
        CommandTypeNaming.of(AssistantCommand.Unknown("")) -> AuditEntry.NO_COMMAND
        else -> commandType
    }

    /** Builds and records a completed execution result. */
    fun recordResult(
        event: AuditEvent,
        source: InputSource,
        text: String,
        commandType: String,
        decisionText: String?,
        command: AssistantCommand,
        dispatchStarted: Boolean,
        result: ExecutionResult,
        ttsError: TtsError?
    ) {
        recordAudit(
            AuditEntry(
                id = 0L,
                timestampMillis = clockMillis(),
                event = event,
                source = source,
                rawText = text,
                commandType = commandType,
                resultType = auditResultType(result),
                assurance = (result as? ExecutionResult.Success)?.assurance,
                sideEffectDispatched = dispatchStarted && sideEffectDispatch(command, result),
                message = result.message,
                decisionText = decisionText,
                ttsError = ttsError
            )
        )
    }

    /** Builds and records a cancelled dispatch attempt. */
    fun recordCancellation(
        event: AuditEvent,
        source: InputSource,
        text: String,
        commandType: String,
        decisionText: String?,
        command: AssistantCommand,
        dispatchStarted: Boolean,
        ttsError: TtsError?
    ) {
        recordAudit(
            AuditEntry(
                id = 0L,
                timestampMillis = clockMillis(),
                event = event,
                source = source,
                rawText = text,
                commandType = commandType,
                resultType = AuditResultType.CANCELLED,
                sideEffectDispatched = dispatchStarted && mayHaveSideEffect(command),
                decisionText = decisionText,
                ttsError = ttsError
            )
        )
    }

    /** Builds and records a gate/choice, speech, TTS, or lifecycle decision. */
    fun recordDecision(
        event: AuditEvent,
        source: InputSource,
        text: String,
        commandType: String,
        decisionText: String?,
        resultType: AuditResultType?,
        message: String,
        sideEffectDispatched: Boolean = false,
        speechError: SpeechError? = null,
        ttsError: TtsError? = null,
        contextTtsError: TtsError? = null,
        boundaryContained: Boolean = false
    ) {
        recordAudit(
            AuditEntry(
                id = 0L,
                timestampMillis = clockMillis(),
                event = event,
                source = source,
                rawText = text,
                commandType = commandType,
                resultType = resultType,
                sideEffectDispatched = sideEffectDispatched,
                message = message,
                decisionText = decisionText,
                speechError = speechError,
                ttsError = ttsError ?: contextTtsError,
                boundaryContained = boundaryContained
            )
        )
    }

    /**
     * Fire-and-forget by design: no audit I/O is joined to a result card or TTS.
     * UNDISPATCHED starts the record at the decision point so an already-started
     * write can survive execution cancellation; the actual adapter work moves to
     * [ioDispatcher]. NonCancellable prevents ViewModel cleanup from dropping the
     * §7 cancellation record. The mutex preserves decision order for fakes and
     * other AuditLog implementations as well as for FileAuditLog.
     */
    private fun recordAudit(entry: AuditEntry) {
        if (auditLog === AuditLog.NO_OP) return
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            withContext(NonCancellable) {
                withContext(ioDispatcher) {
                    auditWriteMutex.withLock {
                        guardAudit { auditLog.append(entry) }
                    }
                }
            }
        }
    }

    /** Mirror guardHistory: ordinary write failures are non-fatal; cancellation is not. */
    internal suspend fun <T> guardAudit(block: suspend () -> T): T? =
        try {
            block()
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (error: Exception) {
            null
        }

    private fun auditResultType(result: ExecutionResult): AuditResultType = when (result) {
        is ExecutionResult.Success -> AuditResultType.SUCCESS
        is ExecutionResult.Failure -> AuditResultType.FAILURE
        is ExecutionResult.NotUnderstood -> AuditResultType.NOT_UNDERSTOOD
        is ExecutionResult.Rejected -> AuditResultType.REJECTED
        is ExecutionResult.RequiresPermission -> AuditResultType.REQUIRES_PERMISSION
        is ExecutionResult.NeedsConfirmation -> AuditResultType.NEEDS_CONFIRMATION
        is ExecutionResult.NeedsChoice -> AuditResultType.NEEDS_CHOICE
        is ExecutionResult.NotSupported -> AuditResultType.NOT_SUPPORTED
    }

    /**
     * Read-only/local commands never dispatch a device side effect. For commands
     * that can have one, this records entry into the executor dispatch path, not
     * proof of a downstream effect. Pre-dispatch outcomes stay false.
     */
    private fun sideEffectDispatch(command: AssistantCommand, result: ExecutionResult): Boolean {
        if (!mayHaveSideEffect(command)) return false
        return when (result) {
            is ExecutionResult.NeedsConfirmation,
            is ExecutionResult.NeedsChoice,
            is ExecutionResult.RequiresPermission,
            is ExecutionResult.NotUnderstood,
            is ExecutionResult.Rejected,
            is ExecutionResult.NotSupported -> false
            is ExecutionResult.Failure -> when (result.reason) {
                FailureReason.APP_NOT_FOUND,
                FailureReason.PERMISSION_DENIED,
                FailureReason.INVALID_PARAMETER,
                FailureReason.NOT_SUPPORTED -> false
                else -> true
            }
            else -> true
        }
    }

    private fun mayHaveSideEffect(command: AssistantCommand): Boolean = when (command) {
        AssistantCommand.BatteryLevel,
        AssistantCommand.NetworkStatus,
        AssistantCommand.CurrentTime,
        AssistantCommand.CurrentDate,
        AssistantCommand.ReadNotes,
        is AssistantCommand.ConvertUnit,
        is AssistantCommand.Unknown,
        is AssistantCommand.Rejected -> false
        else -> true
    }
}
