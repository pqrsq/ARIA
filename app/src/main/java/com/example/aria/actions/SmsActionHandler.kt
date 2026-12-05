package com.example.aria.actions

import com.example.aria.command.AssistantCommand
import com.example.aria.permissions.RuntimePermissionChecker

/**
 * Resolves and dispatches one plain-text message. It keeps no conversation state
 * and reports dispatch only; Android cannot confirm delivery through this port.
 */
class SmsActionHandler(
    private val contacts: ContactsProvider,
    private val sms: SmsController,
    private val permissions: RuntimePermissionChecker
) {

    fun handle(command: AssistantCommand): ExecutionResult = when (command) {
        is AssistantCommand.SendMessage -> send(command.name, command.text)
        else -> ExecutionResult.NotSupported(ActionMessages.UNEXPECTED)
    }

    private fun send(rawName: String, text: String): ExecutionResult {
        val name = rawName.trim()
        if (!permissionGranted(permissions::canReadContacts)) {
            return requiresPermission(ActionMessages.READ_CONTACTS_REQUIRED)
        }
        if (!permissionGranted(permissions::canSendSms)) {
            return requiresPermission(ActionMessages.SEND_SMS_REQUIRED)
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

        return try {
            sms.sendTextMessage(matches.single().number, text)
            ExecutionResult.Success(ActionMessages.messageSent(name))
        } catch (error: SecurityException) {
            requiresPermission(ActionMessages.SEND_SMS_REQUIRED)
        } catch (error: RuntimeException) {
            ExecutionResult.Failure(ActionMessages.smsSendFailed(name))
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
