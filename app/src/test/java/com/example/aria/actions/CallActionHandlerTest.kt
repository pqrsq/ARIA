package com.example.aria.actions

import com.example.aria.command.AssistantCommand
import com.example.aria.permissions.RuntimePermissionChecker
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CallActionHandlerTest {

    @Test
    fun `missing contacts permission stops before checking call permission or querying`() = runTest {
        val contacts = FakeContactsProvider(listOf(ContactMatch("Alex", "5550100")))
        val launcher = FakeLauncher()
        val permissions = FakeRuntimePermissionChecker(contactsGranted = false)

        val result = CallActionHandler(contacts, launcher, permissions)
            .handle(AssistantCommand.CallContact("Alex"))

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
        assertTrue("call is not launched", launcher.launched.isEmpty())
    }

    @Test
    fun `missing call permission stops before contact resolution`() = runTest {
        val contacts = FakeContactsProvider(listOf(ContactMatch("Alex", "5550100")))
        val launcher = FakeLauncher()
        val permissions = FakeRuntimePermissionChecker(callGranted = false)

        val result = CallActionHandler(contacts, launcher, permissions)
            .handle(AssistantCommand.CallContact("Alex"))

        assertEquals(
            "CALL_PHONE result and app-settings destination",
            ExecutionResult.RequiresPermission(
                ActionMessages.CALL_PHONE_REQUIRED,
                SettingsActions.APPLICATION_DETAILS_SETTINGS
            ),
            result
        )
        assertEquals(
            "contacts and call permissions are checked in order",
            listOf("READ_CONTACTS", "CALL_PHONE"),
            permissions.checks
        )
        assertTrue("contacts are not queried", contacts.queries.isEmpty())
        assertTrue("call is not launched", launcher.launched.isEmpty())
    }

    @Test
    fun `multiple distinct phone numbers fail without placing a call`() = runTest {
        val contacts = FakeContactsProvider(
            listOf(
                ContactMatch("Alex Rivera", "555-0101"),
                ContactMatch("Alex Rivers", "555-0102")
            )
        )
        val launcher = FakeLauncher()
        val permissions = FakeRuntimePermissionChecker()

        val result = CallActionHandler(contacts, launcher, permissions)
            .handle(AssistantCommand.CallContact("Alex"))

        assertEquals(
            "ambiguous contact wording",
            ExecutionResult.Failure(
                "Several contacts match \"Alex\". Please say the full name."
            ),
            result
        )
        assertEquals("contact query", listOf("Alex"), contacts.queries)
        assertTrue("ambiguous call is never launched", launcher.launched.isEmpty())
    }

    @Test
    fun `no matching phone number returns the not-found wording`() = runTest {
        val contacts = FakeContactsProvider()
        val launcher = FakeLauncher()
        val permissions = FakeRuntimePermissionChecker()

        val result = CallActionHandler(contacts, launcher, permissions)
            .handle(AssistantCommand.CallContact("Nobody"))

        assertEquals(
            "missing contact wording",
            ExecutionResult.Failure("I couldn't find a contact named \"Nobody\"."),
            result
        )
        assertTrue("no call is launched", launcher.launched.isEmpty())
    }

    @Test
    fun `a unique match opens the confirmation gate instead of dialing`() = runTest {
        val contacts = FakeContactsProvider(listOf(ContactMatch("Alex Rivera", "+3902123456")))
        val launcher = FakeLauncher()
        val permissions = FakeRuntimePermissionChecker()

        val result = CallActionHandler(contacts, launcher, permissions)
            .handle(AssistantCommand.CallContact("Alex Rivera"))

        assertEquals(
            "gate carries the resolved name, number and prompt",
            ExecutionResult.NeedsConfirmation(
                message = ActionMessages.callConfirmationPrompt("Alex Rivera", "+3902123456"),
                contactName = "Alex Rivera",
                phoneNumber = "+3902123456",
                smsText = null
            ),
            result
        )
        assertTrue("no consent, no dial", launcher.launched.isEmpty())
        assertEquals("permissions precede lookup", listOf("READ_CONTACTS", "CALL_PHONE"), permissions.checks)
        assertEquals("resolved contact query", listOf("Alex Rivera"), contacts.queries)
    }

    @Test
    fun `duplicate rows for the same normalized number are not ambiguous`() = runTest {
        val contacts = FakeContactsProvider(
            listOf(
                ContactMatch("Alex", "555-0100"),
                ContactMatch("Alex", "555 0100")
            )
        )
        val launcher = FakeLauncher()
        val permissions: RuntimePermissionChecker = FakeRuntimePermissionChecker()

        val result = CallActionHandler(contacts, launcher, permissions)
            .handle(AssistantCommand.CallContact("Alex"))

        assertTrue("one unique dial target gates, it does not dispatch", result is ExecutionResult.NeedsConfirmation)
        assertEquals("no call without consent", 0, launcher.launched.size)
    }

    @Test
    fun `dispatch after consent places the call exactly once`() = runTest {
        val contacts = FakeContactsProvider(listOf(ContactMatch("Alex Rivera", "+3902123456")))
        val launcher = FakeLauncher()
        val permissions = FakeRuntimePermissionChecker()
        val handler = CallActionHandler(contacts, launcher, permissions)

        handler.handle(AssistantCommand.CallContact("Alex Rivera"))

        val result = handler.dispatch(AssistantCommand.CallContact("Alex Rivera"))

        // PHASE A-05: the dial was handed to the system; the call itself is not
        // observable, so the outcome is HANDED_OFF, not VERIFIED.
        assertEquals(
            "call success wording",
            ExecutionResult.Success("Calling Alex Rivera.", Assurance.HANDED_OFF),
            result
        )
        assertEquals("one dial request", listOf(LaunchSpec.Call("+3902123456")), launcher.launched)
        assertEquals(
            "checks ran for the gate AND for the dispatch",
            listOf("READ_CONTACTS", "CALL_PHONE", "READ_CONTACTS", "CALL_PHONE"),
            permissions.checks
        )
    }

    @Test
    fun `dispatch re-checks permissions so a revoked grant blocks the dial`() = runTest {
        val contacts = FakeContactsProvider(listOf(ContactMatch("Alex", "5550100")))
        val launcher = FakeLauncher()
        val permissions = FakeRuntimePermissionChecker()
        val handler = CallActionHandler(contacts, launcher, permissions)

        // The gate opens while the permission is held…
        val gate = handler.handle(AssistantCommand.CallContact("Alex"))
        assertTrue(gate is ExecutionResult.NeedsConfirmation)

        // …and is revoked before the user consents: fail-closed, no dial.
        permissions.callGranted = false
        val result = handler.dispatch(AssistantCommand.CallContact("Alex"))

        assertEquals(
            "revoked grant blocks the dispatch",
            ExecutionResult.RequiresPermission(
                ActionMessages.CALL_PHONE_REQUIRED,
                SettingsActions.APPLICATION_DETAILS_SETTINGS
            ),
            result
        )
        assertTrue("nothing was dialed", launcher.launched.isEmpty())
    }

    @Test
    fun `a missing call activity returns a failure`() = runTest {
        val contacts = FakeContactsProvider(listOf(ContactMatch("Alex", "5550100")))
        val launcher = FakeLauncher(accepts = false)
        val permissions = FakeRuntimePermissionChecker()

        val result = CallActionHandler(contacts, launcher, permissions)
            .dispatch(AssistantCommand.CallContact("Alex"))

        assertEquals(
            "missing call activity is not reported as success",
            ExecutionResult.Failure(
                "Could not place a call to \"Alex\".",
                FailureReason.LAUNCH_FAILED
            ),
            result
        )
        assertEquals("call launch was attempted once", listOf(LaunchSpec.Call("5550100")), launcher.launched)
    }

    @Test
    fun `a launch denied by Android reports the call permission requirement`() = runTest {
        val contacts = FakeContactsProvider(listOf(ContactMatch("Alex", "5550100")))
        val launcher = FakeLauncher(launchOutcomes = mutableListOf(LaunchOutcome.DENIED))
        val permissions = FakeRuntimePermissionChecker()

        val result = CallActionHandler(contacts, launcher, permissions)
            .dispatch(AssistantCommand.CallContact("Alex"))

        assertEquals(
            "Android denial returns the call permission destination",
            ExecutionResult.RequiresPermission(
                ActionMessages.CALL_PHONE_REQUIRED,
                SettingsActions.APPLICATION_DETAILS_SETTINGS
            ),
            result
        )
    }
}
