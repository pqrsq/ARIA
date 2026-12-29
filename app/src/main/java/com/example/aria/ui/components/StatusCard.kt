package com.example.aria.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.example.aria.R
import com.example.aria.ui.AssistantStatus
import com.example.aria.ui.AssistantUiState
import com.example.aria.ui.theme.AriaColors

/**
 * Shows the outcome of the latest interaction:
 *
 *   You said → Command → Status (→ Handler, only in debug mode)
 *
 * Every row is optional, so the same card serves "listening", "processing",
 * success and error without the screen needing separate composables.
 */
@Composable
fun StatusCard(
    state: AssistantUiState,
    modifier: Modifier = Modifier,
    /**
     * PHASE 6.5 (D2) — invoked when the user taps "Open settings" on a
     * permission-blocked result. The SCREEN performs the launch (it owns the
     * Activity context); this card only reports the tap.
     */
    onOpenSettings: () -> Unit = {},
    /**
     * V1.4 — the confirmation gate's explicit consent/refusal. Only rendered
     * (and only wired to meaning) while [AssistantUiState.pendingConfirmation]
     * is non-null; with no gate pending these are never shown.
     */
    onConfirm: () -> Unit = {},
    onCancel: () -> Unit = {},
    /**
     * PHASE A-09 — the tap on one numbered app candidate (0-based). Only rendered
     * (and only wired to meaning) while [AssistantUiState.pendingAppChoice] is
     * non-null. Kept apart from [onConfirm]/[onCancel] so an app pick can never be
     * routed through the call/SMS consent paths.
     */
    onAppChoiceSelected: (Int) -> Unit = {},
    onAppChoiceCancelled: () -> Unit = {}
) {
    val accent = state.status.accentColor()

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(24.dp))
            .background(AriaColors.Surface)
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            StatusDot(
                color = accent,
                pulsing = state.status == AssistantStatus.LISTENING || state.isSpeaking
            )
            Text(
                text = state.status.statusLabel(),
                style = MaterialTheme.typography.labelMedium,
                color = accent,
                modifier = Modifier.padding(start = 10.dp)
            )
        }

        state.rawSpeech?.let { speech ->
            LabelledValue(
                // While listening the text is still changing, so the label says
                // so; after the final result it becomes a quotation.
                label = stringResource(
                    if (state.isLiveTranscript) R.string.label_hearing
                    else R.string.label_you_said
                ),
                value = if (state.isLiveTranscript) speech else "\u201C$speech\u201D"
            )
        }

        state.commandLabel?.let { label ->
            LabelledValue(
                label = stringResource(R.string.label_command),
                value = label
            )
        }

        state.presentationMessage?.let { message ->
            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
                color = AriaColors.TextSecondary
            )
        }

        // V1.4 — the confirmation gate. Shows the resolved contact and, for SMS,
        // the EXACT text to be sent, plus the two explicit answers. Rendered
        // whenever a gate is pending, whatever the status label says, so the
        // buttons survive a transient listening/error card layered on top.
        state.pendingConfirmation?.let { pending ->
            LabelledValue(
                label = stringResource(R.string.label_contact),
                value = "${pending.contactName} · ${pending.phoneNumber}"
            )
            pending.smsText?.let { smsText ->
                LabelledValue(
                    label = stringResource(R.string.label_message),
                    value = smsText
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                TextButton(
                    onClick = onConfirm,
                    modifier = Modifier.testTag(CONFIRM_BUTTON_TAG)
                ) {
                    Text(
                        text = stringResource(R.string.confirmation_confirm),
                        style = MaterialTheme.typography.labelMedium,
                        color = AriaColors.Accent
                    )
                }
                TextButton(
                    onClick = onCancel,
                    modifier = Modifier.testTag(CANCEL_BUTTON_TAG)
                ) {
                    Text(
                        text = stringResource(R.string.confirmation_cancel),
                        style = MaterialTheme.typography.labelMedium,
                        color = AriaColors.TextSecondary
                    )
                }
            }
        }

        // PHASE A-09 — the app-disambiguation question. Numbered so the digits on
        // screen and the words the user can say ("one", "two") point at the same
        // option; each row is a tap target as well, because tapping is the
        // obvious gesture for a list. Rendered whenever a question is open,
        // whatever the status label says, so the options survive a transient
        // listening/error card layered on top.
        state.pendingAppChoice?.let { pending ->
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = stringResource(R.string.label_app_choice).uppercase(),
                    style = MaterialTheme.typography.labelSmall,
                    color = AriaColors.TextTertiary
                )
                pending.options.forEachIndexed { index, option ->
                    val number = index + 1
                    TextButton(
                        onClick = { onAppChoiceSelected(index) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag(appChoiceOptionTag(number))
                    ) {
                        Text(
                            text = "$number. ${option.label}",
                            style = MaterialTheme.typography.bodyLarge,
                            color = AriaColors.TextPrimary,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
                if (pending.remainingCount > 0) {
                    Text(
                        text = stringResource(
                            R.string.app_choice_remaining,
                            pending.remainingCount
                        ),
                        style = MaterialTheme.typography.labelSmall,
                        color = AriaColors.TextTertiary
                    )
                }
                TextButton(
                    onClick = onAppChoiceCancelled,
                    modifier = Modifier.testTag(APP_CHOICE_CANCEL_TAG)
                ) {
                    Text(
                        text = stringResource(R.string.app_choice_cancel),
                        style = MaterialTheme.typography.labelMedium,
                        color = AriaColors.TextSecondary
                    )
                }
            }
        }

        // PHASE 3: what ARIA said out loud. Rendered as text as well, so a muted
        // or unavailable engine still leaves the user with the full reply.
        state.spokenReply?.let { reply ->
            LabelledValue(
                label = stringResource(R.string.label_aria_said),
                value = "\u201C$reply\u201D"
            )
        }

        // PHASE 3: an unusable or unhappy engine is a notice, not a failure of
        // the command — it never turns the card red or hides the transcript.
        state.ttsMessage?.let { notice ->
            Text(
                text = notice,
                style = MaterialTheme.typography.labelSmall,
                color = AriaColors.Warning
            )
        }

        // PHASE 6.5 (D2): a missing permission is only actionable if the user is
        // told where to fix it. The button is a plain tap — ARIA never opens
        // settings by itself, which is why the state carries the action instead
        // of launching it.
        if (state.pendingSettingsAction != null) {
            TextButton(
                onClick = onOpenSettings,
                modifier = Modifier.testTag(SETTINGS_BUTTON_TAG)
            ) {
                Text(
                    text = stringResource(R.string.open_permission_settings),
                    style = MaterialTheme.typography.labelMedium,
                    color = AriaColors.Accent
                )
            }
        }

        if (state.debugMode) {
            DebugBlock(state = state)
        }
    }
}

/** Test tag for the permission button, so UI tests do not match on wording. */
const val SETTINGS_BUTTON_TAG: String = "pending_settings_button"

/** V1.4 test tags for the confirmation gate's two explicit answers. */
const val CONFIRM_BUTTON_TAG: String = "confirmation_confirm_button"
const val CANCEL_BUTTON_TAG: String = "confirmation_cancel_button"

/**
 * PHASE A-09 test tags: one per numbered app option (1-based, matching the digits
 * on screen) plus the "none of these" answer. Tags rather than wording, so a UI
 * test does not break when a sentence is reworded.
 */
fun appChoiceOptionTag(number: Int): String = "app_choice_option_$number"
const val APP_CHOICE_CANCEL_TAG: String = "app_choice_cancel_button"

@Composable
private fun LabelledValue(label: String, value: String) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            text = label.uppercase(),
            style = MaterialTheme.typography.labelSmall,
            color = AriaColors.TextTertiary
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyLarge,
            color = AriaColors.TextPrimary
        )
    }
}

