package com.example.aria.actions

import com.example.aria.command.AssistantCommand
import kotlinx.coroutines.CancellationException

/**
 * PHASE 6 — the router: one exhaustive `when` from command to handler.
 *
 * ── WHY A ROUTER INSTEAD OF PUTTING `when` IN EACH HANDLER ──────────────────
 * Each handler owns one *area* (volume, sound modes, media, maps, apps,
 * generic settings, read-only device status, torch, alarms/timers, connectivity
 * hand-offs, device settings, unit conversion, quick notes, calls, SMS, fallback) without
 * knowing the other areas exist. The router alone knows the whole map. Adding a
 * command means adding it to [AssistantCommand], adding a compiler-enforced
 * branch here, and adding a branch to [HandlerNames] (asserted by test).
 *
 * ── THREADING ───────────────────────────────────────────────────────────────
 * [execute] is suspending and does no thread switching of its own: the caller
 * decides. [com.example.aria.ui.AssistantViewModel] runs it on `Dispatchers.IO`,
 * which keeps system-service calls and `startActivity` off the main thread —
 * required because a slow `PackageManager` query on the main thread is an ANR,
 * and `dispatchMediaKeyEvent` can block behind a busy player.
 *
 * ── ERROR CONTAINMENT ───────────────────────────────────────────────────────
 * A vendor `AudioManager`/`PackageManager` throwing must not crash the app from a
 * background thread. Every dispatch is wrapped, and an unexpected exception
 * becomes a truthful [ExecutionResult.Failure] rather than a crash. The specific
 * exceptions handlers already expect (`ActivityNotFoundException`,
 * `SecurityException`) are caught closer to where they happen, so they get
 * better wording.
 */
class AndroidActionExecutor(
    private val volumeHandler: VolumeActionHandler,
    private val soundModeHandler: SoundModeActionHandler,
    private val mediaHandler: MediaActionHandler,
    private val mapsHandler: MapsActionHandler,
    private val appHandler: AppActionHandler,
    private val settingsHandler: SettingsActionHandler,
    private val deviceStatusHandler: DeviceStatusActionHandler,
    private val torchHandler: TorchActionHandler,
    private val alarmHandler: AlarmActionHandler,
    private val connectivityHandler: ConnectivityActionHandler,
    private val deviceSettingsHandler: DeviceSettingsActionHandler,
    private val conversionHandler: UnitConverterActionHandler,
    private val noteHandler: NoteActionHandler,
    private val callHandler: CallActionHandler,
    private val smsHandler: SmsActionHandler,
    private val unknownHandler: UnknownActionHandler
) : ActionExecutor {

    override suspend fun execute(command: AssistantCommand): ExecutionResult =
        try {
            route(command)
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (error: RuntimeException) {
            // Deliberately broad: this is the outermost boundary of the action
            // layer, and no failure here may reach the user as a crash. The
            // exception is not swallowed silently — the result says something
            // went wrong, and the message is specific enough to act on.
            ExecutionResult.Failure(ActionMessages.UNEXPECTED, FailureReason.UNKNOWN)
        }

    /**
     * V1.4 — the consented half of the call/SMS gate: re-checks, resolves and
     * dispatches exactly once. Only the two gated commands have a dispatch path;
     * anything else falls back to ordinary routing (the ViewModel never sends
     * them here, this branch is defensive).
     */
    override suspend fun executeConfirmed(command: AssistantCommand): ExecutionResult =
        try {
            when (command) {
                is AssistantCommand.CallContact -> callHandler.dispatch(command)
                is AssistantCommand.SendMessage -> smsHandler.dispatch(command)
                else -> route(command)
            }
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (error: RuntimeException) {
            ExecutionResult.Failure(ActionMessages.UNEXPECTED, FailureReason.UNKNOWN)
        }

    /**
     * PHASE A-09 — the app the user picked, launched exactly once.
     *
     * The package came from a prompt this executor's own [AppActionHandler]
     * produced, so this is a launch, not a new choice — only an
     * [AssistantCommand.OpenApp] can open one. The handler re-reads the installed
     * list first, so an app uninstalled inside the 20-second window fails honestly
     * instead of throwing.
     */
    override suspend fun executeAppChoice(choice: AppChoice): ExecutionResult =
        try {
            appHandler.resolveChoice(choice, choice.label)
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (error: RuntimeException) {
            ExecutionResult.Failure(ActionMessages.UNEXPECTED, FailureReason.UNKNOWN)
        }

    /** The exhaustive routing table. Kept separate so [execute] stays readable. */
    internal suspend fun route(command: AssistantCommand): ExecutionResult = when (command) {
        is AssistantCommand.VolumeUp,
        is AssistantCommand.VolumeDown,
        is AssistantCommand.SetVolume,
        is AssistantCommand.MuteMedia,
        is AssistantCommand.UnmuteMedia -> volumeHandler.handle(command)

        is AssistantCommand.SilentMode,
        is AssistantCommand.VibrateMode,
        is AssistantCommand.NormalRingMode -> soundModeHandler.handle(command)

        is AssistantCommand.PlayMusic,
        is AssistantCommand.PauseMusic,
        is AssistantCommand.ResumeMusic,
        is AssistantCommand.NextTrack,
        is AssistantCommand.PreviousTrack -> mediaHandler.handle(command)

        is AssistantCommand.OpenMaps,
        is AssistantCommand.SearchLocation,
        is AssistantCommand.NavigateTo -> mapsHandler.handle(command)

        is AssistantCommand.OpenApp -> appHandler.handle(command)

        is AssistantCommand.OpenSettings,
        is AssistantCommand.OpenWifiSettings,
        is AssistantCommand.OpenBluetoothSettings,
        is AssistantCommand.OpenBatterySettings -> settingsHandler.handle(command)

        AssistantCommand.BatteryLevel,
        AssistantCommand.NetworkStatus,
        AssistantCommand.CurrentTime,
        AssistantCommand.CurrentDate -> deviceStatusHandler.handle(command)

        is AssistantCommand.SetTorch -> torchHandler.handle(command)

        is AssistantCommand.SetAlarm,
        is AssistantCommand.SetTimer -> alarmHandler.handle(command)

        is AssistantCommand.SetWifiEnabled,
        is AssistantCommand.SetBluetoothEnabled,
        is AssistantCommand.SetLocationEnabled -> connectivityHandler.handle(command)

        is AssistantCommand.SetBrightness,
        is AssistantCommand.AdjustBrightness,
        is AssistantCommand.SetAutoRotateEnabled,
        is AssistantCommand.SetScreenTimeout -> deviceSettingsHandler.handle(command)

        is AssistantCommand.ConvertUnit -> conversionHandler.handle(command)

        is AssistantCommand.SaveNote,
        AssistantCommand.ReadNotes -> noteHandler.handle(command)

        is AssistantCommand.CallContact -> callHandler.handle(command)

        is AssistantCommand.SendMessage -> smsHandler.handle(command)

        is AssistantCommand.Unknown,
        is AssistantCommand.Rejected -> unknownHandler.handle(command)
    }
}
