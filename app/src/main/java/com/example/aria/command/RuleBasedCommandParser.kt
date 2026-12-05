package com.example.aria.command

/**
 * PHASE 5 — deterministic, offline command parsing.
 *
 * ── THE SHAPE OF THIS CLASS ──────────────────────────────────────────────────
 * Rules are grouped into small, named matchers, tried in a fixed order. Each
 * matcher either returns a command or null, and the first non-null answer wins.
 * There is deliberately **no single giant `when`**: each stage can be read,
 * tested and reordered on its own.
 *
 * ── PRIORITY (and why) ───────────────────────────────────────────────────────
 * Explicit note saves are a preflight before the command table: their remainder
 * is preserved verbatim, apart from compound-tail checks for a second action.
 * Read-note phrases match only as whole utterances.
 *
 *  1. **Sound-mode with an explicit phone target** ("mute the phone") — must beat
 *     media muting, which shares the word "mute".
 *  2. **Specific settings** ("open wifi settings") — before generic settings and
 *     app launching, so those rules cannot steal a targeted settings request.
 *  3. **Device capabilities** — explicit torch, alarm/timer, connectivity and
 *     system-setting commands before general phrase matchers.
 *  4. **Maps** — "open maps" must beat `OpenApp("maps")`.
 *  5. **Navigation** ("navigate to X", "take me to X") — before search, so
 *     "navigate to Starbucks" is not a search.
 *  6. **Location search** ("find X") — after navigation, so "find the airport"
 *     stays a search.
 *  7. **App launching** — after maps/settings so those are never an app name.
 *  8. **Generic settings** — after app launching, while targeted settings were
 *     already claimed by the earlier specific-settings stage.
 *  9. **Sound modes** (generic) — before volume and music rules.
 * 10. **Volume** — level-changing phrases.
 * 11. **Music** (transport, then play).
 * 12. **Device status** — exact whole-utterance queries only.
 * 13. **Unit conversion** — exact whole-utterance requests; this stage only
 *     resolves a numeric value and two known units into a typed command.
 * 14. **Capability compound guard** — reject recognized capability heads
 *     when the utterance also requests a second action.
 * 15. **Fallback** — [AssistantCommand.Unknown].
 *
 * Priority is not used to paper over sloppy patterns: every rule additionally
 * demands a strict shape (anchor + required tail), so an unrelated sentence that
 * merely contains "play", "open" or "turn" cannot match. Precision over recall:
 * unclear text becomes [AssistantCommand.Unknown].
 *
 * ── LANGUAGE ─────────────────────────────────────────────────────────────────
 * English only, by design for Phase 5. Persian command phrases and Persian app
 * names are explicitly out of scope.
 *
 * ── PURITY ───────────────────────────────────────────────────────────────────
 * No state, no Android, no logging, no I/O. [parse] is a total, deterministic
 * function from `String` to [AssistantCommand].
 */
class RuleBasedCommandParser : CommandParser {

    override fun parse(rawText: String): AssistantCommand {
        val text = TextNormalizer.normalize(rawText)

        // Blank, or nothing but politeness ("please") → the contracted answer.
        if (text.isEmpty) return AssistantCommand.Unknown("")

        // Explicit note intent owns its remainder before command rules inspect it.
        // The ordinary compound-tail guard still rejects a second command there.
        parseNotes(text)?.let { noteCommand ->
            return parseCompoundTail(text) ?: noteCommand
        }
        parseCommunication(text)?.let { return it }
        if (isEmbeddedNoteMention(text) || isEmbeddedCommunicationMention(text)) {
            return AssistantCommand.Unknown(rawText)
        }

        // Each stage: first definitive answer wins.
        val command = parsPhoneSoundMode(text)
            ?: parseSpecificSettings(text)
            ?: parseDeviceCapabilities(text)
            ?: parseMapsOpen(text)
            ?: parseNavigate(text)
            ?: parseLocationSearch(text)
            ?: parseOpenApp(text)
            ?: parseGenericSettings(text)
            ?: parseSoundMode(text)
            ?: parseVolume(text)
            ?: parseMusicTransport(text)
            ?: parsePlayMusic(text)
            ?: parseDeviceStatus(text)
            ?: parseUnitConversion(text)
            // Capability commands stay whole-utterance rules. This fallback only
            // detects a recognizable compound and returns Rejected, never a head
            // command for partial execution.
            ?: parseCapabilityCompoundHead(text)
            ?: return AssistantCommand.Unknown(rawText)

        // PHASE 6.5 (D10): a recognised command whose sentence also asks for a
        // second one must be refused, not silently half-executed.
        return parseCompoundTail(text) ?: command
    }

    // ─────────────────────────────────────────────────────────────────────────
    // 1. Sound mode with an explicit "phone" target
    // ─────────────────────────────────────────────────────────────────────────

    /**
     * "mute the phone" is a ringer command, not a media command.
     *
     * WHY IT IS FIRST: it shares the word "mute" with [AssistantCommand.MuteMedia],
     * and the difference is only the object of the verb. Resolving it before any
     * media rule makes that distinction impossible to get wrong later.
     */
    private fun parsPhoneSoundMode(text: NormalizedText): AssistantCommand? {
        val phrase = text.normalized

        // NOTE: a bare "silent mode" is NOT handled here — it belongs to the
        // sound-mode stage, which runs *after* the ring-restoring rules. Catching
        // it here turned "turn off silent mode" into SilentMode.
        val silentPatterns = listOf(
            // PHASE P1.3: "(the\s+|my\s+)?" — "mute MY phone" is the same request
            // as "mute the phone". A pronoun is required, so "mute the media"
            // still cannot reach this rule.
            Regex("\\b(mute|silence)\\s+(the\\s+|my\\s+)?(phone|device|ringer)\\b"),
            Regex("\\bput\\s+(the\\s+|my\\s+)?phone\\s+on\\s+(silent|mute)\\b")
        )
        if (silentPatterns.any { it.containsMatchIn(phrase) } && !phrase.contains("volume")) {
            return AssistantCommand.SilentMode
        }

        // PHASE 6.5 (A3) — the mirror of "mute the phone". Documented decision:
        // unmuting the *phone* is a ringer action, so it maps to NormalRingMode
        // rather than to media unmuting. The object of the verb decides, exactly
        // as it does for muting.
        val unmutePhonePatterns = listOf(
            Regex("\\bunmute\\s+(the\\s+)?(phone|device|ringer)\\b"),
            Regex("\\bunsilence\\s+(the\\s+)?(phone|device|ringer)\\b")
        )
        if (unmutePhonePatterns.any { it.containsMatchIn(phrase) }) {
            return AssistantCommand.NormalRingMode
        }

        val vibratePatterns = listOf(
            Regex("\\bput\\s+(the\\s+|my\\s+)?phone\\s+on\\s+vibrate\\b"),
            Regex("\\bphone\\s+(on\\s+)?vibrate\\b")
        )
        if (vibratePatterns.any { it.containsMatchIn(phrase) }) {
            return AssistantCommand.VibrateMode
        }

        return null
    }

    // ─────────────────────────────────────────────────────────────────────────
    // 2. Specific settings (before generic settings AND before app launching)
    // ─────────────────────────────────────────────────────────────────────────

    private fun parseSpecificSettings(text: NormalizedText): AssistantCommand? {
        val phrase = text.normalized
        if (!OPEN_VERBS.any { phrase.startsWithWord(it) }) return null

        return when {
            WIFI_SETTINGS.containsMatchIn(phrase) -> AssistantCommand.OpenWifiSettings
            BLUETOOTH_SETTINGS.containsMatchIn(phrase) -> AssistantCommand.OpenBluetoothSettings
            BATTERY_SETTINGS.containsMatchIn(phrase) -> AssistantCommand.OpenBatterySettings
            else -> null
        }
    }

    // ─────────────────────────────────────────────────────────────────────────
    // V1.2 Package 2 — explicit device capability requests
    // ─────────────────────────────────────────────────────────────────────────

    private fun parseDeviceCapabilities(text: NormalizedText): AssistantCommand? {
        val phrase = text.normalized
        return parseTorchToggle(phrase)
            ?: parseConnectivityToggle(phrase)
            ?: parseAlarmOrTimer(text)
            ?: parseDeviceSetting(phrase)
    }

    private fun parseTorchToggle(phrase: String): AssistantCommand? = when {
        TORCH_ON_PATTERNS.any { it.matches(phrase) } -> AssistantCommand.SetTorch(true)
        TORCH_OFF_PATTERNS.any { it.matches(phrase) } -> AssistantCommand.SetTorch(false)
        else -> null
    }

