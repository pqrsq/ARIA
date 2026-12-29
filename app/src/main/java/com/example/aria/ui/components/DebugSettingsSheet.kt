package com.example.aria.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.aria.BuildConfig
import com.example.aria.DEFAULT_LANGUAGE_TAG
import com.example.aria.R
import com.example.aria.SUPPORTED_LANGUAGE_TAGS
import com.example.aria.ui.theme.AriaColors

/**
 * Developer settings, reachable from the small gear icon.
 *
 * DECISION: debug mode lives one tap away behind a settings icon rather than
 * being hidden by a secret gesture. It shows no sensitive data (only what the
 * user just said), so the discoverability is worth more than the secrecy.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DebugSettingsSheet(
    debugMode: Boolean,
    onDebugModeChanged: (Boolean) -> Unit,
    onClearHistory: () -> Unit,
    onDismiss: () -> Unit,
    ttsEnabled: Boolean = true,
    isTtsAvailable: Boolean = true,
    onTtsEnabledChanged: (Boolean) -> Unit = {},
    languageTag: String = DEFAULT_LANGUAGE_TAG,
    onLanguageTagChanged: (String) -> Unit = {},
    languageSelectorEnabled: Boolean = true
) {
    val sheetState = rememberModalBottomSheetState()

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = AriaColors.Surface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp)
                .padding(bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp)
        ) {
            Text(
                text = "Developer",
                style = MaterialTheme.typography.titleMedium,
                color = AriaColors.TextPrimary
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.debug_mode),
                        style = MaterialTheme.typography.bodyLarge,
                        color = AriaColors.TextPrimary
                    )
                    Text(
                        text = stringResource(R.string.debug_mode_summary),
                        style = MaterialTheme.typography.bodyMedium,
                        color = AriaColors.TextTertiary
                    )
                }
                Switch(
                    checked = debugMode,
                    onCheckedChange = onDebugModeChanged,
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = AriaColors.Background,
                        checkedTrackColor = AriaColors.Accent
                    )
                )
            }

            // PHASE 3: the mute switch. Disabled — with an explanation — when the
            // engine is unavailable, so it never claims to control something that
            // cannot work on this device.
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.tts_enabled),
                        style = MaterialTheme.typography.bodyLarge,
                        color = if (isTtsAvailable) AriaColors.TextPrimary
                        else AriaColors.TextTertiary
                    )
                    Text(
                        text = when {
                            !isTtsAvailable -> stringResource(R.string.tts_unavailable)
                            ttsEnabled -> stringResource(R.string.tts_enabled_summary)
                            else -> stringResource(R.string.tts_muted_summary)
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = AriaColors.TextTertiary
                    )
                }
                Switch(
                    checked = ttsEnabled && isTtsAvailable,
                    enabled = isTtsAvailable,
                    onCheckedChange = onTtsEnabledChanged,
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = AriaColors.Background,
                        checkedTrackColor = AriaColors.Accent
                    )
                )
            }

            if (BuildConfig.DEBUG && debugMode) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "Recognition language (debug)",
                        style = MaterialTheme.typography.bodyLarge,
                        color = AriaColors.TextPrimary
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        SUPPORTED_LANGUAGE_TAGS.forEach { tag ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                RadioButton(
                                    selected = languageTag == tag,
                                    enabled = languageSelectorEnabled,
                                    onClick = { onLanguageTagChanged(tag) }
                                )
                                Text(
                                    text = tag,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = AriaColors.TextSecondary
                                )
                            }
                        }
                    }
                    Text(
                        text = "Applies to the next recognition; TTS remains English.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = AriaColors.TextTertiary
                    )
                }
            }

            TextButton(
                onClick = {
                    onClearHistory()
                    onDismiss()
                }
            ) {
                Text(
                    text = stringResource(R.string.reset_history),
                    color = AriaColors.Error
                )
            }

            Text(
                text = stringResource(R.string.debug_settings_footer),
                style = MaterialTheme.typography.bodyMedium,
                color = AriaColors.TextTertiary
            )
        }
    }
}
