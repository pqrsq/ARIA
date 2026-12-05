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
    fun `a unique match sends an ACTION_CALL launch request`() = runTest {
        val contacts = FakeContactsProvider(listOf(ContactMatch("Alex Rivera", "+3902123456")))
        val launcher = FakeLauncher()
        val permissions = FakeRuntimePermissionChecker()

        val result = CallActionHandler(contacts, launcher, permissions)
            .handle(AssistantCommand.CallContact("Alex Rivera"))

        assertEquals("call success wording", ExecutionResult.Success("Calling Alex Rivera."), result)
        assertEquals("dial request", listOf(LaunchSpec.Call("+3902123456")), launcher.launched)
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

        assertEquals("one unique dial target", ExecutionResult.Success("Calling Alex."), result)
        assertEquals("one call is launched", 1, launcher.launched.size)
    }

    @Test
    fun `a missing call activity returns a failure`() = runTest {
        val contacts = FakeContactsProvider(listOf(ContactMatch("Alex", "5550100")))
        val launcher = FakeLauncher(accepts = false)
        val permissions = FakeRuntimePermissionChecker()

        val result = CallActionHandler(contacts, launcher, permissions)
            .handle(AssistantCommand.CallContact("Alex"))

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
            .handle(AssistantCommand.CallContact("Alex"))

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
