package com.example.aria.actions

import android.annotation.SuppressLint
import android.app.SearchManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.AlarmClock
import android.provider.MediaStore
import android.provider.Settings

/**
 * PHASE 6 — the single place a [LaunchSpec] becomes a real `Intent`.
 *
 * ── WHY LAUNCH-AND-CATCH INSTEAD OF `resolveActivity()` ─────────────────────
 * On Android 11+ `resolveActivity()` returns null for activities the caller
 * cannot *see* under package visibility, even when the launch would succeed — so
 * pre-checking produces false "no app installed" answers. Trying the launch and
 * catching [ActivityNotFoundException] asks the only question that matters and
 * gets the correct answer. It also removes a check-then-act race.
 *
 * ── `FLAG_ACTIVITY_NEW_TASK` ────────────────────────────────────────────────
 * ARIA launches from an Application context (the executor is Application-scoped),
 * and a non-Activity context cannot start an activity without this flag. It is
 * harmless for settings, maps and app launches alike.
 *
 * ── WHAT `ACCEPTED` MEANS ───────────────────────────────────────────────────
 * Only that some activity accepted the intent. Never that the action inside it
 * happened — see [LaunchSpec]. `ACTIVITY_NOT_FOUND` is returned specifically
 * for the no-handler path so media search may use its approved fallback.
 */
class AndroidLauncher(
    context: Context
) : Launcher {

    private val applicationContext = context.applicationContext

    @SuppressLint("MissingPermission") // CallActionHandler checks CALL_PHONE before this hand-off.
    override suspend fun launch(spec: LaunchSpec): LaunchOutcome {
        val intent = buildIntent(spec) ?: return LaunchOutcome.ACTIVITY_NOT_FOUND
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

        return try {
            applicationContext.startActivity(intent)
            LaunchOutcome.ACCEPTED
        } catch (error: ActivityNotFoundException) {
            LaunchOutcome.ACTIVITY_NOT_FOUND
        } catch (error: SecurityException) {
            // Some OEM builds throw SecurityException for blocked system screens.
            LaunchOutcome.DENIED
        }
    }

    /** Translates a spec, or null when the platform cannot build one. */
    private fun buildIntent(spec: LaunchSpec): Intent? = when (spec) {
        is LaunchSpec.ViewUri -> Intent(Intent.ACTION_VIEW, Uri.parse(spec.uri))

        is LaunchSpec.MediaPlayFromSearch ->
            Intent(MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH)
                .putExtra(SearchManager.QUERY, spec.query)

        is LaunchSpec.MusicApp ->
            Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_MUSIC)

        is LaunchSpec.Call -> Intent(Intent.ACTION_CALL, Uri.parse("tel:${spec.number}"))

        is LaunchSpec.SettingsScreen -> Intent(spec.action).apply {
            if (spec.action == Settings.ACTION_APPLICATION_DETAILS_SETTINGS) {
                data = Uri.parse("package:${applicationContext.packageName}")
            }
        }

        LaunchSpec.InternetConnectivityPanel ->
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                Intent(Settings.Panel.ACTION_INTERNET_CONNECTIVITY)
            } else {
                Intent(Settings.ACTION_WIFI_SETTINGS)
            }

        is LaunchSpec.SetAlarm ->
            Intent(AlarmClock.ACTION_SET_ALARM)
                .putExtra(AlarmClock.EXTRA_HOUR, spec.hour)
                .putExtra(AlarmClock.EXTRA_MINUTES, spec.minute)

        is LaunchSpec.SetTimer ->
            Intent(AlarmClock.ACTION_SET_TIMER)
                .putExtra(AlarmClock.EXTRA_LENGTH, spec.durationSeconds)

        is LaunchSpec.AppPackage ->
            applicationContext.packageManager.getLaunchIntentForPackage(spec.packageName)
    }
}
