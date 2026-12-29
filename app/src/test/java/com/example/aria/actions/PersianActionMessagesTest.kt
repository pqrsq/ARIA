package com.example.aria.actions

import com.example.aria.DEFAULT_LANGUAGE_TAG
import com.example.aria.PERSIAN_LANGUAGE_TAG
import com.example.aria.command.AssistantCommand
import org.junit.Assert.assertEquals
import org.junit.Test

class PersianActionMessagesTest {

    @Test
    fun `handler English wording is unchanged and is the TTS source`() {
        val handler = VolumeActionHandler(
            FakeVolumeController(maxIndexValue = 100, currentIndexValue = 35)
        )
        val result = handler.handle(AssistantCommand.SetVolume(35))

        assertEquals(ExecutionResult.Success("Media volume is now 35%."), result)
        assertEquals(
            "Media volume is now 35%.",
            PersianActionMessages.cardMessage(
                languageTag = DEFAULT_LANGUAGE_TAG,
                commandType = "SET_VOLUME",
                status = "SUCCESS",
                englishMessage = result.message
            )
        )
    }

    @Test
    fun `known Persian volume result is presentation only`() {
        assertEquals(
            "صدا روی ۳۵ درصد تنظیم شد",
            PersianActionMessages.cardMessage(
                languageTag = PERSIAN_LANGUAGE_TAG,
                commandType = "SET_VOLUME",
                status = "SUCCESS",
                englishMessage = "Media volume is now 35%."
            )
        )
    }

    @Test
    fun `unmapped dynamic outcomes fall back to the exact English message`() {
        val english = "Opening Chrome."
        assertEquals(
            english,
            PersianActionMessages.cardMessage(
                languageTag = PERSIAN_LANGUAGE_TAG,
                commandType = "OPEN_APP",
                status = "CHOOSING_APP",
                englishMessage = english
            )
        )
        val futureMessage = "A different future message."
        assertEquals(
            futureMessage,
            PersianActionMessages.cardMessage(
                languageTag = PERSIAN_LANGUAGE_TAG,
                commandType = "OPEN_APP",
                status = "HANDED_OFF",
                englishMessage = futureMessage
            )
        )
    }

    @Test
    fun `requested torch outcome is not translated as verified success`() {
        val requested = ActionMessages.flashlightRequest(true)
        assertEquals(
            "درخواست روشن شدن چراغ قوه ثبت شد.",
            PersianActionMessages.cardMessage(
                languageTag = PERSIAN_LANGUAGE_TAG,
                commandType = "SET_TORCH",
                status = "REQUESTED",
                englishMessage = requested
            )
        )
        assertEquals(
            requested,
            PersianActionMessages.cardMessage(
                languageTag = PERSIAN_LANGUAGE_TAG,
                commandType = "SET_TORCH",
                status = "SUCCESS",
                englishMessage = requested
            )
        )
    }

    @Test
    fun `all measured command result families have explicit Persian presentation`() {
        val cases = listOf(
            listOf("VOLUME_UP", "SUCCESS", "Media volume up to 40%.", "صدا زیاد شد و روی ۴۰ درصد است."),
            listOf("VOLUME_DOWN", "SUCCESS", "Media volume down to 30%.", "صدا کم شد و روی ۳۰ درصد است."),
            listOf("SILENT_MODE", "SUCCESS", "Silent mode is on.", "گوشی سایلنت شد."),
            listOf("SET_TORCH", "SUCCESS", "Flashlight is on.", "چراغ قوه روشن است."),
            listOf("SET_TORCH", "SUCCESS", "Flashlight is off.", "چراغ قوه خاموش است."),
            listOf("OPEN_APP", "HANDED_OFF", "Opening Chrome.", "در حال باز کردن Chrome."),
            listOf("CURRENT_TIME", "SUCCESS", "It is 3:05 PM.", "ساعت ۳:۰۵ بعد از ظهر."),
            listOf("BATTERY_LEVEL", "SUCCESS", "Battery is at 35 percent and charging.", "باتری روی ۳۵ درصد و در حال شارژ است."),
            listOf("RESUME_MUSIC", "HANDED_OFF", "Sent a play request to the media app.", "درخواست پخش به برنامه موسیقی ارسال شد."),
            listOf("NEXT_TRACK", "HANDED_OFF", ActionMessages.MEDIA_NEXT_AND_PLAY_REQUEST, "درخواست آهنگ بعدی و پخش به برنامه موسیقی ارسال شد."),
            listOf("SET_VOLUME", "SUCCESS", "Media volume is now 35%.", "صدا روی ۳۵ درصد تنظیم شد")
        )

        cases.forEach { (commandType, status, english, persian) ->
            assertEquals(
                commandType,
                persian,
                PersianActionMessages.cardMessage(
                    languageTag = PERSIAN_LANGUAGE_TAG,
                    commandType = commandType,
                    status = status,
                    englishMessage = english
                )
            )
        }
    }

