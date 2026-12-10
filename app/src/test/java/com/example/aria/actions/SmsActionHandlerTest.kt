package com.example.aria.actions

import com.example.aria.command.AssistantCommand
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SmsActionHandlerTest {

    @Test
    fun `missing contacts permission stops before checking SMS permission or querying`() = runTest {
        val contacts = FakeContactsProvider(listOf(ContactMatch("Alex", "5550100")))
        val sms = FakeSmsController()
        val permissions = FakeRuntimePermissionChecker(contactsGranted = false)

        val result = SmsActionHandler(contacts, sms, permissions)
            .handle(AssistantCommand.SendMessage("Alex", "Hello"))

        assertEquals(
            "READ_CONTACTS result and app-settings destination",
            ExecutionResult.RequiresPermission(
                ActionMessages.READ_CONTACTS_REQUIRED,
                SettingsActions.APPLICATION_DETAILS_SETTINGS
            ),
            result
        )
        assertEquals("contacts permission is first", listOf("READ_CONTACTS"), permissions.checks)
        assertTrue("contacts are not queried", contacts.queries.isEmpty())
        assertTrue("no SMS is sent", sms.sent.isEmpty())
    }

    @Test
    fun `missing SMS permission stops before contact resolution`() = runTest {
        val contacts = FakeContactsProvider(listOf(ContactMatch("Alex", "5550100")))
        val sms = FakeSmsController()
        val permissions = FakeRuntimePermissionChecker(smsGranted = false)

        val result = SmsActionHandler(contacts, sms, permissions)
            .handle(AssistantCommand.SendMessage("Alex", "Hello"))

        assertEquals(
            "SEND_SMS result and app-settings destination",
            ExecutionResult.RequiresPermission(
                ActionMessages.SEND_SMS_REQUIRED,
                SettingsActions.APPLICATION_DETAILS_SETTINGS
            ),
            result
        )
        assertEquals(
            "contacts and SMS permissions are checked in order",
            listOf("READ_CONTACTS", "SEND_SMS"),
            permissions.checks
        )
        assertTrue("contacts are not queried", contacts.queries.isEmpty())
        assertTrue("no SMS is sent", sms.sent.isEmpty())
    }

    @Test
    fun `multiple distinct phone numbers fail without sending a message`() = runTest {
        val contacts = FakeContactsProvider(
            listOf(
                ContactMatch("Sam Rivera", "555-0101"),
                ContactMatch("Sam Rivers", "555-0102")
            )
        )
        val sms = FakeSmsController()
        val permissions = FakeRuntimePermissionChecker()

        val result = SmsActionHandler(contacts, sms, permissions)
            .handle(AssistantCommand.SendMessage("Sam", "On my way"))

        assertEquals(
            "ambiguous contact wording",
            ExecutionResult.Failure(
                "Several contacts match \"Sam\". Please say the full name."
            ),
            result
        )
        assertTrue("ambiguous message is never sent", sms.sent.isEmpty())
    }

    @Test
    fun `no matching phone number returns the not-found wording`() = runTest {
        val contacts = FakeContactsProvider()
        val sms = FakeSmsController()
        val permissions = FakeRuntimePermissionChecker()

        val result = SmsActionHandler(contacts, sms, permissions)
            .handle(AssistantCommand.SendMessage("Nobody", "Hello"))

        assertEquals(
            "missing contact wording",
            ExecutionResult.Failure("I couldn't find a contact named \"Nobody\"."),
            result
        )
        assertTrue("no SMS is sent", sms.sent.isEmpty())
    }

    @Test
    fun `a unique match opens the confirmation gate with the exact text instead of sending`() = runTest {
        val contacts = FakeContactsProvider(listOf(ContactMatch("Sam Lee", "+3902123456")))
        val sms = FakeSmsController()
        val permissions = FakeRuntimePermissionChecker()
        val body = "I'm outside, call me when you're ready!"

        val result = SmsActionHandler(contacts, sms, permissions)
            .handle(AssistantCommand.SendMessage("Sam Lee", body))

        assertEquals(
            "gate carries the resolved name, number and EXACT text",
            ExecutionResult.NeedsConfirmation(
                message = ActionMessages.smsConfirmationPrompt("Sam Lee", "+3902123456", body),
                contactName = "Sam Lee",
                phoneNumber = "+3902123456",
                smsText = body
            ),
            result
        )
        assertTrue("no consent, no send", sms.sent.isEmpty())
        assertEquals("permissions precede lookup", listOf("READ_CONTACTS", "SEND_SMS"), permissions.checks)
        assertEquals("resolved contact query", listOf("Sam Lee"), contacts.queries)
    }

    @Test
    fun `dispatch after consent sends the verbatim message exactly once`() = runTest {
        val contacts = FakeContactsProvider(listOf(ContactMatch("Sam Lee", "+3902123456")))
        val sms = FakeSmsController()
        val permissions = FakeRuntimePermissionChecker()
        val body = "I'm outside, call me when you're ready!"
        val handler = SmsActionHandler(contacts, sms, permissions)

        handler.handle(AssistantCommand.SendMessage("Sam Lee", body))

        val result = handler.dispatch(AssistantCommand.SendMessage("Sam Lee", body))

        assertEquals(
            "SMS success wording",
            // PHASE A-05: dispatch is a hand-off to SmsManager; delivery is not
            // observable through this port.
            ExecutionResult.Success("Sent your message to Sam Lee.", Assurance.HANDED_OFF),
            result
        )
        assertEquals(
            "destination and message passed unchanged, exactly once",
            listOf(FakeSmsController.SentMessage("+3902123456", body)),
            sms.sent
        )
        assertEquals(
            "checks ran for the gate AND for the dispatch",
            listOf("READ_CONTACTS", "SEND_SMS", "READ_CONTACTS", "SEND_SMS"),
            permissions.checks
        )
    }

    @Test
    fun `dispatch re-checks permissions so a revoked grant blocks the send`() = runTest {
        val contacts = FakeContactsProvider(listOf(ContactMatch("Alex", "5550100")))
        val sms = FakeSmsController()
        val permissions = FakeRuntimePermissionChecker()
        val handler = SmsActionHandler(contacts, sms, permissions)

        val gate = handler.handle(AssistantCommand.SendMessage("Alex", "Hello"))
        assertTrue(gate is ExecutionResult.NeedsConfirmation)

        permissions.smsGranted = false
        val result = handler.dispatch(AssistantCommand.SendMessage("Alex", "Hello"))

        assertEquals(
            "revoked grant blocks the dispatch",
            ExecutionResult.RequiresPermission(
                ActionMessages.SEND_SMS_REQUIRED,
                SettingsActions.APPLICATION_DETAILS_SETTINGS
            ),
            result
        )
        assertTrue("nothing was sent", sms.sent.isEmpty())
    }
}
