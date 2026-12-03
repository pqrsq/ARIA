package com.example.aria.command

import com.example.aria.actions.ActionMessages
import com.example.aria.actions.RejectionMessages
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Owner-approved V1.1 Phase 3 parser decisions, isolated from Android and execution. */
class Phase3ParserDecisionTest {

    private val parser = RuleBasedCommandParser()

    private fun assertParses(input: String, expected: AssistantCommand) {
        assertEquals("Parsing \"$input\"", expected, parser.parse(input))
    }

    private fun assertUnknown(input: String) {
        val actual = parser.parse(input)
        assertTrue(
            "Expected Unknown for \"$input\", was $actual",
            actual is AssistantCommand.Unknown
        )
        assertEquals("Unknown must retain the raw utterance", AssistantCommand.Unknown(input), actual)
    }

    private fun numberWords(value: Int): String {
        require(value in 0..199)
        val belowTwenty = listOf(
            "zero", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine",
            "ten", "eleven", "twelve", "thirteen", "fourteen", "fifteen", "sixteen", "seventeen",
            "eighteen", "nineteen"
        )
        val tens = listOf(
            "", "", "twenty", "thirty", "forty", "fifty", "sixty", "seventy", "eighty", "ninety"
        )
        return when {
            value < 20 -> belowTwenty[value]
            value < 100 -> tens[value / 10] +
                if (value % 10 == 0) "" else " ${belowTwenty[value % 10]}"
            value == 100 -> "one hundred"
            else -> "one hundred and ${numberWords(value - 100)}"
        }
    }

    private fun assertVolumeRejected(input: String) {
        val expected = AssistantCommand.Rejected(RejectionReason.VOLUME_OUT_OF_RANGE)
        val actual = parser.parse(input)
        assertEquals("Out-of-range volume must be refused: $input", expected, actual)
        assertEquals("Volume must be between 0 and 100 percent.", ActionMessages.VOLUME_OUT_OF_RANGE)
        assertEquals(
            ActionMessages.VOLUME_OUT_OF_RANGE,
            RejectionMessages.forReason(RejectionReason.VOLUME_OUT_OF_RANGE)
        )
    }

    @Test
    fun `bounded word numbers have the same media-volume meaning as digits`() {
        val equivalentInputs = listOf(
            Triple("volume zero", "volume 0", AssistantCommand.SetVolume(0, AudioStream.MEDIA)),
            Triple("volume thirty", "volume 30", AssistantCommand.SetVolume(30, AudioStream.MEDIA)),
            Triple("volume thirty five", "volume 35", AssistantCommand.SetVolume(35, AudioStream.MEDIA)),
            Triple("volume twenty five", "volume 25", AssistantCommand.SetVolume(25, AudioStream.MEDIA)),
            Triple("volume one hundred", "volume 100", AssistantCommand.SetVolume(100, AudioStream.MEDIA))
        )

        equivalentInputs.forEach { (wordInput, digitInput, expected) ->
            assertParses(wordInput, expected)
            assertEquals("Word/digit parity for $wordInput", parser.parse(digitInput), parser.parse(wordInput))
        }
        (0..199).forEach { value ->
            val wordInput = "volume ${numberWords(value)}"
            assertEquals(
                "Every fully parsed word number in 0..199 must match its digit equivalent: $wordInput",
                parser.parse("volume $value"),
                parser.parse(wordInput)
            )
        }
        assertParses("set volume to thirty five", AssistantCommand.SetVolume(35, AudioStream.MEDIA))
        assertParses("set ring volume to thirty five", AssistantCommand.SetVolume(35, AudioStream.RING))
    }

    @Test
    fun `word numbers above the accepted level use the same exact refusal as digits`() {
        listOf(
            "volume one hundred and one" to "volume 101",
            "volume one hundred and twenty" to "volume 120",
            "volume one hundred and ninety nine" to "volume 199"
        ).forEach { (wordInput, digitInput) ->
            assertVolumeRejected(wordInput)
            assertEquals("Word/digit refusal parity for $wordInput", parser.parse(digitInput), parser.parse(wordInput))
        }
    }

    @Test
    fun `unparsed and mixed word-number tails never partially set volume`() {
        listOf(
            "volume 2 five",
            "volume thirty five extra",
            "volume one hundred and zero",
            "volume one hundred and",
            "volume two hundred"
        ).forEach(::assertUnknown)
    }

    @Test
    fun `percent-before-volume order accepts only complete supported utterances`() {
        assertParses("50 percent volume", AssistantCommand.SetVolume(50, AudioStream.MEDIA))
        assertParses("set 50 percent volume", AssistantCommand.SetVolume(50, AudioStream.MEDIA))
        assertParses("fifty percent volume", AssistantCommand.SetVolume(50, AudioStream.MEDIA))
        assertParses("set one hundred percent volume", AssistantCommand.SetVolume(100, AudioStream.MEDIA))
    }

    @Test
    fun `percent-before-volume out-of-range values use the standard refusal`() {
        assertVolumeRejected("101 percent volume")
        assertVolumeRejected("120 percent volume")
    }

    @Test
    fun `percent-before-volume with trailing command noise is not partially executed`() {
        assertUnknown("50 percent volume please turn on wifi")
        assertUnknown("50 percent volume extra")
    }

    @Test
    fun `normal mode is accepted only as the whole utterance`() {
        assertParses("normal mode", AssistantCommand.NormalRingMode)
    }

    @Test
    fun `normal mode inside a sentence is not an action`() {
        assertUnknown("normal mode is better")
    }

    @Test
    fun `find my location stays a non-action`() {
        assertUnknown("find my location")
    }

    @Test
    fun `comma-only courtesy preserves song titles and open-vocabulary entities`() {
        assertParses("play Please Please Please", AssistantCommand.PlayMusic("Please Please Please"))
        assertParses("find Starbucks please", AssistantCommand.SearchLocation("Starbucks please"))
        assertParses("find Starbucks, please", AssistantCommand.SearchLocation("Starbucks"))
        // The closed-vocabulary app-name courtesy rule remains intentionally different.
        assertParses("open chrome please", AssistantCommand.OpenApp("chrome"))
    }
}
