package com.example.aria.actions

import com.example.aria.PERSIAN_LANGUAGE_TAG

/**
 * Presentation-only Persian wording for Phase 1 command results.
 *
 * The input is the unchanged English [ExecutionResult.message] plus the stable
 * command type and outcome status. Unknown/dynamic outcomes return the English
 * message verbatim. This object never changes the result used for history,
 * audit, or TTS; [AssistantUiState] exposes the mapped value only to the card.
 */
object PersianActionMessages {

    fun cardMessage(
        languageTag: String,
        commandType: String?,
        status: String,
        englishMessage: String?
    ): String? {
        if (englishMessage == null || languageTag != PERSIAN_LANGUAGE_TAG) {
            return englishMessage
        }

        val translated = when (commandType) {
            "VOLUME_UP", "VOLUME_DOWN", "SET_VOLUME" ->
                volumeMessage(commandType, status, englishMessage)
            "SILENT_MODE" -> silentMessage(status, englishMessage)
            "SET_TORCH" -> torchMessage(status, englishMessage)
            "OPEN_APP" -> openAppMessage(status, englishMessage)
                ?: confirmationMessage(commandType, status, englishMessage)
            "CURRENT_TIME" -> currentTimeMessage(status, englishMessage)
            "BATTERY_LEVEL" -> batteryMessage(status, englishMessage)
            "RESUME_MUSIC" -> resumeMusicMessage(status, englishMessage)
            "NEXT_TRACK" -> nextTrackMessage(status, englishMessage)
            "UNKNOWN", "UNKNOWN_COMMAND" -> unknownMessage(status, englishMessage)
            "CALL_CONTACT", "SEND_MESSAGE" ->
                confirmationMessage(commandType, status, englishMessage)
            else -> commonMessage(status, englishMessage)
        }
        return translated ?: commonMessage(status, englishMessage) ?: englishMessage
    }

    private fun volumeMessage(commandType: String, status: String, message: String): String? {
        if (status == "ERROR" && message == ActionMessages.VOLUME_FIXED) {
            return "این دستگاه حجم صدا را ثابت نگه می‌دارد و نمی‌توان آن را تغییر داد."
        }
        if (status == "REJECTED" && message == ActionMessages.VOLUME_OUT_OF_RANGE) {
            return "حجم صدا باید بین ۰ و ۱۰۰ درصد باشد."
        }
        if (status == "ERROR" && message == ActionMessages.RING_VOLUME_BLOCKED) {
            return "ARIA برای تغییر حجم زنگ به دسترسی Do Not Disturb نیاز دارد."
        }

        return when (commandType) {
            "SET_VOLUME" -> when (status) {
                "SUCCESS" -> SET_VOLUME_SUCCESS.matchEntire(message)?.let {
                    "صدا روی ${persianDigits(it.groupValues[1])} درصد تنظیم شد"
                }
                "ERROR" -> SET_VOLUME_FAILURE.matchEntire(message)?.let {
                    "صدا روی ${persianDigits(it.groupValues[1])} درصد تنظیم نشد؛ " +
                        "مقدار واقعی ${persianDigits(it.groupValues[2])} درصد است."
                }
                else -> null
            }
            "VOLUME_UP" -> when (status) {
                "SUCCESS" -> when (message) {
                    "Media volume is at maximum." -> "صدا روی حداکثر مقدار است."
                    else -> VOLUME_UP_SUCCESS.matchEntire(message)?.let {
                        "صدا زیاد شد و روی ${persianDigits(it.groupValues[1])} درصد است."
                    }
                }
                "ERROR" -> if (message == "Media volume did not change.") {
                    "صدا تغییر نکرد."
                } else null
                else -> null
            }
            "VOLUME_DOWN" -> when (status) {
                "SUCCESS" -> when (message) {
                    "Media volume is at minimum." -> "صدا روی حداقل مقدار است."
                    else -> VOLUME_DOWN_SUCCESS.matchEntire(message)?.let {
                        "صدا کم شد و روی ${persianDigits(it.groupValues[1])} درصد است."
                    }
                }
                "ERROR" -> if (message == "Media volume did not change.") {
                    "صدا تغییر نکرد."
                } else null
                else -> null
            }
            else -> null
        }
    }

