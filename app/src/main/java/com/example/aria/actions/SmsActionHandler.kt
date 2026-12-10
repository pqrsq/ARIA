package com.example.aria.actions

import com.example.aria.command.AssistantCommand
import com.example.aria.permissions.RuntimePermissionChecker

/**
 * Resolves one plain-text message and, since V1.4, gates it behind explicit
 * consent. It keeps no conversation state and reports dispatch only; Android
 * cannot confirm delivery through this port.
 *
 * ── V1.4 CONFIRMATION GATE ──────────────────────────────────────────────────
 * [handle] runs the permission and ambiguity checks FIRST (unchanged order),
 * then — only for one uniquely resolved contact — returns
 * [ExecutionResult.NeedsConfirmation] carrying the resolved name, number and
 * the EXACT message text. Nothing is sent at that point. [dispatch] is the
 * consented half: it re-runs the exact same checks (fail-closed) and only then
 * hands the verbatim text to [SmsController], exactly once per consent.
 */
class SmsActionHandler(
    private val contacts: ContactsProvider,
    private val sms: SmsController,
    private val permissions: RuntimePermissionChecker
) {

    /** Checks and resolves; a unique match opens the gate instead of sending. */
    fun handle(command: AssistantCommand): ExecutionResult = when (command) {
        is AssistantCommand.SendMessage -> gate(command.name, command.text)
        else -> ExecutionResult.NotSupported(ActionMessages.UNEXPECTED)
    }

    /**
     * V1.4 — sends the message after explicit consent. Re-runs the same
     * permission and ambiguity checks, so the dispatch is as fail-closed as
     * the gate was.
     */
    fun dispatch(command: AssistantCommand): ExecutionResult = when (command) {
        is AssistantCommand.SendMessage -> send(command.name, command.text)
        else -> ExecutionResult.NotSupported(ActionMessages.UNEXPECTED)
    }

    private fun gate(rawName: String, text: String): ExecutionResult =
        when (val resolution = resolve(rawName)) {
            is Resolution.Blocked -> resolution.result
            is Resolution.Ready -> ExecutionResult.NeedsConfirmation(
                message = ActionMessages.smsConfirmationPrompt(
                    resolution.match.name,
                    resolution.match.number,
                    text
                ),
                contactName = resolution.match.name,
                phoneNumber = resolution.match.number,
                smsText = text
            )
        }

    private fun send(rawName: String, text: String): ExecutionResult {
        val name = rawName.trim()
        return when (val resolution = resolve(rawName)) {
            is Resolution.Blocked -> resolution.result
            is Resolution.Ready -> try {
                sms.sendTextMessage(resolution.match.number, text)
                // PHASE A-05: the text was handed to SmsManager and accepted;
                // delivery is not observable through this port.
                ExecutionResult.Success(ActionMessages.messageSent(name), Assurance.HANDED_OFF)
            } catch (error: SecurityException) {
                requiresPermission(ActionMessages.SEND_SMS_REQUIRED)
            } catch (error: RuntimeException) {
                ExecutionResult.Failure(ActionMessages.smsSendFailed(name))
            }
        }
    }

    /**
     * Permission checks first (READ_CONTACTS, then SEND_SMS), then contact
     * resolution. Shared by [gate] and [send] so the two paths can never drift:
     * the gate and the consented dispatch answer to the same rules.
     */
    private fun resolve(rawName: String): Resolution {
        val name = rawName.trim()
        if (!permissionGranted(permissions::canReadContacts)) {
            return Resolution.Blocked(requiresPermission(ActionMessages.READ_CONTACTS_REQUIRED))
        }
        if (!permissionGranted(permissions::canSendSms)) {
            return Resolution.Blocked(requiresPermission(ActionMessages.SEND_SMS_REQUIRED))
        }

        val matches = try {
            ContactNameMatcher.findMatches(name, contacts.findMatches(name))
        } catch (error: SecurityException) {
            return Resolution.Blocked(requiresPermission(ActionMessages.READ_CONTACTS_REQUIRED))
        }

        return when {
            matches.isEmpty() -> Resolution.Blocked(
                ExecutionResult.Failure(ActionMessages.contactNotFound(name))
            )
            matches.size > 1 -> Resolution.Blocked(
                ExecutionResult.Failure(ActionMessages.ambiguousContact(name))
            )
            else -> Resolution.Ready(matches.single())
        }
    }

    /** One outcome of the shared check/resolve pass. */
    private sealed interface Resolution {
        /** A check failed; the caller returns [result] and does nothing else. */
        data class Blocked(val result: ExecutionResult) : Resolution

        /** One uniquely resolved destination. */
        data class Ready(val match: ContactMatch) : Resolution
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