    private fun parseConnectivityToggle(phrase: String): AssistantCommand? {
        WIFI_TOGGLE.matchEntire(phrase)?.let {
            return AssistantCommand.SetWifiEnabled(toggleIsOn(it))
        }
        BLUETOOTH_TOGGLE.matchEntire(phrase)?.let {
            return AssistantCommand.SetBluetoothEnabled(toggleIsOn(it))
        }
        LOCATION_TOGGLE.matchEntire(phrase)?.let {
            return AssistantCommand.SetLocationEnabled(toggleIsOn(it))
        }
        return null
    }

    /** The first populated capture is on/off or enable/disable. */
    private fun toggleIsOn(match: MatchResult): Boolean {
        val state = match.groupValues.drop(1).firstOrNull { it.isNotEmpty() } ?: return false
        return state == "on" || state == "enable"
    }

    private fun parseAlarmOrTimer(text: NormalizedText): AssistantCommand? {
        val phrase = clockMatchable(text.entitySource)

        TIMER_PREFIX.matchEntire(phrase)?.let { timerMatch ->
            val seconds = parseDurationSeconds(timerMatch.groupValues[1]) ?: return null
            return AssistantCommand.SetTimer(seconds)
        }

        ALARM_PREFIX.matchEntire(phrase)?.let { alarmMatch ->
            val (hour, minute) = parseAlarmTime(alarmMatch.groupValues[1]) ?: return null
            return AssistantCommand.SetAlarm(hour, minute)
        }

        return null
    }

    /**
     * Keeps `:` for clock times while normalizing sentence punctuation. The
     * ordinary matching view intentionally strips colons, so parsing `6:30` from
     * it would lose the separator and could invent a different time.
     */
    private fun clockMatchable(source: String): String =
        TextNormalizer.stripTrailingFillers(source)
            .lowercase()
            .map { character ->
                if (character in TextNormalizer.PUNCTUATION && character != ':') ' ' else character
            }
            .joinToString("")
            .replace(WHITESPACE, " ")
            .trim()

    private fun parseAlarmTime(rawTime: String): Pair<Int, Int>? {
        val trimmedTime = rawTime.trim()
        // STT engines may format an exact-hour spoken time as `7:00 am`. Strip
        // only zero minutes before a meridiem; non-zero times and range checks
        // continue through the existing strict digit-time parser unchanged.
        val time = ALARM_ZERO_MINUTE_AM_PM.matchEntire(trimmedTime)?.let { match ->
            "${match.groupValues[1]} ${match.groupValues[2]}"
        } ?: trimmedTime
        val digitTime = ALARM_DIGIT_TIME.matchEntire(time)
        val hour: Int
        val minute: Int
        val meridiem: String
        if (digitTime != null) {
            hour = digitTime.groupValues[1].toIntOrNull() ?: return null
            minute = digitTime.groupValues[2].takeIf { it.isNotEmpty() }?.toIntOrNull() ?: 0
            meridiem = digitTime.groupValues[3]
        } else {
            val spokenTime = ALARM_SPOKEN_HOUR.matchEntire(time)
            if (spokenTime != null) {
                hour = parseWholeNumber(spokenTime.groupValues[1].trim()) ?: return null
                minute = 0
                meridiem = spokenTime.groupValues[2]
            } else {
                hour = parseWholeNumber(time) ?: return null
                minute = 0
                meridiem = ""
            }
        }

        if (minute !in 0..59) return null
        val hour24 = when (meridiem) {
            "am" -> if (hour in 1..12) hour % 12 else return null
            "pm" -> if (hour in 1..12) hour % 12 + 12 else return null
            else -> hour.takeIf { it in 0..23 } ?: return null
        }
        return hour24 to minute
    }

    private fun parseDurationSeconds(rawDuration: String): Int? {
        val duration = DURATION_PHRASE.matchEntire(rawDuration.trim()) ?: return null
        val amount = parseWholeNumber(duration.groupValues[1]) ?: return null
        if (amount <= 0) return null
        val multiplier = when (duration.groupValues[2]) {
            "second", "seconds" -> 1L
            "minute", "minutes" -> 60L
            "hour", "hours" -> 3_600L
            else -> return null
        }
        val seconds = amount.toLong() * multiplier
        return seconds.takeIf { it in 1L..86_400L }?.toInt()
    }

    private fun parseDeviceSetting(phrase: String): AssistantCommand? {
        AUTO_ROTATE_TOGGLE.matchEntire(phrase)?.let { match ->
            return AssistantCommand.SetAutoRotateEnabled(toggleIsOn(match))
        }

        SCREEN_TIMEOUT_PATTERN.matchEntire(phrase)?.let { match ->
            val amount = parseWholeNumber(match.groupValues[1]) ?: return null
            if (amount <= 0) return null
            val multiplier = when (match.groupValues[2]) {
                "second", "seconds" -> 1_000L
                "minute", "minutes" -> 60_000L
                "hour", "hours" -> 3_600_000L
                else -> return null
            }
            val timeoutMillis = amount.toLong() * multiplier
            if (timeoutMillis !in 1L..86_400_000L) return null
            return AssistantCommand.SetScreenTimeout(timeoutMillis.toInt())
        }

        BRIGHTNESS_SET_PATTERN.matchEntire(phrase)?.let { match ->
            val percentage = parseWholeNumber(match.groupValues[1]) ?: return null
            if (percentage !in 0..100) return null
            return AssistantCommand.SetBrightness(percentage)
        }

        if (BRIGHTNESS_UP_PATTERNS.any { it.matches(phrase) }) {
            return AssistantCommand.AdjustBrightness(BrightnessDirection.UP)
        }
        if (BRIGHTNESS_DOWN_PATTERNS.any { it.matches(phrase) }) {
            return AssistantCommand.AdjustBrightness(BrightnessDirection.DOWN)
        }
        return null
    }

    private fun parseWholeNumber(raw: String): Int? =
        raw.trim().toIntOrNull() ?: parseSpokenNumber(raw.trim())

    /**
     * Detect a capability command followed by another command and reject the
     * whole utterance; never return the parsed head for execution. This fallback
     * exists because capability matchers are whole-utterance anchored. It does
     * not treat a trailing non-command clause ("turn on the torch later") as a
     * second request.
     */
    private fun parseCapabilityCompoundHead(text: NormalizedText): AssistantCommand? {
        val phrase = clockMatchable(text.entitySource)
        val boundary = CONJUNCTION.find(phrase) ?: return null
        val head = phrase.substring(0, boundary.range.first).trim()
        val tail = phrase.substring(boundary.range.last + 1).trim()
        if (head.isEmpty() || tail.isEmpty()) return null

        val tailCommand = parse(tail)
        val hasCommandTail = tailCommand !is AssistantCommand.Unknown &&
            tailCommand !is AssistantCommand.Rejected
        val hasVerbTail = COMPOUND_ANCHORS.any { tail.startsWithWord(it) }
        if (!hasCommandTail && !hasVerbTail) return null

        val headText = NormalizedText(
            original = head,
            entitySource = head,
            normalized = TextNormalizer.toMatchable(head)
        )
        if (parseDeviceCapabilities(headText) == null) return null
        return AssistantCommand.Rejected(RejectionReason.COMPOUND_SENTENCE)
    }

    // ─────────────────────────────────────────────────────────────────────────
    // 3. Maps
    // ─────────────────────────────────────────────────────────────────────────

    /** "open maps", "open google maps", "launch maps" — a whole-phrase match. */
    private fun parseMapsOpen(text: NormalizedText): AssistantCommand? {
        val phrase = text.normalized
        if (!OPEN_VERBS.any { phrase.startsWithWord(it) }) return null
        return if (MAPS_PHRASE.matches(phrase)) AssistantCommand.OpenMaps else null
    }

    // ─────────────────────────────────────────────────────────────────────────
    // 4. Navigation — strict anchors only
    // ─────────────────────────────────────────────────────────────────────────

