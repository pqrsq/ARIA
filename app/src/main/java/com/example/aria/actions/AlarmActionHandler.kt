package com.example.aria.actions

import com.example.aria.command.AssistantCommand
import kotlinx.coroutines.CancellationException

/** Hands an alarm or timer request to a clock app; it does not claim the app set it. */
class AlarmActionHandler(
    private val launcher: Launcher
) {

    suspend fun handle(command: AssistantCommand): ExecutionResult {
        val specAndMessage = when (command) {
            is AssistantCommand.SetAlarm ->
                LaunchSpec.SetAlarm(command.hour, command.minute) to
                    ActionMessages.alarmHandoff(command.hour, command.minute)

            is AssistantCommand.SetTimer ->
                LaunchSpec.SetTimer(command.durationSeconds) to
                    ActionMessages.timerHandoff(command.durationSeconds)

            else -> return ExecutionResult.NotSupported(ActionMessages.UNEXPECTED)
        }

        val outcome = try {
            launcher.launch(specAndMessage.first)
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (error: Exception) {
            return ExecutionResult.Failure(ActionMessages.CLOCK_APP_BLOCKED)
        }

        return when (outcome) {
            LaunchOutcome.ACCEPTED -> ExecutionResult.Success(specAndMessage.second)
            LaunchOutcome.ACTIVITY_NOT_FOUND -> ExecutionResult.NotSupported(ActionMessages.NO_CLOCK_APP)
            LaunchOutcome.DENIED -> ExecutionResult.Failure(ActionMessages.CLOCK_APP_BLOCKED)
        }
    }
}
