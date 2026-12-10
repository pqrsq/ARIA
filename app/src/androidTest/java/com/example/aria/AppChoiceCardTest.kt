package com.example.aria

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.aria.actions.ActionMessages
import com.example.aria.actions.AppChoice
import com.example.aria.command.AssistantCommand
import com.example.aria.ui.AssistantStatus
import com.example.aria.ui.AssistantUiState
import com.example.aria.ui.InputSource
import com.example.aria.ui.PendingAppChoice
import com.example.aria.ui.components.APP_CHOICE_CANCEL_TAG
import com.example.aria.ui.components.StatusCard
import com.example.aria.ui.components.appChoiceOptionTag
import com.example.aria.ui.theme.AriaTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * PHASE A-09 instrumented test — the choice card, on a real Compose runtime.
 *
 * WHY A DEVICE TEST AS WELL AS THE JVM ONES: the JVM tests prove the ViewModel's
 * decisions and the pure label mapping, but they cannot prove that the numbered
 * options are actually *rendered*, are *tappable*, and that a tap reports the
 * position the user saw. That is the half a user can see, so it is pinned here.
 *
 * WHAT IT DELIBERATELY DOES NOT DO: it does not run the ViewModel. The card is a
 * pure function of the state, so the contract worth pinning is "given this state,
 * this is on screen and this is what a tap reports".
 */
@RunWith(AndroidJUnit4::class)
class AppChoiceCardTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val options = listOf(
        AppChoice("com.android.chrome", "Chrome"),
        AppChoice("com.chrome.beta", "Chrome Beta"),
        AppChoice("com.chrome.dev", "Chrome Dev")
    )

    private fun question(remaining: Int = 0) = PendingAppChoice(
        id = 1L,
        spokenName = "chrome",
        options = options,
        remainingCount = remaining,
        command = AssistantCommand.OpenApp("chrome"),
        rawSpeech = "open chrome",
        normalizedText = "open chrome",
        commandType = "OPEN_APP",
        source = InputSource.VOICE
    )

    private fun state(pending: PendingAppChoice?) = AssistantUiState(
        status = if (pending != null) AssistantStatus.CHOOSING_APP else AssistantStatus.REJECTED,
        rawSpeech = "open chrome",
        normalizedText = "open chrome",
        commandType = "OPEN_APP",
        commandLabel = "Open \"chrome\"",
        message = pending?.message ?: ActionMessages.appChoiceCancelled("chrome"),
        pendingAppChoice = pending
    )

    @Test
    fun choiceCard_rendersNumberedOptionsAndThePrompt() {
        composeRule.setContent {
            AriaTheme { StatusCard(state = state(question())) }
        }

        // The prompt names the ambiguous words, so the user knows what is being asked.
        composeRule.onNodeWithText(ActionMessages.appChoicePrompt("chrome", 3, 0))
            .assertIsDisplayed()

        // Each option is numbered and labelled exactly as the handler ranked them,
        // so "say 2" and the second row are the same app.
        composeRule.onNodeWithText("1. Chrome").assertIsDisplayed()
        composeRule.onNodeWithText("2. Chrome Beta").assertIsDisplayed()
        composeRule.onNodeWithText("3. Chrome Dev").assertIsDisplayed()

        // And the status label says a question is being asked, never COMPLETED/SENT.
        composeRule.onNodeWithText("CHOOSING").assertIsDisplayed()
        composeRule.onNodeWithText("COMPLETED").assertDoesNotExist()
        composeRule.onNodeWithText("SENT").assertDoesNotExist()
    }

    @Test
    fun choiceCard_tappingAnOptionReportsItsPosition() {
        val tapped = mutableListOf<Int>()
        composeRule.setContent {
            AriaTheme {
                StatusCard(
                    state = state(question()),
                    onAppChoiceSelected = { tapped += it }
                )
            }
        }

        composeRule.onNodeWithTag(appChoiceOptionTag(2)).performClick()

        // 0-based and exactly once: the card reports *which* row, and the
        // ViewModel's consume-before-launch makes the second tap a no-op.
        assertEquals(listOf(1), tapped)
    }

    @Test
    fun choiceCard_offersCancelAndReportsIt() {
        var cancelled = 0
        composeRule.setContent {
            AriaTheme {
                StatusCard(
                    state = state(question()),
                    onAppChoiceCancelled = { cancelled++ }
                )
            }
        }

        composeRule.onNodeWithTag(APP_CHOICE_CANCEL_TAG).assertIsDisplayed()
        composeRule.onNodeWithText("None of these").assertIsDisplayed()
        composeRule.onNodeWithTag(APP_CHOICE_CANCEL_TAG).performClick()

        assertEquals(1, cancelled)
    }

    @Test
    fun choiceCard_saysHowManyMatchesAreNotShown() {
        composeRule.setContent {
            AriaTheme { StatusCard(state = state(question(remaining = 2))) }
        }

        composeRule.onNodeWithText(
            "2 more match your words but are not shown"
        ).assertIsDisplayed()
    }

    @Test
    fun choiceCard_showsNoOptionsOnceTheQuestionIsGone() {
        // The negative case matters: a stale list of tappable apps would be a live
        // control for a question that no longer exists.
        composeRule.setContent {
            AriaTheme { StatusCard(state = state(pending = null)) }
        }

        composeRule.onNodeWithTag(appChoiceOptionTag(1)).assertDoesNotExist()
        composeRule.onNodeWithTag(APP_CHOICE_CANCEL_TAG).assertDoesNotExist()
        composeRule.onNodeWithText(ActionMessages.appChoiceCancelled("chrome"))
            .assertIsDisplayed()
        assertTrue(
            "the cancelled row never claims a launch",
            ActionMessages.appChoiceCancelled("chrome").contains("Nothing was opened")
        )
    }
}
