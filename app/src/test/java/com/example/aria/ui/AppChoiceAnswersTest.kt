package com.example.aria.ui

import com.example.aria.actions.AppChoice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * PHASE A-09 — the vocabulary that answers "which app did you mean?".
 *
 * ── THE RULE THIS FILE PINS ─────────────────────────────────────────────────
 * An answer is a NUMBER that is on the card ("1", "two", "the second one") or the
 * EXACT label of one option. Everything else is not an answer — including a
 * partial label, which is the very ambiguity the question exists to remove, and a
 * bare "yes", which belongs to the call/SMS consent gate and must never pick an
 * app.
 *
 * WHY THIS IS A PURE JVM TEST: the answer resolution is a string decision with no
 * Android or Compose involvement, and the cost of getting it wrong is launching the
 * wrong app — so every accepted and rejected form is pinned here rather than inside
 * a ViewModel test that would only cover the happy path.
 */
class AppChoiceAnswersTest {

    private val options = listOf(
        AppChoice("com.android.chrome", "Chrome"),
        AppChoice("com.chrome.beta", "Chrome Beta"),
        AppChoice("com.chrome.dev", "Chrome Dev")
    )

    /**
     * A question the matcher can actually open: "chrome" is inexact for both
     * labels, so it is contained in two of them and equal to none.
     *
     * WHY A SECOND FIXTURE: the three-Chrome list above contains a plain "Chrome",
     * and the spoken words "chrome" then match that label EXACTLY — a state the
     * handler never produces, because the exact tier would have launched it without
     * asking. Testing partial-label rejection against that list would assert on an
     * impossible state (and, correctly, fail).
     */
    private val genuinelyAmbiguous = listOf(
        AppChoice("com.chrome.beta", "Chrome Beta"),
        AppChoice("com.chrome.dev", "Chrome Dev")
    )

    private fun answer(text: String, of: List<AppChoice> = options) =
        AppChoiceAnswers.of(text, of)

    // ── numbers ───────────────────────────────────────────────────────────────

    @Test
    fun digitsSelectTheirPosition() {
        assertEquals(AppChoiceAnswers.Answer.Selected(0), answer("1"))
        assertEquals(AppChoiceAnswers.Answer.Selected(1), answer("2"))
        assertEquals(AppChoiceAnswers.Answer.Selected(2), answer(" 3. "))
    }

    @Test
    fun spokenNumbersSelectTheSamePositionAsTheDigit() {
        // The card shows digits, a recogniser hands back words: both must mean the
        // same option, or a hands-free user can never answer the question.
        assertEquals(AppChoiceAnswers.Answer.Selected(0), answer("one"))
        assertEquals(AppChoiceAnswers.Answer.Selected(0), answer("1"))
        assertEquals(AppChoiceAnswers.Answer.Selected(1), answer("two"))
        assertEquals(AppChoiceAnswers.Answer.Selected(2), answer("three"))
    }

    @Test
    fun ordinalsAndLeadInsAreAccepted() {
        assertEquals(AppChoiceAnswers.Answer.Selected(1), answer("the second one"))
        assertEquals(AppChoiceAnswers.Answer.Selected(0), answer("number 1"))
        assertEquals(AppChoiceAnswers.Answer.Selected(2), answer("option three"))
        assertEquals(AppChoiceAnswers.Answer.Selected(1), answer("2nd"))
    }

    @Test
    fun aNumberThatWasNotOfferedIsNotAnAnswer() {
        // Two options means only 1 and 2 exist on the card.
        assertNull(answer("3", options.take(2)))
        assertNull(answer("0"))
        assertNull(answer("4"))
        assertNull(answer("99"))
    }

    @Test
    fun ambiguousHomophonesAreRejected() {
        // "to" and "too" sound like "two". An unclear word is not an answer: the
        // cost of ignoring one is a re-ask, the cost of guessing is the wrong app.
        listOf("to", "too", "won").forEach { assertNull("\"$it\" must not select", answer(it)) }
    }

    // ── labels ────────────────────────────────────────────────────────────────

