package com.example.aria.ui

import com.example.aria.DEFAULT_LANGUAGE_TAG
import com.example.aria.actions.PersianActionMessages
import com.example.aria.command.AssistantCommand

/**
 * The lifecycle of one assistant interaction, as shown to the user.
 *
 * WHY A SINGLE ENUM:
 * The screen must always be able to answer "what is happening right now?".
 * The states cover the full lifecycle — IDLE, LISTENING, PROCESSING, SUCCESS,
 * REQUESTED, HANDED_OFF, NOT_UNDERSTOOD, ERROR, REJECTED, CONFIRMING,
 * CHOOSING_APP and SPEAKING — and distinguish progress, result outcomes, and
 * speech playback without contradictory combinations of separate flags.
 *
 * PHASE A-05 added REQUESTED and HANDED_OFF so that "the request left ARIA" and
 * "ARIA confirmed the change" are no longer painted the same colour and word.
 * PHASE A-09 added CHOOSING_APP for the app-disambiguation question, kept
 * separate from CONFIRMING because picking between apps is not consenting to an
 * irreversible action.
 */
enum class AssistantStatus {
    /** Nothing has happened yet, or a result was dismissed. */
    IDLE,

    /** The microphone is open and ARIA waits for the user to finish speaking. */
    LISTENING,

    /** Speech is recognised / command is being parsed and executed. */
    PROCESSING,

    /**
     * A VERIFIED action success.
     *
     * PHASE A-05 narrowed what may reach this status: only a result backed by an
     * observed read-back (or a local computation) maps here. "COMPLETED" is now a
     * truthful word, because a request Android merely accepted and a hand-off to
     * another app no longer land on it — see [REQUESTED] and [HANDED_OFF].
     */
    SUCCESS,

    /**
     * PHASE A-05 — the request was accepted by Android, but the resulting state
     * was never observed (today: a torch request whose callback timed out).
     *
     * WHY A DISTINCT NEUTRAL STATE: the state *may* have changed, but ARIA has no
     * evidence. Painting this COMPLETED claims an observation that never
     * happened; painting it FAILED claims the opposite, which is equally untrue.
     */
    REQUESTED,

    /**
     * PHASE A-05 — the request left ARIA for another app or the system UI: an
     * activity launch, a media key, an alarm/maps/settings intent, a dial intent,
     * or an SMS handed to `SmsManager`.
     *
     * WHAT ARIA CAN HONESTLY SAY is that it sent it; what the other app did next
     * is outside its control and visibility. Neutral for the same reason as
     * [REQUESTED]: nothing failed, and nothing was confirmed either.
     */
    HANDED_OFF,

    /**
     * The input did not match a supported command, so no action was attempted.
     * Neutral: distinct from both a verified success and a failed request.
     */
    NOT_UNDERSTOOD,

    /**
     * Something failed: speech recognition, missing app, permission denial, or
     * another failed request.
     */
    ERROR,

    /**
     * PHASE 6.5: the words were understood, and ARIA declined on purpose.
     *
     * WHY A DISTINCT RESULT: neither "I didn't understand that" nor "that
     * failed" is right for a deliberate refusal like "I can only handle one
     * command at a time". REJECTED stays a separate neutral outcome, with its
     * own label, because nothing malfunctioned and no action succeeded.
     */
    REJECTED,

    /**
     * V1.4: a call/SMS is resolved and waiting for explicit consent.
     *
     * WHY A DISTINCT STATE: nothing has happened yet — the contact is resolved
     * and shown, but no call was placed and no message was sent. Painting this
     * as SUCCESS would lie, as PROCESSING would (nothing is running), and as
     * SPEAKING would (the prompt may be audible, but the state is the gate, not
     * the audio). The card renders [pendingConfirmation] with Confirm/Cancel
     * buttons while this is the status; every exit is explicit.
     */
    CONFIRMING,

    /**
     * PHASE A-09: several installed apps match the spoken name, and the card is
     * offering a numbered choice — nothing has been launched.
     *
     * WHY A SEPARATE STATE FROM [CONFIRMING]: the two questions only *look*
     * alike. CONFIRMING asks permission for one already-resolved, irreversible
     * action (yes/no, and anything but yes cancels). This asks *which* of several
     * equally plausible apps was meant (one of N, and an answer that names none of
     * them cancels). Sharing the enum constant would have shared the wording, the
     * yes/no vocabulary and the consent rules the V1.4 security model keeps
     * deliberately narrow, so the state is separate and the two gates can never
     * resolve each other's questions.
     *
     * The card renders [pendingAppChoice] while this is the status; every exit
     * (selection, cancel, timeout, ON_STOP, a superseding command, a speech
     * failure) writes exactly one truthful row and launches at most once.
     */
    CHOOSING_APP,

    /**
     * PHASE 3: ARIA is talking back. A distinct state (not a flag on SUCCESS)
     * because the screen must be able to show "speaking" while the result card
     * still shows what was said — one immutable state, no contradictions.
     */
    SPEAKING
}

