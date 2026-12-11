package com.example.aria.actions

import android.content.Context
import com.example.aria.notes.FileNoteStore
import com.example.aria.permissions.AndroidRuntimePermissionChecker
import com.example.aria.permissions.DndAccessChecker
import com.example.aria.permissions.WriteSettingsAccessChecker

/**
 * PHASE 6 — builds the real executor from an Application context.
 *
 * ── WHY A FACTORY FUNCTION AND NOT MORE CONSTRUCTOR ARGUMENTS ───────────────
 * The graph is: one Application context → thin Android adapters, capability
 * checkers, and focused handlers → one executor. Keeping the wiring here
 * avoids putting a page of setup inside `AriaApplication`; it stays next to
 * the classes it wires and can be read once.
 *
 * ── WHEN IT RUNS ────────────────────────────────────────────────────────────
 * Called lazily by [com.example.aria.AriaApplication] the first time a command is
 * executed, so a cold start that never speaks pays nothing. Every adapter holds
 * the **application** context, so nothing here can keep an Activity alive.
 *
 * ── TESTABILITY ─────────────────────────────────────────────────────────────
 * Unit tests never call this function: they build the handlers they need with
 * fakes (see `actions/AndroidActionExecutorTest` and the per-handler tests). That is the whole
 * reason the handlers take ports instead of a `Context`.
 */
fun createAndroidActionExecutor(context: Context): AndroidActionExecutor {
    val launcher = AndroidLauncher(context)
    // Cached: "open <app>" is repeated often and the PackageManager query walks
    // every installed package. See CachingInstalledAppsProvider for the staleness
    // trade-off.
    val apps = CachingInstalledAppsProvider(AndroidInstalledAppsProvider(context))
    val mediaKeys = AndroidMediaKeyController(context)
    val torch = AndroidTorchController(context)
    val systemSettings = AndroidSystemSettingsController(context)
    val writeSettings = WriteSettingsAccessChecker.create(context)
    val contacts = AndroidContactsProvider(context)
    val runtimePermissions = AndroidRuntimePermissionChecker(context)
    val sms = AndroidSmsController(context)

    return AndroidActionExecutor(
        volumeHandler = VolumeActionHandler(AndroidAudioVolumeController(context)),
        soundModeHandler = SoundModeActionHandler(
            ringer = AndroidRingerController(context),
            policy = DndAccessChecker.create(context)
        ),
        mediaHandler = MediaActionHandler(launcher = launcher, mediaKeys = mediaKeys),
        mapsHandler = MapsActionHandler(launcher = launcher),
        appHandler = AppActionHandler(apps = apps, launcher = launcher),
        settingsHandler = SettingsActionHandler(launcher = launcher),
        deviceStatusHandler = DeviceStatusActionHandler(
            batteryProvider = AndroidBatteryProvider(context),
            networkProvider = AndroidNetworkProvider(context),
            clockProvider = SystemClockProvider()
        ),
        torchHandler = TorchActionHandler(torch),
        alarmHandler = AlarmActionHandler(launcher),
        connectivityHandler = ConnectivityActionHandler(launcher),
        deviceSettingsHandler = DeviceSettingsActionHandler(
            settings = systemSettings,
            writeSettingsChecker = writeSettings,
            // PHASE A-06 — the mode-read diagnostic follows the project's existing
            // rule: compiled in, emitted only from a debuggable APK.
            diagnosticsEnabled = com.example.aria.BuildConfig.DEBUG,
            logger = DeviceSettingsActionHandler.DiagnosticsLogger { tag, message ->
                android.util.Log.d(tag, message)
            }
        ),
        conversionHandler = UnitConverterActionHandler(),
        noteHandler = NoteActionHandler(
            noteStore = FileNoteStore(directory = context.filesDir),
            clockMillis = { System.currentTimeMillis() }
        ),
        callHandler = CallActionHandler(
            contacts = contacts,
            launcher = launcher,
            permissions = runtimePermissions
        ),
        smsHandler = SmsActionHandler(
            contacts = contacts,
            sms = sms,
            permissions = runtimePermissions
        ),
        unknownHandler = UnknownActionHandler()
    )
}
