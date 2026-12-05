package com.example.aria.command

import org.junit.Assert.assertNotNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * PHASE 5 tests — the rule-based parser, in plain JUnit.
 *
 * Grouped by the contract they pin: what must match, what must NOT match, and
 * what must reach the command untouched (entities, capitalisation, numbers).
 * The negative tests are the important half: this parser would rather return
 * [AssistantCommand.Unknown] than guess, so "must be Unknown" is a real
 * requirement, not an absence of testing.
 *
 * No device, no Android, no mocking — the parser is pure.
 */
class RuleBasedCommandParserTest {

    private val parser: CommandParser = RuleBasedCommandParser()

    /** Asserts the parser returns [expected] exactly. */
    private fun assertParses(input: String, expected: AssistantCommand) {
        assertEquals("Parsing \"$input\"", expected, parser.parse(input))
    }

    /** Asserts the parser declines to interpret [input], keeping the raw text. */
    private fun assertUnknown(input: String) {
    val result = parser.parse(input)
    val unknown = result as? AssistantCommand.Unknown
    assertNotNull("\"$input\" should be Unknown, was $result", unknown)
    assertEquals("Unknown must keep the raw text", input, unknown!!.rawText)
}

    // ═════════════════════════════════════════════════════════════════════════
    // A. POSITIVE MATCHING — at least three variations per command family
    // ═════════════════════════════════════════════════════════════════════════

    // --- Volume direction ----------------------------------------------------

    @Test
    fun `turn the volume down variants all give VolumeDown`() {
        listOf(
            "turn the volume down",
            "lower the volume",
            "make it quieter",
            "turn it down",
            "volume down",
            "reduce the volume",
            "drop the volume"
        ).forEach { assertParses(it, AssistantCommand.VolumeDown) }
    }

    @Test
    fun `turn the volume up variants all give VolumeUp`() {
        listOf(
            "turn the volume up",
            "increase the volume",
            "make it louder",
            "turn it up",
            "volume up",
            "raise the volume",
            "boost the volume"
        ).forEach { assertParses(it, AssistantCommand.VolumeUp) }
    }

    @Test
    fun `make it quieter and louder are not confused`() {
        assertParses("make the phone quieter", AssistantCommand.VolumeDown)
        assertParses("make the phone louder", AssistantCommand.VolumeUp)
    }

    // --- Mute media ----------------------------------------------------------

    @Test
    fun `mute media variants`() {
        listOf(
            "mute",
            "mute the media",
            "silence the media",
            "mute the music",
            "mute the volume"
        ).forEach { assertParses(it, AssistantCommand.MuteMedia) }
    }

    // --- Set volume ----------------------------------------------------------

    @Test
    fun `set volume recognises the documented phrasings`() {
        assertParses("set the volume to 30 percent", AssistantCommand.SetVolume(30))
        assertParses("set volume to 30", AssistantCommand.SetVolume(30))
        assertParses("volume 30", AssistantCommand.SetVolume(30))
        assertParses("set media volume to 50", AssistantCommand.SetVolume(50))
    }

    @Test
    fun `volume level of zero and one hundred are accepted exactly`() {
        assertParses("volume 0", AssistantCommand.SetVolume(0))
        assertParses("volume 100", AssistantCommand.SetVolume(100))
    }

    // --- Music transport -----------------------------------------------------

    @Test
    fun `pause music variants`() {
        listOf(
            "pause", "pause the music", "pause the song", "pause the track",
            "pause the playlist", "stop the music", "stop the playlist"
        ).forEach { assertParses(it, AssistantCommand.PauseMusic) }
    }

    @Test
    fun `resume music variants`() {
        listOf(
            "resume", "resume the music", "resume the song", "resume the track",
            "resume the playlist", "continue", "continue playing", "continue the music",
            "continue the song", "continue the track", "continue the playlist"
        ).forEach { assertParses(it, AssistantCommand.ResumeMusic) }
    }

    @Test
    fun `bare play and noun-only play requests are generic transport`() {
        assertParses("play", AssistantCommand.ResumeMusic)
        listOf(
            "play music", "play the music", "play some music", "play song", "play songs",
            "play the song", "play a song", "play some song", "play some songs", "play track",
            "play tracks", "play the track", "play a track", "play some track", "play some tracks",
            "play playlist", "play playlists", "play the playlist", "play a playlist", "play some playlist",
            "play some playlists"
        ).forEach { assertParses(it, AssistantCommand.ResumeMusic) }
    }

