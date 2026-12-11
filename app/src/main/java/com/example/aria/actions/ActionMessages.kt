package com.example.aria.actions

/**
 * PHASE 6 — the sentences ARIA says about actions, in one place.
 *
 * WHY NOT `res/values/strings.xml` (the project's normal rule): these strings are
 * produced by classes that must stay unit-testable on the plain JVM, with no
 * `Context` and therefore no `stringResource`. The same exception is already made
 * for [com.example.aria.voice.SpeechMessages] and
 * [com.example.aria.voice.TtsMessages]; Phase 15 moves every user-facing string
 * into resources in one pass, when the ViewModel gains a `Context`-free
 * indirection.
 *
 * WHY CONSTANTS AND NOT LITERALS INSIDE HANDLERS: several of these sentences are
 * asserted verbatim by tests and quoted by the documentation. One definition
 * means the wording can never drift between the code, the tests and the docs.
 */
object ActionMessages {

    /** Shown when a sound-mode change needs Do Not Disturb access. */
    const val DO_NOT_DISTURB_REQUIRED =
        "ARIA needs Do Not Disturb access to change sound modes."

    /** This device does not let apps change volume at all. */
    const val VOLUME_FIXED =
        "This device keeps its volume fixed, so ARIA cannot change it."

    /** No app on the device can open a map. */
    const val NO_MAP_APP = "No map app is installed"

    /** Hand-off to the map app with no query. Says "opening", never "opened". */
    const val OPENING_MAPS = "Opening your map app."

    /** No app on the device can open a music request. */
    const val NO_MUSIC_APP = "No music app could be opened on this device."

    /** A music-search activity was found but Android denied the hand-off. */
    const val MUSIC_SEARCH_BLOCKED = "ARIA could not send the music search request."

    /** Android denied opening the fallback music app. */
    const val MUSIC_APP_BLOCKED = "Android blocked opening your music app."

    /** Fallback hand-off to the user's music app. */
    const val OPENING_MUSIC_APP = "Opening your music app."

    /** A media search was requested; actual playback is not observable. */
    fun musicSearchRequest(query: String): String = "Asked your music app to play $query."

    /** The parser found nothing it trusted. */
    const val NOT_UNDERSTOOD = "I didn't understand that command."

    /** No app matched the spoken name. */
    fun appNotFound(appName: String): String = "Could not find an app named \"$appName\"."

    // ── PHASE A-09 — ambiguous installed-app names ───────────────────────────

    /**
     * A-09 — how many candidates a choice card shows at once.
     *
     * Three, because a card that lists every app whose label contains "y" is not a
     * question, it is a wall. The remainder is counted, never hidden: the prompt
     * says how many more there are.
     */
    const val APP_CHOICE_LIMIT = 3

    /**
     * A-09 — the prompt when several apps match.
     *
     * Names the *spoken* words back ("Several apps match \"chrome\"") rather than
     * claiming to know what the user meant, and says what to do next. It never
     * picks one, and it never says "found it".
     */
    fun appChoicePrompt(spokenName: String, shown: Int, remaining: Int): String {
        val more = when {
            remaining <= 0 -> ""
            remaining == 1 -> " and 1 more"
            else -> " and $remaining more"
        }
        val answers = if (shown == 1) "Say 1 or the app's name." else "Say 1 to $shown, or the app's name."
        return "Several apps match \"${spokenName.trim()}\"$more. $answers"
    }

    /** A-09 — the 20-second window closed with nothing chosen. Nothing was opened. */
    fun appChoiceTimedOut(spokenName: String): String =
        "Timed out waiting to choose an app for \"${spokenName.trim()}\". Nothing was opened."

    /** A-09 — the user cancelled the choice. Nothing was opened. */
    fun appChoiceCancelled(spokenName: String): String =
        "Cancelled choosing an app for \"${spokenName.trim()}\". Nothing was opened."

    /**
     * Ask an app to open a location search.
     *
     * Says "opening", never "searched": we hand the query to another app and
     * cannot know what it did with it.
     */
    fun mapSearch(query: String): String = "Opening a map search for \"$query\"."

    /** Turn-by-turn hand-off. Wording is fixed by the Phase 6 specification. */
    fun navigation(destination: String): String =
        "Opening navigation to $destination in your map app."

