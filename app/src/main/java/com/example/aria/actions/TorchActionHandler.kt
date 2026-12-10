package com.example.aria.actions

import com.example.aria.command.AssistantCommand
import kotlinx.coroutines.CancellationException

/** Handles flashlight requests without opening the camera or claiming unverified state. */
class TorchActionHandler(
    private val torch: TorchController
) {

    suspend fun handle(command: AssistantCommand): ExecutionResult {
        val requestedState = (command as? AssistantCommand.SetTorch)?.enabled
            ?: return ExecutionResult.NotSupported(ActionMessages.UNEXPECTED)

        val outcome = try {
            torch.setTorchMode(requestedState)
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (error: Exception) {
            return ExecutionResult.Failure(ActionMessages.flashlightFailure(requestedState))
        }

        return when (outcome) {
            is TorchOutcome.Verified -> {
                if (outcome.enabled == requestedState) {
                    ExecutionResult.Success(ActionMessages.flashlightValue(outcome.enabled))
                } else {
                    ExecutionResult.Failure(ActionMessages.flashlightFailure(requestedState))
                }
            }
            TorchOutcome.RequestAcceptedUnverified ->
                // PHASE A-05: the request was accepted but the callback never
                // arrived, so the torch state was NOT observed. The sentence is
                // unchanged ("Requested…"); only the status stops claiming a
                // completed action.
                ExecutionResult.Success(
                    ActionMessages.flashlightRequest(requestedState),
                    Assurance.REQUESTED
                )
            TorchOutcome.NoFlashUnit -> ExecutionResult.NotSupported(ActionMessages.NO_FLASH_UNIT)
            TorchOutcome.Unavailable,
            TorchOutcome.Denied,
            TorchOutcome.Failed -> ExecutionResult.Failure(ActionMessages.flashlightFailure(requestedState))
        }
    }
}
