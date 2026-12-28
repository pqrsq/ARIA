package com.example.aria.probe

import android.app.Activity
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.TextView
import com.example.aria.voice.AndroidSpeechRecognizerManager
import com.example.aria.voice.SpeechEvent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch

/**
 * Debug-only end-to-end probe for the production recognizer manager.
 *
 * This is deliberately separate from [SttProbeActivity]. The older activity owns
 * a raw [android.speech.SpeechRecognizer] and therefore cannot observe the
 * production manager's fallback. This activity instead owns an
 * [AndroidSpeechRecognizerManager], supplies the selected language through its
 * existing constructor seam, and displays the manager's public events.
 *
 * No permission is requested here. The app's existing RECORD_AUDIO grant must
 * already be present. No audio is stored; transcripts are shown only in this
 * debug activity's in-memory event list. ARIA_STT remains the manager's existing
 * debuggable diagnostic channel and is not duplicated here.
 */
class ManagerFallbackProbeActivity : Activity() {

    private lateinit var languageGroup: RadioGroup
    private lateinit var statusView: TextView
    private lateinit var eventsView: TextView

    private val eventLines = mutableListOf<String>()
    private val managerScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var collectionJob: Job? = null
    private var manager: AndroidSpeechRecognizerManager? = null
    private var listenCount = 0
    private var sessionActive = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        buildUi()
    }

    private fun buildUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(28, 28, 28, 28)
            setBackgroundColor(Color.BLACK)
        }

        root.addView(text("ARIA Manager Fallback Probe (debug only)", 18, Color.WHITE))
        root.addView(text(
            "Drives the production AndroidSpeechRecognizerManager with the selected language.\n" +
                "The existing STT Probe A/B/C modes are separate and unchanged.\n" +
                "Grant ARIA's existing microphone permission before listening; this screen does not request it.",
            12,
            Color.LTGRAY
        ))

        root.addView(text("Recognition language (debug override)", 16, Color.WHITE))
        languageGroup = RadioGroup(this).apply { orientation = LinearLayout.HORIZONTAL }
        addLanguage("en-US", "en-US (default)")
        addLanguage("fa-IR", "fa-IR (debug override)")
        (languageGroup.getChildAt(0) as RadioButton).isChecked = true
        root.addView(languageGroup)

        val buttons = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        buttons.addView(Button(this).apply {
            text = "LISTEN ONCE"
            setOnClickListener { listenOnce() }
        })
        buttons.addView(Button(this).apply {
            text = "CANCEL"
            setOnClickListener { cancelListening() }
        })
        root.addView(buttons)

        statusView = text("Ready. Select a language, then tap LISTEN ONCE.", 12, Color.LTGRAY)
        root.addView(statusView)

        eventsView = TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 12f
            typeface = android.graphics.Typeface.MONOSPACE
            setTextIsSelectable(true)
            text = "No manager events yet."
        }
        root.addView(
            ScrollView(this).apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    0,
                    1f
                )
                addView(eventsView)
            }
        )
        setContentView(root)
    }

    private fun text(value: String, size: Int, color: Int) = TextView(this).apply {
        text = value
        textSize = size.toFloat()
        setTextColor(color)
        gravity = Gravity.START
        setPadding(0, 12, 0, 12)
    }

    private fun addLanguage(tag: String, label: String) {
        languageGroup.addView(RadioButton(this).apply {
            text = label
            this.tag = tag
            setTextColor(Color.WHITE)
        })
    }

    private fun selectedLanguageTag(): String {
        val checked = languageGroup.checkedRadioButtonId
        val button = languageGroup.findViewById<RadioButton>(checked)
        return (button?.tag as? String) ?: "en-US"
    }

    /** Starts one owned manager session; the language is captured at this button press. */
    private fun listenOnce() {
        if (sessionActive) {
            statusView.text = "An attempt is active. Tap CANCEL before starting another."
            return
        }

        collectionJob?.cancel()
        manager?.release()

        val languageTag = selectedLanguageTag()
        val ownedManager = AndroidSpeechRecognizerManager(
            applicationContext,
            languageTag = languageTag
        )
        manager = ownedManager
        sessionActive = true
        listenCount++
        eventLines += "--- LISTEN #$listenCount | language=$languageTag ---"
        renderEvents()

        // UNDISPATCHED establishes the hot-flow subscription before the manager
        // can emit its first callback. The manager itself marshals to Main.
        collectionJob = managerScope.launch(start = CoroutineStart.UNDISPATCHED) {
            ownedManager.events.collect { event -> onManagerEvent(event) }
        }
        statusView.text = "LISTEN #$listenCount | language=$languageTag | starting manager"
        ownedManager.startListening()
    }

    private fun cancelListening() {
        val current = manager ?: return
        current.cancel()
        sessionActive = false
        eventLines += "CANCEL requested"
        statusView.text = "CANCEL requested; the manager filters late callbacks"
        renderEvents()
    }

    private fun onManagerEvent(event: SpeechEvent) {
        eventLines += describeEvent(event)
        when (event) {
            is SpeechEvent.FinalResult -> sessionActive = false
            is SpeechEvent.Failure -> sessionActive = false
            else -> Unit
        }
        when (event) {
            is SpeechEvent.RecognizerFallback -> {
                statusView.text = "Fallback event received; see the event list and ARIA_STT"
            }
            is SpeechEvent.FinalResult, is SpeechEvent.Failure -> {
                statusView.text = "Terminal manager event received; see the event list"
            }
            else -> Unit
        }
        renderEvents()
    }

    /** Includes every public event field needed to distinguish fallback from terminal failure. */
    private fun describeEvent(event: SpeechEvent): String = when (event) {
        SpeechEvent.ReadyForSpeech -> "ReadyForSpeech"
        is SpeechEvent.PartialResult -> "PartialResult(text=\"${event.text}\")"
        SpeechEvent.EndOfSpeech -> "EndOfSpeech"
        is SpeechEvent.FinalResult -> "FinalResult(text=\"${event.text}\")"
        is SpeechEvent.Failure ->
            "Failure(error=${event.error}, boundaryContained=${event.boundaryContained})"
        is SpeechEvent.RecognizerFallback ->
            "RecognizerFallback(error=${event.error}, from=${event.from}, to=${event.to})"
    }

    private fun renderEvents() {
        eventsView.text = eventLines.joinToString(separator = "\n")
    }

    override fun onDestroy() {
        collectionJob?.cancel()
        manager?.release()
        managerScope.cancel()
        super.onDestroy()
    }
}
