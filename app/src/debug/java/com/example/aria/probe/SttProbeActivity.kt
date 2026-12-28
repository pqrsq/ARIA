package com.example.aria.probe

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.util.Log
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.TextView
import com.example.aria.voice.RecordingDiagnostics
import com.example.aria.voice.putSpeechLanguageExtra
import java.util.Locale

/**
 * PHASE 1-PROBE — a measuring instrument, not a fix.
 *
 * WHAT IT IS FOR: six earlier instrumentation rounds ruled out ARIA's lifecycle,
 * result selection, endpointing, acoustic level and recogniser reuse. What is
 * still unknown is WHICH audio path the recognition service ends up using, and
 * whether ARIA's own process influences it. This screen answers that.
 *
 * WHY IT IS A SEPARATE PROCESS (`:sttprobe`, set in the debug manifest): if this
 * Activity ran in ARIA's main process it could not distinguish "the platform is
 * misbehaving" from "something ARIA started in its process is misbehaving".
 *
 * WHY IT USES NO ARIA PIPELINE: no SpeechRecognizerManager, no
 * AssistantViewModel, no AriaTheme, and no history. It owns its own recogniser.
 * The only ARIA helper is putSpeechLanguageExtra, required so the language extra
 * is identical to production; no production default is changed.
 *
 * WHAT IT DOES NOT DO: no audio is written, retained or transmitted. The only
 * audio-derived value is the maximum of onRmsChanged, one number per attempt.
 * It sets the same extras as ARIA and nothing else; in particular it does NOT set
 * EXTRA_PREFER_OFFLINE, because that would be a second variable. TTS is queried
 * only for availability; no speech is synthesized, and the temporary engine is
 * shut down after the raw status line is captured.
 *
 * UI IS DELIBERATELY CRUDE — plain Views, not Compose. A measuring instrument
 * should not depend on the theme, the icon set or any Compose machinery whose
 * behaviour could differ between processes.
 */
class SttProbeActivity : Activity() {

    private lateinit var modeGroup: RadioGroup
    private lateinit var languageGroup: RadioGroup
    private lateinit var serviceGroup: RadioGroup
    private lateinit var serviceLabel: TextView
    private lateinit var statusView: TextView
    private lateinit var resultsView: TextView
    private lateinit var ttsStatusView: TextView
    private lateinit var startButton: Button

    private var services: List<RecognizerTargets.Service> = emptyList()
    private var recognizer: SpeechRecognizer? = null
    private var ttsEngine: TextToSpeech? = null
    private val ttsHandler = Handler(Looper.getMainLooper())

    /** The attempt currently being measured; null when idle. */
    private var pending: ProbeAttempt? = null
    private var startedAt = 0L
    private var readyAt: Long? = null
    private var beginAt: Long? = null
    private var endAt: Long? = null
    private var rmsMax: Float? = null
    private val partials = mutableListOf<String>()