    @Test
    fun `generic play transport respects entity source after courtesy normalization`() {
        assertParses("play please", AssistantCommand.ResumeMusic)
        assertParses("play music please", AssistantCommand.ResumeMusic)
        assertParses("play the song", AssistantCommand.ResumeMusic)
        assertParses("play hello please", AssistantCommand.PlayMusic("hello please"))
    }

    @Test
    fun `bare next or previous are transport requests`() {
        assertParses("next", AssistantCommand.NextTrack)
        assertParses("previous", AssistantCommand.PreviousTrack)
    }

    @Test
    fun `next track variants`() {
        listOf(
            "next song", "next track", "next music", "next playlist",
            "skip this song", "skip the track", "play next music", "play next song",
            "play next track", "play next playlist"
        ).forEach { assertParses(it, AssistantCommand.NextTrack) }
    }

    @Test
    fun `previous track variants`() {
        listOf(
            "previous song", "previous track", "previous music", "previous playlist",
            "go back", "last song", "play previous music", "play previous song",
            "play previous track", "play previous playlist"
        ).forEach { assertParses(it, AssistantCommand.PreviousTrack) }
    }

    @Test
    fun `transport words inside sentences remain unknown`() {
        listOf(
            "i want to play",
            "the app should resume",
            "we can continue later",
            "what comes next",
            "the previous one was better"
        ).forEach { assertUnknown(it) }
    }

    @Test
    fun `transport nouns are equivalent for pause resume next and previous`() {
        listOf("music", "song", "songs", "track", "tracks", "playlist", "playlists").forEach { noun ->
            assertParses("pause the $noun", AssistantCommand.PauseMusic)
            assertParses("resume the $noun", AssistantCommand.ResumeMusic)
            assertParses("continue the $noun", AssistantCommand.ResumeMusic)
            assertParses("next $noun", AssistantCommand.NextTrack)
            assertParses("previous $noun", AssistantCommand.PreviousTrack)
        }
    }

    // --- Sound modes ---------------------------------------------------------

    @Test
    fun `silent mode variants`() {
        listOf(
            "put my phone on silent",
            "silent mode",
            "turn my phone silent",
            "mute the phone",
            "silence the phone"
        ).forEach { assertParses(it, AssistantCommand.SilentMode) }
    }

    @Test
    fun `vibrate mode variants`() {
        listOf("turn on vibrate", "vibrate mode", "put my phone on vibrate", "switch to vibrate")
            .forEach { assertParses(it, AssistantCommand.VibrateMode) }
    }

    @Test
    fun `normal ring mode variants`() {
        listOf(
            "turn the ringtone back on",
            "normal ring mode",
            "turn off silent mode",
            "disable silent mode"
        ).forEach { assertParses(it, AssistantCommand.NormalRingMode) }
    }

    // --- Maps ----------------------------------------------------------------

    @Test
    fun `open maps variants`() {
        listOf("open maps", "open google maps", "launch maps", "open the maps")
            .forEach { assertParses(it, AssistantCommand.OpenMaps) }
    }

    @Test
    fun `location search variants`() {
        assertParses("find Starbucks", AssistantCommand.SearchLocation("Starbucks"))
        assertParses("search for Starbucks", AssistantCommand.SearchLocation("Starbucks"))
        assertParses("look for a coffee shop", AssistantCommand.SearchLocation("a coffee shop"))
        assertParses(
            "find the nearest gas station",
            AssistantCommand.SearchLocation("the nearest gas station")
        )
    }

    @Test
    fun `navigation variants`() {
        assertParses(
            "navigate to Berlin Central Station",
            AssistantCommand.NavigateTo("Berlin Central Station")
        )
        assertParses("take me to university", AssistantCommand.NavigateTo("university"))
        assertParses("directions to the airport", AssistantCommand.NavigateTo("the airport"))
        assertParses("drive me to the office", AssistantCommand.NavigateTo("the office"))
    }

    // --- Apps ----------------------------------------------------------------

    @Test
    fun `open app variants`() {
        assertParses("open YouTube", AssistantCommand.OpenApp("YouTube"))
        assertParses("launch YouTube", AssistantCommand.OpenApp("YouTube"))
        assertParses("start Instagram", AssistantCommand.OpenApp("Instagram"))
        assertParses("open Spotify", AssistantCommand.OpenApp("Spotify"))
    }