    /**
     * Recognises the navigation anchors the brief lists, and nothing else.
     *
     * WHY SO STRICT: "go to university" is listed as *not* a command (there is no
     * bare "go to X" rule), so navigation needs an explicit verb — "navigate",
     * "directions", "take me", "drive me". Bare "navigate" with no destination is
     * [AssistantCommand.Unknown], which the null return produces.
     */
    private fun parseNavigate(text: NormalizedText): AssistantCommand? {
        val phrase = text.normalized
        for (anchor in NAVIGATION_ANCHORS) {
            if (!phrase.startsWithWord(anchor)) continue

            val destination = TextNormalizer.entityAfterPrefix(text, anchor) ?: return null
            // A destination made only of filler is not a destination.
            if (destination.lowercase() in NON_ENTITIES) return null
            return AssistantCommand.NavigateTo(destination)
        }
        return null
    }

    // ─────────────────────────────────────────────────────────────────────────
    // 5. Location search — "find X", "search for X", "look for X"
    // ─────────────────────────────────────────────────────────────────────────

    private fun parseLocationSearch(text: NormalizedText): AssistantCommand? {
        val phrase = text.normalized
        for (anchor in SEARCH_ANCHORS) {
            if (!phrase.startsWithWord(anchor)) continue

            // "search" alone is ambiguous (search what? where?), so an anchor that
            // needs a tail must have one.
            val query = TextNormalizer.entityAfterPrefix(text, anchor) ?: return null
            if (query.lowercase() in NON_ENTITIES) return null

            // PHASE P1.4: "find my phone" / "find my keys" is a request for the
            // user's OWN property, not a map search. ARIA has no way to locate it,
            // and a map result for the literal words would be a confident wrong
            // answer — so it declines instead (honest refusal over recall).
            if (query.lowercase().startsWithWord("my")) return null

            return AssistantCommand.SearchLocation(query)
        }
        return null
    }

    // ─────────────────────────────────────────────────────────────────────────
    // 6. App launching
    // ─────────────────────────────────────────────────────────────────────────

    /**
     * "open YouTube", "launch Spotify", "start Instagram", "open app YouTube".
     *
     * WHY THE ENTITY IS REQUIRED TO LOOK LIKE A NAME: "open something" must be
     * [AssistantCommand.Unknown]. What counts as "looks like a name" is decided by
     * [looksLikeAppName] — which since Phase 6.5 (D3) does NOT consult the casing,
     * because a real recogniser lowercases everything. Whether the name exists is
     * then decided by [com.example.aria.actions.AppNameMatcher], against the
     * installed-app list.
     */
    private fun parseOpenApp(text: NormalizedText): AssistantCommand? {
        val phrase = text.normalized

        for (prefix in APP_PREFIXES) {
            if (!phrase.startsWithWord(prefix)) continue

            val remainder = phrase.removePrefix(prefix).trim()
            val appName = TextNormalizer.entityAfterPrefix(text, prefix) ?: return null

            // "open app YouTube" → the literal word "app" is command syntax.
            val cleaned = if (remainder.startsWithWord("app")) {
                TextNormalizer.entityAfterPrefix(text, "$prefix app") ?: return null
            } else {
                appName
            }

            if (cleaned.lowercase() in NON_ENTITIES) return null
            val name = stripAppNoise(cleaned)
            if (name.isEmpty()) return null
            if (!looksLikeAppName(name)) return null
            // An app *called* "settings" is still the system settings screen: the
            // specific/generic settings rules ran earlier and must win.
            if (SETTINGS_APP_NAMES.contains(name.lowercase())) return null
            return AssistantCommand.OpenApp(name)
        }
        return null
    }

    /**
     * True when [name] plausibly names an app rather than continuing a sentence.
     *
     * ── PHASE 6.5 (D3): THE CAPITALISATION REQUIREMENT IS GONE ───────────────
     * It used to demand a capital letter, on the theory that recogniser output
     * preserves proper nouns. Real devices do not guarantee that — Samsung's
     * recogniser lowercases everything — so on an actual phone "open chrome"
     * parsed as [AssistantCommand.Unknown] while the same sentence typed with a
     * capital letter worked. A rule that depends on the recogniser's casing is
     * not a rule, it is a coin flip.
     *
     * The decision therefore belongs to
     * [com.example.aria.actions.AppNameMatcher], which compares against the
     * *actually installed* app list and reports an honest miss. The parser's job
     * is only to rule out phrases that are plainly not names, which is what
     * [NON_ENTITIES] and [STOP_WORDS] still do.
     */
    private fun looksLikeAppName(name: String): Boolean {
        if (name.isEmpty()) return false
        val lower = name.lowercase()
        if (lower in NON_ENTITIES) return false

        // A known command word is never an app name ("open it", "open settings").
        if (lower in STOP_WORDS) return false

        // Multi-word: reject only when *every* word is filler ("open the thing").
        val words = name.split(WHITESPACE).filter { it.isNotBlank() }
        if (words.isEmpty()) return false
        if (words.size > 1) return words.any { it.lowercase() !in STOP_WORDS }

        // A single word: anything not already excluded is a candidate, because the
        // installed-app list is the only authority on whether it is a real app.
        return true
    }

    /**
     * PHASE 6.5 (D3) — removes the "how people say it" noise from an app name.
     *
     * "open the calculator" → "calculator"; "open the YouTube app" → "YouTube".
     * The leading article and the trailing literal word "app" are command syntax,
     * not part of the name. A bare "app" is never stripped from the *end* of a
     * legitimate multi-word name because that word is always command syntax after
     * "open".
     */
    private fun stripAppNoise(name: String): String {
        var result = name.trim()

        // PHASE P1.2(c): "open chrome please". App names are the one entity where
        // trailing politeness is stripped WITHOUT a comma, because an app is a
        // short, closed vocabulary — "please" is never part of a real app name in
        // the launcher list, whereas a song title can genuinely be "Please Please
        // Please". The strip is positional, so "Chrome" keeps its capital.
        //
        // ORDER MATTERS: courtesy goes FIRST, so "open the YouTube app please"
        // ends up "YouTube app" and then "YouTube". Stripping "app" first would
        // leave "YouTube app" (nothing ends in "app" once "please" is last).
        result = stripTrailingAppCourtesy(result) ?: result

        if (result.lowercase().startsWithWord("the")) {
            result = stripLeadingPhrase(result, "the") ?: result
        }
        if (result.lowercase().endsWithWord("app")) {
            result = stripTrailingPhrase(result, "app") ?: result
        }
        return result.trim()
    }

    /**
     * PHASE P1.2(c) — drops one trailing courtesy word from an app name.
     *
     * Returns null when nothing would remain ("open please" is not an app), so the
     * caller keeps the un-stripped value rather than producing an empty name.
     */
    private fun stripTrailingAppCourtesy(name: String): String? {
        for (courtesy in APP_TRAILING_COURTESY) {
            if (!name.lowercase().endsWithWord(courtesy)) continue
            return stripTrailingPhrase(name, courtesy)
        }
        return name
    }

    // ─────────────────────────────────────────────────────────────────────────
    // 7. Generic settings
    // ─────────────────────────────────────────────────────────────────────────

    private fun parseGenericSettings(text: NormalizedText): AssistantCommand? {
        val phrase = text.normalized
        if (!OPEN_VERBS.any { phrase.startsWithWord(it) }) return null

        return when (phrase) {
            "open settings",
            "open the settings",
            "open system settings",
            "open the settings app" -> AssistantCommand.OpenSettings
            else -> null
        }
    }

    // ─────────────────────────────────────────────────────────────────────────
    // 8. Sound modes (generic, no explicit phone target)
    // ─────────────────────────────────────────────────────────────────────────

    private fun parseSoundMode(text: NormalizedText): AssistantCommand? {
        val phrase = text.normalized

        // Never steal a volume phrase: "turn the volume down" is not a mode.
        if (phrase.contains("volume")) return null

        // ORDER IS LOAD-BEARING: "turn off silent mode" *contains* "silent mode",
        // so the ring-restoring rules must be tested first or the negation would
        // be read as an affirmation.
        return when {
            // Phase 3 D3: the bare phrase is a whole-utterance rule, never a
            // substring trigger inside an unrelated sentence.
            phrase == "normal mode" -> AssistantCommand.NormalRingMode

            NORMAL_RING_PATTERNS.any { it.containsMatchIn(phrase) } ->
                AssistantCommand.NormalRingMode

            VIBRATE_PATTERNS.any { it.containsMatchIn(phrase) } ->
                AssistantCommand.VibrateMode

            ELABORATE_SILENT_PATTERNS.any { it.containsMatchIn(phrase) } ->
                AssistantCommand.SilentMode

            // A bare "silent mode" is a command; "silent mode is annoying" is a
            // sentence, so the whole-phrase form demands the entire utterance.
            phrase == "silent mode" || phrase == "go silent" ->
                AssistantCommand.SilentMode

            // PHASE P1.3: the bare imperative. "vibrate" alone is a request, while
            // "why does my phone vibrate" is a question — hence whole-utterance,
            // not a substring. It is a MODE word, so it maps to VibrateMode.
            phrase == "vibrate" -> AssistantCommand.VibrateMode

            else -> null
        }
    }

