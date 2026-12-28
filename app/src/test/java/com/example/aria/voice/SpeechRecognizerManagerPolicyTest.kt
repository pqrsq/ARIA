package com.example.aria.voice

import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Test

class SpeechRecognizerManagerPolicyTest {

    @Test
    fun `recognizer choice prefers on-device only when api and availability allow it`() {
        data class Case(
            val description: String,
            val sdkInt: Int,
            val onDeviceAvailable: Boolean,
            val expected: RecognizerChoice
        )

        listOf(
            Case(
                "API below 31 uses system even if on-device reports available",
                30,
                true,
                RecognizerChoice.SYSTEM
            ),
            Case(
                "API 31 without on-device availability uses system",
                31,
                false,
                RecognizerChoice.SYSTEM
            ),
            Case(
                "API 31 with on-device availability uses on-device",
                31,
                true,
                RecognizerChoice.ON_DEVICE
            ),
            Case(
                "newer API with on-device availability uses on-device",
                35,
                true,
                RecognizerChoice.ON_DEVICE
            )
        ).forEach { case ->
            assertEquals(
                case.description,
                case.expected,
                chooseRecognizer(case.sdkInt, case.onDeviceAvailable)
            )
        }
    }

    @Test
    fun `non-cancel client error maps to generic unexpected speech failure`() {
        assertEquals(SpeechError.UNKNOWN, speechErrorFromPlatformCode(SpeechRecognizer.ERROR_CLIENT))
    }

    @Test
    fun `language capability errors have truthful typed mappings on every API level`() {
        assertEquals(SpeechError.LANGUAGE_NOT_SUPPORTED, speechErrorFromPlatformCode(12))
        assertEquals(SpeechError.LANGUAGE_UNAVAILABLE, speechErrorFromPlatformCode(13))
        assertEquals(SpeechError.NO_MATCH, speechErrorFromPlatformCode(SpeechRecognizer.ERROR_NO_MATCH))
        assertEquals(SpeechError.SPEECH_TIMEOUT, speechErrorFromPlatformCode(SpeechRecognizer.ERROR_SPEECH_TIMEOUT))
        assertEquals(SpeechError.AUDIO, speechErrorFromPlatformCode(SpeechRecognizer.ERROR_AUDIO))
        assertEquals(SpeechError.NETWORK, speechErrorFromPlatformCode(SpeechRecognizer.ERROR_NETWORK))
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
