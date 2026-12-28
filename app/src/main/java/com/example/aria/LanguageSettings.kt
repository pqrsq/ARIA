package com.example.aria

/** Recognition and presentation language tags supported by Persian Phase 1. */
const val DEFAULT_LANGUAGE_TAG: String = "en-US"
const val PERSIAN_LANGUAGE_TAG: String = "fa-IR"
val SUPPORTED_LANGUAGE_TAGS: List<String> = listOf(DEFAULT_LANGUAGE_TAG, PERSIAN_LANGUAGE_TAG)

/**
 * In-memory language selection shared by the recognizer, parser, and ViewModel.
 *
 * The default is deliberately English. The debug settings sheet changes this
 * object for the current process only; no preference is persisted and release
 * UI does not expose the selector.
 */
class LanguageSettings {
    @Volatile
    private var currentLanguageTag: String = DEFAULT_LANGUAGE_TAG

    fun current(): String = currentLanguageTag

    fun setLanguageTag(languageTag: String) {
        require(languageTag in SUPPORTED_LANGUAGE_TAGS) {
            "Unsupported ARIA language tag: $languageTag"
        }
        currentLanguageTag = languageTag
    }
}
