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
    private val writeSettingsChecker: WriteSettingsChecker,
    /**
     * PHASE A-06 — debug-only logging, injected so this class stays testable on the
     * JVM and so a release build can pass `false`. Defaults are the conservative
     * pair: silent, and no logger.
     */
    private val diagnosticsEnabled: Boolean = false,
    private val logger: DiagnosticsLogger? = null
) {
    /** Narrow log seam; `android.util.Log` cannot be asserted on from a JVM test. */
    fun interface DiagnosticsLogger {
        fun d(tag: String, message: String)
    }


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
            return ExecutionResult.Success(brightnessSettingMessage(percentageForLevel(before)))
        }
        return writeBrightness(target)
    }

    private fun writeBrightness(target: Int): ExecutionResult {
        val accepted = settings.writeBrightnessLevel(target)
        val actual = settings.readBrightnessLevel()
        if (actual !in BRIGHTNESS_LEVEL_RANGE) {
            return ExecutionResult.Failure(ActionMessages.SYSTEM_SETTINGS_UNAVAILABLE)
        }
        return verifyBrightnessWrite(accepted, actual == target, percentageForLevel(actual))
    }

    /**
     * PHASE A-06 — brightness has its own write verdict, because it is the only
     * setting with a disclosure to append.
     *
     * WHY THIS IS NOT [verifyWrite] WITH A PRE-BUILT MESSAGE, which is what an earlier
     * revision did: that read the brightness MODE unconditionally, before knowing
     * whether the write had succeeded, and then stripped the disclosure back off the
     * failure text. Two problems with that, and the test suite caught the second:
     *
     *  1. It performed a platform read whose result could not be used — the mode is
     *     irrelevant to a failure message.
     *  2. It changed the observable call sequence. A refused write used to end with a
     *     single `readBrightnessLevel`; it ended with a `readBrightnessMode` that
     *     existed only to be discarded. An existing test pins that sequence, and it
     *     was right to fail.
     *
     * Reading the mode ONLY on the success path fixes both. The disclosure qualifies a
     * successful observation; a failure is not one.
     */
    private fun verifyBrightnessWrite(
        accepted: Boolean,
        matchesRequest: Boolean,
        percentage: Int
    ): ExecutionResult = when {
        // Failure paths: the plain setting sentence, and NO mode read at all.
        !accepted -> ExecutionResult.Failure(
            "${ActionMessages.WRITE_SETTINGS_WRITE_REFUSED} " +
                ActionMessages.brightnessSettingValue(percentage)
        )
        !matchesRequest -> ExecutionResult.Failure(
            "${ActionMessages.WRITE_SETTINGS_NOT_VERIFIED} " +
                ActionMessages.brightnessSettingValue(percentage)
        )
        else -> ExecutionResult.Success(brightnessSettingMessage(percentage))
    }

    /**
     * PHASE A-06 — the success sentence, plus the honest caveat when it applies.
     *
     * The disclosure is appended to the SAME string the card shows and TTS speaks, so
     * both carry it and no second utterance is introduced.
     *
     * `UNKNOWN` appends nothing at all. That is the fail-safe: an unreadable mode must
     * never be rendered as "adaptive is off".
     */
    private fun brightnessSettingMessage(percentage: Int): String {
        val base = ActionMessages.brightnessSettingValue(percentage)
        // Exhaustive over all THREE reachable states. No `else` branch: if a future
        // edit adds a fourth mode, this stops compiling rather than silently treating
        // it as "append nothing".
        return when (readBrightnessModeSafely()) {
            SystemSettingsController.BrightnessMode.AUTOMATIC ->
                base + ActionMessages.BRIGHTNESS_ADAPTIVE_DISCLOSURE
            SystemSettingsController.BrightnessMode.MANUAL,
            SystemSettingsController.BrightnessMode.UNKNOWN -> base
        }
    }

    /**
     * PHASE A-06 — reads the mode, swallowing only what the fail-safe covers.
     *
     * THE CONTRACT ABOVE IS `BrightnessMode`, BUT A THROWING IMPLEMENTATION IS STILL
     * POSSIBLE: the port is an interface with an Android implementation behind it, and
     * a vendor ROM can throw from `Settings.System.getInt`. A throw collapses to
     * UNKNOWN, which appends nothing — the same outcome as an unreadable mode, reached
     * by a different route.
     *
     * `Error` is deliberately not caught — an `OutOfMemoryError` is not a brightness
     * problem. This mirrors the containment rule A-08 established at the recogniser
     * boundary rather than inventing a new one.
     */
    private fun readBrightnessModeSafely(): SystemSettingsController.BrightnessMode =
        try {
            settings.readBrightnessMode()
        } catch (unreadable: RuntimeException) {
            // A throwing port is treated exactly like an UNKNOWN read: the user is
            // told nothing extra, and is never told adaptive is off.
            diagnoseModeFailure()
            SystemSettingsController.BrightnessMode.UNKNOWN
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

    /**
     * PHASE A-06 — the debug gate for this handler's single diagnostic.
     *
     * The project's existing rule (A-11/A-08) is that diagnostics are compiled in but
     * emitted only from a `debuggable` APK, so a release build says nothing. This
     * handler has no `Context` to read `ApplicationInfo.FLAG_DEBUGGABLE` from, so the
     * gate is injected instead, defaulting to [BuildConfig.DEBUG] at the one place a
     * real handler is built. The JVM tests pass `false` (or leave the default) and a
     * `null` logger, so no test depends on Logcat behaviour.
     */
    private fun diagnoseModeFailure() {
        if (!diagnosticsEnabled) return
        logger?.d(A06_LOG_TAG, "MODE_UNREADABLE | brightness mode unavailable; disclosure suppressed")
    }

    private companion object {
        /** PHASE A-06 — logcat tag for the mode-read diagnostic. */
        const val A06_LOG_TAG: String = "ARIA_SETTINGS"

        const val BRIGHTNESS_STEP: Int = 26
        val BRIGHTNESS_LEVEL_RANGE = 0..255

        fun levelForPercentage(percentage: Int): Int =
            (percentage * 255 + 50) / 100

        fun percentageForLevel(level: Int): Int =
            (level * 100 + 127) / 255
    }
}
