package com.example.aria.ui

import com.example.aria.DEFAULT_LANGUAGE_TAG
import com.example.aria.PERSIAN_LANGUAGE_TAG
import com.example.aria.actions.ActionMessages
import com.example.aria.actions.AppChoice
import com.example.aria.command.AssistantCommand
import com.example.aria.command.TextNormalizer

/**
 * PHASE A-09 — the app-disambiguation question, as carried by
 * [AssistantUiState.pendingAppChoice].
 *
 * ── WHY A SEPARATE TYPE FROM [PendingConfirmation] ──────────────────────────
 * The call/SMS gate and this question share machinery but answer different
 * questions: consent ("shall I place this already-resolved call?") versus
 * disambiguation ("which of these apps did you mean?"). Keeping them apart means
 * the consent vocabulary ("yes"/"no"), the consent wording and
 * `isSettled(CONFIRMING)` can never leak into a numbered app pick — and an app
 * pick can never be mistaken for consent to dial or send.
 *
 * Pure data, no Android types: the UI renders [options], the ViewModel consumes
 * it, and the executor launches [AppChoice.packageName] exactly once.
 */
data class PendingAppChoice(
    /** Monotonic id; a callback carrying an older id must never resolve a newer question. */
    val id: Long,
    /** The spoken (or typed) words that were ambiguous, e.g. `chrome`. */
    val spokenName: String,
    /** The numbered candidates, in the order shown to the user. Cap: [ActionMessages.APP_CHOICE_LIMIT]. */
    val options: List<AppChoice>,
    /** How many further candidates exist beyond [options]; shown, never hidden. */
    val remainingCount: Int,
    /**
     * The command that produced the question (`OpenApp(spokenName)`), carried so
     * the selection's history row is attributed to the attempt that asked — and so
     * the label/handler columns cannot drift from it.
     */
    val command: AssistantCommand,
    /** The transcript that opened the question, for the eventual history row. */
    val rawSpeech: String,
    val normalizedText: String,
    val commandType: String,
    val source: InputSource,
    /** Language in which this question was opened; answers stay pinned to it. */
    val languageTag: String = DEFAULT_LANGUAGE_TAG
) {
    /** The prompt shown on the card and spoken out loud. */
    val message: String
        get() = ActionMessages.appChoicePrompt(spokenName, options.size, remainingCount)

    /** The row written when this question is dismissed without a selection. */
    internal fun cancelledMessage(): String = ActionMessages.appChoiceCancelled(spokenName)

    /** The row written when the 20-second window closes with no selection. */
    internal fun timedOutMessage(): String = ActionMessages.appChoiceTimedOut(spokenName)
}

/**
 * PHASE A-09 — the explicit choice vocabulary, recognised ONLY while a question
 * is pending.
 *
 * ── WHAT COUNTS AS AN ANSWER ────────────────────────────────────────────────
 *  - a **number**: "1", "2", "3" (also "number 2", "option 2", "the second one";
 *    see [ORDINALS]) — never more than the offered count,
 *  - the **exact label** of one offered app, case- and punctuation-insensitive.
 *
 * ── WHAT DOES NOT ───────────────────────────────────────────────────────────
 * Anything else — including a *partial* label ("chrome" when both "Chrome" and
 * "Chrome Beta" were offered), a bare "yes", or an unrelated sentence. Those are
 * not answers: the question is dismissed with one truthful row and NOTHING is
 * launched. Guessing here would reintroduce exactly the ambiguity this feature
 * exists to remove: the whole problem was that "chrome" matched two apps.
 *
 * ── WHY THIS IS NOT IN THE PARSER ───────────────────────────────────────────
 * "two" is not a command. With no question pending, it must keep behaving as it
 * always has (an unrecognised utterance), so the vocabulary is consulted inside
 * `runCommand` only while a question exists — the same rule as
 * [ConfirmationAnswers].
 */
object AppChoiceAnswers {

    /** What the user's words mean while a question is pending. */
    sealed interface Answer {
        /** One offered app, by its position in the list. */
        data class Selected(val index: Int) : Answer

        /** Explicit refusal: dismiss the question, launch nothing. */
        data object Cancel : Answer
    }

