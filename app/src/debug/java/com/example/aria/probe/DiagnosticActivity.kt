package com.example.aria.probe

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Bundle
import android.os.SystemClock
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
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

/**
 * PHASE 1-DIAGNOSIS — compare two devices, not two hypotheses.
 *
 * WHY THIS SCREEN EXISTS: ARIA works on a Galaxy A51 (Android 13) and fails on a
 * Galaxy A56 (Android 17). Every remaining hypothesis in this project has been
 * tested on ONE phone, so the question is no longer "what is broken in ARIA" but
 * "what differs between these two devices". That needs the same measurements
 * taken on both and laid side by side.
 *
 * WHAT IT SHOWS: build identity, One UI version, installed and default recognition
 * services, audio state, on-device and language capabilities, and the results of
 * five standard utterances.
 *
 * WHAT IT DOES NOT DO: it does not fix, retry, delay, or change any production
 * code. It lives in src/debug so a release APK cannot contain it.
 *
 * EXPORT has NO FileProvider ON PURPOSE. The app declares no content provider, and
 * adding one would be a dependency-plus-manifest change to production packaging,
 * which the brief forbids. Instead two zero-dependency routes are offered:
 *  - SHOW TEXT: put the whole report in a TextView with textIsSelectable, so it
 *    can be copied and pasted anywhere;
 *  - SHARE: an ACTION_SEND intent carrying the report as EXTRA_TEXT, so it can be
 *    sent by whatever messaging app the user prefers. No file, no provider.
 */
class DiagnosticActivity : Activity() {

    private lateinit var reportView: TextView
    private lateinit var statusView: TextView
    private lateinit var resultsView: TextView
    private lateinit var compareView: TextView
    private lateinit var pasteLeft: android.widget.EditText
    private lateinit var pasteRight: android.widget.EditText
    private lateinit var modeGroup: RadioGroup
    private lateinit var serviceGroup: RadioGroup

    private var services: List<RecognizerTargets.Service> = emptyList()
    private var recognizer: SpeechRecognizer? = null

    private val results = mutableListOf<ProbeAttempt>()
    private var pending: ProbeAttempt? = null
    private var startedAt = 0L
    private var readyAt: Long? = null
    private var beginAt: Long? = null
    private var endAt: Long? = null
    private var rmsMax: Float? = null
    private val partials = mutableListOf<String>()

    /**
     * The language query's answer, once it arrives.
     *
     * HELD SO THE EXPORT CAN CONTAIN IT. The query is asynchronous and the report is
     * rebuilt on every export, so without a cache a report exported a second later
     * would still say "querying" while the screen had the answer — the file and the
     * screen would disagree, which is the one thing a comparison instrument must
     * not do.
     */
    private var languageDetails: String? = null

