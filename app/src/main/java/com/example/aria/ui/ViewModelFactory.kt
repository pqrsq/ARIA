package com.example.aria.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import com.example.aria.AriaApplication
import com.example.aria.LanguageSettings
import com.example.aria.actions.ActionExecutor
import com.example.aria.audit.AuditLog
import com.example.aria.command.CommandParser
import com.example.aria.history.HistoryStore
import com.example.aria.permissions.AndroidPermissionChecker
import com.example.aria.permissions.MicrophonePermissionChecker
import com.example.aria.permissions.PolicyAccessChecker
import com.example.aria.permissions.WriteSettingsChecker
import com.example.aria.voice.SpeechRecognizerManager
import com.example.aria.voice.TextToSpeechManager

/**
 * Dependency wiring for the assistant screen — still no DI framework.
 *
 * WHY A FACTORY (and not Hilt/Koin): this explicit graph wires the speech
 * managers, permission checkers, parser, action executor, and history store.
 * It stays small enough that a factory keeps the build fast and the wiring visible;
 * if it grows further, swapping in a container is a local change because screens
 * only ever ask for a ViewModel.
 *
 * The application context arrives through `CreationExtras`, so nothing here can
 * hold an Activity.
 */
fun stateViewModelFactory(): ViewModelProvider.Factory = viewModelFactory {
    initializer {
        val application = this[APPLICATION_KEY] as AriaApplication
        // Production and JVM lifecycle tests share the same factory implementation;
        // the Application supplies one process-scoped manager to every ViewModel.
        application.assistantViewModelFactory().create(AssistantViewModel::class.java)
    }
}

private fun AriaApplication.assistantViewModelFactory() = createAssistantViewModelFactory(
    speechRecognizerManager = speechRecognizerManager,
    permissionChecker = AndroidPermissionChecker(this),
    textToSpeechManager = textToSpeechManager,
    commandParser = commandParser,
    actionExecutor = actionExecutor,
    policyAccessChecker = policyAccessChecker,
    writeSettingsChecker = writeSettingsChecker,
    // PHASE 12: the real file-backed store. Not defaulted in the ViewModel on
    // purpose — production must wire this explicitly, or a no-op default would
    // make persistence quietly false everywhere while tests stayed green with a fake.
    historyStore = historyStore,
    // PHASE AUDIT LOG: production must use the application-owned file adapter.
    auditLog = auditLog,
    languageSettings = languageSettings
)

/**
 * The dependency-to-factory path used by [stateViewModelFactory]. Kept pure over
 * the platform contracts so lifecycle tests can exercise the same production
 * factory wiring with Application-owned test doubles, without constructing Android
 * framework services on the JVM.
 */
internal fun createAssistantViewModelFactory(
    speechRecognizerManager: SpeechRecognizerManager,
    permissionChecker: MicrophonePermissionChecker,
    textToSpeechManager: TextToSpeechManager,
    commandParser: CommandParser,
    actionExecutor: ActionExecutor,
    policyAccessChecker: PolicyAccessChecker = PolicyAccessChecker { false },
    writeSettingsChecker: WriteSettingsChecker = WriteSettingsChecker { false },
    historyStore: HistoryStore,
    auditLog: AuditLog = AuditLog.NO_OP,
    languageSettings: LanguageSettings = LanguageSettings()
): AssistantViewModelFactory = AssistantViewModelFactory(
    speechRecognizerManager = speechRecognizerManager,
    permissionChecker = permissionChecker,
    textToSpeechManager = textToSpeechManager,
    commandParser = commandParser,
    actionExecutor = actionExecutor,
    policyAccessChecker = policyAccessChecker,
    writeSettingsChecker = writeSettingsChecker,
    historyStore = historyStore,
    auditLog = auditLog,
    languageSettings = languageSettings
)

/**
 * Explicit factory used by tests and by any code that needs to inject fakes for
 * [SpeechRecognizerManager] and [TextToSpeechManager].
 */
class AssistantViewModelFactory(
    private val speechRecognizerManager: SpeechRecognizerManager,
    private val permissionChecker: MicrophonePermissionChecker,
    private val textToSpeechManager: TextToSpeechManager,
    private val commandParser: CommandParser,
    private val actionExecutor: ActionExecutor,
    private val policyAccessChecker: PolicyAccessChecker = PolicyAccessChecker { false },
    private val writeSettingsChecker: WriteSettingsChecker = WriteSettingsChecker { false },
    /**
     * PHASE 12 — required, so there is no production default that could silently
     * no-op. Tests pass an in-memory fake.
     */
    private val historyStore: HistoryStore,
    /** Defaults to no-op only for old JVM fixtures; production passes the real adapter. */
    private val auditLog: AuditLog = AuditLog.NO_OP,
    private val languageSettings: LanguageSettings = LanguageSettings()
) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        require(modelClass.isAssignableFrom(AssistantViewModel::class.java)) {
            "Unknown ViewModel class: ${modelClass.name}"
        }
        return AssistantViewModel(
            speechRecognizerManager = speechRecognizerManager,
            permissionChecker = permissionChecker,
            textToSpeechManager = textToSpeechManager,
            commandParser = commandParser,
            actionExecutor = actionExecutor,
            policyAccessChecker = policyAccessChecker,
            writeSettingsChecker = writeSettingsChecker,
            historyStore = historyStore,
            auditLog = auditLog,
            languageSettings = languageSettings
        ) as T
    }
}
