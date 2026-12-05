package com.example.aria.actions

/** One name/number row returned by the contacts provider. */
data class ContactMatch(
    val name: String,
    val number: String
)

/** Port over the device's phone contacts; implementations return matching rows only. */
fun interface ContactsProvider {
    fun findMatches(query: String): List<ContactMatch>
}