    /** Words that dismiss the question. Deliberately small and unambiguous. */
    private val CANCEL_WORDS = setOf("cancel", "never mind", "nevermind", "stop", "no")

    /**
     * The answer in [text], or null when it is not one.
     *
     * [options] is the list actually shown, so "3" with two options is not an
     * answer — the user is choosing from what is on the card, never from a
     * hypothetical longer list.
     */
    fun of(
        text: String,
        options: List<AppChoice>,
        languageTag: String = DEFAULT_LANGUAGE_TAG
    ): Answer? {
        if (options.isEmpty()) return null
        val normalized = TextNormalizer.normalize(text).normalized
        if (normalized.isEmpty()) return null

        // Persian Phase 1 supports only the measured cancel word for an open
        // choice. Persian numbers/labels and all cross-language answers remain
        // unsupported and therefore fail closed rather than selecting an app.
        if (languageTag == PERSIAN_LANGUAGE_TAG) {
            return if (normalized == "لغو") Answer.Cancel else null
        }

        // "no" only cancels when it is the WHOLE answer: it is also an ordinary
        // word, and an utterance like "no, the second one" is a selection, not a
        // refusal. The other cancel words are unambiguous on their own.
        if (normalized in CANCEL_WORDS) return Answer.Cancel

        numericSelection(normalized, options.size)?.let { return Answer.Selected(it) }

        // An EXACT label only. A partial label is the ambiguity being resolved,
        // so accepting one would answer the question with the question.
        //
        // WHY THIS NEVER ANSWERS WITH THE AMBIGUITY ITSELF: the question exists
        // because the spoken words are contained in two or more labels, so those
        // words cannot themselves be a whole label — if they were, the handler
        // would have taken the exact tier and never asked. A spoken label that
        // does equal one option exactly ("beta" against a single "Beta") is
        // unambiguous by the very rule the matcher used, so selecting it is right:
        // the ambiguity only arises when the spoken words are inexact.
        val index = options.indexOfFirst { it.label.trim().lowercase() == normalized }
        return if (index >= 0) Answer.Selected(index) else null
    }

    /**
     * "1", " 2 ", "number 3", "option 2", "the second one" → a 0-based index.
     *
     * Returns null when the number is not one of the offered positions, which is
     * what keeps "4" (not shown) and "0" from being accepted.
     *
     * WHY THE LEAD-IN WORDS ARE STRIPPED: recognisers hand back "number two" as
     * often as "two", and the card says "1", "2", "3" — the user reads a digit and
     * speaks a word. Only *leading* lead-ins are dropped, so a label that happens
     * to contain one of them ("Option Trading") is untouched: labels are matched
     * by the exact-label rule above, not here.
     */
    private fun numericSelection(normalized: String, offered: Int): Int? {
        var words = normalized.split(" ").filter { it.isNotBlank() }
        while (words.size > 1 && words.first() in LEAD_IN_WORDS) words = words.drop(1)
        // "the second one": the trailing pronoun is not a position.
        if (words.size > 1 && words.last() == "one" && words.dropLast(1).any { it in ORDINALS }) {
            words = words.dropLast(1)
        }
        val token = words.lastOrNull() ?: return null

        val position = token.toIntOrNull() ?: ORDINALS[token] ?: return null
        return if (position in 1..offered) position - 1 else null
    }

    /** Words a user may put in front of a number, dropped one at a time. */
    private val LEAD_IN_WORDS = setOf("the", "number", "option", "choice", "app", "open", "please")

    /**
     * Spoken positions. Digits are checked first (they cannot be confused with a
     * label), then these words.
     *
     * WHY SPELLED-OUT FORMS AT ALL: a recogniser renders "2" as "two" (or, less
     * usefully, "to"). The card shows digits and the user speaks words, so both
     * must select the same option. Ambiguous homophones ("to", "too", "won") are
     * deliberately NOT accepted: an unclear word is not an answer, and the cost of
     * ignoring one is a re-ask, not a wrong launch.
     */
    private val ORDINALS: Map<String, Int> = mapOf(
        "one" to 1,
        "two" to 2,
        "three" to 3,
        "first" to 1,
        "second" to 2,
        "third" to 3,
        "1st" to 1,
        "2nd" to 2,
        "3rd" to 3
    )
}
