package com.example.aria.actions

import com.example.aria.command.AssistantCommand
import com.example.aria.command.BrightnessDirection
import com.example.aria.permissions.WriteSettingsChecker

/**
 * Applies brightness, auto-rotate and screen-timeout changes through Settings.System.
 * The user-granted special access is checked before the first settings read or write.
 *
 * PHASE A-05 — every success here is [Assurance.VERIFIED]: each write is followed
 * by a `Settings.System` read and only [verifyWrite]'s agreeing branch returns
 * Success. The one Success that skips the write (already at a brightness bound)
 * reports the value it just READ, so it is a verified observation too.
 */
class DeviceSettingsActionHandler(
    private val settings: SystemSettingsController,
    private val writeSettingsChecker: WriteSettingsChecker
) {

    fun handle(command: AssistantCommand): ExecutionResult {
        if (!command.isDeviceSettingCommand()) {
            return ExecutionResult.NotSupported(ActionMessages.UNEXPECTED)
        }

        val canWrite = try {
            writeSettingsChecker.canWriteSystemSettings()
        } catch (error: Exception) {
            // If Android cannot answer, fail closed: do not inspect or modify a setting.
            false
        }
        if (!canWrite) {
            return ExecutionResult.RequiresPermission(
                message = ActionMessages.WRITE_SETTINGS_REQUIRED,
                settingsIntentAction = SettingsActions.MANAGE_WRITE_SETTINGS
            )
        }

        return try {
            when (command) {
                is AssistantCommand.SetBrightness ->
                    writeBrightness(levelForPercentage(command.percentage))

                is AssistantCommand.AdjustBrightness -> adjustBrightness(command.direction)

                is AssistantCommand.SetAutoRotateEnabled ->
                    writeAutoRotate(command.enabled)

                is AssistantCommand.SetScreenTimeout ->
                    writeScreenTimeout(command.timeoutMillis)

                else -> ExecutionResult.NotSupported(ActionMessages.UNEXPECTED)
            }
        } catch (error: Exception) {
            ExecutionResult.Failure(ActionMessages.SYSTEM_SETTINGS_UNAVAILABLE)
        }
    }

    private fun adjustBrightness(direction: BrightnessDirection): ExecutionResult {
        val before = settings.readBrightnessLevel()
        if (before !in BRIGHTNESS_LEVEL_RANGE) {
            return ExecutionResult.Failure(ActionMessages.SYSTEM_SETTINGS_UNAVAILABLE)
        }
        val offset = if (direction == BrightnessDirection.UP) BRIGHTNESS_STEP else -BRIGHTNESS_STEP
        val target = (before + offset).coerceIn(BRIGHTNESS_LEVEL_RANGE)
        if (target == before) {
            // At a bound, describe the actual value instead of pretending a step occurred.
            return ExecutionResult.Success(ActionMessages.brightnessValue(percentageForLevel(before)))
        }
        return writeBrightness(target)
    }

    private fun writeBrightness(target: Int): ExecutionResult {
        val accepted = settings.writeBrightnessLevel(target)
        val actual = settings.readBrightnessLevel()
        if (actual !in BRIGHTNESS_LEVEL_RANGE) {
            return ExecutionResult.Failure(ActionMessages.SYSTEM_SETTINGS_UNAVAILABLE)
        }
        val actualMessage = ActionMessages.brightnessValue(percentageForLevel(actual))
        return verifyWrite(accepted, actual == target, actualMessage)
    }

    private fun writeAutoRotate(target: Boolean): ExecutionResult {
        val accepted = settings.writeAutoRotateEnabled(target)
        val actual = settings.readAutoRotateEnabled()
        return verifyWrite(accepted, actual == target, ActionMessages.autoRotateValue(actual))
    }

    private fun writeScreenTimeout(targetMillis: Int): ExecutionResult {
        val accepted = settings.writeScreenTimeoutMillis(targetMillis)
        val actual = settings.readScreenTimeoutMillis()
        return verifyWrite(accepted, actual == targetMillis, ActionMessages.screenTimeoutValue(actual))
    }

    private fun verifyWrite(
        accepted: Boolean,
        matchesRequest: Boolean,
        readBackMessage: String
    ): ExecutionResult = when {
        !accepted -> ExecutionResult.Failure(
            "${ActionMessages.WRITE_SETTINGS_WRITE_REFUSED} $readBackMessage"
        )
        !matchesRequest -> ExecutionResult.Failure(
            "${ActionMessages.WRITE_SETTINGS_NOT_VERIFIED} $readBackMessage"
        )
        else -> ExecutionResult.Success(readBackMessage)
    }

    private fun AssistantCommand.isDeviceSettingCommand(): Boolean = when (this) {
        is AssistantCommand.SetBrightness,
        is AssistantCommand.AdjustBrightness,
        is AssistantCommand.SetAutoRotateEnabled,
        is AssistantCommand.SetScreenTimeout -> true
        else -> false
    }

    private companion object {
        const val BRIGHTNESS_STEP: Int = 26
        val BRIGHTNESS_LEVEL_RANGE = 0..255

        fun levelForPercentage(percentage: Int): Int =
            (percentage * 255 + 50) / 100

        fun percentageForLevel(level: Int): Int =
            (level * 100 + 127) / 255
    }
}