    // ─────────────────────────────────────────────────────────────────────────
    // 9. Volume — direction, mute, absolute level
    // ─────────────────────────────────────────────────────────────────────────

    /**
     * Three distinct shapes, tried in this order:
     *  1. an absolute level ("set ring volume to 40", "volume 30"),
     *  2. mute/media silence,
     *  3. direction ("turn the volume down").
     *
     * ORDER MATTERS: "volume up" contains the word "volume", so the level rule
     * must reject non-numeric tails; and "mute the media" must not reach the
     * sound-mode stage (it cannot — that stage runs earlier only for phone modes).
     */
    private fun parseVolume(text: NormalizedText): AssistantCommand? {
        val phrase = text.normalized

        parseSetVolume(phrase)?.let { return it }

        if (muteMedia(phrase)) return AssistantCommand.MuteMedia
        if (unmuteMedia(phrase)) return AssistantCommand.UnmuteMedia

        // PHASE 6.5 (D4): two different questions are asked, with two different
        // rules — mixing them is exactly the bug that was fixed.
        //  1. the BARE comparatives ("louder", "quieter") must be the WHOLE
        //     utterance, so "the movie was louder than I expected" is a sentence;
        //  2. the ANCHORED phrasings ("turn the volume down") may appear inside a
        //     longer sentence, because their verb already carries the intent.
        if (BARE_VOLUME_DOWN.any { it.matches(phrase) }) return AssistantCommand.VolumeDown
        if (BARE_VOLUME_UP.any { it.matches(phrase) }) return AssistantCommand.VolumeUp

        if (VOLUME_DOWN_PATTERNS.any { it.containsMatchIn(phrase) }) {
            return AssistantCommand.VolumeDown
        }
        if (VOLUME_UP_PATTERNS.any { it.containsMatchIn(phrase) }) {
            return AssistantCommand.VolumeUp
        }
        return null
    }

    /**
     * PHASE 6.5 (A3) — "unmute", "unmute the media", "turn the sound back on".
     *
     * WHOLE-UTTERANCE ONLY, for the same reason as [muteMedia]: "unmute it" is a
     * sentence. The ringer mirror ("unmute the phone") is claimed earlier by the
     * sound-mode stage, so media unmuting here can never silence a call.
     */
    private fun unmuteMedia(phrase: String): Boolean {
        if (phrase == "unmute") return true
        return UNMUTE_MEDIA_PATTERNS.any { it.matches(phrase) }
    }

    /**
     * "mute", "mute the media", "silence the music" — never the phone.
     *
     * CONSERVATIVE BY CONSTRUCTION: a bare "mute" is accepted only when it *is*
     * the utterance; "mute the phone" was already claimed by the ringer rule
     * earlier, and anything else ("mute this for me") is a sentence → Unknown.
     */
    private fun muteMedia(phrase: String): Boolean {
        if (phrase == "mute") return true
        return MUTE_MEDIA_PATTERNS.any { it.matches(phrase) }
    }

    /**
     * Removes [phrase] from the *end* of [text], keeping the rest as written.
     * Null when nothing would remain (Phase 6.5, D3: "open app" is not a name).
     */
    private fun stripTrailingPhrase(text: String, phrase: String): String? {
        val wordCount = phrase.split(WHITESPACE).count { it.isNotBlank() }
        val words = text.split(WHITESPACE).filter { it.isNotBlank() }
        if (words.size <= wordCount) return null
        return words.dropLast(wordCount).joinToString(" ").trim().takeIf { it.isNotBlank() }
    }

    /**
     * Removes [phrase] (a matchable, lowercase form) from the start of [text],
     * keeping the rest exactly as written. Null when nothing would remain.
     */
    private fun stripLeadingPhrase(text: String, phrase: String): String? {
        val wordCount = phrase.split(WHITESPACE).count { it.isNotBlank() }
        val words = text.split(WHITESPACE).filter { it.isNotBlank() }
        if (words.size <= wordCount) return null
        return words.drop(wordCount).joinToString(" ").trim().takeIf { it.isNotBlank() }
    }

    /**
     * Extracts an absolute volume level. Spoken numbers use a deliberately bounded,
     * whole-phrase grammar; an incomplete or mixed number is never partially read.
     *
     * PHASE 6.5 (D11): out-of-range values are **refused, never clamped**. A
     * misheard "-20" used to become a mute and a shouted "150" silently became
     * 100; both hid a request the user did not make. They now return
     * [AssistantCommand.Rejected] so the card can say
     * "Volume must be between 0 and 100 percent."
     */
    private fun parseSetVolume(phrase: String): AssistantCommand? {
        if (!phrase.contains("volume")) return null

        // PHASE 6.5 (D6): an EXPLICIT but unsupported stream is refused, not
        // silently redirected to media. "set the notification volume to 50"
        // applied to the media stream would be a silent wrong action.
        if (UNSUPPORTED_STREAMS.any { phrase.containsWord(it) }) return null

        // Phase 3 D2: the reversed order is a separate, complete-utterance rule.
        // If the prefix is present but the whole pattern is not, do not fall
        // through to a substring-based digit rule and discard its trailing text.
        if (PERCENT_VOLUME_LEVEL_PREFIX.containsMatchIn(phrase)) {
            val match = PERCENT_VOLUME_LEVEL.matchEntire(phrase) ?: return null
            return volumeCommandForAmount(match.groupValues[1], AudioStream.MEDIA)
        }

        // Phase 3 D1: capture the entire amount after the volume phrase, then
        // accept only a number the bounded English grammar can consume in full.
        val wordLevel = VOLUME_WORD_LEVEL.matchEntire(phrase)
        if (wordLevel != null) {
            val amountText = wordLevel.groupValues[1].removeSuffix(" percent")
            val amount = parseSpokenNumber(amountText)
            if (amount != null) return volumeCommand(amount, volumeStream(phrase))
        }

        // A number word anywhere in an otherwise malformed/mixed request blocks
        // digit substring fallback (for example, "volume 2 five").
        if (WORD_NUMBER.containsMatchIn(phrase)) return null

        // Retain existing digit-form parsing and its compound-sentence handling.
        val match = VOLUME_LEVEL.find(phrase) ?: return null
        val digits = match.groupValues[1].toIntOrNull()
            ?: return AssistantCommand.Rejected(RejectionReason.VOLUME_OUT_OF_RANGE)
        return volumeCommand(digits, volumeStream(phrase))
    }

    /** Parses one complete digit or word number for the reversed percent-volume form. */
    private fun volumeCommandForAmount(amount: String, stream: AudioStream): AssistantCommand? {
        if (SIGNED_INTEGER.matches(amount)) {
            val digits = amount.toIntOrNull()
                ?: return AssistantCommand.Rejected(RejectionReason.VOLUME_OUT_OF_RANGE)
            return volumeCommand(digits, stream)
        }
        val spoken = parseSpokenNumber(amount) ?: return null
        return volumeCommand(spoken, stream)
    }

    /** Converts only the explicit Phase 3 grammar: 0–19, tens with optional units, 100–199. */
    private fun parseSpokenNumber(amount: String): Int? {
        val words = amount.split(WHITESPACE).filter { it.isNotBlank() }
        if (words == listOf("one", "hundred")) return 100

        if (words.size in 4..5 && words.take(3) == listOf("one", "hundred", "and")) {
            val remainder = parseBelowHundred(words.drop(3), allowZero = false) ?: return null
            return 100 + remainder
        }

        return parseBelowHundred(words, allowZero = true)
    }

    private fun parseBelowHundred(words: List<String>, allowZero: Boolean): Int? {
        if (words.size == 1) {
            val small = NUMBER_WORDS_BELOW_TWENTY[words[0]]
            if (small != null) return small.takeIf { it != 0 || allowZero }
            return NUMBER_WORDS_TENS[words[0]]
        }
        if (words.size == 2) {
            val tens = NUMBER_WORDS_TENS[words[0]] ?: return null
            val unit = NUMBER_WORDS_UNITS[words[1]] ?: return null
            return tens + unit
        }
        return null
    }