    @Test
    fun anExactLabelSelectsThatOptionWhateverItsCaseAndSurroundingSpace() {
        assertEquals(AppChoiceAnswers.Answer.Selected(1), answer("Chrome Beta"))
        assertEquals(AppChoiceAnswers.Answer.Selected(1), answer("  chrome beta  "))
        assertEquals(AppChoiceAnswers.Answer.Selected(1), answer("CHROME BETA!"))
    }

    @Test
    fun aPartialLabelIsNotAnAnswer() {
        // THE POINT OF THE WHOLE FEATURE: "chrome" matched two apps, so it cannot
        // be the answer to "which of these two?". Nor may a prefix of one of the
        // labels stand in for it while another label contains the same words.
        listOf("chrome", "chrom", "chro", "chrome d").forEach {
            assertNull("\"$it\" must not pick an app", answer(it, genuinelyAmbiguous))
        }
    }

    @Test
    fun theSpokenWordsThatCausedTheAmbiguityCanNeverBeAnOfferedLabel() {
        // WHY THIS IS MORE THAN A NICETY: the question is opened because the
        // spoken words are INEXACT for a tier with 2+ candidates — so those words
        // are contained in some label and equal to none. A fixture whose options
        // contain a label equal to the spoken words could never be produced by the
        // matcher, and asserting against it tests a state that cannot exist.
        val spoken = "chrome"

        genuinelyAmbiguous.forEach { option ->
            assertTrue(
                "\"$spoken\" must be inexact for ${option.label}",
                option.label.trim().lowercase() != spoken
            )
        }
        // Inexact for every offered label, so it selects nothing — and the same
        // list is what `resolve()` would have had to return for the question to
        // exist at all.
        assertNull(answer(spoken, genuinelyAmbiguous))
    }

    @Test
    fun theNameOfAnAppThatWasNotOfferedIsNotAnAnswer() {
        assertNull(answer("Chrome Canary"))
    }

    // ── cancels ───────────────────────────────────────────────────────────────

    @Test
    fun explicitCancelWordsCancel() {
        listOf("cancel", "Cancel", "never mind", "stop", "no")
            .forEach { assertEquals("$it", AppChoiceAnswers.Answer.Cancel, answer(it)) }
    }

    @Test
    fun aSelectionWithLeadingPolitenessOrNegationStillSelects() {
        // "no, the second one" is a correction, not a refusal — the recogniser's
        // punctuation is stripped, so this lands as "no the second one".
        assertEquals(AppChoiceAnswers.Answer.Selected(1), answer("the second one please"))
        assertEquals(AppChoiceAnswers.Answer.Selected(1), answer("no, the second one"))
        assertEquals(AppChoiceAnswers.Answer.Selected(0), answer("please open number 1"))
    }

    @Test
    fun theConsentVocabularyDoesNotSelectAnApp() {
        // "yes"/"confirm" belong to the V1.4 call/SMS gate. They must never pick an
        // app: the two questions are separate on purpose.
        listOf("yes", "confirm", "confirmed", "yep").forEach {
            assertNull("\"$it\" is consent, not a choice", answer(it))
        }
    }

    // ── nothing ───────────────────────────────────────────────────────────────

    @Test
    fun unrelatedSpeechIsNotAnAnswer() {
        listOf("open spotify", "what is the weather", "", "   ").forEach {
            assertNull("\"$it\" must not select", answer(it))
        }
    }

    @Test
    fun noOptionsMeansNothingCanBeSelected() {
        assertNull(answer("1", emptyList()))
        assertNull(answer("chrome", emptyList()))
        // Even a cancel word is meaningless without a question — but null here only
        // says "not an answer"; the ViewModel never consults this with no question.
        assertNull(answer("cancel", emptyList()))
    }

    @Test
    fun everyOptionIsReachableByBothItsNumberAndItsLabel() {
        // The prompt must be resolvable from the data it shows. If any option could
        // not be selected, the question would be unanswerable for that app.
        options.forEachIndexed { index, option ->
            assertEquals(
                "option ${index + 1} by number",
                AppChoiceAnswers.Answer.Selected(index),
                answer("${index + 1}")
            )
            assertEquals(
                "option ${index + 1} by label",
                AppChoiceAnswers.Answer.Selected(index),
                answer(option.label)
            )
        }
    }
}
