package com.example.aria.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.aria.LanguageSettings
import com.example.aria.SUPPORTED_LANGUAGE_TAGS
import com.example.aria.actions.ActionExecutor
import com.example.aria.actions.AppChoice
import com.example.aria.audit.AuditEntry
import com.example.aria.audit.AuditEvent
import com.example.aria.audit.AuditLog
import com.example.aria.audit.AuditRecorder
import com.example.aria.audit.AuditResultType
import com.example.aria.actions.Assurance
import com.example.aria.actions.CommandTypeNaming
import com.example.aria.actions.ActionMessages
import com.example.aria.actions.ExecutionResult
import com.example.aria.actions.HandlerNames
import com.example.aria.actions.SettingsActions
import com.example.aria.command.AssistantCommand
import com.example.aria.command.CommandParser
import com.example.aria.history.HistoryStore
import com.example.aria.history.capHistory
import com.example.aria.permissions.MicrophonePermissionChecker
import com.example.aria.permissions.PolicyAccessChecker
import com.example.aria.permissions.WriteSettingsChecker
import com.example.aria.voice.SpeechError
import com.example.aria.voice.SpeechEvent
import com.example.aria.voice.SpeechMessages
import com.example.aria.voice.SpeechRecognizerManager
import com.example.aria.voice.SpeakPriority
import com.example.aria.voice.TextToSpeechManager
import com.example.aria.voice.TtsAcknowledgements
import com.example.aria.voice.TtsError
import com.example.aria.voice.TtsEvent
import com.example.aria.voice.TtsMessages
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.WeakHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * Holds the screen state for the assistant.
 *
 * ── EARLIER PHASES, STILL IN FORCE ──────────────────────────────────────────
 *  1. exposes an immutable [AssistantUiState] through a StateFlow,
 *  2. asks for the microphone permission at the moment of use, never at start-up,
 *  3. folds [SpeechRecognizerManager]'s [SpeechEvent]s into the same state fields
 *     Phase 1 introduced (rawSpeech → status → history),
 *  4. speaks through [TextToSpeechManager] unless the user muted ARIA or the
 *     engine is unavailable — a short acknowledgement while the action runs, then
 *     the real result sentence.
 *
 * ── PHASE 6 SCOPE ────────────────────────────────────────────────────────────
 * Speech in, action out. A final transcript now goes through
 * [CommandParser] → [AssistantCommand] → [ActionExecutor] → [ExecutionResult],
 * and the result — never an invented one — becomes the card, the history row and
 * the spoken reply:
 *
 * ```
 * FinalResult(text)
 *    └─ parse (Dispatchers.Default)
 *         └─ execute (Dispatchers.IO)
 *              └─ ExecutionResult → AssistantUiState → TTS
 * ```
 *
 * THREADING: `SpeechRecognizer` requires the main thread, so the *speech* flow
 * stays on `viewModelScope` (Main.immediate). Parsing and execution are pushed
 * off it explicitly, because execution does `PackageManager` queries and
 * `startActivity` — both of which can block long enough to look like a freeze.
 * State is only ever *updated* on the main dispatcher, so `MutableStateFlow`
 * updates from the IO hop are applied back on Main via [withContext].
 *
 * ── TEST SEAMS ──────────────────────────────────────────────────────────────
 * Injectable execution and permission seams keep the ViewModel Android-free.
 * The production factory supplies platform-backed permission checks; constructor
 * defaults keep standalone JVM tests deterministic:
 *  - `computeDispatcher` — where the pure parser runs,
 *  - `ioDispatcher` — where the executor runs (system services, `startActivity`),
 *  - `policyAccessChecker` — whether Do Not Disturb access was granted while away,
 *  - `writeSettingsChecker` — whether WRITE_SETTINGS was granted while away,
 *  - `clockMillis` — so the one-second duplicate window and cold-start history
 *    ids can be asserted exactly instead of by sleeping (a timing-dependent
 *    test is worse than no test).
 * ─────────────────────────────────────────────────────────────────────────────
 */
