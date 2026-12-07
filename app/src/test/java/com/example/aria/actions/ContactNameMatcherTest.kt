package com.example.aria.actions

import org.junit.Assert.assertEquals
import org.junit.Test

class ContactNameMatcherTest {

    @Test
    fun `name matching ignores case and collapses whitespace`() {
        val candidates = listOf(
            ContactMatch("Jane Smith", "+3902123456"),
            ContactMatch("John Smith", "+3902987654")
        )

        assertEquals(
            "normalized full-name match",
            listOf(ContactMatch("Jane Smith", "+3902123456")),
            ContactNameMatcher.findMatches("  JANE   smith  ", candidates)
        )
    }

    @Test
    fun `name matching normalizes sentence punctuation`() {
        val candidates = listOf(ContactMatch("Jane, Smith", "+3902123456"))

        assertEquals(
            "normalized punctuation still matches the same name",
            candidates,
            ContactNameMatcher.findMatches("Jane Smith", candidates)
        )
    }

    @Test
    fun `contains matching returns every contact without ranking a first result`() {
        val candidates = listOf(
            ContactMatch("Sam", "555-0101"),
            ContactMatch("Sam Rivera", "555-0102"),
            ContactMatch("Samuel Jones", "555-0103")
        )

        assertEquals(
            "all distinct name matches are retained for ambiguity handling",
            candidates,
            ContactNameMatcher.findMatches("sam", candidates)
        )
    }

    @Test
    fun `blank queries and names without phone numbers do not match`() {
        val candidates = listOf(
            ContactMatch("Alex", "555-0111"),
            ContactMatch("Alexandra", "  ")
        )

        assertEquals(
            "blank query is not a wildcard",
            emptyList<ContactMatch>(),
            ContactNameMatcher.findMatches("   ", candidates)
        )
        assertEquals(
            "rows without a dialable number are ignored",
            listOf(ContactMatch("Alex", "555-0111")),
            ContactNameMatcher.findMatches("alex", candidates)
        )
    }
}
