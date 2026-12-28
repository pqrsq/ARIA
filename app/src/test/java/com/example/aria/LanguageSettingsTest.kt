package com.example.aria

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class LanguageSettingsTest {

    @Test
    fun `release default is English and the debug override is in memory`() {
        val settings = LanguageSettings()
        assertEquals(DEFAULT_LANGUAGE_TAG, settings.current())

        settings.setLanguageTag(PERSIAN_LANGUAGE_TAG)
        assertEquals(PERSIAN_LANGUAGE_TAG, settings.current())
        assertEquals(DEFAULT_LANGUAGE_TAG, LanguageSettings().current())
    }

    @Test
    fun `unsupported tags are rejected`() {
        assertThrows(IllegalArgumentException::class.java) {
            LanguageSettings().setLanguageTag("de-DE")
        }
    }
}
