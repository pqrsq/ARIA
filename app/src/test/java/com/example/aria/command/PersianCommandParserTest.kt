package com.example.aria.command

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PersianCommandParserTest {

    private val parser = PersianCommandParser()

    private fun assertParses(input: String, expected: AssistantCommand) {
        assertEquals("Parsing \"$input\"", expected, parser.parse(input))
    }

    private fun assertUnknown(input: String) {
        val result = parser.parse(input)
        assertTrue("Expected Unknown for \"$input\", was $result", result is AssistantCommand.Unknown)
        assertEquals(input, (result as AssistantCommand.Unknown).rawText)
    }

    @Test
    fun `measured actionable Persian utterances return the existing command types`() {
        val cases = listOf(
            "صدا رو زیاد کن" to AssistantCommand.VolumeUp,
            "صدا رو کم کن" to AssistantCommand.VolumeDown,
            "گوشی رو سایلنت کن" to AssistantCommand.SilentMode,
            "چراغ قوه رو روشن کن" to AssistantCommand.SetTorch(true),
            "چراغ قوه رو خاموش کن" to AssistantCommand.SetTorch(false),
            "کروم رو باز کن" to AssistantCommand.OpenApp("chrome"),
            "ساعت چنده" to AssistantCommand.CurrentTime,
            "باتری چقدره" to AssistantCommand.BatteryLevel,
            "آهنگ رو پخش کن" to AssistantCommand.ResumeMusic,
            "آهنگ بعدی" to AssistantCommand.NextTrack,
            "صدا رو سی و پنج درصد کن" to AssistantCommand.SetVolume(35)
        )
        cases.forEach { (input, expected) -> assertParses(input, expected) }
    }

    @Test
    fun `Persian digits are normalized before volume parsing`() {
        assertEquals("35", normalizePersianDigits("۳۵"))
        assertEquals("35", normalizePersianDigits("35"))
        assertParses("صدا رو ۳۵ درصد کن", AssistantCommand.SetVolume(35))
        assertParses("صدا رو 35 درصد کن", AssistantCommand.SetVolume(35))
    }

    @Test
    fun `spoken Persian tens and units produce the requested volume`() {
        assertParses("صدا رو سی و پنج درصد کن", AssistantCommand.SetVolume(35))
        assertParses("صدا رو بیست و یک درصد کن", AssistantCommand.SetVolume(21))
    }

    @Test
    fun `unknown utterances preserve their raw text`() {
        listOf("سلام", "yes", "صدا رو نامعلوم کن").forEach(::assertUnknown)
    }

    @Test
    fun `consent words are not standalone commands`() {
        // The existing gate resolver owns these words only while a gate is open.
        assertUnknown("بله")
        assertUnknown("لغو")
    }

    @Test
    fun `out of range numeric volume is rejected rather than clamped`() {
        assertEquals(
            AssistantCommand.Rejected(RejectionReason.VOLUME_OUT_OF_RANGE),
            parser.parse("صدا رو ۱۰۱ درصد کن")
        )
    }
}