    /** The executor could not even dispatch to a media app. */
    const val MEDIA_UNAVAILABLE = "ARIA could not reach the media app."

    /** NEXT then PLAY were dispatched; ARIA cannot observe either outcome. */
    const val MEDIA_NEXT_AND_PLAY_REQUEST =
        "Sent next-track and play requests to the media app."

    /** PREVIOUS then PLAY were dispatched; ARIA cannot observe either outcome. */
    const val MEDIA_PREVIOUS_AND_PLAY_REQUEST =
        "Sent previous-track and play requests to the media app."

    /** A handler threw unexpectedly; the ViewModel's safety net uses this. */
    const val UNEXPECTED = "Something went wrong while carrying out that command."

    // ── PHASE 6.5 ────────────────────────────────────────────────────────────

    /**
     * D10 — two commands in one breath.
     *
     * Says "one at a time" rather than "I didn't understand": the words *were*
     * understood, and pretending otherwise would teach the user to repeat the
     * same sentence louder.
     */
    const val ONE_COMMAND_AT_A_TIME = "I can only handle one command at a time."

    /** D11 — a volume outside the range the model allows. */
    const val VOLUME_OUT_OF_RANGE = "Volume must be between 0 and 100 percent."

    /**
     * D8 — ring volume refused because Do Not Disturb access is missing.
     *
     * Names *why* rather than saying "failed": the user can act on a permission,
     * but not on a mystery.
     */
    const val RING_VOLUME_BLOCKED =
        "ARIA needs Do Not Disturb access to change the ring volume."

    // ── V1.2 Package 2 — device capabilities ─────────────────────────────────

    /** This hardware has no camera flash that can be used as a torch. */
    const val NO_FLASH_UNIT = "This device has no flash unit."

    /** Read-back wording used only after TorchCallback confirms the requested state. */
    fun flashlightValue(enabled: Boolean): String =
        "Flashlight is ${if (enabled) "on" else "off"}."

    /** Honest wording for a torch request whose bounded callback wait expired. */
    fun flashlightRequest(enabled: Boolean): String =
        "Requested the flashlight to turn ${if (enabled) "on" else "off"}."

    fun flashlightFailure(enabled: Boolean): String =
        "Flashlight could not be turned ${if (enabled) "on" else "off"}."

    /** No clock activity accepted an alarm or timer hand-off. */
    const val NO_CLOCK_APP = "No clock app could be opened on this device."
    const val CLOCK_APP_BLOCKED = "Android blocked opening the clock app."

    fun alarmHandoff(hour: Int, minute: Int): String =
        "Setting an alarm for $hour:${minute.toString().padStart(2, '0')} in your clock app."

    fun timerHandoff(durationSeconds: Int): String =
        "Setting a timer for ${durationLabel(durationSeconds)} in your clock app."

    /** Settings hand-off wording never claims the requested state was applied. */
    fun connectivityHandoff(screen: String, target: String): String =
        "Opening $screen — flip $target there."

    fun connectivityUnavailable(screen: String): String =
        "This device does not offer $screen."

    fun connectivityBlocked(screen: String): String =
        "Android blocked opening $screen."

    /** Missing special WRITE_SETTINGS access. No write is attempted in this case. */
    const val WRITE_SETTINGS_REQUIRED =
        "ARIA needs Write Settings access to change screen settings."

    /** The platform reported that the system settings write was refused. */
    const val WRITE_SETTINGS_WRITE_REFUSED = "Android refused the system settings write."

    /** A write returned true but the value read back did not match the request. */
    const val WRITE_SETTINGS_NOT_VERIFIED =
        "The system did not apply the requested change."

    /** A system setting could not be read or written safely. */
    const val SYSTEM_SETTINGS_UNAVAILABLE =
        "ARIA could not read or change system settings."

    /**
     * PHASE A-06 — the STORED brightness setting, not the screen.
     *
     * WHY THE WORDING CHANGED: this reports `Settings.System.SCREEN_BRIGHTNESS` read
     * back after the write. When `SCREEN_BRIGHTNESS_MODE` is AUTOMATIC the system
     * scales that number against ambient light, so the stored value is NOT the
     * brightness the user sees. "Screen brightness is 40%." therefore claimed an
     * observation ARIA never made. "Brightness setting is 40%." is exactly what was
     * written and read back, and claims nothing more.
     */
    fun brightnessSettingValue(percentage: Int): String =
        "Brightness setting is $percentage%."