/**
 * PHASE P1.6 — where an interaction came from.
 *
 * WHY IT EXISTS: speech recognition on a noisy device is unreliable, so a typed
 * debug command and a spoken one can look identical in the history even though
 * only one of them involved the microphone. Recording the origin makes every
 * result attributable afterwards, and it costs nothing: the value travels with
 * the same pipeline the voice path already uses.
 *
 * [VOICE] is the default everywhere, because voice is the product. [TEXT] is
 * only ever produced by the debug text field.
 */
enum class InputSource {
    /** A final result from the speech recogniser — the normal path. */
    VOICE,

    /** A command typed into the debug field. Never requests the microphone. */
    TEXT
}

/**
 * One recorded assistant interaction or outcome.
 *
 * History includes command results (including unknown, rejected, and failed
 * actions) and speech-recognition failures, so a row does not imply that a
 * command completed or executed successfully. This is deliberately a *pure
 * data* class with no Android dependencies so it can be unit-tested and (from
 * Phase 12) persisted as-is.
 *
 * [rawSpeech] – the original input (recognizer transcript for VOICE, typed text
 *   for TEXT; speech-failure rows may use the no-speech sentinel)
 * [normalizedText] – for command rows, the input `text.lowercase().trim()` value;
 *   this is not `TextNormalizer` output
 * [commandType] – e.g. "VOLUME_DOWN" (stable string, used for history + debug)
 * [handler] – the ActionHandler that handled a routed command, or the no-handler
 *   placeholder when no action handler was reached
 */
data class CommandRecord(
    val id: Long,
    val timestampMillis: Long,
    val rawSpeech: String,
    val normalizedText: String = "",
    val commandType: String = "UNKNOWN_COMMAND",
    val handler: String = "—",
    val status: AssistantStatus = AssistantStatus.SUCCESS,
    val message: String = "",
    /**
     * PHASE P1.6 — voice or debug text.
     *
     * LAST PARAMETER WITH A DEFAULT ON PURPOSE: it is appended, so every existing
     * positional construction (and every `assertEquals` on a record in older
     * tests) keeps its meaning. Adding it anywhere else would silently re-bind
     * arguments.
     */
    val source: InputSource = InputSource.VOICE
)

/**
 * Everything the Assistant screen needs to draw itself.
 *
 * A single immutable state object (not many separate fields) means the UI can
 * never show a combination that the app never intended — the classic source of
 * "listening spinner + error card" bugs.
 */
