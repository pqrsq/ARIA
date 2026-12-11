package com.example.aria.actions

/** Android-free read/write seam for the three Settings.System values in Package 2. */
interface SystemSettingsController {
    fun readBrightnessLevel(): Int
    fun writeBrightnessLevel(level: Int): Boolean

    /**
     * PHASE A-06 — reads `Settings.System.SCREEN_BRIGHTNESS_MODE`.
     *
     * WHY THIS RETURNS A TRI-STATE INSTEAD OF A `Boolean`: there are three
     * genuinely different facts here, and collapsing them to two would rebuild the
     * exact defect this phase fixes. `true` = automatic, `false` = manual, and
     * **`null` = could not read** (the setting is absent on some ROMs, or the
     * platform threw). A `Boolean?` would put `null` and `false` one autobox away
     * from each other at every call site; a named type makes the unknown a thing you
     * have to handle deliberately.
     *
     * This is a narrow READ. Nothing in A-06 writes the mode or changes it.
     */
    fun readBrightnessMode(): BrightnessMode

    /**
     * Unknown is a first-class outcome, never a silent `false`.
     *
     * THREE states, all reachable. An earlier draft of this enum carried a fourth
     * sentinel value, `ENSURE_MODE`, to force exhaustiveness in the handler's `when`.
     * That was wrong and has been removed: a `when` over a three-value enum is
     * already exhaustive in Kotlin, so the sentinel forced nothing, and it introduced
     * a state no implementation could ever return. It is also unrelated to brightness
     * mode — "ensure mode" would be an ACTION type, not a mode a device can report.
     */
    enum class BrightnessMode { AUTOMATIC, MANUAL, UNKNOWN }

    fun readAutoRotateEnabled(): Boolean
    fun writeAutoRotateEnabled(enabled: Boolean): Boolean

    fun readScreenTimeoutMillis(): Int
    fun writeScreenTimeoutMillis(timeoutMillis: Int): Boolean
}
