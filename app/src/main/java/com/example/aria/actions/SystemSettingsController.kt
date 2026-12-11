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
     * [ENSURE_MODE] is a deliberate NON-value: it exists so the `when` in the handler
     * is exhaustive over the three states a real read can produce, without any
     * implementation ever being able to return it. It is what makes a future edit
     * that adds a fourth state fail to compile instead of silently falling into an
     * `else` branch that appends nothing.
     */
    enum class BrightnessMode { AUTOMATIC, MANUAL, UNKNOWN, ENSURE_MODE }

    fun readAutoRotateEnabled(): Boolean
    fun writeAutoRotateEnabled(enabled: Boolean): Boolean

    fun readScreenTimeoutMillis(): Int
    fun writeScreenTimeoutMillis(timeoutMillis: Int): Boolean
}