    @Test
    fun `open app strips the literal word app`() {
        assertParses("open app YouTube", AssistantCommand.OpenApp("YouTube"))
    }

    @Test
    fun `multi-word app names are accepted`() {
        assertParses("open Google Play", AssistantCommand.OpenApp("Google Play"))
    }

    // --- Settings ------------------------------------------------------------

    @Test
    fun `settings variants`() {
        assertParses("open settings", AssistantCommand.OpenSettings)
        assertParses("open the settings", AssistantCommand.OpenSettings)
        assertParses("open system settings", AssistantCommand.OpenSettings)
    }

    @Test
    fun `specific settings screens beat generic settings`() {
        assertParses("open Wi-Fi settings", AssistantCommand.OpenWifiSettings)
        assertParses("open wifi settings", AssistantCommand.OpenWifiSettings)
        assertParses("open wireless settings", AssistantCommand.OpenWifiSettings)
        assertParses("open Bluetooth settings", AssistantCommand.OpenBluetoothSettings)
        assertParses("open bluetooth settings", AssistantCommand.OpenBluetoothSettings)
        assertParses("open battery settings", AssistantCommand.OpenBatterySettings)
    }

    // --- V1.3 device status --------------------------------------------------

    @Test
    fun `device status phrases map to their dedicated commands`() {
        assertParses("how much battery do I have", AssistantCommand.BatteryLevel)
        assertParses("what's my battery level", AssistantCommand.BatteryLevel)
        assertParses("am I connected to the internet", AssistantCommand.NetworkStatus)
        assertParses("is wifi on", AssistantCommand.NetworkStatus)
        assertParses("what time is it", AssistantCommand.CurrentTime)
        assertParses("what's the time", AssistantCommand.CurrentTime)
        assertParses("what's today's date", AssistantCommand.CurrentDate)
        assertParses("what day is it", AssistantCommand.CurrentDate)
    }

    @Test
    fun `device status anchors must cover the whole utterance`() {
        listOf(
            "my battery is low",
            "tell me how much battery do I have",
            "I am connected to the internet",
            "what time is it in Milan",
            "today's date is sunny"
        ).forEach { assertUnknown(it) }
    }

    // --- V1.3 Package 2 unit conversion -------------------------------------

    @Test
    fun `unit conversion recognizes each whole utterance form`() {
        val metersToFeet = AssistantCommand.ConvertUnit(5.0, UnitType.METER, UnitType.FOOT)

        assertParses("convert 5 meters to feet", metersToFeet)
        assertParses("5 meters to feet", metersToFeet)
        assertParses("5 m in ft", metersToFeet)
        assertParses("how many feet is 5 meters", metersToFeet)
    }

    @Test
    fun `unit conversion preserves decimals and recognizes aliases`() {
        assertParses(
            "convert 12.5 km/h to mph",
            AssistantCommand.ConvertUnit(
                12.5,
                UnitType.KILOMETERS_PER_HOUR,
                UnitType.MILES_PER_HOUR
            )
        )
        assertParses(
            "how many degrees F is -40 degrees C",
            AssistantCommand.ConvertUnit(-40.0, UnitType.CELSIUS, UnitType.FAHRENHEIT)
        )
        assertParses(
            "convert 2500 mg to g",
            AssistantCommand.ConvertUnit(2500.0, UnitType.MILLIGRAM, UnitType.GRAM)
        )
    }

    @Test
    fun `unit conversion recognizes the supported unit aliases`() {
        fun command(from: UnitType, to: UnitType) = AssistantCommand.ConvertUnit(1.0, from, to)

        listOf(
            "1 mm to centimeters" to command(UnitType.MILLIMETER, UnitType.CENTIMETER),
            "1 cm to m" to command(UnitType.CENTIMETER, UnitType.METER),
            "1 km to meters" to command(UnitType.KILOMETER, UnitType.METER),
            "1 in to foot" to command(UnitType.INCH, UnitType.FOOT),
            "1 ft to yard" to command(UnitType.FOOT, UnitType.YARD),
            "1 mile to km" to command(UnitType.MILE, UnitType.KILOMETER),
            "1 mg to grams" to command(UnitType.MILLIGRAM, UnitType.GRAM),
            "1 g to kg" to command(UnitType.GRAM, UnitType.KILOGRAM),
            "1 kg to tonne" to command(UnitType.KILOGRAM, UnitType.TONNE),
            "1 oz to pound" to command(UnitType.OUNCE, UnitType.POUND),
            "1 celsius to fahrenheit" to command(UnitType.CELSIUS, UnitType.FAHRENHEIT),
            "1 °F in kelvin" to command(UnitType.FAHRENHEIT, UnitType.KELVIN),
            "1 km/h to mph" to command(UnitType.KILOMETERS_PER_HOUR, UnitType.MILES_PER_HOUR),
            "1 kmh to m/s" to command(UnitType.KILOMETERS_PER_HOUR, UnitType.METERS_PER_SECOND),
            "1 mph to ms" to command(UnitType.MILES_PER_HOUR, UnitType.METERS_PER_SECOND)
        ).forEach { (input, expected) -> assertParses(input, expected) }
    }

