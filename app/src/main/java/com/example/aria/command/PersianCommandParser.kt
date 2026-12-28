package com.example.aria.command

/**
 * Deterministic Persian parser for the thirteen Phase A measurements.
 *
 * Eleven entries are ordinary commands. «بله» and «لغو» deliberately return
 * [AssistantCommand.Unknown] here: consent is not an [AssistantCommand] in the
 * existing model and is resolved only by the active gate/choice answer path.
 * No LLM, Android type, I/O, or mutable parser state is involved.
 */
class PersianCommandParser : CommandParser {

    override fun parse(rawText: String): AssistantCommand {
        val normalized = TextNormalizer.normalize(
            normalizePersianDigits(rawText).replace('\u200c', ' ')
        ).normalized

        if (normalized.isEmpty()) return AssistantCommand.Unknown("")

        // These are answers to an open gate, not standalone commands. Keeping
        // them Unknown here prevents a dispatch when no gate is open.
        if (CONFIRM_ANSWER.matches(normalized) || CANCEL_ANSWER.matches(normalized)) {
            return AssistantCommand.Unknown(rawText)
        }

        return when {
            VOLUME_UP.matches(normalized) -> AssistantCommand.VolumeUp
            VOLUME_DOWN.matches(normalized) -> AssistantCommand.VolumeDown
            SILENT_MODE.matches(normalized) -> AssistantCommand.SilentMode
            TORCH_ON.matches(normalized) -> AssistantCommand.SetTorch(true)
            TORCH_OFF.matches(normalized) -> AssistantCommand.SetTorch(false)
            OPEN_CHROME.matches(normalized) -> AssistantCommand.OpenApp("chrome")
            CURRENT_TIME.matches(normalized) -> AssistantCommand.CurrentTime
            BATTERY_LEVEL.matches(normalized) -> AssistantCommand.BatteryLevel
            PLAY_MUSIC.matches(normalized) -> AssistantCommand.ResumeMusic
            NEXT_TRACK.matches(normalized) -> AssistantCommand.NextTrack
            SET_VOLUME.containsMatchIn(normalized) -> {
                val match = SET_VOLUME.matchEntire(normalized)
                parseSetVolume(match?.groupValues?.get(1).orEmpty(), rawText)
            }
            else -> AssistantCommand.Unknown(rawText)
        }
    }

    private fun parseSetVolume(rawAmount: String, rawText: String): AssistantCommand {
        val amount = rawAmount.toIntOrNull() ?: parsePersianNumber(rawAmount)
            ?: return AssistantCommand.Unknown(rawText)
        return if (amount in 0..100) {
            AssistantCommand.SetVolume(amount)
        } else {
            AssistantCommand.Rejected(RejectionReason.VOLUME_OUT_OF_RANGE)
        }
    }

    private fun parsePersianNumber(rawAmount: String): Int? {
        val words = rawAmount.trim().split(WHITESPACE).filter { it.isNotBlank() }
        if (words.size == 1) return SIMPLE_NUMBERS[words[0]]
        if (words.size != 3 || words[1] != "و") return null

        val tens = TENS[words[0]] ?: return null
        val units = SIMPLE_NUMBERS[words[2]] ?: return null
        if (units !in 1..9) return null
        return tens + units
    }

    private companion object {
        val WHITESPACE = Regex("\\s+")

        val VOLUME_UP = Regex("""^صدا رو زیاد کن$""")
        val VOLUME_DOWN = Regex("""^صدا رو کم کن$""")
        val SILENT_MODE = Regex("""^گوشی رو سایلنت کن$""")
        val TORCH_ON = Regex("""^چراغ قوه رو روشن کن$""")
        val TORCH_OFF = Regex("""^چراغ قوه رو خاموش کن$""")
        val OPEN_CHROME = Regex("""^کروم رو باز کن$""")
        val CURRENT_TIME = Regex("""^ساعت چنده$""")
        val BATTERY_LEVEL = Regex("""^باتری چقدره$""")
        val PLAY_MUSIC = Regex("""^آهنگ رو پخش کن$""")
        val NEXT_TRACK = Regex("""^آهنگ بعدی$""")
        val CONFIRM_ANSWER = Regex("""^بله$""")
        val CANCEL_ANSWER = Regex("""^لغو$""")
        val SET_VOLUME = Regex("""^صدا رو (.+) درصد کن$""")

        val SIMPLE_NUMBERS = mapOf(
            "صفر" to 0,
            "یک" to 1,
            "دو" to 2,
            "سه" to 3,
            "چهار" to 4,
            "پنج" to 5,
            "شش" to 6,
            "هفت" to 7,
            "هشت" to 8,
            "نه" to 9,
            "ده" to 10,
            "یازده" to 11,
            "دوازده" to 12,
            "سیزده" to 13,
            "چهارده" to 14,
            "پانزده" to 15,
            "شانزده" to 16,
            "هفده" to 17,
            "هجده" to 18,
            "نوزده" to 19,
            "صد" to 100
        )

        val TENS = mapOf(
            "بیست" to 20,
            "سی" to 30,
            "چهل" to 40,
            "پنجاه" to 50,
            "شصت" to 60,
            "هفتاد" to 70,
            "هشتاد" to 80,
            "نود" to 90
        )
    }
}

/** Converts Persian and Arabic-Indic digits to their ASCII equivalents. */
fun normalizePersianDigits(text: String): String = buildString(text.length) {
    text.forEach { character ->
        val ascii = when (character) {
            in '۰'..'۹' -> '0'.code + (character.code - '۰'.code)
            in '٠'..'٩' -> '0'.code + (character.code - '٠'.code)
            else -> null
        }
        append(ascii?.toChar() ?: character)
    }
}
