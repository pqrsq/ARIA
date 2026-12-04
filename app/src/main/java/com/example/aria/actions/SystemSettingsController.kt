package com.example.aria.actions

/** Android-free read/write seam for the three Settings.System values in Package 2. */
interface SystemSettingsController {
    fun readBrightnessLevel(): Int
    fun writeBrightnessLevel(level: Int): Boolean

    fun readAutoRotateEnabled(): Boolean
    fun writeAutoRotateEnabled(enabled: Boolean): Boolean

    fun readScreenTimeoutMillis(): Int
    fun writeScreenTimeoutMillis(timeoutMillis: Int): Boolean
}
