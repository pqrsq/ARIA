package com.example.aria

import androidx.compose.foundation.layout.Column
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.aria.ui.AssistantStatus
import com.example.aria.ui.AssistantUiState
import com.example.aria.ui.CommandRecord
import com.example.aria.ui.components.DebugSettingsSheet
import com.example.aria.ui.components.HistoryList
import com.example.aria.ui.components.StatusCard
import com.example.aria.ui.components.VersionFooter
import com.example.aria.ui.theme.AriaTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * First instrumented UI test (runs on a device or emulator).
 *
 * It deliberately tests a small, stable piece (the history list) rather than
 * animations, so it stays green while the screen evolves in later phases.
 */
@RunWith(AndroidJUnit4::class)
class AssistantScreenTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun historyRow_showsSpeechAndCommandType() {
        composeRule.setContent {
            AriaTheme {
                HistoryList(
                    records = listOf(
                        CommandRecord(
                            id = 1L,
                            timestampMillis = 1_700_000_000_000L,
                            rawSpeech = "Turn the volume down",
                            commandType = "VOLUME_DOWN",
                            status = AssistantStatus.SUCCESS
                        )
                    )
                )
            }
        }

        composeRule.onNodeWithText("Turn the volume down").assertIsDisplayed()
        // P1.6 appended the input-source marker to the command-type line, so the
        // row reads "VOLUME_DOWN · VOICE". The old exact match could no longer
        // find the node.
        composeRule.onNodeWithText("VOLUME_DOWN · VOICE").assertIsDisplayed()
        composeRule.onNodeWithText("OK").assertIsDisplayed()
    }

    @Test
    fun historyRow_showsNeutralRequestedAndHandedOffPills() {
        // PHASE A-05: an unverified request and a hand-off get their own neutral
        // pills. Neither may render as the green "OK" of a completed action.
        composeRule.setContent {
            AriaTheme {
                HistoryList(
                    records = listOf(
                        CommandRecord(
                            id = 2L,
                            timestampMillis = 1_700_000_000_000L,
                            rawSpeech = "turn on the flashlight",
                            commandType = "SET_TORCH",
                            status = AssistantStatus.REQUESTED
                        ),
                        CommandRecord(
                            id = 1L,
                            timestampMillis = 1_700_000_000_000L,
                            rawSpeech = "open spotify",
                            commandType = "OPEN_APP",
                            status = AssistantStatus.HANDED_OFF
                        )
                    )
                )
            }
        }

        composeRule.onNodeWithText("REQ").assertIsDisplayed()
        composeRule.onNodeWithText("SENT").assertIsDisplayed()
        composeRule.onNodeWithText("OK").assertDoesNotExist()
    }

    @Test
    fun historyRow_showsSpeakingAsAnInProgressPillRatherThanOK() {
        // PHASE A-05 (the second defect): SPEAKING rendered a green "OK" before
        // the audio had finished, claiming a success the row had not settled on.
        composeRule.setContent {
            AriaTheme {
                HistoryList(
                    records = listOf(
                        CommandRecord(
                            id = 1L,
                            timestampMillis = 1_700_000_000_000L,
                            rawSpeech = "turn the volume down",
                            commandType = "VOLUME_DOWN",
                            status = AssistantStatus.SPEAKING
                        )
                    )
                )
            }
        }

        composeRule.onNodeWithText("…").assertIsDisplayed()
        composeRule.onNodeWithText("OK").assertDoesNotExist()
    }

    @Test
    fun historyRow_showsNeutralNotUnderstoodPill() {
        composeRule.setContent {
            AriaTheme {
                HistoryList(
                    records = listOf(
                        CommandRecord(
                            id = 2L,
                            timestampMillis = 1_700_000_001_000L,
                            rawSpeech = "Make me a sandwich",
                            commandType = "UNKNOWN",
                            status = AssistantStatus.NOT_UNDERSTOOD
                        )
                    )
                )
            }
        }

        composeRule.onNodeWithText("UNKNOWN").assertIsDisplayed()
    }

    @Test
    fun versionFooter_formatsTheVersionProvidedByItsCallSite() {
        composeRule.setContent {
            AriaTheme { VersionFooter(versionName = "9.8.7-test") }
        }

        composeRule.onNodeWithText("Version 9.8.7-test").assertIsDisplayed()
    }

    @Test
    fun developerSheetUsesTruthfulCurrentCopy() {
        composeRule.setContent {
            AriaTheme {
                DebugSettingsSheet(
                    debugMode = false,
                    onDebugModeChanged = {},
                    onClearHistory = {},
                    onDismiss = {}
                )
            }
        }

        composeRule
            .onNodeWithText(
                "ARIA runs supported commands and reports the outcome in text or speech when available."
            )
            .assertExists()
        composeRule
            .onNodeWithText(
                "ARIA 0.1.0 — Phase 3. Speech in, speech out; commands are not understood or executed yet."
            )
            .assertDoesNotExist()
    }

    @Test
    fun emptyHistory_showsHint() {
        composeRule.setContent {
            AriaTheme { HistoryList(records = emptyList()) }
        }

        composeRule
            .onNodeWithText("No commands yet. Tap the microphone and speak.")
            .assertIsDisplayed()
    }
    @Test
    fun statusCard_listeningDoesNotResurrectThePreviousReply() {
        // PHASE A-11 — the UI half of the ordering rule.
        //
        // A tap while a reply is on screen must leave the card in LISTENING. If the
        // stop had happened AFTER the LISTENING card was published, the id-less
        // `SpeakFinished` that stop() emits would settle that card back to the
        // previous result — and the user would be looking at an old "COMPLETED" /
        // "SENT" while speaking a new command. The ViewModel orders it correctly
        // (stop, then publish); this pins what the user actually sees for each
        // state, so a wiring regression in StatusCard is caught too.
        val previousResult = AssistantUiState(
            status = AssistantStatus.HANDED_OFF,
            message = "Opening Chrome.",
            rawSpeech = "open chrome",
            commandType = "OPEN_APP"
        )

        composeRule.setContent {
            AriaTheme {
                Column {
                    StatusCard(state = previousResult)
                    // The same card one tap later: the reply is gone, the previous
                    // result is gone, and the microphone is open.
                    StatusCard(
                        state = previousResult.copy(
                            status = AssistantStatus.LISTENING,
                            message = null,
                            rawSpeech = null,
                            commandType = null
                        )
                    )
                }
            }
        }

        // The result card describes the hand-off...
        composeRule.onNodeWithText("Opening Chrome.").assertIsDisplayed()
        composeRule.onNodeWithText("SENT").assertIsDisplayed()
        // ...and the LISTENING card is open, saying so, describing nothing else.
        composeRule.onNodeWithText("LISTENING").assertIsDisplayed()
        // Exactly ONE "Opening Chrome." on screen: the stale result was not carried
        // into the listening card, which is the visible shape of "the stop happened
        // before the card changed meaning".
        composeRule.onAllNodesWithText("Opening Chrome.").assertCountEquals(1)
    }
}
