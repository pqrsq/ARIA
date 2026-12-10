package com.example.aria.voice

import android.media.AudioRecordingConfiguration
import android.os.Build

/**
 * ONE place that reads [AudioRecordingConfiguration.isClientSilenced], guarded for
 * `minSdk 26`.
 *
 * ── WHY THIS FILE EXISTS ────────────────────────────────────────────────────
 * `isClientSilenced()` is `@RequiresApi(29)`. Four diagnostics read it — the
 * ARIA_STT input-route trace in [SpeechRecognizerManager] and three debug probes —
 * and on API 26–28 calling it would crash with `NoSuchMethodError` if it were ever
 * reached. Lint's `[NewApi]` check flagged all four, which is how the bug was found
 * before a user found it.
 *
 * ── WHY IT IS NOT JUST "false" ON OLDER APIS ────────────────────────────────
 * Writing `silenced=false` on an API 26–28 device would be a FABRICATED
 * observation: it reads as "the system is not muting this client", a measurement
 * the platform cannot make there. This project's honesty contract is that an
 * unavailable measurement is reported as unavailable, never as a neutral default —
 * the same reason a missing capability returns `NotSupported` rather than `false`.
 * So the value is the literal [UNKNOWN] on API < 29, and it travels next to `dev=`
 * exactly as the boolean did, so the surrounding line keeps its shape.
 *
 * ── WHY `internal` ─────────────────────────────────────────────────────────
 * `app/src/debug` is the same Gradle module (`:app`), so the debug probes can reach
 * an `internal` declaration. Making it internal keeps the value out of any *public*
 * surface: this is a diagnostic string, and nothing should be able to branch on it
 * as though it were part of the app's contract.
 */
internal object RecordingDiagnostics {

    /**
     * The value printed when the platform cannot answer.
     *
     * A word, not `null` or `false`: it appears verbatim in Logcat traces and in the
     * probe reports the owner pastes into issue threads, and "unknown" is
     * unambiguous where an empty field could be mistaken for a formatting bug.
     */
    internal const val UNKNOWN: String = "unknown"

    /**
     * `true` / `false` on API 29+, [UNKNOWN] below it.
     *
     * The `SDK_INT` check is INSIDE this function, not at the call sites, so the
     * guard cannot be forgotten at a fifth call site added later.
     */
    internal fun clientSilenced(config: AudioRecordingConfiguration): String =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            config.isClientSilenced.toString()
        } else {
            UNKNOWN
        }
}