    private fun silentMessage(status: String, message: String): String? = when {
        status == "SUCCESS" && message == "Silent mode is on." -> "گوشی سایلنت شد."
        status == "ERROR" && message == "Silent mode could not be turned on." ->
            "گوشی سایلنت نشد."
        status == "ERROR" && message == ActionMessages.DO_NOT_DISTURB_REQUIRED ->
            "ARIA برای تغییر حالت صدا به دسترسی Do Not Disturb نیاز دارد."
        else -> null
    }

    private fun torchMessage(status: String, message: String): String? = when {
        status == "SUCCESS" && message == "Flashlight is on." -> "چراغ قوه روشن است."
        status == "SUCCESS" && message == "Flashlight is off." -> "چراغ قوه خاموش است."
        status == "REQUESTED" && message == "Requested the flashlight to turn on." ->
            "درخواست روشن شدن چراغ قوه ثبت شد."
        status == "REQUESTED" && message == "Requested the flashlight to turn off." ->
            "درخواست خاموش شدن چراغ قوه ثبت شد."
        status == "ERROR" && message == "Flashlight could not be turned on." ->
            "چراغ قوه روشن نشد."
        status == "ERROR" && message == "Flashlight could not be turned off." ->
            "چراغ قوه خاموش نشد."
        status == "ERROR" && message == ActionMessages.NO_FLASH_UNIT ->
            "این دستگاه چراغ قوه ندارد."
        else -> null
    }

    private fun openAppMessage(status: String, message: String): String? = when {
        status == "HANDED_OFF" -> OPENING_APP.matchEntire(message)?.let {
            "در حال باز کردن ${it.groupValues[1]}."
        }
        status == "ERROR" -> APP_NOT_FOUND.matchEntire(message)?.let {
            "برنامه‌ای با نام \"${it.groupValues[1]}\" پیدا نشد."
        }
        else -> null
    }

    private fun currentTimeMessage(status: String, message: String): String? {
        if (status != "SUCCESS") return null
        val match = CURRENT_TIME.matchEntire(message) ?: return null
        val period = if (match.groupValues[2] == "AM") "قبل از ظهر" else "بعد از ظهر"
        return "ساعت ${persianDigits(match.groupValues[1])} $period."
    }

    private fun batteryMessage(status: String, message: String): String? {
        if (status != "SUCCESS") return null
        val match = BATTERY.matchEntire(message) ?: return null
        val charging = if (match.groupValues[2] == "charging") {
            "در حال شارژ است"
        } else {
            "شارژ نیست"
        }
        return "باتری روی ${persianDigits(match.groupValues[1])} درصد و $charging."
    }

    private fun resumeMusicMessage(status: String, message: String): String? =
        if (status == "HANDED_OFF" && message == "Sent a play request to the media app.") {
            "درخواست پخش به برنامه موسیقی ارسال شد."
        } else null

    private fun nextTrackMessage(status: String, message: String): String? =
        if (status == "HANDED_OFF" && message == ActionMessages.MEDIA_NEXT_AND_PLAY_REQUEST) {
            "درخواست آهنگ بعدی و پخش به برنامه موسیقی ارسال شد."
        } else null

    private fun unknownMessage(status: String, message: String): String? =
        if (status == "NOT_UNDERSTOOD" && message == ActionMessages.NOT_UNDERSTOOD) {
            "فرمان را متوجه نشدم."
        } else null

