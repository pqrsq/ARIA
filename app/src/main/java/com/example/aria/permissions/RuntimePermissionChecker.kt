package com.example.aria.permissions

/** Pure permission port used by communication handlers before any side effect. */
interface RuntimePermissionChecker {
    fun canReadContacts(): Boolean

    fun canCall(): Boolean

    fun canSendSms(): Boolean
}
