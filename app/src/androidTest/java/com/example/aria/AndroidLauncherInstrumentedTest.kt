package com.example.aria

import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.aria.actions.AndroidLauncher
import com.example.aria.actions.LaunchOutcome
import com.example.aria.actions.LaunchSpec
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/** Device checks for intents whose framework details cannot be inspected on the JVM. */
@RunWith(AndroidJUnit4::class)
class AndroidLauncherInstrumentedTest {

    @Test
    fun callSpecBuildsAnActionCallForTheSelectedNumber() = runBlocking {
        val base = InstrumentationRegistry.getInstrumentation().targetContext
        val context = CapturingContext(base)

        val outcome = AndroidLauncher(context).launch(LaunchSpec.Call("+3902123456"))

        assertEquals("call launch accepted", LaunchOutcome.ACCEPTED, outcome)
        val intent = context.started.single()
        assertEquals("call action", Intent.ACTION_CALL, intent.action)
        assertEquals("tel URI", Uri.parse("tel:+3902123456"), intent.data)
    }

    @Test
    fun applicationDetailsSettingsIntentTargetsThisPackage() = runBlocking {
        val base = InstrumentationRegistry.getInstrumentation().targetContext
        val context = CapturingContext(base)

        val outcome = AndroidLauncher(context).launch(
            LaunchSpec.SettingsScreen(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
        )

        assertEquals("settings launch accepted", LaunchOutcome.ACCEPTED, outcome)
        val intent = context.started.single()
        assertEquals("application details action", Settings.ACTION_APPLICATION_DETAILS_SETTINGS, intent.action)
        assertEquals(
            "package-scoped app details URI",
            Uri.parse("package:${base.packageName}"),
            intent.data
        )
    }

    private class CapturingContext(base: Context) : ContextWrapper(base) {
        val started: MutableList<Intent> = mutableListOf()

        override fun getApplicationContext(): Context = this

        override fun startActivity(intent: Intent) {
            started += intent
        }
    }
}
