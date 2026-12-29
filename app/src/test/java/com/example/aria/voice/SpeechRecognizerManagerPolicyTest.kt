package com.example.aria.voice

import com.example.aria.DEFAULT_LANGUAGE_TAG
import com.example.aria.LanguageSettings
import com.example.aria.PERSIAN_LANGUAGE_TAG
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

    @Test
    fun `selected recognition language is written without changing the default`() {
        val persianExtras = mutableMapOf<String, String>()
        val defaultExtras = mutableMapOf<String, String>()

        putSpeechLanguageExtra(PERSIAN_LANGUAGE_TAG) { key, value ->
            persianExtras[key] = value
        }
        putSpeechLanguageExtra { key, value -> defaultExtras[key] = value }

        assertEquals(PERSIAN_LANGUAGE_TAG, persianExtras[RecognizerIntent.EXTRA_LANGUAGE])
        assertEquals(DEFAULT_LANGUAGE_TAG, defaultExtras[RecognizerIntent.EXTRA_LANGUAGE])
    }

    @Test
    fun `session language is captured once per start and reused by fallback`() {
        val settings = LanguageSettings()
        val session = RecognitionSessionLanguage(
            fixedLanguageTag = DEFAULT_LANGUAGE_TAG,
            provider = settings::current
        )

        assertEquals(DEFAULT_LANGUAGE_TAG, session.current)
        session.captureForStart()
        assertEquals(DEFAULT_LANGUAGE_TAG, session.current)

        settings.setLanguageTag(PERSIAN_LANGUAGE_TAG)
        assertEquals(
            "changing the provider must not change an active session",
            DEFAULT_LANGUAGE_TAG,
            session.current
        )

        session.captureForStart()
        assertEquals(PERSIAN_LANGUAGE_TAG, session.current)
    }
}