    @Test
    fun `gate timeout is not presented as a user cancellation`() {
        val timeout = ActionMessages.callConfirmationTimedOut("Alex Rivera")
        assertEquals(
            "مهلت تأیید تماس پایان یافت. هیچ تماسی گرفته نشد.",
            PersianActionMessages.cardMessage(
                languageTag = PERSIAN_LANGUAGE_TAG,
                commandType = "CALL_CONTACT",
                status = "REJECTED",
                englishMessage = timeout
            )
        )
        assertEquals(
            "پیام لغو شد. پیامی ارسال نشد.",
            PersianActionMessages.cardMessage(
                languageTag = PERSIAN_LANGUAGE_TAG,
                commandType = "SEND_MESSAGE",
                status = "REJECTED",
                englishMessage = ActionMessages.smsCancelled("Alex Rivera")
            )
        )
        assertEquals(
            timeout,
            PersianActionMessages.cardMessage(
                languageTag = PERSIAN_LANGUAGE_TAG,
                commandType = "CALL_CONTACT",
                status = "CANCELLED",
                englishMessage = timeout
            )
        )
    }

    @Test
    fun `app choice timeout has its own Persian wording only for a rejected outcome`() {
        val timeout = ActionMessages.appChoiceTimedOut("chrome")
        assertEquals(
            "مهلت انتخاب برنامه پایان یافت. هیچ برنامه‌ای باز نشد.",
            PersianActionMessages.cardMessage(
                languageTag = PERSIAN_LANGUAGE_TAG,
                commandType = "OPEN_APP",
                status = "REJECTED",
                englishMessage = timeout
            )
        )
        assertEquals(
            timeout,
            PersianActionMessages.cardMessage(
                languageTag = PERSIAN_LANGUAGE_TAG,
                commandType = "OPEN_APP",
                status = "CANCELLED",
                englishMessage = timeout
            )
        )
    }

    @Test
    fun `choice cancellation and rejection wording require the matching outcome`() {
        val choiceCancelled = ActionMessages.appChoiceCancelled("chrome")
        assertEquals(
            "انتخاب برنامه لغو شد. هیچ برنامه‌ای باز نشد.",
            PersianActionMessages.cardMessage(
                languageTag = PERSIAN_LANGUAGE_TAG,
                commandType = "OPEN_APP",
                status = "REJECTED",
                englishMessage = choiceCancelled
            )
        )
        assertEquals(
            choiceCancelled,
            PersianActionMessages.cardMessage(
                languageTag = PERSIAN_LANGUAGE_TAG,
                commandType = "OPEN_APP",
                status = "HANDED_OFF",
                englishMessage = choiceCancelled
            )
        )

        val outOfRange = ActionMessages.VOLUME_OUT_OF_RANGE
        assertEquals(
            "حجم صدا باید بین ۰ و ۱۰۰ درصد باشد.",
            PersianActionMessages.cardMessage(
                languageTag = PERSIAN_LANGUAGE_TAG,
                commandType = "REJECTED",
                status = "REJECTED",
                englishMessage = outOfRange
            )
        )
        assertEquals(
            outOfRange,
            PersianActionMessages.cardMessage(
                languageTag = PERSIAN_LANGUAGE_TAG,
                commandType = "REJECTED",
                status = "SUCCESS",
                englishMessage = outOfRange
            )
        )
    }
}
