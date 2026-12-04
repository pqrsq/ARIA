package com.example.aria.actions

import android.content.Context
import android.provider.Settings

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
