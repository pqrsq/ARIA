package com.example.aria.actions

import com.example.aria.command.AssistantCommand
import com.example.aria.permissions.RuntimePermissionChecker

/**
 * Resolves and places one explicit call. There is no remembered or pending name:
 * every invocation checks current permissions and resolves the requested name
 * again. Ambiguous results always fail rather than choosing a number.
 */
class CallActionHandler(
    private val contacts: ContactsProvider,
    private val launcher: Launcher,
    private val permissions: RuntimePermissionChecker
) {

    suspend fun handle(command: AssistantCommand): ExecutionResult = when (command) {
        is AssistantCommand.CallContact -> call(command.name)
        else -> ExecutionResult.NotSupported(ActionMessages.UNEXPECTED)
    }

    private suspend fun call(rawName: String): ExecutionResult {
        val name = rawName.trim()
        if (!permissionGranted(permissions::canReadContacts)) {
            return requiresPermission(ActionMessages.READ_CONTACTS_REQUIRED)
        }
        if (!permissionGranted(permissions::canCall)) {
            return requiresPermission(ActionMessages.CALL_PHONE_REQUIRED)
        }

        val matches = try {
            ContactNameMatcher.findMatches(name, contacts.findMatches(name))
        } catch (error: SecurityException) {
            return requiresPermission(ActionMessages.READ_CONTACTS_REQUIRED)
        }

        if (matches.isEmpty()) {
            return ExecutionResult.Failure(ActionMessages.contactNotFound(name))
        }
        if (matches.size > 1) {
            return ExecutionResult.Failure(ActionMessages.ambiguousContact(name))
        }

        return when (launcher.launch(LaunchSpec.Call(matches.single().number))) {
            LaunchOutcome.ACCEPTED -> ExecutionResult.Success(ActionMessages.callingContact(name))
            LaunchOutcome.DENIED -> requiresPermission(ActionMessages.CALL_PHONE_REQUIRED)
            LaunchOutcome.ACTIVITY_NOT_FOUND -> ExecutionResult.Failure(
                ActionMessages.callFailed(name),
                FailureReason.LAUNCH_FAILED
            )
        }
    }

    private fun permissionGranted(check: () -> Boolean): Boolean = try {
        check()
    } catch (error: RuntimeException) {
        false
    }

    private fun requiresPermission(message: String): ExecutionResult.RequiresPermission =
        ExecutionResult.RequiresPermission(
            message = message,
            settingsIntentAction = SettingsActions.APPLICATION_DETAILS_SETTINGS
        )
}