    @Test
    fun `unit conversion refuses unknown units and sentence mentions`() {
        listOf(
            "convert 5 meters to parsecs",
            "the note says convert 5 meters to feet",
            "do not convert 5 meters to feet",
            "convert 5 meters to feet tomorrow",
            "how many feet is 5 meters today",
            "convert .5 meters to feet",
            "convert 5. meters to feet",
            "convert five meters to feet",
            "convert 1e3 meters to feet",
            "convert +5 meters to feet"
        ).forEach { assertUnknown(it) }
    }

    // --- V1.3 Package 3 quick notes -----------------------------------------

    @Test
    fun `note save prefixes preserve the spoken remainder`() {
        assertParses(
            "note that Buy milk and bread.",
            AssistantCommand.SaveNote("Buy milk and bread.")
        )
        assertParses("take a note Call Mom", AssistantCommand.SaveNote("Call Mom"))
        assertParses(
            "take a note: Dentist at 4:30",
            AssistantCommand.SaveNote("Dentist at 4:30")
        )
        assertParses(
            "remember that Ask Sam about the trip",
            AssistantCommand.SaveNote("Ask Sam about the trip")
        )
    }

    @Test
    fun `note read phrases map to the read command`() {
        listOf("read my notes", "what are my notes", "read my notes back")
            .forEach { assertParses(it, AssistantCommand.ReadNotes) }
    }

    @Test
    fun `bare empty and embedded note phrases remain unknown`() {
        listOf(
            "note",
            "remember",
            "note that",
            "remember that",
            "take a note",
            "take a note:",
            "I note that Buy milk",
            "I note that turn the volume up",
            "I remember that Buy milk",
            "I remember that mute the phone"
        ).forEach { assertUnknown(it) }
    }

    @Test
    fun `note text may contain and but a second command is rejected`() {
        assertParses(
            "note that buy milk and bread",
            AssistantCommand.SaveNote("buy milk and bread")
        )
        assertEquals(
            "a second command is rejected rather than saved as note text",
            AssistantCommand.Rejected(RejectionReason.COMPOUND_SENTENCE),
            parser.parse("note that call dad and turn off wifi")
        )
    }

    // --- V1.3 Package 4 calls and SMS ---------------------------------------

    @Test
    fun `call anchor preserves the full contact name`() {
        assertParses("call Mom", AssistantCommand.CallContact("Mom"))
        assertParses("call John Smith", AssistantCommand.CallContact("John Smith"))
        assertParses("call Dr. Jane Smith", AssistantCommand.CallContact("Dr. Jane Smith"))
    }

    @Test
    fun `text sms and send-message forms preserve the message`() {
        assertParses(
            "text Alice I'm running late, see you at 5!",
            AssistantCommand.SendMessage("Alice", "I'm running late, see you at 5!")
        )
        assertParses(
            "sms Bob Call me when you arrive.",
            AssistantCommand.SendMessage("Bob", "Call me when you arrive.")
        )
        assertParses(
            "send a message to Jane Smith saying Meet me at 6:30.",
            AssistantCommand.SendMessage("Jane Smith", "Meet me at 6:30.")
        )
        assertParses(
            "text Alex turn the volume up and open maps",
            AssistantCommand.SendMessage("Alex", "turn the volume up and open maps")
        )
    }

    @Test
    fun `bare incomplete and embedded communication forms remain unknown`() {
        listOf(
            "call",
            "text",
            "sms",
            "text Alice",
            "sms Bob",
            "send a message",
            "send a message to",
            "send a message to Alice saying",
            "I want to call Alex",
            "I want to text Alex hello",
            "I am sending a message to Alex saying hello",
            "call Alex and turn the volume up"
        ).forEach { assertUnknown(it) }
    }

