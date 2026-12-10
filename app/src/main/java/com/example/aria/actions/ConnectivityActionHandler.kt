package com.example.aria.actions

import com.example.aria.command.AssistantCommand
import kotlinx.coroutines.CancellationException

/**
 * Opens the relevant system UI; Android does not permit this app to toggle these radios directly.
 *
 * PHASE A-05: opening the panel is [Assurance.HANDED_OFF]. The radio state is the
 * user's next decision, not something ARIA performed or verified.
 */
class ConnectivityActionHandler(
    private val launcher: Launcher
) {

    suspend fun handle(command: AssistantCommand): ExecutionResult {
        val specAndMessages = when (command) {
            is AssistantCommand.SetWifiEnabled ->
                Triple(
                    LaunchSpec.InternetConnectivityPanel,
                    "internet connectivity settings",
                    ActionMessages.connectivityHandoff("internet connectivity settings", "Wi-Fi")
                )

            is AssistantCommand.SetBluetoothEnabled ->
                Triple(
                    LaunchSpec.SettingsScreen(SettingsActions.BLUETOOTH),
                    "Bluetooth settings",
                    ActionMessages.connectivityHandoff("Bluetooth settings", "it")
                )

            is AssistantCommand.SetLocationEnabled ->
                Triple(
                    LaunchSpec.SettingsScreen(SettingsActions.LOCATION),
                    "location settings",
                    ActionMessages.connectivityHandoff("location settings", "it")
                )

            else -> return ExecutionResult.NotSupported(ActionMessages.UNEXPECTED)
        }

        val outcome = try {
            launcher.launch(specAndMessages.first)
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (error: Exception) {
            return ExecutionResult.Failure(ActionMessages.connectivityBlocked(specAndMessages.second))
        }

        return when (outcome) {
            LaunchOutcome.ACCEPTED -> ExecutionResult.Success(specAndMessages.third, Assurance.HANDED_OFF)
            LaunchOutcome.ACTIVITY_NOT_FOUND ->
                ExecutionResult.NotSupported(ActionMessages.connectivityUnavailable(specAndMessages.second))
            LaunchOutcome.DENIED ->
                ExecutionResult.Failure(ActionMessages.connectivityBlocked(specAndMessages.second))
        }
    }
}