    /** PHASE 6.5 (D11): reject out-of-range levels rather than clamping them. */
    private fun volumeCommand(level: Int, stream: AudioStream): AssistantCommand {
        if (level !in 0..100) {
            return AssistantCommand.Rejected(RejectionReason.VOLUME_OUT_OF_RANGE)
        }
        return AssistantCommand.SetVolume(level, stream)
    }

    private fun volumeStream(phrase: String): AudioStream = when {
        phrase.containsWord("ring") || phrase.containsWord("ringer") -> AudioStream.RING
        phrase.containsWord("alarm") -> AudioStream.ALARM
        else -> AudioStream.MEDIA
    }

    // ─────────────────────────────────────────────────────────────────────────
    // 11. Compound sentences (Phase 6.5, D10)
    // ─────────────────────────────────────────────────────────────────────────

    /**
     * Detects "do X and also Y" WITHOUT splitting it into two commands.
     *
     * ── WHY THIS IS TAIL-ANALYSIS AND NOT A SPLIT ────────────────────────────
     * Splitting on "and"/"," would destroy legitimate entities: "Rock and Roll",
     * "Bath and Bristol", "Berlin, Germany". So the utterance is never cut up;
     * instead the parser asks a narrower question — *after* a conjunction, does
     * the remainder of the sentence look like a command of its own? Only then is
     * the whole utterance refused.
     *
     * The tail counts as a command when either:
     *  1. it parses to a real command on its own, or
     *  2. it opens with a command verb-anchor AND carries meaningful content
     *     ("turn off wifi", "open chrome"). Case 2 exists because some of those
     *     tails are not command *shapes* yet (there is no "turn off wifi" rule),
     *     but they are unmistakably a second request.
     *
     * Returns a [AssistantCommand.Rejected] or null. Pure, no state.
     */
    private fun parseCompoundTail(text: NormalizedText): AssistantCommand? {
        val phrase = text.normalized
        if (!CONJUNCTION.containsMatchIn(phrase)) return null

        val tail = compoundTailAfter(phrase) ?: return null
        if (tail.isEmpty()) return null

        if (isRecognisableCommand(tail)) {
            return AssistantCommand.Rejected(RejectionReason.COMPOUND_SENTENCE)
        }

        val anchor = COMPOUND_ANCHORS.firstOrNull { tail.startsWithWord(it) } ?: return null
        // StartsWithWord also matches the tail being *only* the anchor, so the
        // removal is guarded against an empty remainder.
        val content = tail.substring(anchor.length).trim()
        // "open and shut" — an anchor with no object is not a second request.
        if (content.isEmpty() || content in NON_ENTITIES) return null

        return AssistantCommand.Rejected(RejectionReason.COMPOUND_SENTENCE)
    }

    /**
     * The words after the **last** conjunction, or null when the conjunction is
     * part of an entity rather than a sentence boundary.
     *
     * WHY THE LAST ONE: in "set the volume to 30 and turn off wifi" the second
     * request is the tail. Taking the last conjunction also means "play Rock and
     * Roll and Dance" reports the more useful tail.
     */
    private fun compoundTailAfter(phrase: String): String? {
        val match = CONJUNCTION.findAll(phrase).lastOrNull() ?: return null
        return phrase.substring(match.range.last + 1).trim().takeIf { it.isNotEmpty() }
    }

    /**
     * True when [tail] parses, on its own, to a command ARIA would actually carry
     * out.
     *
     * WHY IT EXCLUDES [AssistantCommand.Unknown] AND [AssistantCommand.Rejected]:
     * the question is "is this a second request?", and an unparseable tail is not.
     * Recursion terminates because [parse] only reaches this method after a
     * command has been found, and the tail is always strictly shorter than the
     * whole utterance.
     */
    private fun isRecognisableCommand(tail: String): Boolean {
        val command = parse(tail)
        return command !is AssistantCommand.Unknown && command !is AssistantCommand.Rejected
    }

    // ─────────────────────────────────────────────────────────────────────────
    // 10. Music — whole-utterance transport first, then a real search query
    // ─────────────────────────────────────────────────────────────────────────

    private fun parseMusicTransport(text: NormalizedText): AssistantCommand? {
        val phrase = text.normalized

        return when {
            isGenericPlayTransport(text) -> AssistantCommand.ResumeMusic
            PAUSE_PATTERNS.any { it.matches(phrase) } -> AssistantCommand.PauseMusic
            RESUME_PATTERNS.any { it.matches(phrase) } -> AssistantCommand.ResumeMusic
            NEXT_PATTERNS.any { it.matches(phrase) } -> AssistantCommand.NextTrack
            PREVIOUS_PATTERNS.any { it.matches(phrase) } -> AssistantCommand.PreviousTrack
            else -> null
        }
    }

    /**
     * The matching view strips trailing courtesy, but the entity view deliberately
     * keeps it to protect titles such as "Please Please Please". A bare/generic
     * PLAY transport match must therefore validate the entity after "play" in
     * [NormalizedText.entitySource], not trust [NormalizedText.normalized] alone.
     *
     * A single courtesy-only entity ("play please") and pure article/media-noun
     * syntax ("play the song") are generic transport. If any real query text
     * remains (including the no-comma title "hello please"), decline here so
     * [parsePlayMusic] can preserve it.
     */
    private fun isGenericPlayTransport(text: NormalizedText): Boolean {
        val phrase = text.normalized
        if (phrase != "play" && GENERIC_PLAY_PATTERNS.none { it.matches(phrase) }) {
            return false
        }

        var entity = TextNormalizer.entityAfterPrefix(text, "play")
            ?.let { TextNormalizer.toMatchable(it) }
            ?: return true

        // Only an exact courtesy phrase is courtesy-only. Repeated "please" words
        // may be a title, so don't strip them all into an empty entity.
        if (entity in TRAILING_COURTESY) return true

        // Allow courtesy after pure transport syntax ("play music please"), while
        // ensuring that stripping courtesy can never turn a real query into one.
        while (true) {
            if (GENERIC_PLAY_ENTITY_PATTERNS.any { it.matches(entity) }) return true

            val courtesy = TRAILING_COURTESY.firstOrNull { entity.endsWith(" $it") }
                ?: return false
            entity = entity.removeSuffix(" $courtesy").trimEnd()
        }
    }

    /**
     * "play <query>" → [AssistantCommand.PlayMusic].
     *
     * Generic noun-only requests are classified as [AssistantCommand.ResumeMusic]
     * before this matcher. A real query keeps the user's capitalization.
     */
    private fun parsePlayMusic(text: NormalizedText): AssistantCommand? {
        val phrase = text.normalized
        if (!phrase.startsWithWord("play")) return null

        val query = TextNormalizer.entityAfterPrefix(text, "play") ?: return null

        // "play the song X" / "play song X" / "play playlist X": the leading
        // article and media noun are command syntax, not part of the query.
        val trimmed = SONG_PREFIXES.fold(query) { entity, prefix ->
            if (entity.lowercase().startsWithWord(prefix)) {
                // Drop command syntax only when a non-empty query remains.
                stripLeadingPhrase(entity, prefix) ?: entity
            } else {
                entity
            }
        }

        if (trimmed.lowercase() in NON_ENTITIES) return null
        return AssistantCommand.PlayMusic(trimmed)
    }

    /**
     * Parse only the contracted whole-utterance conversion shapes. The captured
     * value is parsed as a number, but no unit calculation is performed here.
     */
    private fun parseUnitConversion(text: NormalizedText): AssistantCommand? {
        val phrase = unitConversionMatchable(text.entitySource)
        UNIT_CONVERSION_FORWARD.matchEntire(phrase)?.let { match ->
            return createConversionCommand(
                rawValue = match.groupValues[1],
                rawFrom = match.groupValues[2],
                rawTo = match.groupValues[3]
            )
        }

        UNIT_CONVERSION_HOW_MANY.matchEntire(phrase)?.let { match ->
            return createConversionCommand(
                rawValue = match.groupValues[2],
                rawFrom = match.groupValues[3],
                rawTo = match.groupValues[1]
            )
        }
        return null
    }

    private fun createConversionCommand(
        rawValue: String,
        rawFrom: String,
        rawTo: String
    ): AssistantCommand.ConvertUnit? {
        val value = rawValue.toDoubleOrNull()?.takeIf { it.isFinite() } ?: return null
        val from = UnitType.fromAlias(rawFrom) ?: return null
        val to = UnitType.fromAlias(rawTo) ?: return null
        return AssistantCommand.ConvertUnit(value, from, to)
    }

