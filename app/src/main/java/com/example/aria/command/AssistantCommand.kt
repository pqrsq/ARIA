package com.example.aria.command

/**
 * PHASE 4 — the strongly-typed vocabulary of everything ARIA will ever do.
 *
 * ── WHY THIS MODEL EXISTS ────────────────────────────────────────────────────
 * The parser (Phase 5) turns a recognised `String` into one of these values; the
 * `ActionExecutor` (Phase 6) turns one of these values into an Android call. The
 * middle of the pipeline is therefore *typed*, which buys three things:
 *
 *  1. **Impossible states are unrepresentable.** `SetVolume` always carries a
 *     percentage; `Unknown` always carries the text that failed. There is no
 *     "volume command with no amount" bug to write.
 *  2. **The compiler enforces completeness.** Every `when` over this type must
 *     handle every category — adding `BluetoothOff` later breaks the build until
 *     the executor handles it, instead of silently falling through.
 *  3. **Everything is testable without a device.** This file imports no
 *     `android.*` at all, so every command can be constructed and asserted in
 *     plain JUnit.
 *
 * ── WHY A `sealed interface` AND NOT A `sealed class` ────────────────────────
 * The members share no implementation: no state, no behaviour, no constructor
 * chain. A sealed *class* would imply a common base with something in it, and
 * would also invite subclassing games that add nothing. An interface says
 * exactly what is true — "these are the shapes a command can take, and they are
 * all in this file" — and leaves each member free to be a `data class` (with
 * parameters) or a `data object` (without).
 *
 * `displayName` is the only member, because every command must be able to
 * introduce itself to the UI and the debug log.
 *
 * ── WHAT THIS MODEL IS NOT ───────────────────────────────────────────────────
 * It holds no Android types, performs no side effects, and knows nothing about
 * how or when a command is executed. `SetVolume(30)` is a *description* of a
 * wish; Phase 6 is what grants it.
 */
/** Direction for a relative brightness request; contains no platform types. */
enum class BrightnessDirection {
    UP,
    DOWN
}

sealed interface AssistantCommand {

    /**
     * Short, human-readable label for the UI and the debug block.
     *
     * WHY A PROPERTY AND NOT A `when` IN THE UI: the wording then lives next to
     * the data it describes, so a new command cannot ship without one, and the
     * UI stays free of a second exhaustive switch.
     */
    val displayName: String

    // ─────────────────────────────────────────────────────────────────────────
    // MEDIA — playback control. Implemented in Phase 6 (R2 correction: this used
    // to defer it to "Phase 8", a number retired when 7-11 were folded into 6).
    // ─────────────────────────────────────────────────────────────────────────

    /**
     * Start playing something. [query] is whatever the user said, not a resolved
     * track: resolving it (or handing it to a provider) is the executor's job.
     * An empty query means "just play", not "play nothing" — the parser is
     * responsible for deciding that before constructing the command.
     */
    data class PlayMusic(val query: String) : AssistantCommand {
        override val displayName: String
            get() = if (query.isBlank()) "Play Music" else "Play \"$query\""
    }

    /** Stop playback, keeping the queue so [ResumeMusic] can continue it. */
    data object PauseMusic : AssistantCommand {
        override val displayName: String get() = "Pause Music"
    }

    /** Continue a paused queue. */
    data object ResumeMusic : AssistantCommand {
        override val displayName: String get() = "Resume Music"
    }

    /** Skip to the next track. */
    data object NextTrack : AssistantCommand {
        override val displayName: String get() = "Next Track"
    }

    /** Go back to the previous track. */
    data object PreviousTrack : AssistantCommand {
        override val displayName: String get() = "Previous Track"
    }

    // ─────────────────────────────────────────────────────────────────────────
    // VOLUME — level control on a specific stream. Implemented in Phase 6 (R2
    // correction: this used to defer it to "Phase 7", since folded into 6).
    // ─────────────────────────────────────────────────────────────────────────

    /** One step louder on the media stream. */
    data object VolumeUp : AssistantCommand {
        override val displayName: String get() = "Volume Up"
    }

    /** One step quieter on the media stream. */
    data object VolumeDown : AssistantCommand {
        override val displayName: String get() = "Volume Down"
    }

