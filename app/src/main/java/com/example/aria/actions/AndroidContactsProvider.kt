package com.example.aria.actions

import android.annotation.SuppressLint
import android.content.Context
import android.provider.ContactsContract

/**
 * Contacts adapter. Call and SMS handlers check READ_CONTACTS before they invoke
 * this provider; the matcher remains pure and testable without a ContentResolver.
 */
class AndroidContactsProvider(context: Context) : ContactsProvider {

    private val contentResolver = context.applicationContext.contentResolver

    @SuppressLint("MissingPermission")
    override fun findMatches(query: String): List<ContactMatch> {
        if (query.isBlank()) return emptyList()

        val projection = arrayOf(
            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
            ContactsContract.CommonDataKinds.Phone.NUMBER
        )
        val cursor = contentResolver.query(
            ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
            projection,
            null,
            null,
            null
        ) ?: return emptyList()

        val candidates = cursor.use { rows ->
            val nameColumn = rows.getColumnIndexOrThrow(
                ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME
            )
            val numberColumn = rows.getColumnIndexOrThrow(
                ContactsContract.CommonDataKinds.Phone.NUMBER
            )
            buildList {
                while (rows.moveToNext()) {
                    val name = rows.getString(nameColumn).orEmpty()
                    val number = rows.getString(numberColumn).orEmpty()
                    if (name.isNotBlank() && number.isNotBlank()) {
                        add(ContactMatch(name, number))
                    }
                }
            }
        }
        return ContactNameMatcher.findMatches(query, candidates)
    }
}