    /** Detect unsupported embedded note wording without stealing a real command. */
    private fun isEmbeddedNoteMention(text: NormalizedText): Boolean =
        NOTE_EMBEDDED_MENTION.containsMatchIn(text.normalized)

    /** Unsupported mentions are not allowed to fall through into another command rule. */
    private fun isEmbeddedCommunicationMention(text: NormalizedText): Boolean =
        COMMUNICATION_MENTION.containsMatchIn(text.normalized)

    /** Parse only the whole-utterance call and message forms. */
    private fun parseCommunication(text: NormalizedText): AssistantCommand? {
        val source = text.entitySource

        SEND_MESSAGE_TO.matchEntire(source)?.let { match ->
            val name = cleanContactName(match.groupValues[1])
            val message = match.groupValues[2].trim()
            if (name.isNotEmpty() && message.isNotEmpty()) {
                return AssistantCommand.SendMessage(name, message)
            }
        }

        TEXT_MESSAGE.matchEntire(source)?.let { match ->
            val name = cleanContactName(match.groupValues[1])
            val message = match.groupValues[2].trim()
            if (name.isNotEmpty() && message.isNotEmpty()) {
                return AssistantCommand.SendMessage(name, message)
            }
        }

        CALL_CONTACT.matchEntire(source)?.let { match ->
            val name = cleanContactName(match.groupValues[1])
            if (name.isNotEmpty() && parseCompoundTail(text) == null) {
                return AssistantCommand.CallContact(name)
            }
        }
        return null
    }

    private fun cleanContactName(rawName: String): String = rawName.trim()
        .trimEnd { character -> character in TextNormalizer.PUNCTUATION }
        .trim()
        .takeIf { TextNormalizer.toMatchable(it).isNotEmpty() }
        .orEmpty()

    /** Detect note intent while leaving storage and note text interpretation to the handler. */
    private fun parseNotes(text: NormalizedText): AssistantCommand? {
        if (text.normalized in NOTE_READ_PHRASES) return AssistantCommand.ReadNotes

        // Use the trimmed original, not the normalized view: case, punctuation,
        // and internal spacing are part of the note the user asked us to save.
        val source = text.original
        for (prefix in NOTE_SAVE_PREFIXES) {
            val match = prefix.find(source) ?: continue
            val noteText = source.substring(match.range.last + 1).trim()
            if (noteText.isNotEmpty()) return AssistantCommand.SaveNote(noteText)
        }
        return null
    }

    /** Normalize conversion wording without stripping decimal points or unit slashes. */
    private fun unitConversionMatchable(source: String): String =
        TextNormalizer.stripTrailingFillers(source)
            .lowercase()
            .trimEnd { it in TextNormalizer.PUNCTUATION }
            .map { character ->
                if (character in TextNormalizer.PUNCTUATION && character != '.') ' ' else character
            }
            .joinToString("")
            .replace(WHITESPACE, " ")
            .trim()

    /** Exact whole-utterance anchors for read-only V1.3 status questions. */
    private fun parseDeviceStatus(text: NormalizedText): AssistantCommand? = when (text.normalized) {
        "how much battery do i have",
        "what's my battery level" -> AssistantCommand.BatteryLevel

        "am i connected to the internet",
        "is wifi on" -> AssistantCommand.NetworkStatus

        "what time is it",
        "what's the time" -> AssistantCommand.CurrentTime

        "what's today's date",
        "what day is it" -> AssistantCommand.CurrentDate

        else -> null
    }

