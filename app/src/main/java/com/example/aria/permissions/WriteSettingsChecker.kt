package com.example.aria.permissions

import android.content.Context
import android.provider.Settings

/** Android-free question: has the user granted the special WRITE_SETTINGS access? */
fun interface WriteSettingsChecker {
    fun canWriteSystemSettings(): Boolean
}

/** Production checker for Settings.System.canWrite; errors fail closed. */
class AndroidWriteSettingsChecker(
    context: Context
) : WriteSettingsChecker {

    private val applicationContext = context.applicationContext

    override fun canWriteSystemSettings(): Boolean = try {
        Settings.System.canWrite(applicationContext)
    } catch (error: RuntimeException) {
        false
    }
}

/** Factory mirroring the existing DND access-checker wiring. */
object WriteSettingsAccessChecker {
    fun create(context: Context): WriteSettingsChecker = AndroidWriteSettingsChecker(context)
}
