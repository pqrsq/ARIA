package com.example.aria.actions

import android.annotation.SuppressLint
import android.content.Context
import android.telephony.SmsManager

/** Android SMS adapter. A normal return means dispatched, not delivered. */
class AndroidSmsController(context: Context) : SmsController {

    private val applicationContext = context.applicationContext

    @SuppressLint("MissingPermission")
    override fun sendTextMessage(destinationAddress: String, text: String) {
        val smsManager = applicationContext.getSystemService(SmsManager::class.java)
            ?: throw IllegalStateException("SmsManager is unavailable on this device.")
        smsManager.sendTextMessage(destinationAddress, null, text, null, null)
    }
}