    /**
     * Set an absolute level.
     *
     * [percentage] is restricted to 0..100 by [init]. PHASE 6.5 (D11) changed the
     * policy *before* this point: the parser no longer clamps an out-of-range
     * number, it returns [Rejected] and tells the user the range — because
     * clamping a misheard "-20" to 0 silently muted the phone, and clamping 150
     * to 100 hid that the request was impossible. The `require` remains as a
     * backstop for a programming slip, which is now the only way to reach it.
     */
    data class SetVolume(
        val percentage: Int,
        val stream: AudioStream = AudioStream.MEDIA
    ) : AssistantCommand {

        init {
            require(percentage in 0..100) {
                "Volume must be 0..100, was $percentage"
            }
        }

        override val displayName: String
            get() = if (stream == AudioStream.MEDIA) {
                // The common case deserves the short wording.
                "Set Volume to $percentage%"
            } else {
                "Set ${stream.label} Volume to $percentage%"
            }
    }

    /**
     * Silence the media stream (volume to zero) without touching the ringer.
     *
     * WHY NOT `SetVolume(0)`: they will map to the same Android call in Phase 6,
     * but "mute the music" and "set volume to zero" are different *intents*, and
     * the history should show what the user meant. Explicit beats inferred.
     */
    data object MuteMedia : AssistantCommand {
        override val displayName: String get() = "Mute Media"
    }

    /**
     * PHASE 6.5 — undo [MuteMedia].
     *
     * WHY IT IS ITS OWN COMMAND AND NOT `SetVolume(previousLevel)`: ARIA does not
     * remember what the level was before the mute (that would be state the
     * command model refuses to hold), and `ADJUST_UNMUTE` is the platform's own
     * "restore the level you were muted from". It is also the only way to be
     * honest: the handler reads the level back and reports what actually
     * happened (see `VolumeActionHandler`).
     */
    data object UnmuteMedia : AssistantCommand {
        override val displayName: String get() = "Unmute Media"
    }

    // ─────────────────────────────────────────────────────────────────────────
    // SOUND MODES — the ringer profile. Implemented in Phase 6 (R2 correction:
    // this comment used to say "Phase 11 will implement it" — that phase number
    // was retired when 7-11 were folded into 6). Needs Do Not Disturb access on
    // Samsung devices, which ARIA can only REPORT as missing, never request.
    // ─────────────────────────────────────────────────────────────────────────

    /** Silent: no ringtone, no vibration. */
    data object SilentMode : AssistantCommand {
        override val displayName: String get() = "Silent Mode"
    }

    /** Vibrate only: no ringtone, haptics on. */
    data object VibrateMode : AssistantCommand {
        override val displayName: String get() = "Vibrate Mode"
    }

    /** Back to ringing out loud with vibration allowed. */
    data object NormalRingMode : AssistantCommand {
        override val displayName: String get() = "Normal Ring Mode"
    }

    // ─────────────────────────────────────────────────────────────────────────
    // MAPS — navigation intents. Implemented in Phase 6 (R2 correction: this used
    // to defer it to "Phase 9", since folded into 6).
    // ─────────────────────────────────────────────────────────────────────────

    /** Open the maps app with no particular destination. */
    data object OpenMaps : AssistantCommand {
        override val displayName: String get() = "Open Maps"
    }

    /** Search maps for a place without starting turn-by-turn navigation. */
    data class SearchLocation(val query: String) : AssistantCommand {
        override val displayName: String get() = "Search Location \"$query\""
    }

    /** Start navigation to [destination]. */
    data class NavigateTo(val destination: String) : AssistantCommand {
        override val displayName: String get() = "Navigate to \"$destination\""
    }

    // ─────────────────────────────────────────────────────────────────────────
    // APPS — launching. Implemented in Phase 6, including the "app not
    // installed" case (reported as ExecutionResult.NotSupported). R2 correction:
    // this comment used to defer the work to "Phase 10", a number retired when
    // 7-11 were folded into 6.
    // ─────────────────────────────────────────────────────────────────────────

    /**
     * Launch an installed app by the name the user said.
     *
     * [appName] is raw speech, not a package id: the executor resolves it
     * against the installed-app list and reports back if nothing matches.
     */
    data class OpenApp(val appName: String) : AssistantCommand {
        override val displayName: String get() = "Open \"$appName\""
    }

    // ─────────────────────────────────────────────────────────────────────────
    // SETTINGS — system screens. Cheap to implement, so these land early.
    // ─────────────────────────────────────────────────────────────────────────

