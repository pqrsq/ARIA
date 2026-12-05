package com.example.aria.actions

import com.example.aria.command.TextNormalizer

/**
 * Pure, conservative contact-name matching. Unlike app matching, this returns
 * every matching phone number: callers must surface ambiguity rather than rank
 * or silently select the first result.
 */
object ContactNameMatcher {

    private val phoneFormatting = setOf('-', '(', ')', '.', '/')

    /** Return all distinct-number contacts whose normalized name contains [query]. */
    fun findMatches(query: String, candidates: List<ContactMatch>): List<ContactMatch> {
        val wanted = normalizeName(query)
        if (wanted.isEmpty()) return emptyList()

        val matching = candidates.filter { candidate ->
            val name = normalizeName(candidate.name)
            candidate.number.isNotBlank() &&
                (name == wanted || name.contains(wanted))
        }
        return distinctPhoneNumbers(matching)
    }

    /** Collapse duplicate rows for the same dialable number without ranking names. */
    fun distinctPhoneNumbers(matches: List<ContactMatch>): List<ContactMatch> {
        val seen = mutableSetOf<String>()
        return matches.filter { match ->
            if (match.number.isBlank()) return@filter false
            val key = normalizePhoneNumber(match.number)
            key.isNotEmpty() && seen.add(key)
        }
    }

    private fun normalizeName(value: String): String = TextNormalizer.toMatchable(value)

    /** Ignore display-format separators but preserve dial controls and extensions. */
    private fun normalizePhoneNumber(value: String): String = value.trim().lowercase()
        .filterNot { character ->
            character.isWhitespace() || character in phoneFormatting
        }
}