data class AssistantUiState(
    val status: AssistantStatus = AssistantStatus.IDLE,
    val rawSpeech: String? = null,
    val normalizedText: String? = null,
    val commandType: String? = null,
    val commandLabel: String? = null,
    val handler: String? = null,
    val message: String? = null,
    val history: List<CommandRecord> = emptyList(),
    val debugMode: Boolean = false,
    val isDebugToggleAvailable: Boolean = true,
    /**
     * PHASE 2: true while the screen must show the system microphone dialog.
     * The UI observes this and asks once; the ViewModel never launches it
     * (a permission request needs an Activity, which a ViewModel must not hold).
     */
    val isAwaitingPermission: Boolean = false,
    /**
     * PHASE 2: true when the microphone permission was refused for good, so the
     * UI can offer a link to the app's settings page without string-matching.
     */
    val isPermissionBlocked: Boolean = false,
    /**
     * PHASE 3: the user's preference — may ARIA speak its replies?
     * Defaults to true and is still NOT persisted — Phase 12 persisted the
     * history only, so the mute preference resets on every launch. Toggled from
     * the settings sheet. R2 correction: this comment used to claim "Phase 12
     * will persist it", which Phase 12 as scoped never did.
     */
    val ttsEnabled: Boolean = true,
    /**
     * PHASE 3: the last line ARIA spoke (or tried to). Shown as text, so a muted
     * or broken engine still gives the user the reply. Null when nothing spoke.
     */
    val spokenReply: String? = null,
    /**
     * PHASE 3: the reply being spoken or just spoken. [AssistantStatus.SPEAKING]
     * is the state; this is the content, kept separately so the history and the
     * card never have to be rewritten while audio plays.
     */
    val lastSpokenText: String? = null,
    /**
     * PHASE 3: false when the TTS engine failed to initialise (or has no en-US
     * voice). The settings switch then explains itself instead of lying.
     */
    val isTtsAvailable: Boolean = true,
    /**
     * PHASE 3: why TTS is unavailable, ready to render. Null when all is well.
     */
    val ttsMessage: String? = null,
    /**
     * PHASE 6: the exact `Settings.ACTION_*` screen the last command needs the
     * user to visit, carried by `ExecutionResult.RequiresPermission`. Null when
     * nothing is missing.
     *
     * CARRIED, NOT LAUNCHED: ARIA reports which screen would help; opening it
     * stays an explicit user decision (see docs/PHASE6.md, security rules).
     */
    val pendingSettingsAction: String? = null,
    /**
     * PHASE 6.5 (D2): the command that was refused for lack of a permission.
     *
     * Kept so that returning from Settings with the grant can RETRY the original
     * request instead of asking the user to repeat themselves. Null when nothing
     * is pending. It is deliberately a typed command, not a re-parsed String: the
     * parser is not guaranteed to produce the same command for the same text
     * forever, and retrying must reproduce exactly what was understood.
     */
    val pendingCommand: AssistantCommand? = null,
    /** PHASE 6.5 (D2): the transcript that produced [pendingCommand]. */
    val pendingRawSpeech: String? = null,
    /**
     * V1.4 — the call/SMS confirmation gate, when one is open.
     *
     * Null unless [status] is [AssistantStatus.CONFIRMING]. While non-null the
     * card shows the resolved name + number (and the exact SMS text) with
     * Confirm/Cancel buttons; dispatch can only happen by consuming this value
     * through the ViewModel. Cleared — each time with one truthful REJECTED
     * history row — by cancel, timeout, ON_STOP, a superseding command, or a
     * speech failure; never silently.
     */
    val pendingConfirmation: PendingConfirmation? = null,
    /**
     * PHASE A-09 — the app-disambiguation question, when one is open.
     *
     * Null unless [status] is [AssistantStatus.CHOOSING_APP]. The card lists the
     * numbered candidates; a selection (tap, a spoken/typed number, or the exact
     * label) launches exactly one app, and every other outcome — cancel, timeout,
     * ON_STOP, a superseding command, a speech failure — writes one truthful row
     * and launches nothing. Deliberately a SEPARATE field from
     * [pendingConfirmation] so the call/SMS consent gate can never see, consume or
     * resolve an app choice.
     */
    val pendingAppChoice: PendingAppChoice? = null,
    /**
     * PHASE P1.6 — which input produced the CURRENT result card.
     *
     * VOICE for everything the recogniser finishes, TEXT only for the debug
     * field. Defaults to VOICE so a state built before any interaction is
     * honest: voice is the primary path.
     */
    val inputSource: InputSource = InputSource.VOICE,
    /** Active debug language; defaults to the unchanged English behavior. */
    val languageTag: String = DEFAULT_LANGUAGE_TAG,
    /**
     * The outcome belonging to the current card, kept separate from transient
     * LISTENING/PROCESSING/SPEAKING labels. It is deliberately not persisted in
     * [CommandRecord]; history remains the English, durable record.
     */
    val outcomeStatus: AssistantStatus? = null
) {
    /**
     * Persian card presentation only. [message] remains the original English
     * result for history, audit, and the existing English TTS path.
     *
     * A pending question keeps its own language and outcome even while a
     * microphone session briefly changes [status]. For an ordinary result, the
     * explicit [outcomeStatus] prevents an older history row from translating or
     * settling the wrong card. The history fallback is only for state objects
     * constructed by older callers that do not populate [outcomeStatus].
     */
    val presentationMessage: String?
        get() {
            val pendingLanguageTag = pendingConfirmation?.languageTag
                ?: pendingAppChoice?.languageTag
                ?: languageTag
            val cardOutcomeStatus = if (pendingConfirmation != null) {
                AssistantStatus.CONFIRMING
            } else if (pendingAppChoice != null) {
                AssistantStatus.CHOOSING_APP
            } else {
                outcomeStatus ?: when {
                    status != AssistantStatus.SPEAKING -> status
                    else -> history.firstOrNull { record ->
                        record.message == message &&
                            record.commandType == commandType &&
                            record.rawSpeech == rawSpeech
                    }?.status ?: AssistantStatus.SUCCESS
                }
            }
            return PersianActionMessages.cardMessage(
                languageTag = pendingLanguageTag,
                commandType = commandType,
                status = cardOutcomeStatus.name,
                englishMessage = message
            )
        }

    /**
     * True when there is at least one recognisable field worth showing.
     *
     * REJECTED and NOT_UNDERSTOOD outcomes are included even when they have no
     * transcript, message, or spoken reply. Without their explicit status check,
     * a result card could silently disappear and make the interaction look as if
     * nothing had happened.
     */
    val hasResult: Boolean
        get() = rawSpeech != null || message != null || lastSpokenText != null ||
            status == AssistantStatus.REJECTED || status == AssistantStatus.NOT_UNDERSTOOD ||
            // PHASE A-09: the question IS the live card. Without this, a muted
            // engine and an empty message would hide the very options the user is
            // being asked to choose from.
            status == AssistantStatus.CHOOSING_APP

    /** True while audio is playing, so the UI can pulse its "speaking" indicator. */
    val isSpeaking: Boolean
        get() = status == AssistantStatus.SPEAKING

    /**
     * True when the user wants speech AND the engine can do it. The single
     * question the ViewModel asks before calling `speak`, so the two conditions
     * can never drift apart.
     */
    val canSpeak: Boolean
        get() = ttsEnabled && isTtsAvailable

    /**
     * True when the current result is a live transcript rather than a finished
     * one, so the card can show the words as they are recognised.
     */
    val isLiveTranscript: Boolean
        get() = status == AssistantStatus.LISTENING && !rawSpeech.isNullOrBlank()
}