    // ═════════════════════════════════════════════════════════════════════════
    // B. NEGATIVE MATCHING — precision over recall
    // ═════════════════════════════════════════════════════════════════════════

    @Test
    fun `unrelated sentences are not commands`() {
        listOf(
            "tell me something interesting",
            "tell me about music",
            "turn it off",
            "do something",
            "make it better",
            "open something",
            "what is the weather",
            "i like this song"
        ).forEach { assertUnknown(it) }
    }

    @Test
    fun `other bare verbs are not commands`() {
        listOf("navigate", "search", "open", "turn", "volume").forEach {
            assertUnknown(it)
        }
    }

    @Test
    fun `blank input returns Unknown with an empty payload`() {
        // Contracted behaviour: Unknown("") for both, never " ".
        assertEquals(AssistantCommand.Unknown(""), parser.parse(""))
        assertEquals(AssistantCommand.Unknown(""), parser.parse("   "))
        assertEquals("", parser.parse("   ").let { (it as AssistantCommand.Unknown).rawText })
    }

    @Test
    fun `input that is only politeness has no command to find`() {
        assertEquals(AssistantCommand.Unknown(""), parser.parse("please"))
        assertEquals(AssistantCommand.Unknown(""), parser.parse("Hey Aria,"))
    }

    @Test
    fun `missing entities fall back to Unknown`() {
        listOf("navigate to", "take me to", "search for", "find", "look for").forEach {
            assertUnknown(it)
        }
    }

    @Test
    fun `go to alone is not navigation`() {
        // "go to X" is explicitly out of scope in the brief; a bare "go to" is
        // even less confident, so Unknown.
        assertUnknown("go to")
    }

    @Test
    fun `an entity made only of filler words is rejected`() {
        assertUnknown("find it")
        assertUnknown("navigate to something")
    }

    // ═════════════════════════════════════════════════════════════════════════
    // C. ENTITY PRESERVATION — capitalisation and internal whitespace survive
    // ═════════════════════════════════════════════════════════════════════════

    @Test
    fun `song titles keep their capitalisation`() {
        assertParses("play Shape of You", AssistantCommand.PlayMusic("Shape of You"))
        assertParses("Play Shape of You", AssistantCommand.PlayMusic("Shape of You"))
    }

    @Test
    fun `the song prefix is removed from a title`() {
        assertParses(
            "play the song Blinding Lights",
            AssistantCommand.PlayMusic("Blinding Lights")
        )
        assertParses("play song Blinding Lights", AssistantCommand.PlayMusic("Blinding Lights"))
    }

    @Test
    fun `app names keep their capitalisation after a wake word`() {
        assertParses("Hey Aria, open YouTube.", AssistantCommand.OpenApp("YouTube"))
        assertParses("Could you open Spotify?", AssistantCommand.OpenApp("Spotify"))
    }

    @Test
    fun `search queries keep their capitalisation`() {
        assertParses("find Starbucks", AssistantCommand.SearchLocation("Starbucks"))
        assertParses("search for Pizza Hut", AssistantCommand.SearchLocation("Pizza Hut"))
    }

    @Test
    fun `destinations keep their capitalisation and spacing`() {
        assertParses(
            "Navigate to Berlin Central Station",
            AssistantCommand.NavigateTo("Berlin Central Station")
        )
        assertParses(
            "Please take me to Milan Cathedral",
            AssistantCommand.NavigateTo("Milan Cathedral")
        )
    }

    @Test
    fun `multi-word song and playlist queries keep their entity text`() {
        // "my favorite song" and the title after a media-noun prefix are queries,
        // not noise: only the command prefix is removed.
        assertParses("play my favorite song", AssistantCommand.PlayMusic("my favorite song"))
        assertParses("play the song Blinding Lights", AssistantCommand.PlayMusic("Blinding Lights"))
        assertParses("play playlist Late Night", AssistantCommand.PlayMusic("Late Night"))
    }

    // ═════════════════════════════════════════════════════════════════════════
    // D. NUMERIC VOLUME AND STREAM SELECTION
    // ═════════════════════════════════════════════════════════════════════════

    @Test
    fun `volume above one hundred is rejected, not clamped`() {
        // PHASE 6.5 (D11) reversed the Phase 5 behaviour: clamping hid the fact
        // that the request was impossible, so it is refused with an explanation.
        assertParses(
            "volume 150",
            AssistantCommand.Rejected(RejectionReason.VOLUME_OUT_OF_RANGE)
        )
        assertParses(
            "set volume to 9999",
            AssistantCommand.Rejected(RejectionReason.VOLUME_OUT_OF_RANGE)
        )
    }

