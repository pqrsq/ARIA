package com.example.aria.actions

import com.example.aria.command.AssistantCommand
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

/** Read-only battery values, exposed without Android types. */
interface BatteryProvider {
    /** Battery percentage in the inclusive range 0..100. */
    fun level(): Int

    /** Whether the device is currently charging. */
    fun isCharging(): Boolean
}

/** Read-only active-network values, exposed without Android types. */
interface NetworkProvider {
    /** True only when the active default network has validated internet access. */
    fun isConnected(): Boolean

    /** A concise user-facing transport name such as "Wi-Fi" or "mobile data". */
    fun networkType(): String?
}

/** Local wall-clock values, exposed without Android types. */
interface ClockProvider {
    fun currentTime(): LocalTime
    fun currentDate(): LocalDate
}

/**
 * Answers read-only device status commands through pure Kotlin ports.
 *
 * This class has no Android dependency and does not request or change device
 * state. System-service access belongs in the production provider adapters.
 *
 * PHASE A-05 — WHY THESE STAY [Assurance.VERIFIED]: each answer is built from the
 * value the provider returned on this call (battery level/charging, validated
 * network state, the device clock). There is no request to confirm and nothing
 * to read back afterwards: the reading IS the claim. Labelling a query
 * "REQUESTED" would be a different lie — nothing was requested of the device.
 */
class DeviceStatusActionHandler(
    private val batteryProvider: BatteryProvider,
    private val networkProvider: NetworkProvider,
    private val clockProvider: ClockProvider
) {

    fun handle(command: AssistantCommand): ExecutionResult = when (command) {
        AssistantCommand.BatteryLevel -> batteryStatus()
        AssistantCommand.NetworkStatus -> networkStatus()
        AssistantCommand.CurrentTime -> currentTime()
        AssistantCommand.CurrentDate -> currentDate()
        else -> ExecutionResult.NotSupported(ActionMessages.UNEXPECTED)
    }

    private fun batteryStatus(): ExecutionResult.Success {
        val level = batteryProvider.level()
        require(level in 0..100) { "BatteryProvider.level() must return 0..100, was $level" }
        val charging = if (batteryProvider.isCharging()) "charging" else "not charging"
        return ExecutionResult.Success("Battery is at $level percent and $charging.")
    }

    private fun networkStatus(): ExecutionResult.Success {
        if (!networkProvider.isConnected()) {
            return ExecutionResult.Success("You are not connected to the internet.")
        }

        val type = networkProvider.networkType()?.trim()?.takeIf { it.isNotEmpty() }
        val message = when {
            type == null -> "You are connected to the internet."
            type.equals("Wi-Fi", ignoreCase = true) || type.equals("wifi", ignoreCase = true) ->
                "You are connected to Wi-Fi."
            else -> "You are connected via $type."
        }
        return ExecutionResult.Success(message)
    }

    private fun currentTime(): ExecutionResult.Success = ExecutionResult.Success(
        "It is ${clockProvider.currentTime().format(TIME_FORMATTER)}."
    )

    private fun currentDate(): ExecutionResult.Success {
        val date = clockProvider.currentDate()
        val weekday = date.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.US)
        val month = date.month.getDisplayName(TextStyle.FULL, Locale.US)
        val day = date.dayOfMonth
        return ExecutionResult.Success("Today is $weekday, $month $day${ordinalSuffix(day)}.")
    }

    private fun ordinalSuffix(day: Int): String = when {
        day % 100 in 11..13 -> "th"
        day % 10 == 1 -> "st"
        day % 10 == 2 -> "nd"
        day % 10 == 3 -> "rd"
        else -> "th"
    }

    private companion object {
        val TIME_FORMATTER: DateTimeFormatter = DateTimeFormatter.ofPattern("h:mm a", Locale.US)
    }
}