    /** Newest first, capped so a single screenshot holds the whole comparison. */
    private val history = ArrayDeque<ProbeAttempt>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        buildUi()
        loadRecognisers()
        queryTtsAvailability()
    }

    // ── UI ────────────────────────────────────────────────────────────────────

    private fun buildUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(32, 32, 32, 32)
            setBackgroundColor(Color.BLACK)
        }

        root.addView(header("ARIA STT Probe (debug only)"))
        root.addView(note(
            "Separate process: :sttprobe. No TTS speech, no ARIA pipeline, no audio stored.\n" +
                "Select en-US or fa-IR, then say each listed utterance once. rms_max is one scalar.\n" +
                "TTS availability is queried without speaking; wait for its raw status line."
        ))

        val permText = if (hasMicPermission()) {
            "microphone permission: GRANTED"
        } else {
            "microphone permission: MISSING — grant it in ARIA first, then reopen this screen."
        }
        statusView = note(permText).also { root.addView(it) }

        ttsStatusView = note("TTS availability: querying…").also {
            it.setTextIsSelectable(true)
            root.addView(it)
        }

        root.addView(header("Recognition language (debug measurement only)"))
        languageGroup = RadioGroup(this).apply { orientation = LinearLayout.HORIZONTAL }
        addLanguage("en-US", "en-US (current default)")
        addLanguage("fa-IR", "fa-IR (measurement only)")
        (languageGroup.getChildAt(0) as RadioButton).isChecked = true
        root.addView(languageGroup)

        root.addView(header("Mode"))
        modeGroup = RadioGroup(this).apply { orientation = RadioGroup.VERTICAL }
        addMode("A", "A — default (exactly what ARIA does)")
        addMode("B", "B — explicit service (pick below)")
        addMode("C", "C — on-device")
        (modeGroup.getChildAt(0) as RadioButton).isChecked = true
        root.addView(modeGroup)

        serviceLabel = note("Recogniser services are listed after the app starts.")
        root.addView(serviceLabel)
        serviceGroup = RadioGroup(this).apply { orientation = RadioGroup.VERTICAL }
        root.addView(serviceGroup)

        startButton = Button(this).apply {
            text = "LISTEN ONCE"
            setOnClickListener { startAttempt() }
        }
        root.addView(startButton)

        root.addView(header("Fixed utterances and attempts (copyable)"))
        resultsView = TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 11f
            typeface = android.graphics.Typeface.MONOSPACE
            setTextIsSelectable(true)
            text = utteranceListText() + "\n\nno attempts yet"
        }
        root.addView(
            ScrollView(this).apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
                )
                addView(resultsView)
            }
        )
        setContentView(root)
    }

    private fun header(text: String) = TextView(this).apply {
        this.text = text
        setTextColor(Color.WHITE)
        textSize = 16f
        setPadding(0, 24, 0, 8)
    }

    private fun note(text: String) = TextView(this).apply {
        this.text = text
        setTextColor(Color.LTGRAY)
        textSize = 12f
        gravity = Gravity.START
    }

    private fun addMode(id: String, label: String) {
        modeGroup.addView(RadioButton(this).apply {
            text = label
            tag = id
            setTextColor(Color.WHITE)
        })
    }

    private fun addLanguage(tag: String, label: String) {
        languageGroup.addView(RadioButton(this).apply {
            text = label
            this.tag = tag
            setTextColor(Color.WHITE)
        })
    }

    private fun selectedMode(): String {
        val checked = modeGroup.checkedRadioButtonId
        val button = modeGroup.findViewById<RadioButton>(checked)
        return (button?.tag as? String) ?: "A"
    }

    private fun selectedLanguageTag(): String {
        val checked = languageGroup.checkedRadioButtonId
        val button = languageGroup.findViewById<RadioButton>(checked)
        return (button?.tag as? String) ?: "en-US"
    }

    private fun selectedService(): RecognizerTargets.Service? {
        val checked = serviceGroup.checkedRadioButtonId
        val button = serviceGroup.findViewById<RadioButton>(checked) ?: return null
        return button.tag as? RecognizerTargets.Service
    }

    // ── discovery ─────────────────────────────────────────────────────────────

    private fun loadRecognisers() {
        services = RecognizerTargets.installedServices(this)
        serviceGroup.removeAllViews()
        if (services.isEmpty()) {
            serviceLabel.text = "no recognition services visible (package visibility?)"
            return
        }
        serviceLabel.text = "Installed recognition services (${services.size}):"
        services.forEach { service ->
            serviceGroup.addView(RadioButton(this).apply {
                text = "${service.label}\n    ${service.component.flattenToShortString()}"
                tag = service
                setTextColor(Color.WHITE)
                textSize = 12f
            })
        }
        // Pre-select the first so mode B is usable without an extra tap.
        (serviceGroup.getChildAt(0) as? RadioButton)?.isChecked = true
    }

    private fun hasMicPermission(): Boolean =
        checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    // ── one attempt ───────────────────────────────────────────────────────────

    private fun startAttempt() {
        if (!hasMicPermission()) {
            statusView.text = "microphone permission: MISSING — grant it in ARIA first."
            return
        }
        if (pending != null) {
            statusView.text = "an attempt is already running"
            return
        }

        val mode = selectedMode()
        val service = selectedService()
        val component = RecognizerTargets.describe(mode, service)
        val languageTag = selectedLanguageTag()
        val recognizerPath = when (mode) {
            "C" -> "on-device"
            "B" -> "explicit-service"
            else -> "system-default"
        }

        if (mode == "B" && service == null) {
            statusView.text = "mode B needs a service selected"
            return
        }

        partials.clear()
        rmsMax = null
        readyAt = null
        beginAt = null
        endAt = null
        startedAt = SystemClock.elapsedRealtime()

        pending = ProbeAttempt(
            mode = mode,
            component = component,
            capturing = currentCaptureDescription(),
            languageTag = languageTag,
            recognizerPath = recognizerPath,
            creationStatus = "pending"
        )

        // Report, never crash: an unavailable on-device recogniser is an expected
        // outcome on many devices, and "it is not there" is itself a finding.
        val created = RecognizerTargets.create(this, mode, service)
        if (created.isFailure) {
            pending = pending?.copy(creationStatus = "failed")
            val message = created.exceptionOrNull()?.message ?: "unknown"
            finishAttempt(errorCode = null, errorName = "UNAVAILABLE: $message")
            return
        }
        pending = pending?.copy(creationStatus = "success")
        val speech = created.getOrThrow()
        speech.setRecognitionListener(listener)
        recognizer = speech

        runCatching { speech.startListening(buildIntent(languageTag)) }
            .onFailure { finishAttempt(null, "START FAILED: ${it.message}") }

        statusView.text = "listening — mode $mode ($component), language $languageTag, path $recognizerPath"
    }

    /**
     * The SAME extras for every mode, so the only variable is the recogniser.
     *
     * en-US remains the default. fa-IR is available only as a debug measurement
     * choice; production's V1_1_RECOGNITION_LANGUAGE_TAG is not changed.
     * EXTRA_PREFER_OFFLINE is deliberately absent: forcing offline would confound
     * the very path comparison this probe exists to measure.
     */
    private fun buildIntent(languageTag: String): Intent =
        Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(
                RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                RecognizerIntent.LANGUAGE_MODEL_FREE_FORM
            )
            // Same intent-extra seam as AndroidSpeechRecognizerManager.
            putSpeechLanguageExtra(languageTag) { key, value -> putExtra(key, value) }
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
        }

    /**
     * What the system says is capturing right now.
     *
     * CAVEAT THAT MUST TRAVEL WITH THIS VALUE: without MODIFY_AUDIO_ROUTING this
     * API can legitimately return an EMPTY list even while a capture is active.
     * An empty value here is "not visible to this app", NOT "no microphone was
     * open". The 1F run produced five successful sessions with an empty list.
     */
    private fun currentCaptureDescription(): String =
        runCatching {
            val audio = getSystemService(AUDIO_SERVICE) as? android.media.AudioManager
            when {
                audio == null -> "no AudioManager"
                else -> {
                    val configs = audio.activeRecordingConfigurations
                    if (configs.isEmpty()) {
                        // NOT "no capture": see the caveat above.
                        "none-visible"
                    } else {
                        configs.joinToString(";") { config ->
                            val device = config.audioDevice
                            val name = device?.let { "${it.type}(${it.productName})" }
                                ?: "unknown"
                            "dev=$name silenced=${RecordingDiagnostics.clientSilenced(config)}"
                        }
                    }
                }
            }
        }.getOrElse { "error: ${it.message}" }

    private val listener = object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) {
            readyAt = SystemClock.elapsedRealtime() - startedAt
        }

        override fun onBeginningOfSpeech() {
            beginAt = SystemClock.elapsedRealtime() - startedAt
        }

        override fun onRmsChanged(rmsdB: Float) {
            // One scalar, max only. Nothing retained.
            val current = rmsMax
            if (current == null || rmsdB > current) rmsMax = rmsdB
        }

        override fun onBufferReceived(buffer: ByteArray?) {
            // Raw audio is discarded here too. The probe never keeps a byte.
        }

        override fun onEndOfSpeech() {
            // P3 asks for end_ms: the moment the service decided the utterance
            // was over. Recorded, never acted on.
            endAt = SystemClock.elapsedRealtime() - startedAt
        }

        override fun onError(error: Int) {
            finishAttempt(error, errorName(error))
        }

        override fun onResults(results: Bundle?) {
            finishAttempt(
                errorCode = null,
                errorName = null,
                final = firstTranscript(results),
                rawFinal = firstRawTranscript(results)
            )
        }

        override fun onPartialResults(partialResults: Bundle?) {
            val text = firstRawTranscript(partialResults)
            if (text != null) partials.add(text)
        }

        override fun onEvent(eventType: Int, params: Bundle?) = Unit
    }

    private fun firstTranscript(bundle: Bundle?): String? =
        firstRawTranscript(bundle)
            ?.trim()
            ?.takeIf { it.isNotEmpty() }

    /** The first hypothesis without trimming or dropping an empty string. */
    private fun firstRawTranscript(bundle: Bundle?): String? =
        bundle?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
            ?.firstOrNull()

    private fun errorName(code: Int): String = when (code) {
        SpeechRecognizer.ERROR_AUDIO -> "ERROR_AUDIO"
        SpeechRecognizer.ERROR_CLIENT -> "ERROR_CLIENT"
        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "ERROR_INSUFFICIENT_PERMISSIONS"
        SpeechRecognizer.ERROR_NETWORK -> "ERROR_NETWORK"
        SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "ERROR_NETWORK_TIMEOUT"
        SpeechRecognizer.ERROR_NO_MATCH -> "ERROR_NO_MATCH"
        SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "ERROR_RECOGNIZER_BUSY"
        SpeechRecognizer.ERROR_SERVER -> "ERROR_SERVER"
        SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "ERROR_SPEECH_TIMEOUT"
        // Numeric values avoid API-33 field references on minSdk 26 devices.
        12 -> "ERROR_LANGUAGE_NOT_SUPPORTED"
        13 -> "ERROR_LANGUAGE_UNAVAILABLE"
        else -> "ERROR_$code"
    }

    /**
     * Records the attempt exactly once, then tears the recogniser down.
     *
     * ORDER MATTERS: the record is completed and logged BEFORE destroy(), so a
     * destroy-triggered ERROR_CLIENT cannot overwrite a real result with a
     * spurious error.
     */
    private fun finishAttempt(
        errorCode: Int?,
        errorName: String?,
        final: String? = null,
        rawFinal: String? = null
    ) {
        val base = pending ?: return
        pending = null

        val attempt = base.copy(
            readyMs = readyAt,
            beginMs = beginAt,
            endMs = endAt,
            partials = partials.toList(),
            final = final,
            rawFinal = rawFinal,
            rmsMax = rmsMax,
            errorCode = errorCode,
            errorName = errorName
        )

        history.addFirst(attempt)
        while (history.size > MAX_HISTORY) history.removeLast()

        Log.d(TAG, attempt.logLine())
        render()

        val current = recognizer
        recognizer = null
        runCatching { current?.destroy() }
        statusView.text = "idle — last: ${attempt.outcome}"
    }

    private fun utteranceListText(): String = UTTERANCES.joinToString("\n")

    private fun render() {
        val attempts = if (history.isEmpty()) {
            "no attempts yet"
        } else {
            history.joinToString("\n\n") { it.logLine() }
        }
        resultsView.text = utteranceListText() + "\n\n" + attempts
    }

    /** Queries TTS availability without synthesizing speech or changing production TTS. */
    private fun queryTtsAvailability() {
        try {
            ttsEngine = TextToSpeech(applicationContext) { status ->
                // The constructor may call back before the assignment above finishes.
                ttsHandler.post { reportTtsAvailability(status) }
            }
        } catch (error: Exception) {
            ttsStatusView.text = "TTS availability: init_error=${errorDescription(error)}"
        }
    }

    private fun reportTtsAvailability(status: Int) {
        val engine = ttsEngine ?: return
        val fa = ttsLanguageStatus(engine, Locale.forLanguageTag("fa"))
        val faIr = ttsLanguageStatus(engine, Locale.forLanguageTag("fa-IR"))
        val voiceResult = runCatching { engine.voice }
        val voice = voiceResult.getOrNull()
        val currentVoice = when {
            voiceResult.isFailure -> "error:${errorDescription(voiceResult.exceptionOrNull())}"
            voice == null -> "none"
            else -> "${voice.name} (${voice.locale})"
        }
        val currentStatus = when {
            voiceResult.isFailure -> "error:${errorDescription(voiceResult.exceptionOrNull())}"
            voice == null -> "n/a"
            else -> ttsLanguageStatus(engine, voice.locale)
        }
        ttsStatusView.text = "TTS isLanguageAvailable raw ints: init_status=$status | " +
            "fa=$fa | fa-IR=$faIr | current_voice=$currentVoice | " +
            "current_voice_status=$currentStatus"

        // Do not leave a second TTS engine bound while recognition is measured.
        ttsEngine = null
        runCatching { engine.shutdown() }
    }

    /** Raw Android return value; an exception is reported rather than guessed. */
    private fun ttsLanguageStatus(engine: TextToSpeech, locale: Locale): String =
        try {
            engine.isLanguageAvailable(locale).toString()
        } catch (error: Exception) {
            "error:${errorDescription(error)}"
        }

    private fun errorDescription(error: Throwable?): String =
        error?.let { "${it.javaClass.simpleName}:${it.message}" } ?: "unknown"

    override fun onDestroy() {
        recognizer?.let { runCatching { it.destroy() } }
        recognizer = null
        ttsEngine?.let { runCatching { it.shutdown() } }
        ttsEngine = null
        super.onDestroy()
    }

    private companion object {
        const val TAG = "ARIA_PROBE"

        /** Enough for repeated attempts; the fixed list remains at the top of the view. */
        const val MAX_HISTORY = 20

        /** One line per utterance, in the same order used by docs/PHASE-FA-PHASE-A.md. */
        val UTTERANCES = listOf(
            "Volume: «صدا رو زیاد کن»",
            "Volume: «صدا رو کم کن»",
            "Silent: «گوشی رو سایلنت کن»",
            "Flashlight: «چراغ قوه رو روشن کن»",
            "Flashlight: «چراغ قوه رو خاموش کن»",
            "App: «کروم رو باز کن»",
            "Status: «ساعت چنده»",
            "Status: «باتری چقدره»",
            "Media: «آهنگ رو پخش کن»",
            "Media: «آهنگ بعدی»",
            "Consent: «بله»",
            "Consent: «لغو»",
            "Numbers: «صدا رو سی و پنج درصد کن»"
        )
    }
}
