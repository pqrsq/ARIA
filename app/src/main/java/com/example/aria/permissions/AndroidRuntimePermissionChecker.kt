package com.example.aria.permissions

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat

/** Runtime permission checks for contacts, direct calls and SMS dispatch. */
class AndroidRuntimePermissionChecker(context: Context) : RuntimePermissionChecker {

    private val applicationContext = context.applicationContext

    override fun canReadContacts(): Boolean = hasPermission(Manifest.permission.READ_CONTACTS)

    override fun canCall(): Boolean = hasPermission(Manifest.permission.CALL_PHONE)

    override fun canSendSms(): Boolean = hasPermission(Manifest.permission.SEND_SMS)

    private fun hasPermission(permission: String): Boolean =
        ContextCompat.checkSelfPermission(applicationContext, permission) ==
            PackageManager.PERMISSION_GRANTED
}
