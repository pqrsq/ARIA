package com.example.aria.actions

import com.example.aria.command.AssistantCommand
import com.example.aria.permissions.RuntimePermissionChecker

/**
 * Resolves one explicit call and, since V1.4, gates it behind explicit consent.
 * There is no remembered or pending name: every invocation checks current
 * permissions and resolves the requested name again. Ambiguous results always
 * fail rather than choosing a number.
 *
 * ── V1.4 CONFIRMATION GATE ──────────────────────────────────────────────────
 * [handle] runs the permission and ambiguity checks FIRST (unchanged order),
 * then — only for one uniquely resolved contact — returns
 * [ExecutionResult.NeedsConfirmation] carrying the resolved name and number.
 * Nothing is dialed at that point. [dispatch] is the consented half: it re-runs
 * the exact same checks (fail-closed: a permission revoked between the gate and
 * the yes must block the dial) and only then places the call, exactly once per
 * consent.
 */
class CallActionHandler(
    private val contacts: ContactsProvider,
    private val launcher: Launcher,
    private val permissions: RuntimePermissionChecker
) {

    /** Checks and resolves; a unique match opens the gate instead of dialing. */
    suspend fun handle(command: AssistantCommand): ExecutionResult = when (command) {
        is AssistantCommand.CallContact -> gate(command.name)
        else -> ExecutionResult.NotSupported(ActionMessages.UNEXPECTED)
    }

    /**
     * V1.4 — places the call after explicit consent. Re-runs the same
     * permission and ambiguity checks, so the dispatch is as fail-closed as
     * the gate was.
     */
    suspend fun dispatch(command: AssistantCommand): ExecutionResult = when (command) {
        is AssistantCommand.CallContact -> call(command.name)
        else -> ExecutionResult.NotSupported(ActionMessages.UNEXPECTED)
    }

    private fun gate(rawName: String): ExecutionResult =
        when (val resolution = resolve(rawName)) {
            is Resolution.Blocked -> resolution.result
            is Resolution.Ready -> ExecutionResult.NeedsConfirmation(
                message = ActionMessages.callConfirmationPrompt(
                    resolution.match.name,
                    resolution.match.number
                ),
                contactName = resolution.match.name,
                phoneNumber = resolution.match.number,
                smsText = null
            )
        }

    private suspend fun call(rawName: String): ExecutionResult {
        val name = rawName.trim()
        return when (val resolution = resolve(rawName)) {
            is Resolution.Blocked -> resolution.result
            is Resolution.Ready -> when (launcher.launch(LaunchSpec.Call(resolution.match.number))) {
                // PHASE A-05: the dial intent was accepted by the system, which
                // is not the same as a connection. Nothing about the call itself
                // is observable from here.
                LaunchOutcome.ACCEPTED ->
                    ExecutionResult.Success(ActionMessages.callingContact(name), Assurance.HANDED_OFF)
                LaunchOutcome.DENIED -> requiresPermission(ActionMessages.CALL_PHONE_REQUIRED)
                LaunchOutcome.ACTIVITY_NOT_FOUND -> ExecutionResult.Failure(
                    ActionMessages.callFailed(name),
                    FailureReason.LAUNCH_FAILED
                )
            }
        }
    }

    /**
     * Permission checks first (READ_CONTACTS, then CALL_PHONE), then contact
     * resolution. Shared by [gate] and [call] so the two paths can never drift:
     * the gate and the consented dispatch answer to the same rules.
     */
    private fun resolve(rawName: String): Resolution {
        val name = rawName.trim()
        if (!permissionGranted(permissions::canReadContacts)) {
            return Resolution.Blocked(requiresPermission(ActionMessages.READ_CONTACTS_REQUIRED))
        }
        if (!permissionGranted(permissions::canCall)) {
            return Resolution.Blocked(requiresPermission(ActionMessages.CALL_PHONE_REQUIRED))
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

        /** One uniquely resolved dial target. */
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