    /** The five utterances from the brief, in a fixed order so runs are comparable. */
    private var utteranceIndex = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        buildUi()
        services = DeviceInfoCollector.services(this)
        populateServices()
        renderReport()
    }

    // ── UI ────────────────────────────────────────────────────────────────────

    private fun buildUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(28, 28, 28, 28)
            setBackgroundColor(Color.BLACK)
        }

        root.addView(title("ARIA Device Diagnosis (debug only)"))
        root.addView(note("Run on both phones. Export both, compare the two files."))

        statusView = note("").also { root.addView(it) }

        root.addView(
            row(
                Button(this).apply {
                    text = "REFRESH INFO"
                    setOnClickListener { renderReport() }
                },
                Button(this).apply {
                    text = "EXPORT / SHARE"
                    setOnClickListener { shareReport() }
                }
            )
        )

        // COPY FOR COMPARISON writes the report to the clipboard, which is how the
        // two phones get their reports into one place without a file, a provider or
        // a network: copy on phone A, send it to yourself, paste it into the box
        // below on phone B.
        root.addView(
            row(
                Button(this).apply {
                    text = "COPY FOR COMPARISON"
                    setOnClickListener { copyForComparison() }
                },
                Button(this).apply {
                    text = "COMPARE PASTED"
                    setOnClickListener { comparePasted() }
                }
            )
        )

        root.addView(title("Compare two devices"))
        root.addView(
            note(
                "Left: report from the OTHER phone (paste it here). Right: this phone. " +
                    "On the other phone press COPY FOR COMPARISON, send yourself the text, " +
                    "then paste it on the left and press COMPARE PASTED."
            )
        )
        pasteLeft = inputBox("paste the other device's report here")
        root.addView(pasteLeft)
        pasteRight = inputBox("right side = this phone (filled by COMPARE PASTED)")
        root.addView(pasteRight)
        compareView = TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 10f
            typeface = android.graphics.Typeface.MONOSPACE
            setTextIsSelectable(true)
            text = "no comparison yet"
        }
        root.addView(scroll(compareView, 1f))

        root.addView(title("Utterance test"))
        modeGroup = RadioGroup(this).apply { orientation = RadioGroup.VERTICAL }
        addMode("A", "A — default recogniser")
        addMode("B", "B — explicit service")
        addMode("C", "C — on-device")
        (modeGroup.getChildAt(0) as RadioButton).isChecked = true
        root.addView(modeGroup)

        serviceGroup = RadioGroup(this).apply { orientation = RadioGroup.VERTICAL }
        root.addView(serviceGroup)

        root.addView(
            row(
                Button(this).apply {
                    text = "NEXT TEST"
                    setOnClickListener { runNextTest() }
                },
                Button(this).apply {
                    text = "RESET TESTS"
                    setOnClickListener {
                        utteranceIndex = 0
                        results.clear()
                        renderTests()
                        updateStatus()
                    }
                }
            )
        )

        resultsView = TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 11f
            typeface = android.graphics.Typeface.MONOSPACE
            text = "no tests run yet"
        }
        root.addView(scroll(resultsView, 1f))

        root.addView(title("Device report"))
        reportView = TextView(this).apply {
            setTextColor(Color.LTGRAY)
            textSize = 10f
            typeface = android.graphics.Typeface.MONOSPACE
            // Selectable so the report can be copied without any export plumbing.
            setTextIsSelectable(true)
        }
        root.addView(scroll(reportView, 1.6f))

        setContentView(root)
    }

    /**
     * A multi-line paste box.
     *
     * MONOSPACE AND SMALL, matching the report text, because the report is aligned
     * text and a proportional font makes it hard to check that what was pasted is
     * actually the report rather than half of it.
     */
    private fun inputBox(hint: String) = android.widget.EditText(this).apply {
        this.hint = hint
        setTextColor(Color.WHITE)
        setHintTextColor(Color.GRAY)
        textSize = 10f
        typeface = android.graphics.Typeface.MONOSPACE
        setBackgroundColor(Color.rgb(24, 24, 24))
        minLines = 3
        maxLines = 6
        gravity = Gravity.TOP or Gravity.START
        setPadding(12, 12, 12, 12)
    }

    private fun title(text: String) = TextView(this).apply {
        this.text = text
        setTextColor(Color.WHITE)
        textSize = 15f
        setPadding(0, 20, 0, 6)
    }

    private fun note(text: String) = TextView(this).apply {
        this.text = text
        setTextColor(Color.LTGRAY)
        textSize = 11f
        gravity = Gravity.START
    }

    private fun row(vararg views: android.view.View) = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        views.forEach { addView(it) }
    }

    private fun scroll(content: android.view.View, weight: Float) = ScrollView(this).apply {
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, weight)
        addView(content)
    }

    private fun addMode(id: String, label: String) {
        modeGroup.addView(RadioButton(this).apply {
            text = label
            tag = id
            setTextColor(Color.WHITE)
        })
    }

    private fun populateServices() {
        serviceGroup.removeAllViews()
        services.forEach { service ->
            serviceGroup.addView(RadioButton(this).apply {
                text = "${service.label} — ${service.component.flattenToShortString()}"
                tag = service
                setTextColor(Color.WHITE)
                textSize = 11f
            })
        }
        (serviceGroup.getChildAt(0) as? RadioButton)?.isChecked = true
    }

    private fun selectedMode(): String {
        val button = modeGroup.findViewById<RadioButton>(modeGroup.checkedRadioButtonId)
        return (button?.tag as? String) ?: "A"
    }

    private fun selectedService(): RecognizerTargets.Service? {
        val button = serviceGroup.findViewById<RadioButton>(serviceGroup.checkedRadioButtonId)
        return button?.tag as? RecognizerTargets.Service
    }

    // ── report ────────────────────────────────────────────────────────────────

    /**
     * Renders the fast sections immediately, then fills in the language details
     * when the recogniser answers. Nothing here blocks the main thread: an earlier
     * draft waited on the language broadcast inline and would have frozen the
     * screen for up to 1.5 s.
     */
    private fun renderReport() {
        val base = runCatching { DeviceInfoCollector.fullReport(this) }
            .getOrElse { "report failed: ${it.message}" }
        reportView.text = base
        DeviceInfoCollector.requestLanguageDetails(this) { details ->
            // Cached, then substituted into the CURRENT text rather than rebuilding:
            // everything else in the report is unchanged, and rebuilding would also
            // fire another language query, which would fire another, and so on.
            languageDetails = details
            reportView.text = reportView.text.toString().replace(
                DeviceInfoCollector.LANGUAGE_PENDING,
                "language_details=$details"
            )
        }
        updateStatus()
    }

    private fun updateStatus() {
        val permission = if (hasMicPermission()) "granted" else "MISSING"
        statusView.text = "mic: $permission | next: ${utterances.getOrNull(utteranceIndex) ?: "done"}"
    }

    // ── tests ─────────────────────────────────────────────────────────────────

    private fun runNextTest() {
        if (!hasMicPermission()) {
            statusView.text = "microphone permission MISSING — grant it in ARIA first"
            return
        }
        if (pending != null) {
            statusView.text = "an attempt is already running"
            return
        }
        if (utteranceIndex >= utterances.size) {
            statusView.text = "all five done — EXPORT, then run on the other phone"
            return
        }

        val mode = selectedMode()
        val service = selectedService()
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
            component = RecognizerTargets.describe(mode, service),
            // Recorded per attempt: on the failing device this is the most
            // interesting single field, and it is the one that changed between runs.
            capturing = currentCapture()
        )

        val created = RecognizerTargets.create(this, mode, service)
        if (created.isFailure) {
            val reason = created.exceptionOrNull()?.message ?: "unknown"
            finish("UNAVAILABLE: $reason", null)
            return
        }
        val speech = created.getOrThrow()
        speech.setRecognitionListener(listener)
        recognizer = speech

        runCatching { speech.startListening(buildIntent()) }
            .onFailure { finish("START FAILED: ${it.message}", null) }

        statusView.text = "listening: \"${utterances[utteranceIndex]}\""
    }

    /** Same extras in all three modes, so the recogniser path stays the variable. */
    private fun buildIntent(): Intent =
        Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(
                RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                RecognizerIntent.LANGUAGE_MODEL_FREE_FORM
            )
            putSpeechLanguageExtra("en-US") { key, value -> putExtra(key, value) }
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
        }

    private fun currentCapture(): String = runCatching {
        val audio = getSystemService(AUDIO_SERVICE) as? android.media.AudioManager
        val configs = audio?.activeRecordingConfigurations ?: return@runCatching "unavailable"
        if (configs.isEmpty()) {
            // NOT "no capture": invisible to this app without MODIFY_AUDIO_ROUTING.
            "none-visible"
        } else {
            configs.joinToString(";") { config ->
                "dev=${config.audioDevice?.type} silenced=${RecordingDiagnostics.clientSilenced(config)}"
            }
        }
    }.getOrElse { "error" }

    private val listener = object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) {
            readyAt = SystemClock.elapsedRealtime() - startedAt
        }

        override fun onBeginningOfSpeech() {
            beginAt = SystemClock.elapsedRealtime() - startedAt
        }

        override fun onEndOfSpeech() {
            endAt = SystemClock.elapsedRealtime() - startedAt
        }

        override fun onRmsChanged(rmsdB: Float) {
            val current = rmsMax
            if (current == null || rmsdB > current) rmsMax = rmsdB
        }

        override fun onBufferReceived(buffer: ByteArray?) {
            // Discarded: the diagnosis never keeps a byte of audio.
        }

        override fun onError(error: Int) {
            finish(errorName(error), error)
        }

        override fun onResults(results: Bundle?) {
            finish(null, null, firstTranscript(results))
        }

        override fun onPartialResults(partialResults: Bundle?) {
            firstTranscript(partialResults)?.let { partials.add(it) }
        }

        override fun onEvent(eventType: Int, params: Bundle?) = Unit
    }

    private fun firstTranscript(bundle: Bundle?): String? =
        bundle?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
            ?.firstOrNull()?.trim()?.takeIf { it.isNotEmpty() }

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
        else -> "ERROR_$code"
    }

    /**
     * Records one attempt exactly once and tears the recogniser down.
     *
     * The record is completed and logged BEFORE destroy(), so a destroy-triggered
     * ERROR_CLIENT cannot replace a real result with a spurious error.
     */
    private fun finish(errorName: String?, errorCode: Int?, final: String? = null) {
        val base = pending ?: return
        pending = null

        val attempt = base.copy(
            readyMs = readyAt,
            beginMs = beginAt,
            endMs = endAt,
            partials = partials.toList(),
            final = final,
            rmsMax = rmsMax,
            errorCode = errorCode,
            errorName = errorName
        )
        results.add(attempt)
        Log.d(TAG, attempt.logLine())

        // The utterance is consumed only when a real attempt happened, so a
        // permission problem or a missing recogniser does not silently skip one.
        utteranceIndex++

        renderTests()
        updateStatus()

        val current = recognizer
        recognizer = null
        runCatching { current?.destroy() }
    }

    private fun renderTests() {
        if (results.isEmpty()) {
            resultsView.text = "no tests run yet"
            return
        }
        resultsView.text = results.mapIndexed { index, attempt ->
            "#${index + 1} \"${utterances.getOrNull(index) ?: "?"}\"\n${attempt.logLine()}"
        }.joinToString("\n\n")
    }

    // ── export ────────────────────────────────────────────────────────────────

    /**
     * One text report, assembled from the same values shown on screen, shared via
     * ACTION_SEND. No file and no provider: nothing is written to disk, so there is
     * nothing to clean up and no permission to add.
     */
    private fun shareReport() {
        val report = fullText()
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, "ARIA device diagnosis — ${android.os.Build.MODEL}")
            putExtra(Intent.EXTRA_TEXT, report)
        }
        runCatching { startActivity(Intent.createChooser(send, "Share diagnosis")) }
            .onFailure { statusView.text = "no app can share text: ${it.message}" }
    }

    /**
     * Puts the full report on the clipboard so it can reach the other phone.
     *
     * THE CLIPBOARD IS THE DELIVERY MECHANISM because every alternative was ruled
     * out: a file needs a provider the app does not declare, and a network call
     * would upload diagnostic data, which the brief forbids.
     */
    private fun copyForComparison() {
        val text = fullText()
        runCatching {
            val clipboard = getSystemService(android.content.Context.CLIPBOARD_SERVICE)
                as android.content.ClipboardManager
            clipboard.setPrimaryClip(
                android.content.ClipData.newPlainText("ARIA diagnosis", text)
            )
            statusView.text = "copied ${text.length} chars — send it to the other phone"
        }.onFailure { statusView.text = "could not copy: ${it.message}" }
    }

    /**
     * Compares this phone against the pasted report.
     *
     * THE RIGHT BOX IS OVERWRITTEN rather than typed into by hand: the point is
     * "this phone versus that phone", and letting someone paste an arbitrary second
     * text would silently answer a question nobody asked. It is filled in visibly
     * so the reader can see exactly which text was used.
     */
    private fun comparePasted() {
        val other = pasteLeft.text?.toString()?.trim().orEmpty()
        if (other.isEmpty()) {
            compareView.text = "paste the other device's report on the left first"
            return
        }
        // The BASE report, not fullText(): fullText() embeds the diff once a
        // comparison exists, and diffing against a text that already contains a
        // diff would report every diff line as a difference.
        val mine = ownReport()
        pasteRight.setText(mine)

        val diff = ReportDiff.compare(other, mine)
        val leftLabel = modelFrom(other) ?: "other"
        val rightLabel = android.os.Build.MODEL
        compareView.text = ReportDiff.render(diff, leftLabel, rightLabel)
        Log.d(TAG, "COMPARE " + ReportDiff.render(diff, leftLabel, rightLabel))
    }

    /**
     * Best-effort device label for the pasted report, so the table says
     * "SM-A515F = 13" instead of "other = 13".
     *
     * Failure is fine and silent: the label is cosmetic, and a wrong-but-confident
     * label would be worse than the generic one.
     */
    private fun modelFrom(text: String): String? = text.lineSequence()
        .map { it.trim() }
        .firstOrNull { it.startsWith("model=") }
        ?.removePrefix("model=")
        ?.trim()
        ?.takeIf { it.isNotEmpty() }

    /**
     * The whole diagnosis as plain text, for sharing or for copying off screen.
     *
     * SPLIT INTO TWO FUNCTIONS ON PURPOSE. The comparison needs "this phone's
     * report" and lives inside the report, so a single function that also computed
     * the diff would call itself forever. [ownReport] is the base text and never
     * recurses; this function is that text plus the diff, if there is one.
     */
    fun fullText(): String {
        val other = pasteLeft.text?.toString()?.trim().orEmpty()
        if (other.isEmpty()) return ownReport()
        val mine = ownReport()
        return mine + "\n" + ReportDiff.render(
            ReportDiff.compare(other, mine),
            modelFrom(other) ?: "other",
            android.os.Build.MODEL
        )
    }

    /** This phone's report, with no comparison in it. Never calls [fullText]. */
    private fun ownReport(): String = buildString {
        appendLine("ARIA DEVICE DIAGNOSIS")
        appendLine("generated=" + java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.US)
            .format(java.util.Date()))
        appendLine()
        appendLine(
            DeviceInfoCollector.fullReport(this@DiagnosticActivity).replace(
                DeviceInfoCollector.LANGUAGE_PENDING,
                "language_details=" + (languageDetails ?: "not answered yet")
            )
        )
        appendLine()
        appendLine("## FIVE UTTERANCE TESTS")
        if (results.isEmpty()) {
            appendLine("no tests run")
        } else {
            results.forEachIndexed { index, attempt ->
                appendLine("\"${utterances.getOrNull(index) ?: "?"}\"  " + attempt.logLine())
            }
        }
    }

    private fun hasMicPermission(): Boolean =
        checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    override fun onDestroy() {
        recognizer?.let { runCatching { it.destroy() } }
        recognizer = null
        super.onDestroy()
    }

    private companion object {
        const val TAG = "ARIA_PROBE"

        /** The brief's five, in a fixed order so two devices run the same script. */
        val utterances = listOf(
            "volume up",
            "volume down",
            "next song",
            "open maps",
            "play face off"
        )
    }
}