    private fun confirmationMessage(
        commandType: String,
        status: String,
        message: String
    ): String? = when {
        // Every gate/choice exit is recorded as REJECTED. A timeout and a user
        // cancellation therefore share this status; their English sentences,
        // not a second status enum, distinguish them.
        status != "REJECTED" -> null
        commandType == "CALL_CONTACT" && CANCELLED_CALL.matches(message) ->
            "تماس لغو شد. هیچ تماسی گرفته نشد."
        commandType == "CALL_CONTACT" && CALL_TIMEOUT.matches(message) ->
            "مهلت تأیید تماس پایان یافت. هیچ تماسی گرفته نشد."
        commandType == "SEND_MESSAGE" && CANCELLED_MESSAGE.matches(message) ->
            "پیام لغو شد. پیامی ارسال نشد."
        commandType == "SEND_MESSAGE" && MESSAGE_TIMEOUT.matches(message) ->
            "مهلت تأیید پیام پایان یافت. پیامی ارسال نشد."
        commandType == "OPEN_APP" && APP_CHOICE_CANCELLED.matches(message) ->
            "انتخاب برنامه لغو شد. هیچ برنامه‌ای باز نشد."
        commandType == "OPEN_APP" && APP_CHOICE_TIMED_OUT.matches(message) ->
            "مهلت انتخاب برنامه پایان یافت. هیچ برنامه‌ای باز نشد."
        else -> null
    }

    private fun commonMessage(status: String, message: String): String? = when {
        status == "NOT_UNDERSTOOD" && message == ActionMessages.NOT_UNDERSTOOD ->
            "فرمان را متوجه نشدم."
        status == "REJECTED" && message == ActionMessages.ONE_COMMAND_AT_A_TIME ->
            "فقط می‌توانم یک فرمان را هم‌زمان انجام دهم."
        status == "REJECTED" && message == ActionMessages.VOLUME_OUT_OF_RANGE ->
            "حجم صدا باید بین ۰ و ۱۰۰ درصد باشد."
        status == "ERROR" && message == ActionMessages.MEDIA_UNAVAILABLE ->
            "ARIA نتوانست به برنامه موسیقی وصل شود."
        status == "ERROR" && message == ActionMessages.UNEXPECTED ->
            "هنگام انجام فرمان مشکلی پیش آمد."
        else -> null
    }

    private fun persianDigits(value: String): String = buildString(value.length) {
        value.forEach { character ->
            val persian = if (character in '0'..'9') {
                '۰'.code + (character.code - '0'.code)
            } else {
                null
            }
            append(persian?.toChar() ?: character)
        }
    }

    private val SET_VOLUME_SUCCESS = Regex("""^Media volume is now (\d+)%\.$""")
    private val SET_VOLUME_FAILURE = Regex(
        """^Media volume could not be set to (\d+)%; it is (\d+)%\.$"""
    )
    private val VOLUME_UP_SUCCESS = Regex("""^Media volume up to (\d+)%\.$""")
    private val VOLUME_DOWN_SUCCESS = Regex("""^Media volume down to (\d+)%\.$""")
    private val OPENING_APP = Regex("""^Opening (.+)\.$""")
    private val APP_NOT_FOUND = Regex("""^Could not find an app named \"(.+)\"\.$""")
    private val CURRENT_TIME = Regex("""^It is (\d{1,2}:\d{2}) (AM|PM)\.$""")
    private val BATTERY = Regex(
        """^Battery is at (\d+) percent and (charging|not charging)\.$"""
    )
    private val CANCELLED_CALL = Regex("""^Cancelled the call to .+\. Nothing was dialed\.$""")
    private val CANCELLED_MESSAGE = Regex("""^Cancelled the message to .+\. Nothing was sent\.$""")
    private val CALL_TIMEOUT = Regex(
        """^Timed out waiting to confirm the call to .+\. Nothing was dialed\.$"""
    )
    private val MESSAGE_TIMEOUT = Regex(
        """^Timed out waiting to confirm the message to .+\. Nothing was sent\.$"""
    )
    private val APP_CHOICE_CANCELLED = Regex(
        """^Cancelled choosing an app for .+\. Nothing was opened\.$"""
    )
    private val APP_CHOICE_TIMED_OUT = Regex(
        """^Timed out waiting to choose an app for .+\. Nothing was opened\.$"""
    )
}
