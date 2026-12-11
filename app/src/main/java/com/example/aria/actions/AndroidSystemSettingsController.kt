package com.example.aria.actions

import android.content.Context
import android.provider.Settings
import com.example.aria.actions.SystemSettingsController.BrightnessMode

/** Thin Settings.System adapter; permission policy and read-back live in the handler. */
class AndroidSystemSettingsController(
    context: Context
) : SystemSettingsController {

    private val applicationContext = context.applicationContext
    private val resolver get() = applicationContext.contentResolver

    override fun readBrightnessLevel(): Int =
        Settings.System.getInt(resolver, Settings.System.SCREEN_BRIGHTNESS)

    override fun writeBrightnessLevel(level: Int): Boolean =
        write(Settings.System.SCREEN_BRIGHTNESS, level)

    /**
     * PHASE A-06 — a READ of the mode, never a write.
     *
     * Every failure mode collapses to [BrightnessMode.UNKNOWN] rather than to
     * `MANUAL`: `getInt` throws `SettingNotFoundException` when the key is absent
     * (some vendor ROMs), and can throw `SecurityException` or another
     * `RuntimeException` depending on the platform. Returning MANUAL in any of those
     * cases would assert "adaptive brightness is off" about a device we could not
     * read — the same class of claim A-06 exists to remove.
     */
    override fun readBrightnessMode(): BrightnessMode = try {
        when (Settings.System.getInt(resolver, Settings.System.SCREEN_BRIGHTNESS_MODE)) {
            Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC -> BrightnessMode.AUTOMATIC
            Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL -> BrightnessMode.MANUAL
            // An out-of-range value is not a mode this build understands.
            else -> BrightnessMode.UNKNOWN
        }
    } catch (unreadable: RuntimeException) {
        BrightnessMode.UNKNOWN
    }

    override fun readAutoRotateEnabled(): Boolean =
        Settings.System.getInt(resolver, Settings.System.ACCELEROMETER_ROTATION) != 0

    override fun writeAutoRotateEnabled(enabled: Boolean): Boolean =
        write(Settings.System.ACCELEROMETER_ROTATION, if (enabled) 1 else 0)

    override fun readScreenTimeoutMillis(): Int =
        Settings.System.getInt(resolver, Settings.System.SCREEN_OFF_TIMEOUT)

    override fun writeScreenTimeoutMillis(timeoutMillis: Int): Boolean =
        write(Settings.System.SCREEN_OFF_TIMEOUT, timeoutMillis)

    private fun write(name: String, value: Int): Boolean = try {
        Settings.System.putInt(resolver, name, value)
    } catch (denied: SecurityException) {
        false
    }
}