    @Test
    fun `negative volume is rejected, not clamped to zero`() {
        // Clamping to 0 would have muted the phone from a misheard number.
        assertParses(
            "volume -10",
            AssistantCommand.Rejected(RejectionReason.VOLUME_OUT_OF_RANGE)
        )
    }

    @Test
    fun `malformed volume values are Unknown`() {
        listOf("volume abc", "volume", "volume to", "set volume to", "volume !").forEach {
            assertUnknown(it)
        }
    }

    @Test
    fun `approved word-based volume numbers parse completely and malformed tails stay Unknown`() {
        // Phase 3 D1 replaces the former digits-only policy with a bounded grammar.
        assertParses("volume thirty", AssistantCommand.SetVolume(30, AudioStream.MEDIA))
        assertParses("set volume to fifty", AssistantCommand.SetVolume(50, AudioStream.MEDIA))
        assertParses("volume one hundred", AssistantCommand.SetVolume(100, AudioStream.MEDIA))

        // The new grammar must still refuse partial or unsupported word-number input.
        listOf("volume 2 five", "volume thirty five extra", "volume two hundred").forEach {
            assertUnknown(it)
        }
    }

    @Test
    fun `stream defaults to MEDIA`() {
        assertParses("set volume to 30", AssistantCommand.SetVolume(30, AudioStream.MEDIA))
        assertParses("volume 45", AssistantCommand.SetVolume(45, AudioStream.MEDIA))
        assertParses("set media volume to 50", AssistantCommand.SetVolume(50, AudioStream.MEDIA))
    }

    @Test
    fun `ring volume selects the RING stream`() {
        assertParses("set ring volume to 40", AssistantCommand.SetVolume(40, AudioStream.RING))
        assertParses("ringer volume 20", AssistantCommand.SetVolume(20, AudioStream.RING))
    }

    @Test
    fun `alarm volume selects the ALARM stream`() {
        assertParses("set alarm volume to 20", AssistantCommand.SetVolume(20, AudioStream.ALARM))
    }

    @Test
    fun `a parsed volume level is always inside the model's valid range`() {
        // PHASE 6.5 (D11): the model's `require` must never fire from speech, so
        // every volume utterance either yields an in-range SetVolume or a refusal.
        listOf("volume 0", "volume 100", "volume 150", "volume -5", "volume 777")
            .forEach { input ->
                val command = parser.parse(input)
                when (command) {
                    is AssistantCommand.SetVolume ->
                        assertTrue(
                            "Level ${command.percentage} out of range for \"$input\"",
                            command.percentage in 0..100
                        )

                    is AssistantCommand.Rejected -> Unit
                    else -> throw AssertionError("Expected SetVolume or Rejected for \"$input\", was $command")
                }
            }
    }

    // ═════════════════════════════════════════════════════════════════════════
    // E. NORMALISATION — case, spacing, punctuation, fillers, wake words
    // ═════════════════════════════════════════════════════════════════════════

    @Test
    fun `uppercase input matches`() {
        assertParses("PLEASE TURN THE VOLUME DOWN!!!", AssistantCommand.VolumeDown)
        assertParses("OPEN YOUTUBE", AssistantCommand.OpenApp("YOUTUBE"))
    }

    @Test
    fun `extra whitespace is irrelevant`() {
        assertParses("  turn   it   up  ", AssistantCommand.VolumeUp)
        assertParses("\tturn\nthe volume down\t", AssistantCommand.VolumeDown)
    }

    @Test
    fun `trailing and internal punctuation does not block a match`() {
        assertParses("turn the volume down.", AssistantCommand.VolumeDown)
        assertParses("Open maps!", AssistantCommand.OpenMaps)
        assertParses("pause the music?", AssistantCommand.PauseMusic)
    }

    @Test
    fun `politeness prefixes are ignored`() {
        listOf(
            "please turn the volume down",
            "could you turn the volume down",
            "can you please turn the volume down",
            "would you turn the volume down"
        ).forEach { assertParses(it, AssistantCommand.VolumeDown) }
    }

    @Test
    fun `wake words are ignored`() {
        assertParses("hey aria open settings", AssistantCommand.OpenSettings)
        assertParses("Aria, pause the music", AssistantCommand.PauseMusic)
        assertParses("Could you please open settings?", AssistantCommand.OpenSettings)
    }