class AssistantViewModel(
    private val speechRecognizerManager: SpeechRecognizerManager,
    private val permissionChecker: MicrophonePermissionChecker,
    private val textToSpeechManager: TextToSpeechManager,
    private val commandParser: CommandParser,
    private val actionExecutor: ActionExecutor,
    // The production factory supplies real permission checkers; defaults here
    // support deterministic JVM tests. See the class KDoc for the full seam list.
    private val computeDispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    /**
     * PHASE 6.5 (D2) — asks whether Do Not Disturb access is now granted, so a
     * return from Settings can retry the refused command. Injected as a port to
     * keep this class Android-free.
     */
    private val policyAccessChecker: PolicyAccessChecker =
        PolicyAccessChecker { false },
    /** Action-specific recheck for the user-granted WRITE_SETTINGS special access. */
    private val writeSettingsChecker: WriteSettingsChecker =
        WriteSettingsChecker { false },
    private val clockMillis: () -> Long = { System.currentTimeMillis() },
    /**
     * V1.4 — the 20-second confirmation window port.
     *
     * Production waits the real timeout with `delay`. Tests inject a
     * controllable awaiter so the auto-cancel is asserted exactly instead of by
     * sleeping or relying on virtual-time scheduler sharing — the same reasoning
     * as `clockMillis` for the duplicate window.
     */
    private val confirmationWindow: ConfirmationWindow =
        ConfirmationWindow { delay(it) },
    /**
     * PHASE 12 — where the history rows live between sessions.
     *
     * REQUIRED, DELIBERATELY: no default. A default could only be a no-op store,
     * which would make "history is persisted" quietly false in production while
     * every test still passed with a fake. Because it has no default it is also
     * the LAST parameter, so every existing positional construction keeps working
     * — except that it must now actually be supplied, which is the point.
     */
    private val historyStore: HistoryStore,
    /**
     * PHASE AUDIT LOG — ARIA's own decision/dispatch record. The no-op default
     * keeps older JVM fixtures source-compatible; production factory wiring
     * supplies the application-owned `FileAuditLog`.
     */
    private val auditLog: AuditLog = AuditLog.NO_OP,
    /** Process-local language selection; defaults preserve all JVM fixtures. */
    private val languageSettings: LanguageSettings = LanguageSettings()
) : ViewModel() {

    /** A-10: decision state/context stays here; entry construction and guarded writes move. */
    private val auditRecorder = AuditRecorder(
        auditLog = auditLog,
        clockMillis = clockMillis,
        ioDispatcher = ioDispatcher,
        scope = viewModelScope
    )

    private val _uiState = MutableStateFlow(AssistantUiState(
        languageTag = languageSettings.current(),
        // Tell the truth immediately: an engine that is still binding, or that
        // will never work, must not leave the switch promising sound.
        isTtsAvailable = textToSpeechManager.isReady
    ))
    val uiState: StateFlow<AssistantUiState> = _uiState.asStateFlow()

    /**
     * A-12 — history ids never depend on the load winning a race. The lock is
     * only for in-memory allocation/observation; it never waits for disk I/O.
     * Once a valid load has finished, even an empty one, the legacy sequential
     * ids are safe to keep. While it is unresolved, allocate from a separate
     * high, clock-derived range so a restored 1-based counter cannot collide.
     */
    private val historyIdLock = Any()
    private var historyIdsKnown = false
    private var lastHistoryId = 0L

    private fun nextHistoryId(): Long = synchronized(historyIdLock) {
        val next = if (historyIdsKnown) {
            followingHistoryId(lastHistoryId)
        } else {
            val clockOffset = clockMillis().coerceIn(0L, OPTIMISTIC_HISTORY_ID_FLOOR - 2L)
            maxOf(
                followingHistoryId(lastHistoryId),
                OPTIMISTIC_HISTORY_ID_FLOOR + clockOffset,
                followingHistoryId(optimisticHistoryIdHighWater.get())
            )
        }
        lastHistoryId = next
        // Same-process ViewModel recreation (including a JVM-simulated restart)
        // must not reuse an optimistic id when the injected clock is unchanged.
        optimisticHistoryIdHighWater.updateAndGet { current -> maxOf(current, next) }
        synchronized(historyIdHighWaterByStore) {
            historyIdHighWaterByStore[historyStore] =
                maxOf(historyIdHighWaterByStore[historyStore] ?: 0L, next)
        }
        next
    }

    private fun observeHistoryIds(stored: List<CommandRecord>) = synchronized(historyIdLock) {
        val restoredMaximum = stored.maxOfOrNull { it.id } ?: 0L
        val processMaximum = synchronized(historyIdHighWaterByStore) {
            historyIdHighWaterByStore[historyStore] ?: 0L
        }
        lastHistoryId = maxOf(lastHistoryId, restoredMaximum, processMaximum)
        historyIdsKnown = true
    }

    private fun followingHistoryId(current: Long): Long {
        check(current < Long.MAX_VALUE) { "History record ID space exhausted" }
        return current + 1L
    }

    /** All audit facts are captured before any StateFlow.update retry can occur. */
    private data class AuditContext(
        val command: AssistantCommand,
        val text: String,
        val commandType: String,
        val source: InputSource,
        val event: AuditEvent = AuditEvent.COMMAND,
        val decisionText: String? = null,
        var dispatchStarted: Boolean = false,
        var ttsError: TtsError? = null,
        var resultRecorded: Boolean = false,
        var cancellationRecorded: Boolean = false
    )

    /** Associates a synchronous TTS failure with the command/decision being published. */
    private var activeAuditContext: AuditContext? = null

    private enum class PublishDisposition { RESULT, GATE_OPENED, CHOICE_OPENED }

    private fun <T> withActiveAuditContext(context: AuditContext?, block: () -> T): T {
        val previous = activeAuditContext
        activeAuditContext = context
        return try {
            block()
        } finally {
            activeAuditContext = previous
        }
    }

    private fun auditContextFor(
        command: AssistantCommand,
        text: String,
        parsedCommandType: String,
        source: InputSource,
        event: AuditEvent = AuditEvent.COMMAND,
        decisionText: String? = null
    ) = AuditContext(
        command = command,
        text = text,
        commandType = auditRecorder.normalizeCommandType(
            if (command is AssistantCommand.Unknown) null else parsedCommandType
        ),
        source = source,
        event = event,
        decisionText = decisionText
    )

    /** Records a completed execution once, after the existing publish/speech path. */
    private fun recordAuditResult(context: AuditContext, result: ExecutionResult) {
        context.resultRecorded = true
        auditRecorder.recordResult(
            event = context.event,
            source = context.source,
            text = context.text,
            commandType = context.commandType,
            decisionText = context.decisionText,
            command = context.command,
            dispatchStarted = context.dispatchStarted,
            result = result,
            ttsError = context.ttsError
        )
    }

    /**
     * Cancellation is the §7 gap: the executor may already have dispatched when
     * it suspends/throws. Leave one entry with the dispatch marker, then rethrow.
     */
    private fun recordAuditCancellation(context: AuditContext) {
        if (context.resultRecorded || context.cancellationRecorded) return
        context.cancellationRecorded = true
        auditRecorder.recordCancellation(
            event = context.event,
            source = context.source,
            text = context.text,
            commandType = context.commandType,
            decisionText = context.decisionText,
            command = context.command,
            dispatchStarted = context.dispatchStarted,
            ttsError = context.ttsError
        )
    }

    /** Writes gate/choice and other already-known decisions without inventing an outcome. */
    private fun recordAuditDecision(
        context: AuditContext,
        event: AuditEvent,
        resultType: AuditResultType?,
        message: String,
        sideEffectDispatched: Boolean = false,
        speechError: SpeechError? = null,
        ttsError: TtsError? = null,
        boundaryContained: Boolean = false
    ) {
        auditRecorder.recordDecision(
            event = event,
            source = context.source,
            text = context.text,
            commandType = context.commandType,
            decisionText = context.decisionText,
            resultType = resultType,
            message = message,
            sideEffectDispatched = sideEffectDispatched,
            speechError = speechError,
            ttsError = ttsError,
            contextTtsError = context.ttsError,
            boundaryContained = boundaryContained
        )
    }

    /**
     * Records the capability transition without treating it as a terminal speech
     * failure. The manager keeps the same user session alive for one system try.
     */
    private fun onRecognizerFallback(event: SpeechEvent.RecognizerFallback) {
        val context = AuditContext(
            command = AssistantCommand.Unknown(event.error.name),
            text = SpeechMessages.NO_SPEECH_CAPTURED,
            commandType = AuditEntry.NO_COMMAND,
            source = InputSource.VOICE,
            event = AuditEvent.SPEECH_RECOGNIZER_FALLBACK
        )
        recordAuditDecision(
            context,
            event = AuditEvent.SPEECH_RECOGNIZER_FALLBACK,
            resultType = null,
            message = "${event.from.diagnosticPath} -> ${event.to.diagnosticPath}; " +
                "one same-session retry requested after ${event.error.name}",
            speechError = event.error
        )
    }

    /** Records a recogniser failure without changing its existing history row. */
    private fun recordSpeechFailure(error: SpeechError, boundaryContained: Boolean = false) {
        val event = if (boundaryContained) AuditEvent.BOUNDARY_FAILURE else AuditEvent.SPEECH_FAILURE
        val context = AuditContext(
            command = AssistantCommand.Unknown(error.name),
            text = SpeechMessages.NO_SPEECH_CAPTURED,
            commandType = AuditEntry.NO_COMMAND,
            source = InputSource.VOICE,
            event = event
        )
        recordAuditDecision(
            context,
            event = event,
            resultType = AuditResultType.FAILURE,
            message = SpeechMessages.forError(error),
            speechError = error,
            boundaryContained = boundaryContained
        )
    }

    /** Compatibility delegate for the existing guardAudit JVM test seam. */
    internal suspend fun <T> guardAudit(block: suspend () -> T): T? =
        auditRecorder.guardAudit(block)

    /**
     * PHASE 6 — the in-flight execution, so a new utterance (or the app going to
     * the background) can cancel work that would otherwise land on a stale card.
     */
    private var executionJob: Job? = null

    /** Prevents duplicate audit-only records if cleanup is invoked more than once. */
    private var pendingDecisionsRecordedOnClear = false

    /**
     * PHASE 6 — duplicate-suppression memory: the last executed command and when.
     *
     * ── WHY THIS EXISTS ──────────────────────────────────────────────────────
     * `SpeechRecognizer` can deliver the same final transcript twice (a repeated
     * callback, a user tapping twice, a re-delivered result after a pause). Two
     * "volume up" executions for one spoken word is a visible bug. Identical
     * commands inside [DUPLICATE_WINDOW_MILLIS] are therefore ignored — *after*
     * the first one has run — and the card stays as it is.
     *
     * Deliberately narrow: only the *same command value* is suppressed, so
     * "volume up, volume up" said twice quickly does nothing the second time,
     * while "volume up" then "volume down" both run.
     */
    private var lastCommand: AssistantCommand? = null
    private var lastCommandAtMillis: Long = 0L

    /**
     * V1.4 — the auto-cancel job for the open confirmation gate.
     *
     * The gate itself lives in ONE place only —
     * [AssistantUiState.pendingConfirmation] — so state and UI can never drift.
     * Every path that clears the gate goes through [dismissPendingGate] or
     * [confirmPendingGate], which cancel this job in the same synchronous step,
     * so a timeout can never fire on a gate that already left (and an id check
     * inside the timeout path guards the residual race).
     */
    private var confirmationTimeoutJob: Job? = null

    /** Monotonic id source for confirmation gates (stale-callback guard). */
    private val nextConfirmationId = AtomicLong(1L)

    /**
     * PHASE A-09 — the auto-cancel job for the open app-choice question.
     *
     * Same discipline as [confirmationTimeoutJob], for the same reason: the
     * question lives in ONE place ([AssistantUiState.pendingAppChoice]), every
     * path that closes it cancels this job in the same synchronous step, and an id
     * check inside the timeout path guards the residual race.
     */
    private var appChoiceTimeoutJob: Job? = null

    /** Monotonic id source for app-choice questions (stale-callback guard). */
    private val nextAppChoiceId = AtomicLong(1L)

    /**
     * PHASE 6.5 (D7) — the utterance currently being spoken, if any.
     *
     * Used only to decide barge-in: when the user starts a new utterance, whatever
     * ARIA is saying is stopped.
     */
    private var currentUtteranceId: String? = null

    /**
     * PHASE 6.5 (D7) — the utterance whose completion should settle the card.
     *
     * Events carrying any other id are ignored, so a late `SpeakFinished` from a
     * superseded reply can no longer flip the status of a newer result.
     */
    private var awaitingUtteranceId: String? = null

    /** Synchronous TTS failure events and a null speak return describe one failure. */
    private var ttsCallInProgress = false
    private var ttsFailureRecordedDuringCall = false
    /** A null-return fallback may be followed by the engine's id-less event. */
    private var nullSpeakFailureAtMillis: Long? = null

    /**
     * How many *acknowledgements* have been spoken; drives the rotating reply.
     *
     * Deliberately not incremented by [speak]: a command result is not an
     * acknowledgement, and counting it would skip phrases in the rotation.
     */
    private var spokenTurns = 0

    /**
     * PHASE 12 — serialises every touch of [historyStore].
     *
     * WHY A MUTEX AND NOT JUST "LAUNCH IT": every read-modify-write of the store
     * runs inside this mutex, in one coroutine at a time, so two store accesses can
     * never interleave and a write can never observe a half-applied load.
     *
     * WHAT THE MUTEX ALONE DOES *NOT* DO (corrected in R1, and the reason this
     * comment is worded this way): it does not ORDER the startup load against a
     * save. A lock serialises accesses; it cannot make a coroutine that has not
     * asked for it yet run first. The original wording here claimed that it did —
     * "so the load always lands first" — and that was false: a command typed the
     * instant the app opens could write a one-row list over the stored history
     * before the load ever reached the lock. The ordering is now established
     * explicitly, by [persistHistory] joining [historyLoadJob] *before* taking this
     * mutex. The lock is still required, but for atomicity, not for ordering.
     */
    private val historyMutex = Mutex()

    /**
     * R1 (C1b) — bumped by every [clearHistory], read by every history write.
     *
     * WHY A COUNTER AND NOT job.cancel(): a load already suspended inside
     * `historyStore.load()` has *already read* the rows it is about to merge. If
     * the user clears the history during that suspension, cancelling the job is a
     * race — it might already be past the suspension point — and a cancel cannot
     * help a persist that was queued before the clear either. A monotonic counter
     * is decided at the moment the write is about to happen: if a clear occurred
     * since the request was made, the request is stale and is dropped. Simple,
     * deterministic, and it covers BOTH the load merge and an in-flight save (the
     * case where a clear is followed by an older snapshot being written back).
     */
    private val historyGeneration = AtomicInteger(0)

    /**
     * PHASE 12 — completes when the initial load has been applied to the state.
     *
     * Kept so a clear during startup can wait for the load instead of racing it:
     * without this, "clear" could finish first and then be overwritten by the
     * load's records reappearing.
     */
    private var historyLoadJob: Job? = null

    init {
        viewModelScope.launch {
            speechRecognizerManager.events.collect(::onSpeechEvent)
        }
        viewModelScope.launch {
            textToSpeechManager.events.collect(::onTtsEvent)
        }
        // PHASE 12: restore before the user can do anything meaningful. The rows
        // are PREPENDED to whatever is already in memory (usually nothing), so a
        // command that somehow completes first is not thrown away.
        // Captured BEFORE the job is launched, so a clear issued at any point
        // from here on is detected when the load returns.
        val loadGeneration = historyGeneration.get()
        historyLoadJob = viewModelScope.launch {
            // A store that throws must not take the app with it: history is a
            // convenience, and the ViewModel's contract is that a broken file
            // yields an empty history. [HistoryStore] documents that it does not
            // throw, so this is second-line defence for a buggy implementation —
            // and it is what makes "load failure → empty history, no crash" true
            // rather than merely intended.
            val stored = guardHistory { historyStore.load() } ?: return@launch
            // R1 (C1b): the history was cleared while `load()` was suspended. The
            // rows in `stored` were read from a file that no longer exists, so
            // merging them would resurrect exactly what the user deleted. Discard
            // the whole result — including its id observation — and leave the
            // empty state the clear produced. The allocator stays in optimistic
            // mode so subsequent ids cannot reuse a discarded legacy id.
            if (historyGeneration.get() != loadGeneration) return@launch
            // Observe, never rewrite: an in-flight command already has a stable
            // id in the separate optimistic range. Restored rows are appended
            // verbatim; advancing only the allocator also covers a restart whose
            // restored ids are ahead of the current clock.
            observeHistoryIds(stored)
            if (stored.isEmpty()) return@launch
            _uiState.update { state ->
                state.copy(history = capHistory(state.history + stored))
            }
        }
    }

    /**
     * The single entry point for the microphone button.
     *
     * Three outcomes, all of them honest:
     *
     *  - permission missing   → set [AssistantUiState.isAwaitingPermission]; the
     *                           screen shows the system dialog and calls
     *                           [onMicrophonePermissionResult],
     *  - permission granted   → start listening,
     *  - no speech service    → explain, do not crash, do not hang.
     */
    fun onMicrophoneTapped() {
        // While listening, the same button stops the session: pressing "stop" is
        // the natural gesture, and it gives the recogniser its final transcript.
        if (_uiState.value.status == AssistantStatus.LISTENING) {
            speechRecognizerManager.stopListening()
            return
        }

        // PHASE A-09 — A MICROPHONE TAP MUST NOT DISMISS AN OPEN APP QUESTION.
        //
        // This is deliberately the OPPOSITE of what the first version of this
        // phase did, and the owner's test run is what caught it: the prompt says
        // "Say 1 to 2, or the app's name", and *saying* an answer requires opening
        // the microphone. Dismissing the question on the tap made the advertised
        // way to answer impossible — the spoken answer would arrive with no
        // question left to resolve it. It is also what V1.4 already does for the
        // consent gate: the tap only starts listening, and the gate is resolved (or
        // superseded) by the words that come back through `runCommand`.
        //
        // The "never leave a question armed" worry is answered where it actually
        // arises — the transcript path: anything that is not a number on the card,
        // a spoken ordinal, a cancel word or an exact label supersedes the question
        // with one truthful row. A tap that produces no transcript at all reaches
        // `onFailure`/`onAppBackgrounded`, which dismiss it too.

        if (!speechRecognizerManager.isRecognitionAvailable()) {
            // V1.4: same supersede rule as a speech failure — this new
            // interaction replaces a pending gate with one truthful cancelled
            // row, and the error row lands on top of it.
            _uiState.value.pendingConfirmation?.let { gate ->
                dismissPendingGate(
                    gate,
                    gate.cancelMessage(),
                    speakReply = false,
                    auditEvent = AuditEvent.GATE_SUPERSEDED
                )
            }
            // PHASE A-09: with no recogniser there is no way to answer out loud,
            // so the question is dismissed rather than left open on a device that
            // cannot take the answer.
            _uiState.value.pendingAppChoice?.let { choice ->
                dismissPendingAppChoice(
                    choice,
                    choice.cancelledMessage(),
                    speakReply = false,
                    auditEvent = AuditEvent.CHOICE_SUPERSEDED
                )
            }
            recordSpeechFailure(SpeechError.SERVICE_UNAVAILABLE)
            val record = failureRecord(SpeechError.SERVICE_UNAVAILABLE)
            _uiState.update {
                it.copy(
                    status = AssistantStatus.ERROR,
                    outcomeStatus = AssistantStatus.ERROR,
                    message = SpeechMessages.forError(SpeechError.SERVICE_UNAVAILABLE),
                    history = listOf(record) + it.history
                )
            }
            persistHistory()
            return
        }

        if (!permissionChecker.hasMicrophonePermission()) {
            // Nothing to say yet: the system dialog asks the real question. The
            // "why" line is the only text shown while it is open.
            _uiState.update {
                it.copy(
                    isAwaitingPermission = true,
                    status = AssistantStatus.LISTENING,
                    outcomeStatus = when {
                        it.pendingConfirmation != null -> AssistantStatus.CONFIRMING
                        it.pendingAppChoice != null -> AssistantStatus.CHOOSING_APP
                        else -> null
                    },
                    message = null
                )
            }
            return
        }

        startListening()
    }

    /**
     * PHASE P1.6 — the debug text field's submit.
     *
     * ── WHY THIS IS ONE LINE ────────────────────────────────────────────────
     * Typed input must exercise the SAME code as speech, or it is worthless as a
     * testing affordance: a separate "text path" would let the parser pass in
     * tests while the real voice path differed. So this method does nothing
     * except label the origin and hand the string to [runCommand], the exact
     * function a final recogniser result calls.
     *
     * WHAT IT DELIBERATELY DOES NOT DO: no permission check, no
     * `startListening()`, no recogniser call. Typing must work on a device whose
     * microphone is denied or whose recognition service is missing — that is
     * half the point of the field.
     *
     * A blank string is a no-op rather than a FAIL row: a mis-tapped submit
     * button is not a failed command, and the debug list would fill with noise.
     */
    fun onSubmitTextInput(text: String) {
        if (text.isBlank()) return
        runCommand(text, InputSource.TEXT)
    }

    /**
     * Called by the screen once the system permission dialog is answered.
     *
     * @param granted whether `RECORD_AUDIO` is now held.
     * @param permanentlyDenied true when the user refused repeatedly (or chose
     *   "don't ask again"), so only the system settings can change the answer.
     */
    fun onMicrophonePermissionResult(granted: Boolean, permanentlyDenied: Boolean) {
        if (granted) {
            _uiState.update { it.copy(isAwaitingPermission = false, isPermissionBlocked = false) }
            startListening()
        } else {
            _uiState.update {
                it.copy(
                    isAwaitingPermission = false,
                    isPermissionBlocked = permanentlyDenied,
                    status = AssistantStatus.ERROR,
                    outcomeStatus = AssistantStatus.ERROR,
                    message = if (permanentlyDenied) SpeechMessages.PERMISSION_BLOCKED
                    else SpeechMessages.PERMISSION_DENIED
                )
            }
        }
    }

    /** Opens the microphone. Callers must already hold the permission. */
    private fun startListening() {
        // PHASE A-11 — BARGE IN WHEN LISTENING BEGINS, NOT WHEN THE COMMAND ENDS.
        //
        // The stop used to live only in `runCommand`, i.e. AFTER a final transcript
        // arrived. By then the user had already spoken a whole sentence with
        // ARIA's previous reply playing over it — audio that masks the user's words
        // and degrades recognition, which is a plausible contributor to the
        // owner-reported A56 recognition problems.
        //
        // ORDER IS THE WHOLE POINT, and it is the order of this function:
        //   1. detach the utterance ids and stop the engine ([stopCurrentUtterance]),
        //   2. publish LISTENING,
        //   3. start the recogniser.
        // Stopping FIRST means `stop()`'s id-less `SpeakFinished` is stamped for an
        // utterance the ViewModel no longer awaits, and the LISTENING card is
        // published over whatever that event did — so the callback cannot settle the
        // new card to an old result. This is the same detach-then-publish discipline
        // the consent gate uses when it consumes a gate before dispatching.
        //
        // WHY HERE AND NOT IN `onMicrophoneTapped`: this function has exactly two
        // callers, and both mean "a microphone session is about to open" —
        // `onMicrophoneTapped` after the permission check passes, and
        // `onMicrophonePermissionResult(granted = true)` when the system dialog
        // returns a grant. Silencing a reply on a tap that then hits the permission
        // dialog would be a lie by omission about why nothing happened.
        //
        // WHY THE STOP STAYS IN `runCommand` TOO: that one is the barge-in for a
        // NEW COMMAND arriving mid-reply, and `runCommand` is also reached by TYPED
        // input, which never opens a microphone. Removing it would change typed
        // behaviour and let a second voice session's reply overlap the first. It is
        // idempotent — it only calls the engine when an utterance id is still
        // attached — so this earlier stop makes the later one a no-op in the
        // ordinary voice path.
        //
        // GATE SAFETY: stopCurrentUtterance() touches the utterance ids ONLY. A
        // pending confirmation or app choice keeps its object, its id and its armed
        // timeout job, so the user can still answer it out loud — which is the whole
        // reason the tap must not cancel it.
        stopCurrentUtterance()

        _uiState.update {
            it.copy(
                status = AssistantStatus.LISTENING,
                // A microphone tap may leave a gate/choice answerable. Preserve
                // that question's outcome; otherwise this is a new transient card.
                outcomeStatus = when {
                    it.pendingConfirmation != null -> AssistantStatus.CONFIRMING
                    it.pendingAppChoice != null -> AssistantStatus.CHOOSING_APP
                    else -> null
                },
                // PHASE P1.6: the current interaction is voice again. Without
                // this, a card left behind by a typed command would keep claiming
                // TEXT while the microphone is open.
                inputSource = InputSource.VOICE,
                languageTag = languageSettings.current(),
                rawSpeech = null,
                normalizedText = null,
                commandType = null,
                commandLabel = null,
                handler = null,
                message = null,
                isAwaitingPermission = false,
                isPermissionBlocked = false,
                // Phase 3: a new attempt starts with a clean slate; the old reply
                // must not linger under the new transcript.
                spokenReply = null,
                lastSpokenText = null,
                pendingSettingsAction = null,
                ttsMessage = if (_uiState.value.isTtsAvailable) null else _uiState.value.ttsMessage
            )
        }
        speechRecognizerManager.startListening()
    }

    /**
     * Single translation point from recogniser events to UI state.
     *
     * Partial results overwrite `rawSpeech` so the user watches their words
     * appear; the final result freezes it and writes one history entry.
     */
    private fun onSpeechEvent(event: SpeechEvent) {
        when (event) {
            SpeechEvent.ReadyForSpeech -> _uiState.update {
                it.copy(
                    status = AssistantStatus.LISTENING,
                    outcomeStatus = it.transientOutcomeStatus(),
                    message = null
                )
            }

            is SpeechEvent.PartialResult -> _uiState.update {
                it.copy(
                    status = AssistantStatus.LISTENING,
                    outcomeStatus = it.transientOutcomeStatus(),
                    rawSpeech = event.text
                )
            }

            SpeechEvent.EndOfSpeech -> _uiState.update {
                it.copy(
                    status = AssistantStatus.PROCESSING,
                    outcomeStatus = it.transientOutcomeStatus()
                )
            }

            is SpeechEvent.FinalResult -> onFinalResult(event.text)

            is SpeechEvent.Failure -> onFailure(event.error, event.boundaryContained)

            is SpeechEvent.RecognizerFallback -> onRecognizerFallback(event)
        }
    }

    /**
     * PHASE 6 — the whole pipeline for one utterance.
     *
     * Order matters and is deliberate:
     *  1. parse on [Dispatchers.Default] (pure CPU, must not block Main),
     *  2. honour duplicate suppression *before* any side effect,
     *  3. acknowledge out loud immediately (the user hears "I heard you" while
     *     the action runs — silence during a system call reads as a hang),
     *  4. execute on [Dispatchers.IO], guarded by cancellation and a catch,
     *  5. write the *real* result: status, message, history row, spoken reply.
     */
    private fun onFinalResult(text: String) {
        if (text.isBlank()) {
            // The recogniser reported success but produced nothing usable.
            onFailure(SpeechError.NO_MATCH)
            return
        }
        runCommand(text, InputSource.VOICE)
    }

    /**
     * PHASE P1.6 — THE one pipeline, shared by voice and debug text.
     *
     * Everything that makes a command correct lives here and only here: parse off
     * the main thread, duplicate suppression before any side effect, barge-in on
     * TTS, the cancellation guard, the acknowledge-then-execute-then-publish
     * order. [onFinalResult] and [onSubmitTextInput] are both just callers, which
     * is what guarantees typed input cannot drift from speech.
     *
     * [source] is carried for attribution only; it changes no behaviour. That is
     * deliberate — a debug affordance must not alter the thing it is testing.
     */
    private fun runCommand(text: String, source: InputSource) {

        // A new utterance supersedes any execution still in flight. Cancelling is
        // correct rather than rude: a result computed for the *previous* sentence
        // must never be presented as the answer to this one.
        executionJob?.cancel()

        // PHASE 6.5 (D1): the card is NOT reset to PROCESSING here. Parsing and
        // the duplicate check run first, so a suppressed repeat can never be left
        // showing "Processing…" — the defect that made D1 necessary.
        executionJob = viewModelScope.launch {
            val command = withContext(computeDispatcher) { commandParser.parse(text) }

            if (isDuplicate(command)) {
                // PHASE 6.5 (D1): nothing is executed twice, and the card must go
                // back to describing the FIRST attempt.
                //
                // WHY THE CARD IS REBUILT RATHER THAN LEFT ALONE: by the time this
                // runs, the recogniser has already driven the card through
                // LISTENING and PROCESSING for this repeat, and startListening()
                // cleared the visible fields. "Leave the previous card untouched"
                // therefore has to mean *restore* it, or the user is left looking
                // at "Processing…" — the exact defect D1 was meant to remove.
                // NOTE: called ON the state, not through copy() — copy()'s first
                // positional parameter is `status`, so `it.copy(x)` would read as
                // a status and does not compile.
                //
                // V1.4: while a confirmation gate is open there is no settled
                // card to restore — the gate IS the live card. A suppressed
                // repeat must leave it untouched (buttons, details and status),
                // or the duplicate would silently downgrade CONFIRMING to an
                // older result.
                _uiState.update { state ->
                    // PHASE A-09: an open app question is a live card too.
                    if (state.pendingConfirmation != null || state.pendingAppChoice != null) {
                        state
                    } else {
                        state.suppressedDuplicateState()
                    }
                }
                return@launch
            }
            remember(command)
            val commandType = commandTypeFor(command)

            // PHASE A-09 — the app-choice question resolves HERE, in the same
            // pipeline that opened it, so a spoken digit, a typed digit and a tap
            // cannot drift apart. A number, an exact label or a cancel word
            // consumes the question; anything else supersedes it (fail-closed: no
            // selection, no launch).
            val pendingChoice = _uiState.value.pendingAppChoice
            if (pendingChoice != null) {
                when (val answer = AppChoiceAnswers.of(
                    text,
                    pendingChoice.options,
                    languageTag = pendingChoice.languageTag
                )) {
                    is AppChoiceAnswers.Answer.Selected -> {
                        selectPendingAppChoice(pendingChoice, answer.index, decisionText = text)
                        return@launch
                    }
                    AppChoiceAnswers.Answer.Cancel -> {
                        dismissPendingAppChoice(
                            pendingChoice,
                            pendingChoice.cancelledMessage(),
                            speakReply = true,
                            auditEvent = AuditEvent.CHOICE_CANCELLED,
                            decisionText = text
                        )
                        return@launch
                    }
                    null -> {
                        // Not an answer to the question: this utterance supersedes
                        // it. Nothing was launched, and the row says so.
                        dismissPendingAppChoice(
                            pendingChoice,
                            pendingChoice.cancelledMessage(),
                            speakReply = false,
                            auditEvent = AuditEvent.CHOICE_SUPERSEDED,
                            decisionText = text
                        )
                    }
                }
            }

            // V1.4 — the confirmation gate resolves HERE, inside the same
            // pipeline that opened it, so voice and typed answers behave
            // identically. An explicit "yes"/"no" consumes the pending gate;
            // anything else is a NEW command and supersedes it — fail-closed:
            // absent an explicit yes the gated action is cancelled (with a
            // truthful row), never dispatched. A resolution publishes through
            // the gate's own stored transcript, so it returns before the card
            // reset below: there is no new interaction to reset.
            val pendingGate = _uiState.value.pendingConfirmation
            if (pendingGate != null) {
                when (ConfirmationAnswers.of(
                    text,
                    languageTag = pendingGate.languageTag
                )) {
                    ConfirmationAnswers.Answer.CONFIRM -> {
                        confirmPendingGate(pendingGate, decisionText = text)
                        return@launch
                    }
                    ConfirmationAnswers.Answer.CANCEL -> {
                        dismissPendingGate(
                            pendingGate,
                            pendingGate.cancelMessage(),
                            speakReply = true,
                            auditEvent = AuditEvent.GATE_CANCELLED,
                            decisionText = text
                        )
                        return@launch
                    }
                    null -> {
                        // Not an answer to the gate: this utterance supersedes it.
                        dismissPendingGate(
                            pendingGate,
                            pendingGate.cancelMessage(),
                            speakReply = false,
                            auditEvent = AuditEvent.GATE_SUPERSEDED,
                            decisionText = text
                        )
                    }
                }
            }

            // Only now, with real work to do, does the card start over.
            _uiState.update {
                it.copy(
                    status = AssistantStatus.PROCESSING,
                    outcomeStatus = null,
                    inputSource = source,
                    rawSpeech = text,
                    normalizedText = text.lowercase().trim(),
                    commandType = null,
                    commandLabel = null,
                    handler = null,
                    message = null,
                    spokenReply = null,
                    lastSpokenText = null,
                    pendingSettingsAction = null,
                    pendingCommand = null,
                    pendingRawSpeech = null
                )
            }

            // PHASE 6.5 (D7): a new utterance is the one case where barge-in is
            // wanted — if ARIA is mid-sentence, the user talking must silence it.
            //
            // PHASE A-11: for a VOICE turn this is now normally a no-op, because
            // `startListening()` already stopped and detached the previous
            // utterance when the microphone opened. It still matters for the two
            // paths that reach `runCommand` without a start: TYPED input (which
            // must keep its existing command-path barge-in and never touch a
            // microphone), and a reply that began during the recognition session
            // itself. Keeping it is what makes the two routes behave alike.
            stopCurrentUtterance()

            val auditContext = auditContextFor(command, text, commandType, source)

            // Acknowledge now: the microphone is closed, so speech output no
            // longer overlaps the user's voice.
            withActiveAuditContext(auditContext) { acknowledgeOutLoud() }

            executeAndPublish(
                context = auditContext,
                text = text,
                command = command,
                commandType = commandType,
                source = source,
                execute = { executeSafely(command, auditContext) }
            )
        }
    }

    /**
     * Runs the executor, converting anything it throws into an honest result.
     *
     * WHY NOT LET [ActionExecutor]'s own guarantee suffice: the interface promises
     * a total function, but this is a boundary into Android system services on a
     * background thread — a `SecurityException` from a vendor `AudioManager` must
     * not take the app down. [CancellationException] is rethrown so coroutine
     * cancellation keeps working.
     */
    private suspend fun executeSafely(
        command: AssistantCommand,
        auditContext: AuditContext? = null
    ): ExecutionResult = executeWithAudit(auditContext) { actionExecutor.execute(command) }

    /**
     * V1.4 — the consented dispatch, with the same safety net as
     * [executeSafely]: a boundary into `startActivity`/`SmsManager` must never
     * crash the app, and cancellation keeps working.
     */
    private suspend fun executeConfirmedSafely(
        command: AssistantCommand,
        auditContext: AuditContext? = null
    ): ExecutionResult = executeWithAudit(auditContext) { actionExecutor.executeConfirmed(command) }

    /** A-09 choice dispatch uses the same audit boundary as the other two paths. */
    private suspend fun executeAppChoiceSafely(
        choice: AppChoice,
        auditContext: AuditContext? = null
    ): ExecutionResult = executeWithAudit(auditContext) { actionExecutor.executeAppChoice(choice) }

    /**
     * The one execution boundary used by all three dispatch methods. The marker
     * is set immediately before the delegate call, so cancellation before that
     * call is distinguishable from cancellation after dispatch began.
     */
    private suspend fun executeWithAudit(
        context: AuditContext?,
        block: suspend () -> ExecutionResult
    ): ExecutionResult {
        val result = try {
            withContext(ioDispatcher) {
                if (context != null) context.dispatchStarted = true
                block()
            }
        } catch (cancellation: CancellationException) {
            if (context != null) recordAuditCancellation(context)
            throw cancellation
        } catch (error: RuntimeException) {
            ExecutionResult.Failure(ActionMessages.UNEXPECTED)
        }

        // The caller records a normal result after publish()/speak(), so a
        // synchronous TTS failure belongs to the same entry and audit I/O never
        // delays the card or reply. NeedsConfirmation/NeedsChoice are recorded
        // by openGate/openAppChoice instead.
        return result
    }

    /**
     * Executes and publishes under one cancellation boundary. The inner executor
     * guard covers cancellation while the delegate is suspended; this outer
     * guard also covers the small window after it returns but before publish.
     * Once-only markers prevent the two guards from writing duplicate entries.
     */
    private suspend fun executeAndPublish(
        context: AuditContext,
        text: String,
        command: AssistantCommand,
        commandType: String,
        source: InputSource,
        execute: suspend () -> ExecutionResult
    ) {
        try {
            val result = execute()
            // A confirmed/selected dispatch normally returns a final result.
            // If a delegate instead opens another question, do not erase the
            // confirmation/selection decision that has already happened.
            if (context.event != AuditEvent.COMMAND &&
                (result is ExecutionResult.NeedsConfirmation || result is ExecutionResult.NeedsChoice)
            ) {
                recordAuditResult(context, result)
            }
            val disposition = withActiveAuditContext(context) {
                publish(text, command, commandType, result, source, context)
            }
            when (disposition) {
                PublishDisposition.RESULT -> recordAuditResult(context, result)
                PublishDisposition.GATE_OPENED,
                PublishDisposition.CHOICE_OPENED -> context.resultRecorded = true
            }
        } catch (cancellation: CancellationException) {
            recordAuditCancellation(context)
            throw cancellation
        }
    }

    /**
     * Writes the outcome of [command] into the state and speaks it.
     *
     * PHASE A-05 — THE RESULT THAT GETS HERE IS THE HANDLER'S, NOT THE FAKE'S:
     * in production [actionExecutor] is [com.example.aria.actions.AndroidActionExecutor],
     * so the assurance this method reads is the one the handler attached (torch
     * timeout → REQUESTED, a launch → HANDED_OFF, a read-back → VERIFIED).
     *
     * The record's [CommandRecord.status] is mapped from the *result*, not from
     * optimism: only a VERIFIED [ExecutionResult.Success] is `SUCCESS`;
     * [ExecutionResult.NotUnderstood] is the distinct neutral
     * `NOT_UNDERSTOOD` outcome, while a real failure is `ERROR`.
     *
     * PHASE A-05: an [ExecutionResult.Success] that carries REQUESTED or
     * HANDED_OFF assurance is recorded as such, so the row and the card cannot
     * claim a completion the handler never observed.
     */
    private fun publish(
        text: String,
        command: AssistantCommand,
        commandType: String,
        result: ExecutionResult,
        source: InputSource,
        auditContext: AuditContext? = null
    ): PublishDisposition {
        // V1.4: a resolved-but-unconsented call/SMS is not a finished outcome —
        // no row, no settled card. It opens the gate instead; the ONE truthful
        // row is written when the gate leaves (dispatch or cancellation).
        if (result is ExecutionResult.NeedsConfirmation) {
            openGate(text, command, commandType, result, source, auditContext)
            return PublishDisposition.GATE_OPENED
        }

        // PHASE A-09: two apps answer to the same words, so nothing may be
        // launched yet. Like the consent gate this is not a finished outcome, so it
        // writes no row of its own — the ONE row is written when the question
        // leaves (selection, cancel, timeout, ON_STOP, supersede, speech failure).
        if (result is ExecutionResult.NeedsChoice) {
            openAppChoice(text, command, commandType, result, source, auditContext)
            return PublishDisposition.CHOICE_OPENED
        }

        val status = statusFor(result)
        val record = CommandRecord(
            id = nextHistoryId(),
            timestampMillis = clockMillis(),
            rawSpeech = text,
            normalizedText = text.lowercase().trim(),
            commandType = commandType,
            handler = HandlerNames.forCommand(command),
            status = status,
            message = result.message,
            source = source
        )

        _uiState.update {
            it.copy(
                status = status,
                outcomeStatus = status,
                inputSource = source,
                rawSpeech = record.rawSpeech,
                normalizedText = record.normalizedText,
                commandType = record.commandType,
                commandLabel = command.displayName,
                handler = record.handler,
                message = record.message,
                history = capHistory(listOf(record) + it.history),
                // PHASE 6: a missing permission is carried to the card as a
                // *hint*, never acted on: ARIA does not open settings by itself.
                pendingSettingsAction = (result as? ExecutionResult.RequiresPermission)
                    ?.settingsIntentAction,
                // PHASE 6.5 (D2): remember WHAT was refused so the grant can be
                // acted on without asking the user to repeat themselves.
                pendingCommand = if (result is ExecutionResult.RequiresPermission) command else null,
                pendingRawSpeech = if (result is ExecutionResult.RequiresPermission) text else null,
                isAwaitingPermission = false
            )
        }

        // PHASE 6.5 (D1): snapshot the card *before* speaking, so a later
        // suppressed duplicate can put the user back on this settled result
        // instead of the LISTENING/PROCESSING state its own recognition caused.
        rememberSettledState(_uiState.value)

        // PHASE 12: persist AFTER the state update, and persist the state's own
        // list rather than "record + old list" — there is then exactly one source
        // of truth for what is on disk, and the cap is applied in one place.
        //
        // D1 is untouched by construction: a suppressed duplicate returns before
        // publish(), so it can never create a second row here.
        persistHistory()

        // The result sentence is what gets spoken: the user asked for something,
        // so being told what actually happened is the useful reply. The rotating
        // "I heard you" acknowledgements stay as the pre-execution sound.
        speak(result.message)
        return PublishDisposition.RESULT
    }

    // ── V1.4 — call/SMS confirmation gate ────────────────────────────────────

    /**
     * V1.4 — opens the gate for an already-resolved call/SMS.
     *
     * Called from [publish] INSTEAD of writing a history row: an attempt that
     * is still waiting for consent has not happened yet, so recording it now
     * would claim more than the truth. The ONE row — dispatch, failure, or
     * cancellation — is written when the gate leaves.
     */
    private fun openGate(
        text: String,
        command: AssistantCommand,
        commandType: String,
        result: ExecutionResult.NeedsConfirmation,
        source: InputSource,
        initialAuditContext: AuditContext? = null
    ) {
        val auditContext = initialAuditContext?.copy(
            event = AuditEvent.GATE_OPENED,
            decisionText = null,
            dispatchStarted = false
        ) ?: auditContextFor(
            command,
            text,
            commandType,
            source,
            event = AuditEvent.GATE_OPENED
        )
        val gate = PendingConfirmation(
            id = nextConfirmationId.incrementAndGet(),
            kind = when (command) {
                is AssistantCommand.SendMessage -> ConfirmationKind.SMS
                // NeedsConfirmation is produced only for calls and messages;
                // any other producer fails closed to the call wording.
                else -> ConfirmationKind.CALL
            },
            command = command,
            contactName = result.contactName,
            phoneNumber = result.phoneNumber,
            smsText = result.smsText,
            rawSpeech = text,
            normalizedText = text.lowercase().trim(),
            commandType = commandType,
            source = source,
            languageTag = languageSettings.current()
        )

        _uiState.update {
            it.copy(
                status = AssistantStatus.CONFIRMING,
                outcomeStatus = AssistantStatus.CONFIRMING,
                inputSource = source,
                rawSpeech = text,
                normalizedText = text.lowercase().trim(),
                commandType = commandType,
                commandLabel = command.displayName,
                handler = HandlerNames.forCommand(command),
                message = result.message,
                spokenReply = null,
                lastSpokenText = null,
                pendingSettingsAction = null,
                pendingCommand = null,
                pendingRawSpeech = null,
                pendingConfirmation = gate
            )
        }

        // Arm the 20-second auto-cancel. The window verifies the gate id before
        // acting, so a window that outlives its gate can never cancel the next.
        confirmationTimeoutJob?.cancel()
        confirmationTimeoutJob = viewModelScope.launch {
            confirmationWindow.waitForConfirmation(CONFIRMATION_TIMEOUT_MILLIS)
            val current = _uiState.value.pendingConfirmation
            if (current?.id == gate.id) {
                dismissPendingGate(
                    gate,
                    gate.timeoutMessage(),
                    speakReply = true,
                    auditEvent = AuditEvent.GATE_TIMED_OUT
                )
            }
        }

        // Ask out loud so a hands-free user hears the question. Speech must not
        // repaint the state: CONFIRMING is in the speak() keep-set.
        withActiveAuditContext(auditContext) { speak(result.message) }
        recordAuditDecision(
            auditContext,
            event = AuditEvent.GATE_OPENED,
            resultType = AuditResultType.NEEDS_CONFIRMATION,
            message = result.message
        )
    }

    /**
     * V1.4 — the Confirm button and the spoken/typed "yes" both land here.
     *
     * The gate is consumed from the state FIRST, synchronously on the main
     * thread, and only then does the dispatch job start — so a double tap, a
     * racing voice answer, or a late callback finds no gate and is a no-op.
     * "Dispatch exactly once after consent" is structural, not a flag.
     */
    private fun confirmPendingGate(gate: PendingConfirmation, decisionText: String? = null) {
        if (!consumeGate(gate)) return
        // The prompt may still be speaking; the result sentence replaces it.
        stopCurrentUtterance()
        // Single-flight: a parse still in flight must not publish over the
        // consented result (the same rule runCommand applies to itself).
        executionJob?.cancel()
        val auditContext = auditContextFor(
            gate.command,
            gate.rawSpeech,
            gate.commandType,
            gate.source,
            event = AuditEvent.GATE_CONFIRMED,
            decisionText = decisionText
        )
        executionJob = viewModelScope.launch {
            executeAndPublish(
                context = auditContext,
                text = gate.rawSpeech,
                command = gate.command,
                commandType = gate.commandType,
                source = gate.source,
                execute = { executeConfirmedSafely(gate.command, auditContext) }
            )
        }
    }

    /**
     * V1.4 — every non-consent exit of the gate: cancel button, spoken "no",
     * 20-second timeout, ON_STOP, a superseding command, a speech failure.
     *
     * Writes ONE truthful REJECTED row — what was cancelled, and that nothing
     * was dispatched — then settles the card on it. [speakReply] is false for
     * exits that immediately replace the card (supersede) or leave the
     * foreground (ON_STOP): the row is the record, the audio would be noise.
     */
    private fun dismissPendingGate(
        gate: PendingConfirmation,
        message: String,
        speakReply: Boolean,
        auditEvent: AuditEvent = AuditEvent.GATE_CANCELLED,
        decisionText: String? = null
    ) {
        // Stale callback: this gate already left (confirmed, cancelled, timed
        // out). No second row, no second anything.
        if (!consumeGate(gate)) return

        // The prompt may still be audible; every exit silences it before the
        // card changes meaning (a supersede's own acknowledgement comes next).
        stopCurrentUtterance()

        val auditContext = auditContextFor(
            gate.command,
            gate.rawSpeech,
            gate.commandType,
            gate.source,
            event = auditEvent,
            decisionText = decisionText
        )
        val record = CommandRecord(
            id = nextHistoryId(),
            timestampMillis = clockMillis(),
            rawSpeech = gate.rawSpeech,
            normalizedText = gate.normalizedText,
            commandType = gate.commandType,
            handler = HandlerNames.forCommand(gate.command),
            status = AssistantStatus.REJECTED,
            message = message,
            source = gate.source
        )

        _uiState.update {
            it.copy(
                status = AssistantStatus.REJECTED,
                outcomeStatus = AssistantStatus.REJECTED,
                inputSource = gate.source,
                rawSpeech = gate.rawSpeech,
                normalizedText = gate.normalizedText,
                commandType = gate.commandType,
                commandLabel = gate.command.displayName,
                handler = record.handler,
                message = message,
                history = capHistory(listOf(record) + it.history),
                pendingSettingsAction = null,
                pendingCommand = null,
                pendingRawSpeech = null
            )
        }

        rememberSettledState(_uiState.value)
        persistHistory()
        withActiveAuditContext(auditContext) {
            if (speakReply) speak(message)
        }
        recordAuditDecision(
            auditContext,
            event = auditEvent,
            resultType = AuditResultType.CANCELLED,
            message = message
        )
    }

    /**
     * V1.4 — takes [gate] out of the state in one synchronous step.
     *
     * Returns false when the state no longer holds this exact gate (already
     * resolved, or a newer gate replaced it), which is what makes every stale
     * callback a no-op. The timeout job is cancelled in the same step, so an
     * auto-cancel can never race the resolution it belongs to.
     */
    private fun consumeGate(gate: PendingConfirmation): Boolean {
        if (_uiState.value.pendingConfirmation?.id != gate.id) return false
        confirmationTimeoutJob?.cancel()
        confirmationTimeoutJob = null
        _uiState.update { it.copy(pendingConfirmation = null) }
        return true
    }

    /** V1.4 — the Confirm button. No pending gate means nothing to dispatch. */
    fun onConfirmationConfirmed() {
        val gate = _uiState.value.pendingConfirmation ?: return
        confirmPendingGate(gate)
    }

    /** V1.4 — the Cancel button. No pending gate means nothing to cancel. */
    fun onConfirmationCancelled() {
        val gate = _uiState.value.pendingConfirmation ?: return
        dismissPendingGate(gate, gate.cancelMessage(), speakReply = true)
    }

    /** V1.4 — truthful wording for each kind of gate exit. */
    private fun PendingConfirmation.cancelMessage(): String = when (kind) {
        ConfirmationKind.CALL -> ActionMessages.callCancelled(contactName)
        ConfirmationKind.SMS -> ActionMessages.smsCancelled(contactName)
    }

    private fun PendingConfirmation.timeoutMessage(): String = when (kind) {
        ConfirmationKind.CALL -> ActionMessages.callConfirmationTimedOut(contactName)
        ConfirmationKind.SMS -> ActionMessages.smsConfirmationTimedOut(contactName)
    }

    // ── PHASE A-09 — app-disambiguation choice ───────────────────────────────

    /**
     * PHASE A-09 — asks which app the user meant, and launches nothing.
     *
     * Called from [publish] INSTEAD of writing a history row, for the same reason
     * the consent gate is: a question is not an outcome. The ONE row — the launch,
     * or the cancellation — is written when the question leaves. Until then the
     * card shows the spoken name and the numbered options
     * ([AssistantUiState.pendingAppChoice]).
     *
     * The 20-second window is armed here and, exactly like the consent gate's,
     * re-checks the question's id before acting, so a window that outlives its
     * question can never cancel the next one.
     */
    private fun openAppChoice(
        text: String,
        command: AssistantCommand,
        commandType: String,
        result: ExecutionResult.NeedsChoice,
        source: InputSource,
        initialAuditContext: AuditContext? = null
    ) {
        val auditContext = initialAuditContext?.copy(
            event = AuditEvent.CHOICE_OPENED,
            decisionText = null,
            dispatchStarted = false
        ) ?: auditContextFor(
            command,
            text,
            commandType,
            source,
            event = AuditEvent.CHOICE_OPENED
        )
        val choice = PendingAppChoice(
            id = nextAppChoiceId.incrementAndGet(),
            spokenName = result.spokenName,
            options = result.options,
            remainingCount = result.remainingCount,
            command = command,
            rawSpeech = text,
            normalizedText = text.lowercase().trim(),
            commandType = commandType,
            source = source,
            languageTag = languageSettings.current()
        )

        _uiState.update {
            it.copy(
                status = AssistantStatus.CHOOSING_APP,
                outcomeStatus = AssistantStatus.CHOOSING_APP,
                inputSource = source,
                rawSpeech = text,
                normalizedText = text.lowercase().trim(),
                commandType = commandType,
                commandLabel = command.displayName,
                handler = HandlerNames.forCommand(command),
                message = choice.message,
                spokenReply = null,
                lastSpokenText = null,
                pendingSettingsAction = null,
                pendingCommand = null,
                pendingRawSpeech = null,
                pendingConfirmation = null,
                pendingAppChoice = choice
            )
        }

        appChoiceTimeoutJob?.cancel()
        appChoiceTimeoutJob = viewModelScope.launch {
            confirmationWindow.waitForConfirmation(CONFIRMATION_TIMEOUT_MILLIS)
            val current = _uiState.value.pendingAppChoice
            if (current?.id == choice.id) {
                dismissPendingAppChoice(
                    choice,
                    choice.timedOutMessage(),
                    speakReply = true,
                    auditEvent = AuditEvent.CHOICE_TIMED_OUT
                )
            }
        }

        // Ask out loud, so a hands-free user hears the options. Speech must not
        // repaint the state: CHOOSING_APP is in the speak() keep-set.
        withActiveAuditContext(auditContext) { speak(choice.message) }
        recordAuditDecision(
            auditContext,
            event = AuditEvent.CHOICE_OPENED,
            resultType = AuditResultType.NEEDS_CHOICE,
            message = result.message
        )
    }

    /**
     * PHASE A-09 — the user chose one of the offered apps.
     *
     * The question is consumed from the state FIRST, synchronously on the main
     * thread, and only then does the launch job start — so a double tap, a racing
     * spoken answer or a late callback finds no question and is a no-op. "Launch
     * exactly once after a choice" is structural, not a flag.
     */
    private fun selectPendingAppChoice(
        choice: PendingAppChoice,
        selectedIndex: Int,
        decisionText: String? = null
    ) {
        val selected = choice.options.getOrNull(selectedIndex) ?: return
        if (!consumeAppChoice(choice)) return
        stopCurrentUtterance()
        // Single-flight, exactly as the consent gate does: a parse still in flight
        // must not publish over the chosen result.
        executionJob?.cancel()
        val auditContext = auditContextFor(
            choice.command,
            choice.rawSpeech,
            choice.commandType,
            choice.source,
            event = AuditEvent.CHOICE_SELECTED,
            decisionText = decisionText
        )
        executionJob = viewModelScope.launch {
            executeAndPublish(
                context = auditContext,
                text = choice.rawSpeech,
                command = choice.command,
                commandType = choice.commandType,
                source = choice.source,
                execute = { executeAppChoiceSafely(selected, auditContext) }
            )
        }
    }

    /**
     * PHASE A-09 — every non-selection exit of the question: the Cancel button,
     * a spoken/typed cancel, the 20-second timeout, ON_STOP, a superseding
     * command, a speech failure.
     *
     * Writes ONE truthful row — what was not chosen, and that nothing was opened —
     * and settles the card on it. [speakReply] is false for exits that immediately
     * replace the card (supersede) or leave the foreground (ON_STOP): the row is
     * the record, the audio would be noise.
     */
    private fun dismissPendingAppChoice(
        choice: PendingAppChoice,
        message: String,
        speakReply: Boolean,
        auditEvent: AuditEvent = AuditEvent.CHOICE_CANCELLED,
        decisionText: String? = null
    ) {
        // Stale callback: this question already left. No second row, no launch.
        if (!consumeAppChoice(choice)) return

        stopCurrentUtterance()

        val auditContext = auditContextFor(
            choice.command,
            choice.rawSpeech,
            choice.commandType,
            choice.source,
            event = auditEvent,
            decisionText = decisionText
        )
        val record = CommandRecord(
            id = nextHistoryId(),
            timestampMillis = clockMillis(),
            rawSpeech = choice.rawSpeech,
            normalizedText = choice.normalizedText,
            commandType = choice.commandType,
            handler = HandlerNames.forCommand(choice.command),
            status = AssistantStatus.REJECTED,
            message = message,
            source = choice.source
        )

        _uiState.update {
            it.copy(
                status = AssistantStatus.REJECTED,
                outcomeStatus = AssistantStatus.REJECTED,
                inputSource = choice.source,
                rawSpeech = choice.rawSpeech,
                normalizedText = choice.normalizedText,
                commandType = choice.commandType,
                commandLabel = choice.command.displayName,
                handler = record.handler,
                message = message,
                history = capHistory(listOf(record) + it.history),
                pendingSettingsAction = null,
                pendingCommand = null,
                pendingRawSpeech = null
            )
        }

        rememberSettledState(_uiState.value)
        persistHistory()
        withActiveAuditContext(auditContext) {
            if (speakReply) speak(message)
        }
        recordAuditDecision(
            auditContext,
            event = auditEvent,
            resultType = AuditResultType.CANCELLED,
            message = message
        )
    }

    /**
     * PHASE A-09 — takes [choice] out of the state in one synchronous step.
     *
     * Returns false when the state no longer holds this exact question (already
     * resolved, or replaced), which is what makes every stale callback a no-op.
     * The timeout job is cancelled in the same step, so an auto-cancel can never
     * race the selection it belongs to.
     */
    private fun consumeAppChoice(choice: PendingAppChoice): Boolean {
        if (_uiState.value.pendingAppChoice?.id != choice.id) return false
        appChoiceTimeoutJob?.cancel()
        appChoiceTimeoutJob = null
        _uiState.update { it.copy(pendingAppChoice = null) }
        return true
    }

    /**
     * PHASE A-09 — the tap on one offered option (0-based, as the card renders
     * them). No open question, or an index that is not on the card: a no-op.
     */
    fun onAppChoiceSelected(index: Int) {
        val choice = _uiState.value.pendingAppChoice ?: return
        selectPendingAppChoice(choice, index)
    }

    /** PHASE A-09 — the card's Cancel button. No open question means nothing to cancel. */
    fun onAppChoiceCancelled() {
        val choice = _uiState.value.pendingAppChoice ?: return
        dismissPendingAppChoice(choice, choice.cancelledMessage(), speakReply = true)
    }

    /**
     * PHASE 6.5 (D7) / V1.4 — barge-in: silence whatever ARIA is saying right
     * now and detach the utterance ids, so a superseded reply can never settle
     * the newer card.
     *
     * PHASE A-11 — this is now called at LISTENING START as well
     * ([startListening]), not only when a command result arrives. Same mechanism,
     * earlier moment: no second stop path was introduced.
     *
     * IDEMPOTENT BY CONSTRUCTION, AND THAT MATTERS NOW: the engine is only asked
     * to stop when an utterance id is still attached. So in the ordinary voice path
     * — tap (stops, if a reply is playing), command, result — `runCommand`'s own
     * stop arrives with `currentUtteranceId` already null and makes no second
     * `stop()` call. A reply that is still sounding is silenced exactly once, and a
     * call to this function when nothing is speaking does nothing observable.
     *
     * The ids are cleared UNCONDITIONALLY, even when no stop was issued: an id that
     * outlived its utterance would let a late callback match the next one.
     *
     * Touches NO pending state — no gate, no app choice, no timeout job. That is
     * what lets a mic tap silence the consent prompt while leaving the question
     * answerable.
     */
    private fun stopCurrentUtterance() {
        currentUtteranceId?.let { textToSpeechManager.stop() }
        currentUtteranceId = null
        awaitingUtteranceId = null
    }

    /**
     * Maps an outcome to the status shown on the card.
     *
     * `NotUnderstood` maps to the neutral **NOT_UNDERSTOOD** status: nothing
     * failed and nothing was attempted, so it is neither success nor failure.
     * `NotSupported` is **ERROR** because the requested action could not be
     * completed and the user needs to see that it did not happen.
     *
     * PHASE A-05 — a [ExecutionResult.Success] is no longer one status. Its
     * [Assurance] says how much ARIA observed, and the mapping follows it:
     * VERIFIED → SUCCESS ("COMPLETED"), REQUESTED → REQUESTED, HANDED_OFF →
     * HANDED_OFF ("SENT"). Every other mapping is unchanged.
     */
    private fun statusFor(result: ExecutionResult): AssistantStatus = when (result) {
        is ExecutionResult.Success -> when (result.assurance) {
            Assurance.VERIFIED -> AssistantStatus.SUCCESS
            Assurance.REQUESTED -> AssistantStatus.REQUESTED
            Assurance.HANDED_OFF -> AssistantStatus.HANDED_OFF
        }
        is ExecutionResult.NotUnderstood -> AssistantStatus.NOT_UNDERSTOOD
        // PHASE 6.5: a deliberate refusal is neither a success nor a failure.
        is ExecutionResult.Rejected -> AssistantStatus.REJECTED
        is ExecutionResult.Failure -> AssistantStatus.ERROR
        is ExecutionResult.NotSupported -> AssistantStatus.ERROR
        is ExecutionResult.RequiresPermission -> AssistantStatus.ERROR
        // V1.4: unreachable through publish() (openGate returns first), but the
        // mapping exists so a future caller cannot forget the gate's status.
        is ExecutionResult.NeedsConfirmation -> AssistantStatus.CONFIRMING
        // PHASE A-09: likewise unreachable through publish() (openAppChoice
        // returns first). A question is not PROCESSING — nothing is running — and
        // it is emphatically not SUCCESS.
        is ExecutionResult.NeedsChoice -> AssistantStatus.CHOOSING_APP
    }

    /**
     * The stable history/debug identifier for [command].
     *
     * WHY NOT `displayName`: the display name is prose meant for humans ("Set
     * Volume to 40%"). History rows and later phases (persistence, filters) need
     * something stable and greppable, which is what the uppercase simple name
     * gives — and it keeps the Phase 2..5 field meaningful now that it is finally
     * populated.
     */
    private fun commandTypeFor(command: AssistantCommand): String =
        CommandTypeNaming.of(command)

    /** PHASE 6.5 (D1) — the settled card of the last executed command. */
    private var settledState: AssistantUiState? = null

    /** PHASE 6.5 (D1) — records the card as it was after [publish]. */
    private fun rememberSettledState(state: AssistantUiState) {
        settledState = state
    }

    /**
     * PHASE 6.5 (D1) — the card a suppressed duplicate must show.
     *
     * Copies the visible fields of the last settled card — everything except the
     * live speaking flags, which the recognition pass just changed and which must
     * not be resurrected. When there is no snapshot (defensive: a duplicate can
     * only exist after a publish) the current state is returned unchanged.
     */
    private fun AssistantUiState.suppressedDuplicateState(): AssistantUiState {
        val settled = settledState ?: return this
        return copy(
            status = settled.status,
            outcomeStatus = settled.outcomeStatus,
            languageTag = settled.languageTag,
            inputSource = settled.inputSource,
            rawSpeech = settled.rawSpeech,
            normalizedText = settled.normalizedText,
            commandType = settled.commandType,
            commandLabel = settled.commandLabel,
            handler = settled.handler,
            message = settled.message,
            spokenReply = settled.spokenReply,
            lastSpokenText = settled.lastSpokenText,
            pendingSettingsAction = settled.pendingSettingsAction,
            pendingCommand = settled.pendingCommand,
            pendingRawSpeech = settled.pendingRawSpeech
        )
    }

    /** True when [command] is identical to the one executed moments ago. */
    private fun isDuplicate(command: AssistantCommand): Boolean {
        val previous = lastCommand ?: return false
        val elapsed = clockMillis() - lastCommandAtMillis
        return previous == command && elapsed in 0..DUPLICATE_WINDOW_MILLIS
    }

    private fun remember(command: AssistantCommand) {
        lastCommand = command
        lastCommandAtMillis = clockMillis()
    }

    /** Records a TTS failure using only the current card's existing facts. */
    private fun recordTtsFailure(error: TtsError) {
        activeAuditContext?.let { context ->
            context.ttsError = error
            return
        }
        val state = _uiState.value
        val context = AuditContext(
            command = AssistantCommand.Unknown(state.rawSpeech.orEmpty()),
            text = state.rawSpeech ?: SpeechMessages.NO_SPEECH_CAPTURED,
            commandType = auditRecorder.normalizeCommandType(state.commandType),
            source = state.inputSource,
            event = AuditEvent.SPEECH_FAILURE
        )
        recordAuditDecision(
            context,
            event = AuditEvent.SPEECH_FAILURE,
            resultType = AuditResultType.FAILURE,
            message = TtsMessages.forError(error),
            ttsError = error
        )
    }

    /**
     * Some engines emit SpeakFailed synchronously before returning null. Record
     * that event once, and use the null return as the fallback when no event was
     * accepted; this avoids a duplicate audit entry without changing TTS calls.
     */
    private fun requestSpeech(reply: String, priority: SpeakPriority): String? {
        val previousInProgress = ttsCallInProgress
        val previousRecorded = ttsFailureRecordedDuringCall
        ttsCallInProgress = true
        ttsFailureRecordedDuringCall = false
        try {
            val utteranceId = textToSpeechManager.speak(reply, priority)
            // A manager may report SpeakFailed synchronously and then return
            // null. The event wins; the null return is only the fallback when
            // no failure event was accepted during this call.
            if (utteranceId == null && !ttsFailureRecordedDuringCall) {
                nullSpeakFailureAtMillis = clockMillis()
                recordTtsFailure(TtsError.SPEAK_FAILED)
            } else {
                nullSpeakFailureAtMillis = null
            }
            return utteranceId
        } finally {
            ttsCallInProgress = previousInProgress
            ttsFailureRecordedDuringCall = previousRecorded
        }
    }

    /**
     * PHASE 6 — speaks one sentence (a command result) through the same rules as
     * [acknowledgeOutLoud]: mute wins, a dead engine still shows the text.
     *
     * WHY A SECOND METHOD RATHER THAN GENERALISING THE FIRST: the acknowledgement
     * rotates through a fixed list and counts turns; a result is a fixed sentence
     * that must never be counted or rotated. Folding them together would mean a
     * boolean flag deciding which half runs — two clear methods are better.
     */
    private fun speak(reply: String) {
        val state = _uiState.value

        if (!state.ttsEnabled) {
            _uiState.update { it.copy(lastSpokenText = null, spokenReply = reply) }
            return
        }

        if (!state.isTtsAvailable) {
            recordTtsFailure(TtsError.ENGINE_INIT_FAILED)
            _uiState.update {
                it.copy(
                    spokenReply = reply,
                    ttsMessage = TtsMessages.forError(TtsError.ENGINE_INIT_FAILED)
                )
            }
            return
        }

        // PHASE 6.5 (D7): APPEND, so the result sentence queues behind the
        // acknowledgement instead of cutting it off mid-word.
        val utteranceId = requestSpeech(reply, SpeakPriority.APPEND)

        if (utteranceId != null) {
            // NOTE: [spokenTurns] is deliberately NOT incremented here. It exists
            // to rotate the fixed acknowledgement list; a result sentence is not
            // an acknowledgement, and counting it would make every second turn
            // skip a phrase.
            currentUtteranceId = utteranceId
            awaitingUtteranceId = utteranceId
            _uiState.update {
                it.copy(
                    // A failure, refusal, or unrecognised request is spoken too,
                    // but the card keeps its result status. SPEAKING must not
                    // repaint any of these settled outcomes.
                    status = if (isSettled(it.status)) {
                        it.status
                    } else {
                        AssistantStatus.SPEAKING
                    },
                    lastSpokenText = reply,
                    spokenReply = reply
                )
            }
        } else {
            _uiState.update {
                it.copy(
                    spokenReply = reply,
                    ttsMessage = TtsMessages.forError(TtsError.SPEAK_FAILED)
                )
            }
        }
    }

    /**
     * PHASE 3 — the speaking half of the loop.
     *
     * Three rules, in order:
     *  1. the user's mute wins over everything (no sound, no state change),
     *  2. an unavailable engine is not an error here: the reply is still written
     *     to the card as text, so nothing is lost,
     *  3. otherwise speak a short acknowledgement and let [onTtsEvent] decide
     *     when to leave the SPEAKING state.
     *
     * The pipeline stops here by design: Phase 5 replaces the *text* with a real
     * command result, and this method keeps working unchanged.
     */
    private fun acknowledgeOutLoud() {
        val state = _uiState.value
        val reply = TtsAcknowledgements.forTurn(spokenTurns)

        if (!state.ttsEnabled) {
            // Muted: still show what ARIA would have said, so the user can tell
            // the difference between "quiet" and "broken".
            _uiState.update {
                it.copy(lastSpokenText = null, spokenReply = reply)
            }
            return
        }

        if (!state.isTtsAvailable) {
            // The engine is dead. Still show the reply, and keep saying why.
            recordTtsFailure(TtsError.ENGINE_INIT_FAILED)
            _uiState.update {
                it.copy(
                    spokenReply = reply,
                    ttsMessage = TtsMessages.forError(TtsError.ENGINE_INIT_FAILED)
                )
            }
            return
        }

        val utteranceId = requestSpeech(reply, SpeakPriority.REPLACE)
        if (utteranceId != null) {
            spokenTurns++
            currentUtteranceId = utteranceId
            // A-11: the acknowledgement is an utterance ARIA is waiting on, so it
            // is recorded as one — exactly as speak() does for a result sentence.
            // It used to be tracked by `currentUtteranceId` alone, which only
            // worked because `isCurrentUtterance` accepted ANY event while
            // `awaitingUtteranceId` was null (nothing was awaited between the stop
            // and the result sentence). Now that an id-bearing event must match a
            // live awaited id, an id-bearing failure of the acknowledgement would
            // otherwise be dropped and the user would never be told the engine
            // refused their reply's cue. Recording it keeps that warning, and makes
            // "awaited" mean the same thing in both speak paths.
            awaitingUtteranceId = utteranceId
            _uiState.update {
                it.copy(
                    status = AssistantStatus.SPEAKING,
                    // This is the pre-execution acknowledgement, not the result
                    // card. Do not carry an older outcome into its completion.
                    outcomeStatus = null,
                    lastSpokenText = reply,
                    spokenReply = reply
                )
            }
        } else {
            // speak() refused: the engine is degraded but the app carries on.
            _uiState.update {
                it.copy(
                    spokenReply = reply,
                    ttsMessage = TtsMessages.forError(TtsError.SPEAK_FAILED)
                )
            }
        }
    }

    /**
     * PHASE 3 — single translation point from engine events to UI state.
     *
     * Deliberately narrow: audio events only ever touch the speaking fields, so
     * a late or duplicated callback can never rewrite a finished result card.
     */
    private fun onTtsEvent(event: TtsEvent) {
        when (event) {
            TtsEvent.Ready -> _uiState.update {
                it.copy(isTtsAvailable = true, ttsMessage = null)
            }

            is TtsEvent.Unavailable -> {
                if (ttsCallInProgress) ttsFailureRecordedDuringCall = true
                recordTtsFailure(event.error)
                _uiState.update { state ->
                    val settled = settledStatusFor(state)
                    state.copy(
                        isTtsAvailable = false,
                        ttsMessage = TtsMessages.forError(event.error),
                        // A dead engine must not leave the screen stuck on SPEAKING,
                        // but it must not invent SUCCESS for an older/other outcome.
                        status = if (state.status == AssistantStatus.SPEAKING) {
                            settled
                        } else {
                            state.status
                        },
                        outcomeStatus = if (state.status == AssistantStatus.SPEAKING) {
                            settled
                        } else {
                            state.outcomeStatus
                        }
                    )
                }
            }

            // PHASE 6.5 (D7) / V1.1 Phase 6: a start from a superseded
            // utterance must not repaint the current card. A non-null ID needs an
            // exact, non-null awaited-ID match; id-less starts stay permissive.
            // Synchronous starts emitted before speak() returns are harmless: the
            // call sites set SPEAKING after they receive the ID.
            is TtsEvent.SpeakStarted -> {
                val isOurs = isCurrentUtterance(event.utteranceId)
                _uiState.update { state ->
                    if (!isOurs || state.lastSpokenText == null || isSettled(state.status)) state
                    else state.copy(status = AssistantStatus.SPEAKING)
                }
            }

            is TtsEvent.SpeakFinished -> {
                // Accept the finish only for the utterance we are waiting on.
                val isOurs = isCurrentUtterance(event.utteranceId)
                if (isOurs) awaitingUtteranceId = null
                _uiState.update { state ->
                    if (!isOurs) {
                        state
                    } else if (state.status == AssistantStatus.SPEAKING) {
                        // Settle to the status the RESULT deserves; the history
                        // row preserves error, rejection, and not-understood outcomes.
                        val settled = settledStatusFor(state)
                        state.copy(status = settled, outcomeStatus = settled)
                    } else {
                        state
                    }
                }
            }

            is TtsEvent.SpeakFailed -> {
                val isOurs = isCurrentUtterance(event.utteranceId)
                val duplicateNullFailure = event.utteranceId == null &&
                    nullSpeakFailureAtMillis?.let { failedAt ->
                        clockMillis() - failedAt in 0..DUPLICATE_WINDOW_MILLIS
                    } == true
                // Consume the marker once; a later independent id-less failure
                // must not be hidden by the same fallback.
                nullSpeakFailureAtMillis = null
                if (isOurs) {
                    awaitingUtteranceId = null
                    if (ttsCallInProgress) ttsFailureRecordedDuringCall = true
                    if (!duplicateNullFailure) recordTtsFailure(TtsError.SPEAK_FAILED)
                }
                _uiState.update { state ->
                    // R1 (C2a): mirror SpeakFinished. A failure belonging to a
                    // superseded utterance must leave the CURRENT card alone — the
                    // id was computed above but this branch used to update the
                    // state regardless, so a late failure from an old reply
                    // repainted the new card with a stale "could not speak"
                    // warning. A non-matching event touches neither the status
                    // nor ttsMessage.
                    if (!isOurs) {
                        state
                    } else {
                        val settled = settledStatusFor(state)
                        state.copy(
                            status = if (state.status == AssistantStatus.SPEAKING) {
                                settled
                            } else {
                                state.status
                            },
                            outcomeStatus = if (state.status == AssistantStatus.SPEAKING) {
                                settled
                            } else {
                                state.outcomeStatus
                            },
                            ttsMessage = TtsMessages.forError(TtsError.SPEAK_FAILED)
                        )
                    }
                }
            }
        }
    }

    /**
     * PHASE 6.5 (D7) / R1 (C2b) / A-11 — true when a TTS event belongs to the
     * utterance ARIA is waiting on.
     *
     * TWO RULES, AND THEY ARE NOT THE SAME RULE:
     *
     *  1. **An id-less event is always accepted.** Those events are about "audio
     *     stopped", not about one utterance: [TextToSpeechManager.stop] emits an
     *     id-less `SpeakFinished`, `onAppBackgrounded()` depends on that event
     *     being honoured, and a silent engine failure reported without an id still
     *     has to reach the user. THIS IS DELIBERATELY PERMISSIVE AND STAYS THAT
     *     WAY; the tightening R1 rejected — `id != null && id == awaiting` — would
     *     have dropped exactly these events, and it is still rejected. R1's T5
     *     (`barge-in still settles the previous utterance whose id was cleared`)
     *     pins it and still passes.
     *
     *  2. **An id-bearing event must match a live awaited id.** A non-null id is a
     *     positive claim ABOUT A SPECIFIC utterance, and after a detach ARIA is
     *     waiting on nothing, so the claim cannot be true.
     *
     * WHY RULE 2 HAD TO CHANGE IN A-11 (this is the A-11 defect the owner run
     * found). The predicate used to admit any event whenever
     * `awaitingUtteranceId == null`. That was benign only while the ids were left
     * attached — but A-11 detaches them FIRST, in [stopCurrentUtterance], which is
     * the whole point of the phase: the tap silences the reply before the
     * recogniser opens. So from that moment `awaitingUtteranceId` is null, and
     * every late callback from the silenced reply — which carries its old id —
     * was judged "ours":
     *
     *  - `SpeakFinished` was saved by luck: its settle branch only acts on a
     *    `SPEAKING` card, and the card is `LISTENING`.
     *  - `SpeakFailed` has no such guard — it writes `ttsMessage`
     *    unconditionally, because a genuine mid-utterance failure must warn even
     *    over a settled card. So a stale failure from the reply the user just
     *    barged in on painted "ARIA could not speak that reply" over the
     *    LISTENING card that replaced it.
     *
     * Requiring an id-bearing event to match a live awaited id closes that without
     * touching rule 1: the stale id matches nothing, so it is inert. No genuine
     * failure is lost, because [awaitingUtteranceId] is cleared only by (a) a
     * matching finish/failure, (b) [stopCurrentUtterance], and (c)
     * `onAppBackgrounded()` — and in (b) and (c) the utterance was silenced on
     * purpose, so its later failure is stale by definition.
     *
     * ONE PREDICATE FOR STARTS AND FINISHES. `SpeakStarted` used to have its own
     * `isCurrentUtteranceStart`, because an id-bearing start arriving after an
     * id-less stop could reopen a card that stop had settled. Under rule 2 that
     * cannot happen — nothing is awaited, so nothing matches — and two functions
     * implementing one rule would only invite them to drift apart. Id-less starts
     * remain accepted for the reason `speak()`'s call sites publish `SPEAKING`
     * once they have the id even if the engine reports start synchronously first.
     */
    private fun isCurrentUtterance(utteranceId: String?): Boolean =
        utteranceId == null || (awaitingUtteranceId != null && utteranceId == awaitingUtteranceId)

    /**
     * PHASE 6.5 (D7) — a status that must survive being spoken.
     *
     * `ERROR`, `REJECTED`, and `NOT_UNDERSTOOD` describe the *result*, not the
     * audio, so speech must never repaint them. V1.4 adds `CONFIRMING`: the
     * prompt is spoken, but the state is the gate — an explicit answer, not the
     * audio, is what may change it.
     *
     * PHASE A-05 adds `REQUESTED` and `HANDED_OFF` for the same reason: speaking
     * "Requested the flashlight on." must not turn an unverified outcome into
     * SUCCESS ("COMPLETED") when the utterance ends.
     *
     * PHASE A-09 adds `CHOOSING_APP` for the gate reason again: the question is
     * spoken, but the state is the question, and only an answer to it may change
     * that. Letting the end of the prompt repaint the card would hide the options
     * the user is being asked to pick from.
     */
    private fun isSettled(status: AssistantStatus): Boolean =
        status == AssistantStatus.ERROR ||
            status == AssistantStatus.REJECTED ||
            status == AssistantStatus.NOT_UNDERSTOOD ||
            status == AssistantStatus.REQUESTED ||
            status == AssistantStatus.HANDED_OFF ||
            status == AssistantStatus.CONFIRMING ||
            status == AssistantStatus.CHOOSING_APP

    /**
     * PHASE 6.5 (D7) — the status to settle on when audio for the current result
     * ends.
     *
     * [AssistantUiState.outcomeStatus] belongs to the card, not to whichever row
     * happens to be newest in history. This matters when history was cleared or
     * restored while speech was playing. The matching-row fallback keeps older
     * state fixtures useful; an unrelated newest row must never repaint the card.
     */
    private fun settledStatusFor(state: AssistantUiState): AssistantStatus =
        state.outcomeStatus ?: state.history.firstOrNull { record ->
            record.message == state.message &&
                record.commandType == state.commandType &&
                record.rawSpeech == state.rawSpeech
        }?.status ?: AssistantStatus.SUCCESS

    /** A listening/processing card has no result of its own; keep only a live question. */
    private fun AssistantUiState.transientOutcomeStatus(): AssistantStatus? = when {
        pendingConfirmation != null -> AssistantStatus.CONFIRMING
        pendingAppChoice != null -> AssistantStatus.CHOOSING_APP
        else -> null
    }

    /**
     * PHASE 6.5 (D2) — called by the UI when the app returns to the foreground.
     *
     * The UI cannot know whether the user granted the permission while they were
     * in Settings, so it simply reports "we are back". This method asks the
     * injected port again and:
     *
     *  - if the permission is now granted AND a command was waiting on it, the
     *    ORIGINAL command is retried (the user should not have to repeat
     *    themselves), and the pending hint is cleared;
     *  - if it is still missing, nothing changes: the hint and the pending command
     *    stay, so the button remains available.
     *
     * WHY THE PORTS AND NOT A DIRECT CHECK: the ViewModel must stay Android-free;
     * [PolicyAccessChecker] and [WriteSettingsChecker] keep both special-access
     * paths testable on the JVM and are selected by the exact pending action.
     *
     * WHY NOT CLEAR ON LAUNCH: ARIA must not assume a trip to Settings succeeded.
     * Returning from Settings is not evidence of a grant — only the port is.
     */
    fun onReturnedFromSettings() {
        val state = _uiState.value
        val pendingAction = state.pendingSettingsAction ?: return
        val permissionGranted = try {
            when (pendingAction) {
                SettingsActions.NOTIFICATION_POLICY_ACCESS ->
                    policyAccessChecker.canChangeSoundModes()
                SettingsActions.MANAGE_WRITE_SETTINGS ->
                    writeSettingsChecker.canWriteSystemSettings()
                else -> false
            }
        } catch (error: RuntimeException) {
            false
        }
        if (!permissionGranted) {
            // Still denied (or an unknown action): keep the hint and do not retry.
            return
        }

        val command = state.pendingCommand
        val spokenText = state.pendingRawSpeech ?: state.rawSpeech ?: ""
        // PHASE P1.6: the retry keeps the ORIGIN of the refused attempt, so a
        // typed command that needed a permission does not come back as VOICE.
        val source = state.inputSource

        _uiState.update {
            it.copy(
                pendingSettingsAction = null,
                pendingCommand = null,
                pendingRawSpeech = null
            )
        }

        if (command == null) return

        // Retry exactly what was understood, not a re-parse of the transcript.
        // If the device still refuses, publish() re-arms the hint, so the button
        // reappears rather than silently disappearing.
        executionJob?.cancel()
        val auditContext = auditContextFor(command, spokenText, commandTypeFor(command), source)
        executionJob = viewModelScope.launch {
            remember(command)
            withActiveAuditContext(auditContext) { acknowledgeOutLoud() }
            executeAndPublish(
                context = auditContext,
                text = spokenText,
                command = command,
                commandType = commandTypeFor(command),
                source = source,
                execute = { executeSafely(command, auditContext) }
            )
        }
    }

    /**
     * PHASE 3 — the mute switch.
     *
     * Turning speech off mid-sentence stops the audio at once: mute must be
     * immediate, not "after this sentence".
     */
    fun onTtsEnabledChanged(enabled: Boolean) {
        if (!enabled) textToSpeechManager.stop()
        // PHASE A-09 — a mute arriving while the prompt is playing must not leave a
        // question open with no lock on it. `stop()` emits an id-less
        // SpeakFinished, and before A-09 nothing in the pipeline settled the card
        // from an id-less finish: the options stayed live indefinitely, so a later
        // stray "2" could launch an app minutes after the user muted the prompt.
        // Closing it here keeps the fail-closed rule true — no prompt on screen, no
        // launch from a stale question — and writes the same truthful row every
        // other silent exit does.
        if (!enabled) {
            _uiState.value.pendingAppChoice?.let { choice ->
                dismissPendingAppChoice(choice, choice.cancelledMessage(), speakReply = false)
            }
        }
        _uiState.update { state ->
            val settling = !enabled && state.status == AssistantStatus.SPEAKING
            val settled = settledStatusFor(state)
            state.copy(
                ttsEnabled = enabled,
                status = if (settling) settled else state.status,
                outcomeStatus = if (settling) settled else state.outcomeStatus
            )
        }
    }

    private fun onFailure(error: SpeechError, boundaryContained: Boolean = false) {
        // V1.4: a failed new interaction supersedes a pending gate (the user
        // tried to say something and the recogniser produced nothing usable).
        // One truthful cancelled row first, then the error row on top — both
        // happened, in that order.
        _uiState.value.pendingConfirmation?.let { gate ->
            dismissPendingGate(
                gate,
                gate.cancelMessage(),
                speakReply = false,
                auditEvent = AuditEvent.GATE_SUPERSEDED
            )
        }
        // PHASE A-09: the same rule for an open app question — one truthful row
        // saying nothing was opened, then the error row on top.
        _uiState.value.pendingAppChoice?.let { choice ->
            dismissPendingAppChoice(
                choice,
                choice.cancelledMessage(),
                speakReply = false,
                auditEvent = AuditEvent.CHOICE_SUPERSEDED
            )
        }
        // Cancellations never reach this point: the manager invalidates the
        // cancelled session before platform cancel(), so any late callback from
        // that session is filtered and cannot create an error card.
        recordSpeechFailure(error, boundaryContained)
        val record = failureRecord(error)
        _uiState.update {
            it.copy(
                status = AssistantStatus.ERROR,
                outcomeStatus = AssistantStatus.ERROR,
                rawSpeech = null,
                normalizedText = null,
                commandType = NO_COMMAND_YET,
                commandLabel = null,
                handler = NO_HANDLER_YET,
                message = SpeechMessages.forError(error),
                history = listOf(record) + it.history,
                isAwaitingPermission = false
            )
        }
        // PHASE 12: a failure row is part of the history, so it survives a
        // restart like any other. Requirement 6 forbids changing what the
        // in-memory history contains; persisting exactly that is the point.
        persistHistory()
    }

    /**
     * Builds a FAIL history row for an attempt that produced no transcript.
     *
     * PHASE P1.6: the row is VOICE, unconditionally, because EVERY caller of this
     * is a speech failure (no match, no speech service, a recogniser error) — the
     * failure events can only originate from the recogniser. The debug text path
     * cannot reach it: blank typed input is a no-op before the pipeline starts,
     * and a non-blank one always produces a real command.
     *
     * WHY NOT READ THE CARD'S SOURCE: an earlier version did, and it was wrong —
     * after a typed command the card still said TEXT, so the next *spoken*
     * failure was recorded against the wrong input. Allocate outside StateFlow's
     * update lambda so a retry cannot consume a second id for the same row.
     */
    private fun failureRecord(error: SpeechError): CommandRecord = CommandRecord(
        id = nextHistoryId(),
        timestampMillis = clockMillis(),
        rawSpeech = SpeechMessages.NO_SPEECH_CAPTURED,
        commandType = NO_COMMAND_YET,
        handler = NO_HANDLER_YET,
        status = AssistantStatus.ERROR,
        message = SpeechMessages.forError(error),
        source = InputSource.VOICE
    )

    /**
     * Changes the process-local language used by the next recognition start and
     * by subsequent gate/choice answers. An active recognition is not switched
     * underneath its user; the selector is disabled while listening/processing.
     */
    fun onLanguageChanged(languageTag: String) {
        if (languageTag !in SUPPORTED_LANGUAGE_TAGS) return
        val state = _uiState.value
        if (state.status == AssistantStatus.LISTENING ||
            state.status == AssistantStatus.PROCESSING ||
            state.status == AssistantStatus.SPEAKING
        ) return
        // SPEAKING can cover an acknowledgement while IO execution is still in
        // flight. The job, not just the visible label, is the activity boundary.
        if (executionJob?.isActive == true) return
        if (state.pendingConfirmation != null || state.pendingAppChoice != null) return

        languageSettings.setLanguageTag(languageTag)
        _uiState.update { it.copy(languageTag = languageSettings.current()) }
    }

    /** Debug mode is a developer aid; it is persisted in memory only for now. */
    fun onDebugModeChanged(enabled: Boolean) {
        _uiState.update { it.copy(debugMode = enabled) }
    }

    /** Clears the last result card but keeps the history. */
    fun dismissResult() {
        // PHASE A-09: dismissing the card must not leave a question armed behind
        // it — a later "2" would then launch an app the user can no longer see a
        // prompt for. One truthful row, no speech (the user is clearing the card).
        _uiState.value.pendingAppChoice?.let { choice ->
            dismissPendingAppChoice(choice, choice.cancelledMessage(), speakReply = false)
        }
        _uiState.update {
            it.copy(
                status = AssistantStatus.IDLE,
                outcomeStatus = null,
                rawSpeech = null,
                normalizedText = null,
                commandType = null,
                commandLabel = null,
                handler = null,
                message = null,
                spokenReply = null,
                lastSpokenText = null,
                pendingSettingsAction = null
            )
        }
    }

    fun clearHistory() {
        // PHASE 6.5 (D1): the snapshot must go with the history, or a duplicate
        // spoken just after a clear would resurrect the card that was cleared.
        settledState = null
        // R1 (C1b): invalidate every history write requested before this point.
        // A load already suspended in `load()`, or a save already queued, belongs
        // to the history the user just deleted; without this they would write it
        // back and the records would return after a restart.
        historyGeneration.incrementAndGet()
        _uiState.update { it.copy(history = emptyList(), isAwaitingPermission = false) }

        // PHASE 12: the store is cleared too, inside the same mutex the load and
        // every save use. The load job is joined FIRST: a clear that ran before
        // the initial load returned would otherwise be undone by the load
        // prepending the old rows back into the state.
        viewModelScope.launch {
            // Wait for the initial load, then empty the state AGAIN. Clearing only
            // before the join is not enough: the load's own step prepends the
            // stored rows into the state, so a clear that ran while the load was
            // in flight would be undone by it moments later — the rows would
            // disappear from the file and reappear on screen. Emptying after the
            // join makes the outcome independent of the race.
            historyLoadJob?.join()
            _uiState.update { it.copy(history = emptyList()) }
            guardHistory { historyStore.clear() }
        }
    }

    /**
     * PHASE 12 — runs one store call, swallowing anything it throws.
     *
     * WHY THIS IS NOT PARANOIA: [HistoryStore]'s own contract says it does not
     * throw, but this is the boundary between the app and the filesystem. A
     * read-only volume, a full disk or a bug in an implementation must cost the
     * user their history, never their command. [CancellationException] is rethrown
     * so coroutine cancellation keeps working — swallowing it would leave work
     * running after its scope died.
     *
     * The mutex is taken HERE rather than at each call site, so no store access
     * can escape the serialisation that keeps the initial load and an append from
     * interleaving.
     */
    private suspend fun <T> guardHistory(block: suspend () -> T): T? =
        try {
            historyMutex.withLock { block() }
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (error: Exception) {
            // Deliberately broad: a storage failure of ANY kind is non-fatal here.
            null
        }

    /**
     * R1 (C1) — writes the current history to [historyStore].
     *
     * WHAT IS WRITTEN: the state's own list, capped, read while the store lock is
     * held. Not "the new row plus a stale copy" — that duplication is how a store
     * drifts from the UI — and not a list captured earlier, for the same reason.
     *
     * WHAT IT WAITS FOR: the initial load. It joins [historyLoadJob] before taking
     * the mutex, so a command run immediately after a cold start persists the
     * restored rows along with the new one. A previous version of this comment
     * claimed the mutex alone made that safe ("the save simply queues behind it…
     * the merge is preserved whichever one wins"). That was wrong: the load is a
     * separate coroutine, nothing ordered it before the save, and a save that ran
     * first wrote a list without the stored rows — losing them on disk. The join
     * is what makes the ordering real; the mutex only makes each store access
     * atomic.
     *
     * WHY THE JOIN CANNOT DEADLOCK: the mutex is taken by [guardHistory], i.e.
     * strictly after the join returns. Holding it while joining would have the
     * save waiting on the load and the load waiting on the lock.
     *
     * WHY IT STILL DOES NOT BLOCK THE CALLER: the join happens inside the
     * launched coroutine, so the command pipeline returns to the UI immediately.
     * A slow disk never delays the result card or the spoken reply.
     */
    private fun persistHistory() {
        // R1 (C1b): the generation is captured with the request, not with the
        // write, so a clear that lands while this save is still queued can be
        // detected and the stale write dropped instead of resurrecting the rows.
        val generation = historyGeneration.get()
        viewModelScope.launch {
            // R1 (C1) — WAIT FOR THE STARTUP LOAD FIRST, AND BEFORE THE MUTEX.
            //
            // This is the fix for the cold-start data loss: the load runs in its
            // own coroutine, so without this join a command executed immediately
            // after launch saved `[new]` over a file that still held the older
            // rows, and the load's merge then happened only in memory.
            //
            // WHY THE JOIN SITS OUTSIDE guardHistory: guardHistory is what takes
            // historyMutex, and the load needs that same mutex to apply its
            // result. Joining while holding it would wait for a job that is
            // waiting for the lock — a deadlock. Join first, lock second.
            historyLoadJob?.join()
            if (historyGeneration.get() != generation) return@launch
            guardHistory {
                // THE SNAPSHOT IS READ *INSIDE* THE MUTEX. Reading it before the
                // launch (as this used to) let two concurrent saves capture
                // overlapping lists and let the second overwrite the first with a
                // snapshot that predated it — a lost update. Under the lock, each
                // save writes the state as it is at the moment of writing.
                historyStore.save(_uiState.value.history)
            }
        }
    }

    /**
     * Called when the app leaves the foreground. Stops the microphone so ARIA
     * never records in the background — a privacy rule, not a nicety.
     */
    fun onAppBackgrounded() {
        // V1.4: ON_STOP clears a pending confirmation — the user is no longer
        // looking at the question, so waiting for an answer would be a lie by
        // omission. One truthful cancelled row, no speech (we are leaving the
        // foreground; the row is the record).
        _uiState.value.pendingConfirmation?.let { gate ->
            dismissPendingGate(gate, gate.cancelMessage(), speakReply = false)
        }
        // PHASE A-09: ON_STOP dismisses an open app question the same way — the
        // user is no longer looking at the options, so leaving them armed would
        // mean a later stray "2" could launch an app from the background.
        _uiState.value.pendingAppChoice?.let { choice ->
            dismissPendingAppChoice(choice, choice.cancelledMessage(), speakReply = false)
        }
        // PHASE 6: an execution started for a sentence the user has now left must
        // not finish and pop a result card over a different screen.
        executionJob?.cancel()
        speechRecognizerManager.cancel()
        // Phase 3: a leaked utterance would talk over whatever the user opened
        // next. Silence it for the same reason the microphone is closed.
        textToSpeechManager.stop()
        // Phase 6.5 (D7): stop() emits an id-less SpeakFinished, but the ids must
        // not survive a trip to the background — a later, unrelated utterance
        // would otherwise be matched against one that no longer exists.
        currentUtteranceId = null
        awaitingUtteranceId = null
        _uiState.update {
            if (it.status == AssistantStatus.LISTENING ||
                it.status == AssistantStatus.PROCESSING ||
                it.status == AssistantStatus.SPEAKING
            ) {
                it.copy(
                    status = AssistantStatus.IDLE,
                    isAwaitingPermission = false,
                    // A speaking result card remains visible after backgrounding;
                    // a transient recognition/processing card has no outcome yet.
                    outcomeStatus = if (it.status == AssistantStatus.SPEAKING) {
                        it.outcomeStatus
                    } else {
                        null
                    }
                )
            } else {
                it.copy(isAwaitingPermission = false)
            }
        }
    }

    /** Audit-only cleanup; deliberately does not create history rows or repaint the card. */
    private fun recordPendingDecisionsOnClear() {
        if (pendingDecisionsRecordedOnClear) return
        pendingDecisionsRecordedOnClear = true
        val state = _uiState.value
        state.pendingConfirmation?.let { gate ->
            val context = auditContextFor(
                gate.command,
                gate.rawSpeech,
                gate.commandType,
                gate.source,
                event = AuditEvent.GATE_CANCELLED
            )
            recordAuditDecision(
                context,
                event = AuditEvent.GATE_CANCELLED,
                resultType = AuditResultType.CANCELLED,
                message = gate.cancelMessage()
            )
        }
        state.pendingAppChoice?.let { choice ->
            val context = auditContextFor(
                choice.command,
                choice.rawSpeech,
                choice.commandType,
                choice.source,
                event = AuditEvent.CHOICE_CANCELLED
            )
            recordAuditDecision(
                context,
                event = AuditEvent.CHOICE_CANCELLED,
                resultType = AuditResultType.CANCELLED,
                message = choice.cancelledMessage()
            )
        }
    }

    override fun onCleared() {
        // Both audio engines are Application-scoped. Stop this ViewModel's active
        // speech session and silence TTS, but leave their shared instances usable
        // for the next ViewModel created in this process.
        executionJob?.cancel()
        recordPendingDecisionsOnClear()
        speechRecognizerManager.cancel()
        textToSpeechManager.stop()
        super.onCleared()
    }

    companion object {
        /**
         * Command type used for rows that never reached the parser (a failed
         * recognition). Since Phase 6 every successfully parsed command records
         * its own type, so this is only the "no transcript" marker.
         */
        const val NO_COMMAND_YET = "NO_COMMAND_YET"

        /** Handler column for an attempt that never reached a handler. */
        const val NO_HANDLER_YET = "—"

        /**
         * PHASE 6 — how long an identical command is treated as a repeat.
         *
         * One second, per the Phase 6 specification. Long enough to absorb a
         * duplicated recogniser callback (milliseconds) or a double tap, short
         * enough that a user deliberately repeating "volume up" still works.
         */
        const val DUPLICATE_WINDOW_MILLIS = 1_000L

        /**
         * V1.4 — how long a resolved call/SMS waits for an explicit yes before
         * auto-cancelling. Fail-closed: the window ends in a truthful cancelled
         * row, never in a dispatch.
         */
        const val CONFIRMATION_TIMEOUT_MILLIS = 20_000L

        /**
         * A-12 — above the legacy 1-based counter range, below Long.MAX_VALUE.
         * The clock offset preserves ordering across process restarts; the
         * process high-water covers same-ms ViewModel recreation in one process.
         * The field and JSON schema remain a positive signed Long.
         */
        private const val OPTIMISTIC_HISTORY_ID_FLOOR = 1L shl 62
        private val optimisticHistoryIdHighWater = AtomicLong(0L)
        // The application owns one store per process. Weak keys keep independent
        // fake stores (and their fresh-id=1 contract) isolated, while preserving
        // a same-store high-water across clear/recreation without persisting it.
        private val historyIdHighWaterByStore = WeakHashMap<HistoryStore, Long>()
    }
}