/** Developer-only technical detail. Hidden unless debug mode is enabled. */
@Composable
private fun DebugBlock(state: AssistantUiState) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(AriaColors.Background)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Text(
            text = stringResource(R.string.section_debug).uppercase(),
            style = MaterialTheme.typography.labelSmall,
            color = AriaColors.Warning
        )
        // PHASE P1.6: which input produced this card. First, because it changes
        // how every line below should be read (a typed command never involved
        // the recogniser, so "raw speech" is the typed text).
        DebugLine("input", state.inputSource.name.lowercase())
        DebugLine("raw speech", state.rawSpeech ?: "—")
        DebugLine("normalized", state.normalizedText ?: "—")
        DebugLine("command", state.commandType ?: "—")
        DebugLine("handler", state.handler ?: "—")
        DebugLine("result", state.status.name)
        DebugLine("tts", if (state.ttsEnabled) "enabled" else "muted")
        DebugLine("tts engine", if (state.isTtsAvailable) "ready" else "unavailable")
        DebugLine("spoken", state.lastSpokenText ?: "—")
    }
}

@Composable
private fun DebugLine(key: String, value: String) {
    Row(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = key,
            style = MaterialTheme.typography.bodyMedium,
            color = AriaColors.TextTertiary,
            modifier = Modifier.weight(1f),
            textAlign = TextAlign.Start
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            color = AriaColors.TextSecondary,
            modifier = Modifier.weight(2f)
        )
    }
}

