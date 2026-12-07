package com.example.aria.actions

/**
 * PHASE 6 — what ARIA is about to hand to another app, described without any
 * Android type.
 *
 * ── WHY NOT BUILD `Intent`S IN THE HANDLERS ──────────────────────────────────
 * The interesting part of "navigate to X" is the *URI* — `google.navigation:q=…`
 * versus `geo:0,0?q=…` — and getting it wrong is a silent bug: the map app opens
 * at the wrong screen and nothing throws. Constructing a real `Intent` in a unit
 * test is not possible on a plain JVM (the framework classes are stubs), so the
 * URI would go untested. Handlers therefore emit a [LaunchSpec] — plain data —
 * and tests assert the exact URI string. The single translation to `Intent`
 * lives in [AndroidLauncher], where it can be read in one screenful.
 *
 * ── HONESTY ─────────────────────────────────────────────────────────────────
 * A spec is a *request to open something*. [Launcher.launch] returning
 * [LaunchOutcome.ACCEPTED] means "an activity accepted this", never "the action
 * happened": ARIA cannot see whether the map app actually started navigating.
 * Handler messages are worded accordingly ("Opening …", never "Navigated").
 */
sealed interface LaunchSpec {

    /** `ACTION_VIEW` on an explicit URI. The workhorse. */
    data class ViewUri(val uri: String) : LaunchSpec

    /**
     * Ask a media app to play a search query via
     * `MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH`.
     *
     * This is a hand-off only. ARIA cannot observe whether the receiving app
     * accepted the query or started playback, so success wording stays at
     * "Asked your music app to play …".
     */
    data class MediaPlayFromSearch(val query: String) : LaunchSpec

    /** Open *some* music app via `ACTION_MAIN` + `CATEGORY_APP_MUSIC`. */
    data class MusicApp(val query: String) : LaunchSpec

    /** Place a direct call to the uniquely resolved phone number. */
    data class Call(val number: String) : LaunchSpec

    /**
     * A system settings screen, identified by its exact `Settings.ACTION_*`
     * value. Kept as a `String` so no `android.provider.Settings` import leaks
     * into testable code — the constants are compile-time strings.
     */
    data class SettingsScreen(val action: String) : LaunchSpec

    /** Open Wi-Fi controls via the API-29+ connectivity panel (or Wi-Fi settings below 29). */
    data object InternetConnectivityPanel : LaunchSpec

    /** Ask a clock app to present an alarm with this 24-hour time. */
    data class SetAlarm(val hour: Int, val minute: Int) : LaunchSpec

    /** Ask a clock app to present a timer whose length is seconds. */
    data class SetTimer(val durationSeconds: Int) : LaunchSpec

    /** Launch an installed app by package, resolved through `PackageManager`. */
    data class AppPackage(val packageName: String) : LaunchSpec
}

/** Outcome of attempting to hand a [LaunchSpec] to Android. */
enum class LaunchOutcome {
    /** An activity accepted the `startActivity` request; the requested action is unverified. */
    ACCEPTED,

    /** No activity handled the intent (`ActivityNotFoundException` or no launch intent). */
    ACTIVITY_NOT_FOUND,

    /** Android denied the launch with `SecurityException`. */
    DENIED
}

/**
 * The one Android touchpoint for [LaunchSpec]s.
 *
 * [LaunchOutcome.ACTIVITY_NOT_FOUND] lets a handler try an explicitly-approved
 * fallback without pre-checking `resolveActivity()`. [LaunchOutcome.ACCEPTED]
 * only means an activity accepted the request; it never verifies the action.
 */
fun interface Launcher {
    suspend fun launch(spec: LaunchSpec): LaunchOutcome
}