    @Test
    fun `repeated fillers are all stripped`() {
        assertParses("please could you open settings", AssistantCommand.OpenSettings)
    }

    @Test
    fun `normalisation does not lowercase the extracted entity`() {
        val command = parser.parse("Please play Shape of You") as AssistantCommand.PlayMusic
        assertEquals("Shape of You", command.query)
        // Proof it is not merely equal ignoring case: the S is capital.
        assertTrue(command.query.first().isUpperCase())
    }

    // ═════════════════════════════════════════════════════════════════════════
    // F. PRIORITY AND CONFLICTS
    // ═════════════════════════════════════════════════════════════════════════

    @Test
    fun `open maps is never an app launch`() {
        assertParses("open maps", AssistantCommand.OpenMaps)
        assertParses("open google maps", AssistantCommand.OpenMaps)
        // A multi-word app name that is not the Maps phrase still launches the app.
        assertParses("open Google Play", AssistantCommand.OpenApp("Google Play"))
    }

    @Test
    fun `mute the phone versus mute the media`() {
        assertParses("mute the phone", AssistantCommand.SilentMode)
        assertParses("mute the media", AssistantCommand.MuteMedia)
        assertParses("mute the music", AssistantCommand.MuteMedia)
    }

    @Test
    fun `specific settings always win over generic settings`() {
        assertParses("open Wi-Fi settings", AssistantCommand.OpenWifiSettings)
        assertParses("open settings", AssistantCommand.OpenSettings)
    }

    @Test
    fun `specific settings are never app launches`() {
        listOf(
            "open battery settings",
            "open bluetooth settings",
            "open wifi settings"
        ).forEach { input ->
            val command = parser.parse(input)
            assertTrue("$input must not be OpenApp, was $command", command !is AssistantCommand.OpenApp)
        }
    }

    @Test
    fun `navigate to a place is navigation, find a place is search`() {
        assertParses("navigate to Starbucks", AssistantCommand.NavigateTo("Starbucks"))
        assertParses("find Starbucks", AssistantCommand.SearchLocation("Starbucks"))
        assertParses("find the airport", AssistantCommand.SearchLocation("the airport"))
        assertParses("directions to the airport", AssistantCommand.NavigateTo("the airport"))
    }

    @Test
    fun `silent mode is not stolen by volume or media rules`() {
        assertParses("silent mode", AssistantCommand.SilentMode)
        assertParses("turn the volume down", AssistantCommand.VolumeDown)
    }

    @Test
    fun `ringtone and volume commands stay separate`() {
        // A ring-volume request must reach SetVolume(RING), never a sound mode.
        assertParses("set ring volume to 40", AssistantCommand.SetVolume(40, AudioStream.RING))
        assertParses("turn the ringtone back on", AssistantCommand.NormalRingMode)
    }

    // ═════════════════════════════════════════════════════════════════════════
    // V1.2 PACKAGE 2 — device capabilities, whole-utterance only
    // ═════════════════════════════════════════════════════════════════════════

    @Test
    fun `flashlight and torch commands require an explicit whole-utterance toggle`() {
        listOf(
            "turn on the flashlight" to AssistantCommand.SetTorch(true),
            "turn off the flashlight" to AssistantCommand.SetTorch(false),
            "switch the torch on" to AssistantCommand.SetTorch(true),
            "torch off" to AssistantCommand.SetTorch(false)
        ).forEach { (input, expected) -> assertParses(input, expected) }

        listOf(
            "the flashlight is off",
            "I might turn on the flashlight later",
            "don't turn on the torch"
        ).forEach(::assertUnknown)
    }

    @Test
    fun `alarm parsing preserves explicit time and converts am pm without guessing`() {
        assertParses("set an alarm for 7", AssistantCommand.SetAlarm(7, 0))
        assertParses("set an alarm for 7 am", AssistantCommand.SetAlarm(7, 0))
        assertParses("set an alarm for 7:00 am", AssistantCommand.SetAlarm(7, 0))
        assertParses("set an alarm for 7 pm", AssistantCommand.SetAlarm(19, 0))
        assertParses("set an alarm for seven pm", AssistantCommand.SetAlarm(19, 0))
        assertParses("wake me at 6:30", AssistantCommand.SetAlarm(6, 30))
        assertParses("wake me at 7:00 pm", AssistantCommand.SetAlarm(19, 0))
        assertParses("wake me at 12:05 am", AssistantCommand.SetAlarm(0, 5))
        assertParses("wake me at 12:05 pm", AssistantCommand.SetAlarm(12, 5))
    }