    /** The top-level system settings screen. */
    data object OpenSettings : AssistantCommand {
        override val displayName: String get() = "Open Settings"
    }

    data object OpenWifiSettings : AssistantCommand {
        override val displayName: String get() = "Open Wi-Fi Settings"
    }

    data object OpenBluetoothSettings : AssistantCommand {
        override val displayName: String get() = "Open Bluetooth Settings"
    }

    data object OpenBatterySettings : AssistantCommand {
        override val displayName: String get() = "Open Battery Settings"
    }

    // ─────────────────────────────────────────────────────────────────────────
    // V1.3 PACKAGE 1 — read-only device status queries
    // ─────────────────────────────────────────────────────────────────────────

    /** Read the current battery percentage and charging state. */
    data object BatteryLevel : AssistantCommand {
        override val displayName: String get() = "Battery Level"
    }

    /** Read whether the default network has validated internet connectivity. */
    data object NetworkStatus : AssistantCommand {
        override val displayName: String get() = "Network Status"
    }

    /** Read the current local time. */
    data object CurrentTime : AssistantCommand {
        override val displayName: String get() = "Current Time"
    }

    /** Read the current local date. */
    data object CurrentDate : AssistantCommand {
        override val displayName: String get() = "Current Date"
    }

    // V1.2 PACKAGE 2 — flashlight, alarm/timer, connectivity and device settings
    // ─────────────────────────────────────────────────────────────────────────

    /** Request the public torch API to switch the flashlight on or off. */
    data class SetTorch(val enabled: Boolean) : AssistantCommand {
        override val displayName: String
            get() = "Turn Flashlight ${if (enabled) "On" else "Off"}"
    }

    /** Hand an alarm time to the installed clock app, using a 24-hour hour value. */
    data class SetAlarm(val hour: Int, val minute: Int) : AssistantCommand {
        init {
            require(hour in 0..23) { "Alarm hour must be 0..23, was $hour" }
            require(minute in 0..59) { "Alarm minute must be 0..59, was $minute" }
        }

        override val displayName: String
            get() = "Set Alarm for $hour:${minute.toString().padStart(2, '0')}"
    }

    /** Hand a bounded duration (in seconds) to the installed clock app. */
    data class SetTimer(val durationSeconds: Int) : AssistantCommand {
        init {
            require(durationSeconds in 1..86_400) {
                "Timer duration must be 1..86400 seconds, was $durationSeconds"
            }
        }

        override val displayName: String get() = "Set Timer for $durationSeconds seconds"
    }

    /** Request a Wi-Fi state change via Android's connectivity settings UI. */
    data class SetWifiEnabled(val enabled: Boolean) : AssistantCommand {
        override val displayName: String
            get() = "Turn Wi-Fi ${if (enabled) "On" else "Off"}"
    }

    /** Request a Bluetooth state change via Bluetooth settings UI. */
    data class SetBluetoothEnabled(val enabled: Boolean) : AssistantCommand {
        override val displayName: String
            get() = "Turn Bluetooth ${if (enabled) "On" else "Off"}"
    }

    /** Request a location state change via location settings UI. */
    data class SetLocationEnabled(val enabled: Boolean) : AssistantCommand {
        override val displayName: String
            get() = "Turn Location ${if (enabled) "On" else "Off"}"
    }

    /** Set absolute screen brightness as a user-facing percentage (0..100). */
    data class SetBrightness(val percentage: Int) : AssistantCommand {
        init {
            require(percentage in 0..100) {
                "Brightness percentage must be 0..100, was $percentage"
            }
        }

        override val displayName: String get() = "Set Screen Brightness to $percentage%"
    }

    /** Move brightness one bounded step, then report the setting read back. */
    data class AdjustBrightness(val direction: BrightnessDirection) : AssistantCommand {
        override val displayName: String get() = "Brightness ${direction.name.lowercase().replaceFirstChar { it.uppercase() }}"
    }

    /** Set the system's auto-rotate preference. */
    data class SetAutoRotateEnabled(val enabled: Boolean) : AssistantCommand {
        override val displayName: String
            get() = "Turn Auto-Rotate ${if (enabled) "On" else "Off"}"
    }

