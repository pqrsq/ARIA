package com.example.aria.actions

import com.example.aria.permissions.RuntimePermissionChecker

/** Fixed contact results for JVM handler and routing tests. */
class FakeContactsProvider(
    var matches: List<ContactMatch> = emptyList()
) : ContactsProvider {
    val queries: MutableList<String> = mutableListOf()

    override fun findMatches(query: String): List<ContactMatch> {
        queries += query
        return matches
    }
}

/** Captures SMS dispatches without sending a real message. */
class FakeSmsController : SmsController {
    data class SentMessage(val destinationAddress: String, val text: String)

    val sent: MutableList<SentMessage> = mutableListOf()

    override fun sendTextMessage(destinationAddress: String, text: String) {
        sent += SentMessage(destinationAddress, text)
    }
}

/** Independent runtime permission answers, with call order recorded. */
class FakeRuntimePermissionChecker(
    var contactsGranted: Boolean = true,
    var callGranted: Boolean = true,
    var smsGranted: Boolean = true
) : RuntimePermissionChecker {
    val checks: MutableList<String> = mutableListOf()

    override fun canReadContacts(): Boolean {
        checks += "READ_CONTACTS"
        return contactsGranted
    }

    override fun canCall(): Boolean {
        checks += "CALL_PHONE"
        return callGranted
    }

    override fun canSendSms(): Boolean {
        checks += "SEND_SMS"
        return smsGranted
    }
}