    @Test
    fun `timer parsing accepts bounded digits and spoken durations`() {
        assertParses("set a timer for 10 minutes", AssistantCommand.SetTimer(600))
        assertParses("set a timer for ten minutes", AssistantCommand.SetTimer(600))
        assertParses("set timer for 30 seconds", AssistantCommand.SetTimer(30))
        assertParses("set a timer for 2 hours", AssistantCommand.SetTimer(7_200))
    }

    @Test
    fun `connectivity toggles parse as handoff commands and stay whole utterance`() {
        assertParses("turn on Wi-Fi", AssistantCommand.SetWifiEnabled(true))
        assertParses("turn the wifi off", AssistantCommand.SetWifiEnabled(false))
        assertParses("disable bluetooth", AssistantCommand.SetBluetoothEnabled(false))
        assertParses("turn Bluetooth on", AssistantCommand.SetBluetoothEnabled(true))
        assertParses("enable location", AssistantCommand.SetLocationEnabled(true))
        assertParses("turn off location", AssistantCommand.SetLocationEnabled(false))

        listOf(
            "Wi-Fi is off",
            "I will turn on Bluetooth tomorrow",
            "do not turn off location"
        ).forEach(::assertUnknown)
    }

    @Test
    fun `brightness level adjustment auto rotate and timeout use anchored forms`() {
        assertParses("set brightness to 40 percent", AssistantCommand.SetBrightness(40))
        assertParses("brightness level 55", AssistantCommand.SetBrightness(55))
        assertParses("turn up the brightness", AssistantCommand.AdjustBrightness(BrightnessDirection.UP))
        assertParses("decrease screen brightness", AssistantCommand.AdjustBrightness(BrightnessDirection.DOWN))
        assertParses("turn on auto-rotate", AssistantCommand.SetAutoRotateEnabled(true))
        assertParses("disable auto rotate", AssistantCommand.SetAutoRotateEnabled(false))
        assertParses("set screen timeout to 5 minutes", AssistantCommand.SetScreenTimeout(300_000))
        assertParses("set the screen timeout for thirty seconds", AssistantCommand.SetScreenTimeout(30_000))

        listOf(
            "the screen is bright",
            "auto-rotate should be off",
            "set brightness to 140 percent",
            "set screen timeout to 0 minutes"
        ).forEach(::assertUnknown)
    }

    @Test
    fun `compound capability requests are rejected rather than half executed`() {
        assertParses(
            "turn on the flashlight and set an alarm for 7",
            AssistantCommand.Rejected(RejectionReason.COMPOUND_SENTENCE)
        )
        assertParses(
            "set screen timeout to 5 minutes then turn off Wi-Fi",
            AssistantCommand.Rejected(RejectionReason.COMPOUND_SENTENCE)
        )
    }

    // ═════════════════════════════════════════════════════════════════════════
    // G. PURITY AND FULL PIPELINE
    // ═════════════════════════════════════════════════════════════════════════

    @Test
    fun `parsing is deterministic`() {
        val first = parser.parse("turn the volume down")
        repeat(20) {
            assertEquals(first, parser.parse("turn the volume down"))
        }
    }

    @Test
    fun `the parser is stateless across different inputs`() {
        // Order must not matter: a previous parse cannot influence the next one.
        val a = parser.parse("open YouTube")
        parser.parse("volume 40")
        parser.parse("navigate to Rome")
        assertEquals(a, parser.parse("open YouTube"))
    }

    @Test
    fun `unknown echoes the original text including its case and punctuation`() {
        val input = "Tell me Something Interesting!"
        val command = parser.parse(input)
        assertEquals(AssistantCommand.Unknown(input), command)
    }

    @Test
    fun `full pipeline - speech to command`() {
        // The integration-style check the phase asks for: recogniser text in,
        // typed command out. The real ViewModel is deliberately NOT involved.
        val parser = RuleBasedCommandParser()

        assertEquals(
            AssistantCommand.VolumeDown,
            parser.parse("Turn the volume down")
        )
        assertEquals(
            AssistantCommand.OpenApp("YouTube"),
            parser.parse("Hey Aria, open YouTube.")
        )
        assertEquals(
            AssistantCommand.SetVolume(40, AudioStream.RING),
            parser.parse("set ring volume to 40")
        )
    }
}