    /** Set screen-off timeout in milliseconds, bounded to one day. */
    data class SetScreenTimeout(val timeoutMillis: Int) : AssistantCommand {
        init {
            require(timeoutMillis in 1..86_400_000) {
                "Screen timeout must be 1..86400000 ms, was $timeoutMillis"
            }
        }

        override val displayName: String get() = "Set Screen Timeout to $timeoutMillis ms"
    }

    // ─────────────────────────────────────────────────────────────────────────
    // V1.3 PACKAGE 2 — pure unit conversion
    // ─────────────────────────────────────────────────────────────────────────

    /** Describe a conversion request; calculation belongs to the action handler. */
    data class ConvertUnit(
        val value: Double,
        val from: UnitType,
        val to: UnitType
    ) : AssistantCommand {
        init {
            require(value.isFinite()) { "Conversion value must be finite, was $value" }
        }

        override val displayName: String
            get() = "Convert ${value.toString().removeSuffix(".0")} " +
                "${from.labelFor(value)} to ${to.pluralLabel}"
    }

    // ─────────────────────────────────────────────────────────────────────────
    // V1.3 PACKAGE 3 — quick notes
    // ─────────────────────────────────────────────────────────────────────────

    /** Store one user-authored note without interpreting its contents. */
    data class SaveNote(val text: String) : AssistantCommand {
        override val displayName: String get() = "Save Note"
    }

    /** Ask the local notes handler to read the latest saved entries. */
    data object ReadNotes : AssistantCommand {
        override val displayName: String get() = "Read Notes"
    }

    // ─────────────────────────────────────────────────────────────────────────
    // V1.3 PACKAGE 4 — calls and SMS
    // ─────────────────────────────────────────────────────────────────────────

    /** Request a direct call to one uniquely resolved contact. */
    data class CallContact(val name: String) : AssistantCommand {
        override val displayName: String get() = "Call $name"
    }

    /** Dispatch a plain-text SMS to one uniquely resolved contact. */
    data class SendMessage(val name: String, val text: String) : AssistantCommand {
        override val displayName: String get() = "Text $name"
    }

    // ─────────────────────────────────────────────────────────────────────────
    // FALLBACK
    // ─────────────────────────────────────────────────────────────────────────

    /**
     * The parser recognised speech but no command it trusts.
     *
     * WHY THIS IS A COMMAND AND NOT AN EXCEPTION: "I did not understand that" is
     * a normal, expected outcome of talking to a machine — not an error state.
     * Keeping it in the model means the executor and the history have exactly one
     * path to handle it, and [rawText] preserves what was actually said so the
     * debug view can explain the miss.
     */
    data class Unknown(val rawText: String) : AssistantCommand {
        override val displayName: String get() = "Unknown Command"
    }

    /**
     * PHASE 6.5 — speech that *was* understood as a command, but cannot be
     * carried out as asked, where saying "I didn't understand" would be a lie.
     *
     * ── WHY A COMMAND AND NOT AN EXCEPTION OR A PARSER FAILURE ───────────────
     * Both cases carry information the user needs: *which* rule was violated and
     * *why* the utterance was refused. Returning [Unknown] would throw that away
     * and conflate a deliberate refusal with a command that was not recognised.
     *
     * A rejection is deliberately **not** an error: nothing went wrong with the
     * device, the user simply asked for something out of scope. The executor maps
     * it to its own neutral card status and label, distinct from both success and
     * failure.
     */
    data class Rejected(val reason: RejectionReason) : AssistantCommand {
        override val displayName: String get() = when (reason) {
            RejectionReason.COMPOUND_SENTENCE -> "Rejected: two commands"
            RejectionReason.VOLUME_OUT_OF_RANGE -> "Rejected: volume out of range"
        }
    }
}

/**
 * PHASE 6.5 — why a recognised utterance was refused.
 *
 * WHY AN ENUM AND NOT A STRING: the executor turns the reason into the sentence
 * the user hears, and the tests assert both the reason *and* the sentence. A
 * string in the model would let the wording drift between parser and executor.
 */
enum class RejectionReason {
    /** "set volume to 30 and turn off wifi" — two commands in one breath. */
    COMPOUND_SENTENCE,

    /**
     * "volume 120", "volume -20".
     *
     * NOT clamped: clamping a typo like `-20` to 0 would silently mute the phone,
     * and clamping 120 to 100 hides that the user asked for something impossible.
     * Refusing and explaining is the honest response.
     */
    VOLUME_OUT_OF_RANGE
}
