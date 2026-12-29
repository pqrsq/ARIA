package com.example.aria.command

import com.example.aria.DEFAULT_LANGUAGE_TAG
import com.example.aria.LanguageSettings
import com.example.aria.PERSIAN_LANGUAGE_TAG
import org.junit.Assert.assertEquals
import org.junit.Test

class LanguageAwareCommandParserTest {

    @Test
    fun `default provider keeps the existing English parser`() {
        val parser = LanguageAwareCommandParser()
        assertEquals(AssistantCommand.VolumeUp, parser.parse("turn the volume up"))
        assertEquals(
            AssistantCommand.Unknown("صدا رو زیاد کن"),
            parser.parse("صدا رو زیاد کن")
        )
    }

    @Test
    fun `provider selects Persian and English only for their active language`() {
        val settings = LanguageSettings()
        val parser = LanguageAwareCommandParser(languageTagProvider = settings::current)

        settings.setLanguageTag(PERSIAN_LANGUAGE_TAG)
        assertEquals(AssistantCommand.VolumeUp, parser.parse("صدا رو زیاد کن"))
        assertEquals(AssistantCommand.Unknown("turn the volume up"), parser.parse("turn the volume up"))

        settings.setLanguageTag(DEFAULT_LANGUAGE_TAG)
        assertEquals(AssistantCommand.VolumeUp, parser.parse("turn the volume up"))
        assertEquals(AssistantCommand.Unknown("صدا رو زیاد کن"), parser.parse("صدا رو زیاد کن"))
    }
}
