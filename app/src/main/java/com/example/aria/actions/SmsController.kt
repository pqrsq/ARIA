package com.example.aria.actions

/** Port for dispatching one plain-text SMS without exposing Android types. */
fun interface SmsController {
    fun sendTextMessage(destinationAddress: String, text: String)
}
