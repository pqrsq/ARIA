package com.example.aria.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.aria.R
import com.example.aria.ui.AssistantStatus
import com.example.aria.ui.CommandRecord
import com.example.aria.ui.theme.AriaColors
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Lightweight local history list.
 *
 * As of Phase 12 this is fed from the persisted history (`history/HistoryStore`,
 * JSON in `filesDir`) via `AssistantUiState.history`. The composable itself only
 * needs a List<CommandRecord>, which is what kept the storage choice free — the
 * plan mentioned here was DataStore/Room, and the decision went to a plain file.
 * R2 correction: this comment used to say Phase 12 "will" feed it.
 */
@Composable
fun HistoryList(
    records: List<CommandRecord>,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        if (records.isEmpty()) {
            Text(
                text = stringResource(R.string.empty_history),
                style = MaterialTheme.typography.bodyMedium,
                color = AriaColors.TextTertiary,
                modifier = Modifier.padding(vertical = 8.dp)
            )
        } else {
            records.forEach { record -> HistoryRow(record) }
        }
    }
}

@Composable
private fun HistoryRow(record: CommandRecord) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(AriaColors.Surface)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Text(
            text = timeFormatter.format(Date(record.timestampMillis)),
            style = MaterialTheme.typography.labelSmall,
            color = AriaColors.TextTertiary
        )

        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = record.rawSpeech,
                style = MaterialTheme.typography.bodyMedium,
                color = AriaColors.TextPrimary
            )
            Text(
                // PHASE P1.6: the origin travels with the row, so a typed test
                // command can never be mistaken for a misrecognised one later.
                text = "${record.commandType} · ${record.source.name}",
                style = MaterialTheme.typography.labelSmall,
                color = AriaColors.TextSecondary
            )
        }

        ResultPill(record.status)
    }
}

@Composable
private fun ResultPill(status: AssistantStatus) {
    val label = status.resultPillText()
    val color = status.resultPillColor()
    Text(
        text = label,
        style = MaterialTheme.typography.labelSmall,
        color = color,
        modifier = Modifier
            .wrapContentWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(color.copy(alpha = 0.12f))
            .padding(horizontal = 9.dp, vertical = 4.dp)
    )
}

/**
 * PHASE A-05 — the pill's wording, split out so the rule "a result pill never
 * claims more than the card does" can be asserted on the JVM.
 */
internal fun AssistantStatus.resultPillText(): String = when (this) {
    AssistantStatus.SUCCESS -> "OK"
    AssistantStatus.REQUESTED -> "REQ"
    AssistantStatus.HANDED_OFF -> "SENT"
    AssistantStatus.NOT_UNDERSTOOD -> "UNKNOWN"
    AssistantStatus.ERROR -> "FAIL"
    AssistantStatus.LISTENING -> "…"
    AssistantStatus.PROCESSING -> "…"
    AssistantStatus.IDLE -> "—"
    // PHASE A-05 fix: in progress, exactly like LISTENING/PROCESSING above.
    AssistantStatus.SPEAKING -> "…"
    AssistantStatus.REJECTED -> "N/A"
    AssistantStatus.CONFIRMING -> "?"
    // PHASE A-09: a question, not a result. (A choice writes no row of its own —
    // the launch or the cancellation does — so this is defensive completeness.)
    AssistantStatus.CHOOSING_APP -> "?"
}

/** PHASE A-05 — the pill's colour; same categories as [resultPillText]. */
internal fun AssistantStatus.resultPillColor(): Color = when (this) {
    AssistantStatus.SUCCESS -> AriaColors.Success
    // PHASE A-05: the request was accepted but the state was never observed, and
    // a hand-off left ARIA entirely. Neither is a green "OK": the row must not
    // claim more than the card does.
    AssistantStatus.REQUESTED -> AriaColors.Accent
    AssistantStatus.HANDED_OFF -> AriaColors.Accent
    AssistantStatus.NOT_UNDERSTOOD -> AriaColors.TextSecondary
    AssistantStatus.ERROR -> AriaColors.Error
    AssistantStatus.LISTENING -> AriaColors.Listening
    AssistantStatus.PROCESSING -> AriaColors.Warning
    AssistantStatus.IDLE -> AriaColors.TextTertiary
    // PHASE A-05 FIX: SPEAKING is an IN-PROGRESS state, not a result — the row is
    // being read aloud, which says nothing yet about whether the action was
    // verified. It used to render a green "OK", claiming a completed success
    // before the audio had even finished. Neutral, like LISTENING/PROCESSING.
    AssistantStatus.SPEAKING -> AriaColors.TextSecondary
    // PHASE 6.5: refused on purpose — not a failure, so not FAIL.
    AssistantStatus.REJECTED -> AriaColors.TextSecondary
    // V1.4: a gate writes no history row of its own; this branch exists so the
    // mapping stays exhaustive if that ever changes.
    AssistantStatus.CONFIRMING -> AriaColors.Accent
    // PHASE A-09: same — an open question is never a green OK.
    AssistantStatus.CHOOSING_APP -> AriaColors.Accent
}

private val timeFormatter = SimpleDateFormat("HH:mm", Locale.getDefault())
