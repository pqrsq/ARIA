package com.example.aria.voice

import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Test

class SpeechRecognizerManagerPolicyTest {

    @Test
    fun `non-cancel client error maps to generic unexpected speech failure`() {
        assertEquals(SpeechError.UNKNOWN, speechErrorFromPlatformCode(SpeechRecognizer.ERROR_CLIENT))
    }

    @Test
    fun `captured recognition intent language remains en-US for English and non-English locales`() {
        val originalLocale = Locale.getDefault()
        try {
            listOf(Locale.US, Locale.forLanguageTag("it-IT")).forEach { deviceLocale ->
                Locale.setDefault(deviceLocale)
                val capturedExtras = mutableMapOf<String, String>()

                putSpeechLanguageExtra { key, value -> capturedExtras[key] = value }

                assertEquals(
                    "Recognition language under device locale $deviceLocale",
                    "en-US",
                    capturedExtras[RecognizerIntent.EXTRA_LANGUAGE]
                )
            }
        } finally {
            Locale.setDefault(originalLocale)
        }
    }
}