    private companion object {
        val NOTE_READ_PHRASES = setOf(
            "read my notes",
            "what are my notes",
            "read my notes back"
        )
        val NOTE_EMBEDDED_MENTION = Regex("""\b(?:note\s+that|remember\s+that)\b""")
        val NOTE_SAVE_PREFIXES = listOf(
            Regex("""^take\s+a\s+note\s*:\s*""", RegexOption.IGNORE_CASE),
            Regex("""^note\s+that(?=\s)""", RegexOption.IGNORE_CASE),
            Regex("""^take\s+a\s+note(?=\s)""", RegexOption.IGNORE_CASE),
            Regex("""^remember\s+that(?=\s)""", RegexOption.IGNORE_CASE)
        )
        val SEND_MESSAGE_TO = Regex(
            """^send\s+a\s+message\s+to\s+(.+?)\s+saying\s+(.+)$""",
            RegexOption.IGNORE_CASE
        )
        val TEXT_MESSAGE = Regex(
            """^(?:text|sms)\s+(\S+)\s+(.+)$""",
            RegexOption.IGNORE_CASE
        )
        val CALL_CONTACT = Regex("""^call\s+(.+)$""", RegexOption.IGNORE_CASE)
        val COMMUNICATION_MENTION = Regex(
            """\b(?:call|text|sms)\b|\b(?:send|sending)\s+a\s+message\b"""
        )
        val UNIT_CONVERSION_FORWARD = Regex(
            """(?:convert\s+)?(-?\d+(?:\.\d+)?)\s+(.+?)\s+(?:to|in)\s+(.+)"""
        )
        val UNIT_CONVERSION_HOW_MANY = Regex(
            """how many\s+(.+?)\s+is\s+(-?\d+(?:\.\d+)?)\s+(.+)"""
        )
        val WHITESPACE = Regex("\\s+")

        /** Words that can never be an entity on their own. */
        val NON_ENTITIES = setOf(
            "something", "anything", "nothing", "stuff", "it", "them",
            "a", "an", "the", "my", "your", "some", "please"
        )

        /** Everyday words that do not name an app when they follow "open". */
        val STOP_WORDS = setOf(
            "something", "anything", "nothing", "it", "them", "that", "this",
            "up", "down", "app", "apps", "settings"
        )

        /** Number-word tokens used to block malformed or mixed substring fallback. */
        val WORD_NUMBER = Regex(
            "\\b(zero|one|two|three|four|five|six|seven|eight|nine|ten|eleven|twelve|" +
                "thirteen|fourteen|fifteen|sixteen|seventeen|eighteen|nineteen|" +
                "twenty|thirty|forty|fifty|sixty|seventy|eighty|ninety|hundred)\\b"
        )

        val NUMBER_WORDS_BELOW_TWENTY = mapOf(
            "zero" to 0, "one" to 1, "two" to 2, "three" to 3, "four" to 4,
            "five" to 5, "six" to 6, "seven" to 7, "eight" to 8, "nine" to 9,
            "ten" to 10, "eleven" to 11, "twelve" to 12, "thirteen" to 13,
            "fourteen" to 14, "fifteen" to 15, "sixteen" to 16, "seventeen" to 17,
            "eighteen" to 18, "nineteen" to 19
        )
        val NUMBER_WORDS_UNITS = mapOf(
            "one" to 1, "two" to 2, "three" to 3, "four" to 4, "five" to 5,
            "six" to 6, "seven" to 7, "eight" to 8, "nine" to 9
        )
        val NUMBER_WORDS_TENS = mapOf(
            "twenty" to 20, "thirty" to 30, "forty" to 40, "fifty" to 50,
            "sixty" to 60, "seventy" to 70, "eighty" to 80, "ninety" to 90
        )

        val TORCH_ON_PATTERNS = listOf(
            Regex("""(?:turn|switch)\s+on\s+(?:the\s+)?(?:flashlight|torch)"""),
            Regex("""(?:turn|switch)\s+(?:the\s+)?(?:flashlight|torch)\s+on"""),
            Regex("""enable\s+(?:the\s+)?(?:flashlight|torch)"""),
            Regex("""(?:flashlight|torch)\s+on""")
        )
        val TORCH_OFF_PATTERNS = listOf(
            Regex("""(?:turn|switch)\s+off\s+(?:the\s+)?(?:flashlight|torch)"""),
            Regex("""(?:turn|switch)\s+(?:the\s+)?(?:flashlight|torch)\s+off"""),
            Regex("""disable\s+(?:the\s+)?(?:flashlight|torch)"""),
            Regex("""(?:flashlight|torch)\s+off""")
        )

        val WIFI_TOGGLE = Regex(
            """(?:(?:turn|switch)\s+(on|off)\s+(?:the\s+)?(?:wi[\s-]?fi|wireless)|""" +
                """(?:turn|switch)\s+(?:the\s+)?(?:wi[\s-]?fi|wireless)\s+(on|off)|""" +
                """(enable|disable)\s+(?:the\s+)?(?:wi[\s-]?fi|wireless)|""" +
                """(?:wi[\s-]?fi|wireless)\s+(on|off))"""
        )
        val BLUETOOTH_TOGGLE = Regex(
            """(?:(?:turn|switch)\s+(on|off)\s+(?:the\s+)?bluetooth|""" +
                """(?:turn|switch)\s+(?:the\s+)?bluetooth\s+(on|off)|""" +
                """(enable|disable)\s+(?:the\s+)?bluetooth|""" +
                """bluetooth\s+(on|off))"""
        )
        val LOCATION_TOGGLE = Regex(
            """(?:(?:turn|switch)\s+(on|off)\s+(?:the\s+)?location(?:\s+services?)?|""" +
                """(?:turn|switch)\s+(?:the\s+)?location(?:\s+services?)?\s+(on|off)|""" +
                """(enable|disable)\s+(?:the\s+)?location(?:\s+services?)?|""" +
                """location(?:\s+services?)?\s+(on|off))"""
        )

        val TIMER_PREFIX = Regex("""(?:set\s+(?:a\s+)?timer\s+for|timer\s+for)\s+(.+)""")
        val ALARM_PREFIX = Regex(
            """(?:set\s+(?:(?:a|an)\s+)?alarm\s+(?:for|at)|wake\s+me\s+at)\s+(.+)"""
        )
        val ALARM_ZERO_MINUTE_AM_PM = Regex("""(\d{1,2}):00\s*(am|pm)""")
        val ALARM_DIGIT_TIME = Regex("""(\d{1,2})(?::(\d{2}))?\s*(am|pm)?""")
        val ALARM_SPOKEN_HOUR = Regex("""(.+?)\s*(am|pm)""")
        val DURATION_PHRASE = Regex("""(.+?)\s+(seconds?|minutes?|hours?)""")

        val AUTO_ROTATE_TOGGLE = Regex(
            """(?:(?:turn|switch)\s+(on|off)\s+(?:the\s+)?auto[-\s]?rotate|""" +
                """(?:turn|switch)\s+(?:the\s+)?auto[-\s]?rotate\s+(on|off)|""" +
                """(enable|disable)\s+(?:the\s+)?auto[-\s]?rotate|""" +
                """auto[-\s]?rotate\s+(on|off))"""
        )
        val SCREEN_TIMEOUT_PATTERN = Regex(
            """(?:(?:set\s+)?(?:the\s+)?(?:screen\s+)?timeout(?:\s+(?:to|for))?)\s+(.+?)\s+(seconds?|minutes?|hours?)"""
        )
        val BRIGHTNESS_SET_PATTERN = Regex(
            """(?:(?:set|change)\s+)?(?:the\s+)?(?:screen\s+)?brightness(?:\s+level)?(?:\s+(?:to|at))?\s+(.+?)(?:\s+(?:percent|%)|%)?"""
        )
        val BRIGHTNESS_UP_PATTERNS = listOf(
            Regex("""(?:turn|switch)\s+up\s+(?:the\s+)?(?:screen\s+)?brightness"""),
            Regex("""(?:turn|switch)\s+(?:the\s+)?(?:screen\s+)?brightness\s+up"""),
            Regex("""(?:increase|raise|boost)\s+(?:the\s+)?(?:screen\s+)?brightness"""),
            Regex("""make\s+(?:the\s+)?screen\s+brighter"""),
            Regex("""brightness\s+up""")
        )
        val BRIGHTNESS_DOWN_PATTERNS = listOf(
            Regex("""(?:turn|switch)\s+down\s+(?:the\s+)?(?:screen\s+)?brightness"""),
            Regex("""(?:turn|switch)\s+(?:the\s+)?(?:screen\s+)?brightness\s+down"""),
            Regex("""(?:decrease|lower|reduce|dim)\s+(?:the\s+)?(?:screen\s+)?brightness"""),
            Regex("""make\s+(?:the\s+)?screen\s+dimmer"""),
            Regex("""brightness\s+down""")
        )

        val OPEN_VERBS = listOf("open", "launch", "start", "go to", "show")

        // Accepts "wifi", "wi-fi", "wi fi" and "wireless" — all four are said.
        val WIFI_SETTINGS = Regex("\\b(wi[\\s-]?fi|wireless)\\s+settings\\b")
        val BLUETOOTH_SETTINGS = Regex("\\b(bluetooth|bt)\\s+settings\\b")
        val BATTERY_SETTINGS = Regex("\\bbattery\\s+settings\\b")

        val MAPS_PHRASE = Regex("(open|launch|start)\\s+(the\\s+)?(google\\s+)?maps")

        val NAVIGATION_ANCHORS = listOf(
            "navigate to",
            "navigate",
            "directions to",
            "take me to",
            "drive me to",
            "route to",
            "route me to"
        )

        val SEARCH_ANCHORS = listOf(
            "search for",
            "search",
            "look for",
            "find"
        )

        val APP_PREFIXES = listOf("open", "launch", "start")

        val NORMAL_RING_PATTERNS = listOf(
            Regex("\\bnormal\\s+ring\\s+mode\\b"),
            Regex("\\b(turn|switch)\\s+(the\\s+)?ringtone\\s+(back\\s+)?on\\b"),
            Regex("\\b(turn\\s+off|disable|exit|stop)\\s+(the\\s+)?silent\\s+mode\\b"),
            Regex("\\b(turn\\s+off|disable)\\s+silent\\b")
        )

        val VIBRATE_PATTERNS = listOf(
            Regex("\\bvibrate\\s+mode\\b"),
            Regex("\\bturn\\s+on\\s+vibrate\\b"),
            Regex("\\bswitch\\s+to\\s+vibrate\\b")
        )

        /** Silent-mode phrasings that are unambiguous inside a longer sentence. */
        val ELABORATE_SILENT_PATTERNS = listOf(
            Regex("\\b(turn|switch)\\s+(the\\s+|my\\s+)?phone\\s+(to\\s+)?silent\\b"),
            Regex("\\b(turn|switch)\\s+(the\\s+|my\\s+)?phone\\s+(on\\s+)?silent\\b"),
            Regex("\\bput\\s+(the\\s+|my\\s+)?phone\\s+on\\s+silent\\b"),
            // PHASE P1.3: "turn on silent mode". Safe here because this stage is
            // only reached AFTER NORMAL_RING_PATTERNS, so the negation
            // "turn OFF silent mode" is already claimed and cannot be inverted.
            Regex("\\b(turn|switch)\\s+on\\s+silent\\s+mode\\b"),
            // PHASE P1.3: "turn my phone silent" — the "my" form the existing
            // patterns above did not cover.
            Regex("\\bturn\\s+my\\s+phone\\s+silent\\b")
        )

        /**
         * PHASE 6.5 (A3): whole-utterance unmute phrasings for the media stream.
         *
         * "turn the sound back on" is deliberately absent — it is genuinely
         * ambiguous between media and ringer (see docs/PHASE6.5.md), so it stays
         * [AssistantCommand.Unknown] rather than guessing and getting it wrong.
         */
        val UNMUTE_MEDIA_PATTERNS = listOf(
            Regex("unmute\\s+(the\\s+)?(media|music|audio|sound)"),
            // "sound" is deliberately NOT an option here: "turn the sound back on"
            // is genuinely ambiguous between media and ringer, so it stays
            // [AssistantCommand.Unknown] instead of guessing.
            Regex("turn\\s+(the\\s+)?(media|music|audio)\\s+(back\\s+)?on"),
            Regex("unmute\\s+(the\\s+)?volume")
        )

        /**
         * PHASE 6.5 (D6): stream qualifiers ARIA does not control.
         *
         * A phrase that names one of these must be refused, never redirected to
         * the media stream — silently changing the wrong stream is worse than
         * saying "I didn't understand that".
         */
        val UNSUPPORTED_STREAMS = setOf(
            "notification", "notifications",
            "call", "calls", "in-call",
            "voice", "system", "speaker"
        )

        /**
         * PHASE P1.2(c): trailing politeness removed from app names.
         *
         * WHY WITHOUT A COMMA HERE: app names are a closed vocabulary (the launcher
         * list), so a courtesy word is never part of a real name — unlike a song
         * title, which can be "Please Please Please". The WORD LIST is shared with
         * the normaliser so the two cannot drift.
         */
        val APP_TRAILING_COURTESY = TRAILING_COURTESY

        /** PHASE 6.5 (D10): app names that are really the settings screen. */
        val SETTINGS_APP_NAMES = setOf(
            "settings", "system settings", "the settings"
        )

        /** PHASE 6.5 (D10): sentence conjunctions that can join two commands. */
        val CONJUNCTION = Regex("\\b(and|then|also)\\b|,")

        /**
         * PHASE 6.5 (D10): verbs that open a command, used to spot a second
         * request in the tail of a sentence ("and turn off wifi").
         */
        val COMPOUND_ANCHORS = listOf(
            "turn", "open", "set", "play", "navigate", "mute", "unmute",
            "silence", "launch", "start", "find", "search", "increase",
            "decrease", "raise", "lower", "skip", "pause", "resume", "make"
        )

        val MUTE_MEDIA_PATTERNS = listOf(
            Regex("mute"),
            Regex("mute\\s+(the\\s+)?media"),
            Regex("(silence|mute)\\s+(the\\s+)?(media|music|audio|sound)"),
            Regex("mute\\s+(the\\s+)?volume")
        )

        val VOLUME_DOWN_PATTERNS = listOf(
            Regex("\\b(turn|bring|take)\\s+(the\\s+)?volume\\s+down\\b"),
            // PHASE P1.1 — the other word order. "turn DOWN the volume" puts the
            // direction before the noun, which the Phase 5 patterns only allowed
            // after it. ANCHORED (containsMatchIn), because the verb carries the
            // intent — this is not a bare direction word (see D4).
            Regex("\\b(turn|bring|take)\\s+down\\s+(the\\s+)?volume\\b"),
            Regex("\\bdown\\s+the\\s+volume\\b"),
            Regex("\\b(lower|decrease|reduce|drop)\\s+(the\\s+)?volume\\b"),
            Regex("\\bmake\\s+(it|the\\s+(phone|volume|music))\\s+(quieter|softer|lower)\\b"),
            Regex("\\bturn\\s+(it|the\\s+volume)\\s+down\\b"),
            Regex("\\bvolume\\s+down\\b"),
            Regex("\\b(decrease|reduce)\\s+(the\\s+)?(volume|sound)\\b")
        )

        /**
         * PHASE 6.5 (D4) — bare comparatives, **whole utterance only**.
         *
         * WHY A SEPARATE LIST: the previous `\bquieter\b` pattern was asked with
         * `containsMatchIn`, so any sentence containing the word changed the
         * volume. These are only ever tested with [Regex.matches], so "the movie
         * was louder than I expected" cannot match. "make it louder" is caught by
         * the anchored list above instead.
         */
        val BARE_VOLUME_DOWN = listOf(
            Regex("(quieter|softer|lower)(\\s+please)?")
        )

        val BARE_VOLUME_UP = listOf(
            Regex("(louder|higher)(\\s+please)?")
        )

        val VOLUME_UP_PATTERNS = listOf(
            Regex("\\b(turn|bring|take)\\s+(the\\s+)?volume\\s+up\\b"),
            // PHASE P1.1 — mirror of the line above; see VOLUME_DOWN_PATTERNS.
            Regex("\\b(turn|bring|take)\\s+up\\s+(the\\s+)?volume\\b"),
            Regex("\\bup\\s+the\\s+volume\\b"),
            Regex("\\b(raise|increase|boost)\\s+(the\\s+)?volume\\b"),
            Regex("\\bmake\\s+(it|the\\s+(phone|volume|music))\\s+(louder|higher)\\b"),
            Regex("\\bturn\\s+(it|the\\s+volume)\\s+up\\b"),
            Regex("\\bvolume\\s+up\\b"),
            Regex("\\b(increase|raise)\\s+(the\\s+)?(volume|sound)\\b")
        )

        /** "volume 30", "set ring volume to 40", "set the volume to 30 percent". */
        val VOLUME_LEVEL = Regex(
            "\\bvolume\\b(?:\\s+(?:of|to|at))?\\s*(-?\\d{1,4})\\b"
        )

        val SIGNED_INTEGER = Regex("-?\\d+")

        /** Captures an entire conventional phrase so a word-number tail cannot be dropped. */
        val VOLUME_WORD_LEVEL = Regex(
            "(?:set\\s+)?(?:the\\s+)?(?:(?:media|ring|ringer|alarm)\\s+)?" +
                "volume(?:\\s+(?:of|to|at))?\\s+(.+)"
        )

        /** Whole-utterance D2 grammar: "50 percent volume" or "set 50 percent volume". */
        val PERCENT_VOLUME_LEVEL = Regex("(?:set\\s+)?(.+?)\\s+percent\\s+volume")
        val PERCENT_VOLUME_LEVEL_PREFIX = Regex("^(?:set\\s+)?(.+?)\\s+percent\\s+volume(?:\\s|$)")

        private const val MEDIA_OBJECT = "(music|songs?|tracks?|playlists?|playback)"
        private const val PLAYABLE_OBJECT = "(music|songs?|tracks?|playlists?)"

        /** A noun-only play phrase is transport, not a search query. */
        val GENERIC_PLAY_PATTERNS = listOf(
            Regex("play\\s+(?:(?:some|the|a)\\s+)?$PLAYABLE_OBJECT")
        )

        /** The entity-only form lets the transport rule validate entitySource. */
        val GENERIC_PLAY_ENTITY_PATTERNS = listOf(
            Regex("(?:(?:some|the|a)\\s+)?$PLAYABLE_OBJECT")
        )

        val PAUSE_PATTERNS = listOf(
            Regex("pause"),
            Regex("pause\\s+(the\\s+)?$MEDIA_OBJECT"),
            Regex("stop\\s+(the\\s+)?$MEDIA_OBJECT")
        )

        val RESUME_PATTERNS = listOf(
            Regex("resume"),
            Regex("resume\\s+(the\\s+)?$MEDIA_OBJECT"),
            Regex("continue"),
            Regex("continue\\s+playing"),
            Regex("continue\\s+(the\\s+)?$MEDIA_OBJECT")
        )

        val NEXT_PATTERNS = listOf(
            // PHASE 6.5 (D5): explicit next-song/track phrases remain transport,
            // and the same nouns now cover music and playlists as well.
            Regex("play\\s+(the\\s+)?next\\s+$PLAYABLE_OBJECT"),
            Regex("next\\s+(the\\s+)?$PLAYABLE_OBJECT"),
            Regex("(skip|play)\\s+(this\\s+|the\\s+)?$PLAYABLE_OBJECT"),
            Regex("skip\\s+(this|the|to\\s+the)\\s+(next\\s+)?$PLAYABLE_OBJECT"),
            Regex("next"),
            // The whole-utterance rule means "I want to skip" remains Unknown.
            Regex("skip")
        )

        val PREVIOUS_PATTERNS = listOf(
            // PHASE 6.5 (D5): previous/last-song and track rules are unchanged in
            // shape; the transport vocabulary is shared across all media nouns.
            Regex("play\\s+(the\\s+)?previous\\s+$PLAYABLE_OBJECT"),
            Regex("play\\s+(the\\s+)?last\\s+$PLAYABLE_OBJECT"),
            Regex("previous\\s+(the\\s+)?$PLAYABLE_OBJECT"),
            Regex("(go\\s+)?back\\s+(one\\s+)?$PLAYABLE_OBJECT"),
            Regex("go\\s+back"),
            Regex("last\\s+$PLAYABLE_OBJECT"),
            Regex("replay\\s+(the\\s+)?(previous|last)\\s+$PLAYABLE_OBJECT"),
            Regex("previous")
        )

        /**
         * Leading media-noun syntax inside a play query, longest first.
         *
         * A noun-only phrase was already consumed as generic playback above; when
         * a real entity follows, remove the syntax and preserve the entity text.
         * "the" alone is NOT stripped: "play the Beatles" keeps its name.
         */
        val SONG_PREFIXES = listOf(
            "some playlists",
            "some playlist",
            "the playlists",
            "the playlist",
            "some songs",
            "some song",
            "the songs",
            "the song",
            "some tracks",
            "some track",
            "the tracks",
            "the track",
            "some music",
            "the music",
            "playlists",
            "playlist",
            "songs",
            "song",
            "tracks",
            "track",
            "some",
            "a"
        ).sortedByDescending { it.length }

        /** True when [word] appears anywhere as a whole word. */
        fun String.containsWord(word: String): Boolean =
            Regex("\\b${Regex.escape(word)}\\b").containsMatchIn(this)

        /** True when [word] is the last whole word (Phase 6.5, D3 "… app"). */
        fun String.endsWithWord(word: String): Boolean =
            Regex("\\b${Regex.escape(word)}\\s*$").containsMatchIn(this)
    }
}
