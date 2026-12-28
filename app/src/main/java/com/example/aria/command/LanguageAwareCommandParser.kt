package com.example.aria.command

import com.example.aria.DEFAULT_LANGUAGE_TAG
import com.example.aria.PERSIAN_LANGUAGE_TAG

/**
 * Selects the parser for the language active at each parse call.
 *
 * The provider is read on every call so the debug selector can change the
 * active language without replacing the ViewModel or its parser contract.
 */
class LanguageAwareCommandParser(
    private val languageTagProvider: () -> String = { DEFAULT_LANGUAGE_TAG },
    private val englishParser: CommandParser = RuleBasedCommandParser(),
    private val persianParser: CommandParser = PersianCommandParser()
) : CommandParser {

    override fun parse(rawText: String): AssistantCommand =
        if (languageTagProvider() == PERSIAN_LANGUAGE_TAG) {
            persianParser.parse(rawText)
        } else {
            // Unknown tags fail toward the existing English behavior rather
            // than accidentally enabling Persian commands.
            englishParser.parse(rawText)
        }
}