    /**
     * PHASE A-06 — the residual limitation, disclosed in the same sentence.
     *
     * Appended ONLY when the mode was successfully read AND is AUTOMATIC. An
     * unreadable mode appends nothing: unknown is not the same as off, and claiming
     * adaptive is off would be a fresh lie of exactly the kind this phase removes.
     */
    const val BRIGHTNESS_ADAPTIVE_DISCLOSURE =
        " Adaptive brightness is on, so the screen may not match this value."

    fun autoRotateValue(enabled: Boolean): String =
        "Auto-rotate is ${if (enabled) "on" else "off"}."

    fun screenTimeoutValue(timeoutMillis: Int): String =
        "Screen timeout is ${timeoutLabel(timeoutMillis)}."

    // ── V1.3 Package 3 — quick notes ─────────────────────────────────────────

    const val NOTE_SAVED = "Saved your note."
    const val NOTE_SAVE_FAILED = "Could not save your note."
    const val NO_NOTES_YET = "You have no notes yet."

    // ── V1.3 Package 4 — calls and SMS ───────────────────────────────────────

    const val READ_CONTACTS_REQUIRED = "ARIA needs Contacts access to look up a contact."
    const val CALL_PHONE_REQUIRED = "ARIA needs Phone permission to place this call."
    const val SEND_SMS_REQUIRED = "ARIA needs SMS permission to send this message."

    fun ambiguousContact(name: String): String =
        "Several contacts match \"$name\". Please say the full name."

    fun contactNotFound(name: String): String = "I couldn't find a contact named \"$name\"."

    fun callingContact(name: String): String = "Calling $name."

    fun messageSent(name: String): String = "Sent your message to $name."

    fun callFailed(name: String): String = "Could not place a call to \"$name\"."

    fun smsSendFailed(name: String): String = "Could not send your message to $name."

    // ── V1.4 — call/SMS confirmation gate ────────────────────────────────────

    /** Prompt shown AND spoken when a call is resolved but not yet consented to. */
    fun callConfirmationPrompt(name: String, number: String): String =
        "Call $name at $number? Say yes to confirm or no to cancel."

    /** Prompt for SMS: carries the EXACT text the user must approve. */
    fun smsConfirmationPrompt(name: String, number: String, text: String): String =
        "Send \u201C$text\u201D to $name at $number? Say yes to confirm or no to cancel."

    /** User (button or voice) cancelled a call gate. Nothing was dialed. */
    fun callCancelled(name: String): String = "Cancelled the call to $name. Nothing was dialed."

    /** User (button or voice) cancelled an SMS gate. Nothing was sent. */
    fun smsCancelled(name: String): String = "Cancelled the message to $name. Nothing was sent."

    /** The 20-second window elapsed on a call gate. Nothing was dialed. */
    fun callConfirmationTimedOut(name: String): String =
        "Timed out waiting to confirm the call to $name. Nothing was dialed."

    /** The 20-second window elapsed on an SMS gate. Nothing was sent. */
    fun smsConfirmationTimedOut(name: String): String =
        "Timed out waiting to confirm the message to $name. Nothing was sent."

    private fun timeoutLabel(timeoutMillis: Int): String = when {
        timeoutMillis % 3_600_000 == 0 -> {
            val hours = timeoutMillis / 3_600_000
            "$hours ${if (hours == 1) "hour" else "hours"}"
        }
        timeoutMillis % 60_000 == 0 -> {
            val minutes = timeoutMillis / 60_000
            "$minutes ${if (minutes == 1) "minute" else "minutes"}"
        }
        timeoutMillis % 1_000 == 0 -> durationLabel(timeoutMillis / 1_000)
        else -> "$timeoutMillis milliseconds"
    }

    private fun durationLabel(durationSeconds: Int): String = when {
        durationSeconds % 3_600 == 0 -> {
            val hours = durationSeconds / 3_600
            "$hours ${if (hours == 1) "hour" else "hours"}"
        }
        durationSeconds % 60 == 0 -> {
            val minutes = durationSeconds / 60
            "$minutes ${if (minutes == 1) "minute" else "minutes"}"
        }
        else -> "$durationSeconds ${if (durationSeconds == 1) "second" else "seconds"}"
    }
}
