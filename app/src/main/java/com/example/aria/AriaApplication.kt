package com.example.aria

import android.app.Application
import com.example.aria.actions.ActionExecutor
import com.example.aria.audit.AuditLog
import com.example.aria.audit.FileAuditLog
import com.example.aria.actions.createAndroidActionExecutor
import com.example.aria.command.CommandParser
import com.example.aria.command.LanguageAwareCommandParser
import com.example.aria.history.FileHistoryStore
import com.example.aria.history.HistoryStore
import com.example.aria.permissions.DndAccessChecker
import com.example.aria.permissions.PolicyAccessChecker
import com.example.aria.permissions.WriteSettingsAccessChecker
import com.example.aria.permissions.WriteSettingsChecker
import com.example.aria.voice.AndroidSpeechRecognizerManager
import com.example.aria.voice.AndroidTextToSpeechManager
import com.example.aria.voice.SpeechRecognizerManager
import com.example.aria.voice.TextToSpeechManager

/**
 * Process-scoped owner of the two audio engines.
 *
 * WHY THIS CLASS EXISTS (Phase 2, extended in Phase 3)
 * `SpeechRecognizer` and `TextToSpeech` both need a `Context` and both are
 * expensive to build. Creating either inside a Composable rebuilt the platform
 * object on recomposition; creating them in the ViewModel dragged Android classes
 * into logic that must stay unit-testable. The Application is the correct owner:
 * one of each per process, no Activity leak, and the ViewModel factory can hand
 * them over.
 *
 * It is also the single seam where a fake can be injected in a future test.
 */
class AriaApplication : Application() {

    /** Process-local debug language selection; never persisted. */
    val languageSettings = LanguageSettings()

    // Held as explicit Lazy<T> delegates (not `by lazy` directly) so onTerminate
    // can ask isInitialized() — that API does not exist for plain delegated vals.
    private val speechRecognizerLazy = lazy {
        AndroidSpeechRecognizerManager(
            applicationContext,
            languageTagProvider = languageSettings::current
        )
    }

    /** Lazily created so a cold start that never opens the mic pays nothing. */
    val speechRecognizerManager: SpeechRecognizerManager by speechRecognizerLazy

    /**
     * PHASE 3 — lazily created for the same reason as the recogniser: binding to
     * a system TTS service is not free, and a user who never speaks should not
     * pay for it.
     */
    private val textToSpeechLazy = lazy { AndroidTextToSpeechManager(applicationContext) }

    /** The app-wide speech engine. One per process. */
    val textToSpeechManager: TextToSpeechManager by textToSpeechLazy

    /**
     * PHASE 6 — the parser is stateless and pure, so one instance per process is
     * plenty; a stale instance cannot exist.
     */
    val commandParser: CommandParser by lazy {
        LanguageAwareCommandParser(languageTagProvider = languageSettings::current)
    }

    /**
     * PHASE 6.5 (D2) — the permission seam the ViewModel re-checks when the app
     * returns from Settings. Owned here so one instance serves the whole process
     * and the ViewModel never touches `NotificationManager`.
     */
    val policyAccessChecker: PolicyAccessChecker by lazy {
        DndAccessChecker.create(applicationContext)
    }

    /** Separate special-access check used only for Settings.System writes. */
    val writeSettingsChecker: WriteSettingsChecker by lazy {
        WriteSettingsAccessChecker.create(applicationContext)
    }

    /**
     * PHASE 6 — the action executor and its handlers.
     *
     * WHY OWNED HERE: handlers read system services (`AudioManager`,
     * `PackageManager`, `NotificationManager`, `CameraManager`, `Settings.System`)
     * through thin adapters that hold the
     * *application* context, so a single process-wide instance is correct and
     * cannot leak an Activity. Building it lazily means a cold start that never
     * speaks never touches `PackageManager`.
     *
     * Exposed as the [ActionExecutor] interface so the ViewModel depends on the
     * contract, not on the Android implementation.
     */
    private val actionExecutorLazy = lazy { createAndroidActionExecutor(applicationContext) }

    val actionExecutor: ActionExecutor by actionExecutorLazy

    /**
     * PHASE 12 — the persisted command history.
     *
     * WHY OWNED HERE: it is process-scoped (one file, one writer) and needs the
     * application context to find `filesDir`. Building it lazily means a cold
     * start that never finishes an interaction does not touch the disk.
     *
     * Exposed as the [HistoryStore] interface so the factory wires a contract and
     * a test can substitute a fake.
     */
    val historyStore: HistoryStore by lazy {
        FileHistoryStore(directory = filesDir)
    }

    /**
     * PHASE AUDIT LOG — ARIA's own decisions, kept separately from history.
     * The application owns one app-private JSONL adapter per process. It is
     * lazy for the same reason as history: a cold start that never acts does
     * not touch the audit file.
     */
    val auditLog: AuditLog by lazy {
        FileAuditLog(directory = filesDir)
    }

    /**
     * Releases both engines for a clean shutdown.
     *
     * HONEST LIMITATION: Android documents `onTerminate` as emulator-only — it is
     * *not* called on a real phone, because the system normally just kills the
     * process. It is kept because it is the only ordered teardown hook an
     * Application has, and it costs nothing.
     *
     * WHY THAT IS STILL NOT A LEAK: both engines hold the **application** context
     * only, are single instances per process, and are backed by system services
     * the OS reclaims with the process. Nothing here can keep a destroyed
     * Activity alive. The parts that must stop *promptly* — the microphone and
     * any speech output — are stopped in `AssistantViewModel.onAppBackgrounded()`
     * and `onCleared()` instead.
     */
    override fun onTerminate() {
        if (textToSpeechLazy.isInitialized()) textToSpeechLazy.value.shutdown()
        if (speechRecognizerLazy.isInitialized()) speechRecognizerLazy.value.release()
        super.onTerminate()
    }
}