/**
 * Status → label mapping, kept in one place.
 *
 * PHASE A-05: `internal` (not private) so the wording can be asserted on the JVM
 * without a Compose device, and so the instrumented test and this file cannot
 * drift. Rendering still goes through [StatusCard]; this is only the text.
 */
internal fun AssistantStatus.statusLabel(): String = when (this) {
    AssistantStatus.IDLE -> "READY"
    AssistantStatus.LISTENING -> "LISTENING"
    AssistantStatus.PROCESSING -> "PROCESSING"
    // PHASE A-05: only a VERIFIED result reaches SUCCESS, so this word is now
    // earned. The two unverified families below get their own honest labels.
    AssistantStatus.SUCCESS -> "COMPLETED"
    AssistantStatus.REQUESTED -> "REQUESTED"
    AssistantStatus.HANDED_OFF -> "SENT"
    AssistantStatus.NOT_UNDERSTOOD -> "NOT UNDERSTOOD"
    AssistantStatus.ERROR -> "FAILED"
    AssistantStatus.SPEAKING -> "SPEAKING"
    AssistantStatus.REJECTED -> "NOT DONE"
    // V1.4: the gate is asking a question; the label must say so.
    AssistantStatus.CONFIRMING -> "CONFIRMING"
    // PHASE A-09: a different question, so a different word. "CHOOSING" is what
    // the user is doing; nothing has been opened, so it must not read SENT or
    // COMPLETED.
    AssistantStatus.CHOOSING_APP -> "CHOOSING"
}

internal fun AssistantStatus.accentColor(): Color = when (this) {
    AssistantStatus.IDLE -> AriaColors.TextTertiary
    AssistantStatus.LISTENING -> AriaColors.Listening
    AssistantStatus.PROCESSING -> AriaColors.Warning
    AssistantStatus.SUCCESS -> AriaColors.Success
    // PHASE A-05: neither verified nor failed, so neither green nor red. The
    // request was accepted (REQUESTED) or handed to another app (HANDED_OFF);
    // a neutral accent is the only colour that does not overclaim.
    AssistantStatus.REQUESTED -> AriaColors.Accent
    AssistantStatus.HANDED_OFF -> AriaColors.Accent
    AssistantStatus.NOT_UNDERSTOOD -> AriaColors.TextSecondary
    AssistantStatus.ERROR -> AriaColors.Error
    AssistantStatus.SPEAKING -> AriaColors.Accent
    // PHASE 6.5: a deliberate refusal is neutral — neither green nor red.
    AssistantStatus.REJECTED -> AriaColors.TextSecondary
    // V1.4: waiting on the user, not on the device — brand accent, no red/green.
    AssistantStatus.CONFIRMING -> AriaColors.Accent
    // PHASE A-09: same rule as CONFIRMING — the ball is with the user.
    AssistantStatus.CHOOSING_APP -> AriaColors.Accent
}
