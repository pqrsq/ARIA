package com.example.aria.probe

import android.content.Context
import android.content.Intent
import android.os.Build
import android.speech.RecognitionService
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.os.Handler
import android.os.Looper
import com.example.aria.voice.RecordingDiagnostics

/**
 * PHASE 1-DIAGNOSIS — everything about THIS device that could differ from another.
 *
 * WHY IT EXISTS: ARIA works on a Galaxy A51 (Android 13) and fails on a Galaxy A56
 * (Android 17). Every hypothesis formed in this project so far — lifecycle, result
 * selection, endpointing, acoustics, recogniser reuse — has been excluded on the
 * failing device alone. The remaining question cannot be answered with one phone:
 * it needs to know WHICH facts differ between the two.
 *
 * WHAT IT COLLECTS: build identity, One UI version, installed recognition services,
 * the resolved default service, audio devices and recording configuration, and
 * whether an on-device recogniser exists with which languages.
 *
 * WHAT IT DOES NOT DO: no audio is recorded, no samples are stored, nothing is
 * uploaded. It only reads public API values and returns them as text.
 *
 * EVERY API IS PUBLIC — checked against AOSP source rather than assumed, because
 * three earlier rounds in this project failed on @hide constants and on constants
 * belonging to a different class:
 *   Build.MODEL / MANUFACTURER / DISPLAY / ID / VERSION.RELEASE / SDK_INT  public
 *   PackageManager.queryIntentServices(Intent, int)                       public
 *   PackageManager.resolveService(Intent, int)                            public
 *   RecognitionService.SERVICE_INTERFACE                                  public
 *   SpeechRecognizer.isOnDeviceRecognitionAvailable(Context)              public, API 31
 *   RecognizerIntent.ACTION_GET_LANGUAGE_DETAILS and its extras           public
 *   RecognizerIntent.EXTRA_SUPPORTED_LANGUAGES / EXTRA_LANGUAGE_PREFERENCE public
 */
object DeviceInfoCollector {

    /**
     * What [fullReport] writes where the language answer belongs.
     *
     * A SHARED CONSTANT, NOT A LITERAL IN TWO PLACES. The Activity has to find this
     * exact text again to substitute the real answer once the query returns; if the
     * two copies ever drifted, the screen would keep saying "querying" forever and
     * nothing would fail loudly to say so.
     */
    const val LANGUAGE_PENDING = "language_details=(querying asynchronously)"

    /**
     * Build identity plus the vendor skin version.
     *
     * ONE UI IS READ FROM THE PUBLIC SYSTEM PROPERTY, not from a Samsung SDK:
     * `ro.build.version.oneui` is how the vendor stamps it, and reading a system
     * property through reflection is the only way to get it without a dependency.
     * If the property is absent — any non-Samsung device — it reports "n/a", which
     * is itself a useful line in a comparison.
     */
    fun deviceInfo(context: Context): String = buildString {
        appendLine("model=${Build.MODEL}")
        appendLine("manufacturer=${Build.MANUFACTURER}")
        appendLine("android_release=${Build.VERSION.RELEASE}")
        appendLine("sdk_int=${Build.VERSION.SDK_INT}")
        appendLine("build_id=${Build.ID}")
        appendLine("build_display=${Build.DISPLAY}")
        appendLine("fingerprint=${Build.FINGERPRINT}")
        appendLine("oneui=${systemProperty("ro.build.version.oneui")}")
        appendLine("packages=${context.packageName} v${appVersion(context)}")
    }

    /** Version name of this build, so two reports are known to be comparable. */
    private fun appVersion(context: Context): String = runCatching {
        context.packageManager.getPackageInfo(context.packageName, 0).versionName
    }.getOrNull() ?: "?"

    /**
     * Reads a system property without any dependency.
     *
     * Reflection on `android.os.SystemProperties` is used because there is no
     * public API for arbitrary properties. It is wrapped in runCatching and the
     * class is looked up by name, so a device that hides it degrades to "n/a"
     * instead of throwing at class-load time.
     */
    private fun systemProperty(key: String): String = runCatching {
        val clazz = Class.forName("android.os.SystemProperties")
        val get = clazz.getMethod("get", String::class.java)
        val value = get.invoke(null, key) as? String
        value?.takeIf { it.isNotBlank() } ?: "n/a"
    }.getOrElse { "n/a" }

    /** Every installed recognition service, in a stable order. */
    fun services(context: Context): List<RecognizerTargets.Service> =
        RecognizerTargets.installedServices(context)

    /** The service the platform would pick for a plain recognition Intent. */
    fun defaultService(context: Context): String = runCatching {
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
        val resolved = context.packageManager.resolveService(intent, 0)
        val info = resolved?.serviceInfo ?: return@runCatching "none"
        "${info.packageName}/${info.name}"
    }.getOrElse { "error: ${it.message}" }

    /**
     * Audio state, as seen by an ordinary app.
     *
     * THE CAVEAT THAT MUST TRAVEL WITH THE RECORDING LIST: without
     * MODIFY_AUDIO_ROUTING, `getActiveRecordingConfigurations()` can return an
     * EMPTY list while a capture is running. An empty value means "not visible to
     * this app", never "no microphone is open" — the 1F run had five successful
     * sessions with an empty list.
     */
    fun audioInfo(context: Context): String = buildString {
        val audio = context.getSystemService(Context.AUDIO_SERVICE)
            as? android.media.AudioManager
        if (audio == null) {
            appendLine("audio_manager=unavailable")
            return@buildString
        }
        appendLine("mode=${runCatching { audio.mode }.getOrElse { -1 }}")
        appendLine("sco_on=${runCatching { audio.isBluetoothScoOn() }.getOrElse { false }}")
        appendLine(
            "speakerphone_on=${runCatching { audio.isSpeakerphoneOn() }.getOrElse { false }}"
        )
        appendLine("music_active=${runCatching { audio.isMusicActive() }.getOrElse { false }}")

        val inputs = runCatching {
            audio.getDevices(android.media.AudioManager.GET_DEVICES_INPUTS)
                .joinToString(",") { "${it.type}/${it.productName}" }
        }.getOrElse { "error" }
        appendLine("input_devices=[$inputs]")

        val outputs = runCatching {
            audio.getDevices(android.media.AudioManager.GET_DEVICES_OUTPUTS)
                .joinToString(",") { "${it.type}/${it.productName}" }
        }.getOrElse { "error" }
        appendLine("output_devices=[$outputs]")

        val recordings = runCatching {
            audio.activeRecordingConfigurations.joinToString(";") { config ->
                val device = config.audioDevice
                "dev=${device?.type}/${device?.productName} silenced=${RecordingDiagnostics.clientSilenced(config)}"
            }
        }.getOrElse { "error" }
        appendLine("active_recordings=[${recordings.ifEmpty { "none-visible" }}]")

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            // OUTPUT device, not the recording input. getCommunicationDevice()
            // reports where communication audio is being ROUTED TO, so it can never
            // show which microphone is capturing. Labelled explicitly, because
            // reading it as "the active input" is exactly the mistake that wasted a
            // round of investigation earlier.
            val comm = runCatching {
                val d = audio.communicationDevice
                if (d == null) "null" else "type=${d.type} name=${d.productName}"
            }.getOrElse { "error" }
            appendLine("communication_output_device=$comm (output only, NOT the mic)")
        }
    }

    /** On-device recognition, and the languages the recogniser advertises. */
    fun capabilities(context: Context): String = buildString {
        val available = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            runCatching { SpeechRecognizer.isOnDeviceRecognitionAvailable(context) }
                .getOrDefault(false)
        } else {
            false // the API itself does not exist below 31
        }
        appendLine("on_device_available=$available")
        appendLine("recognition_available=${runCatching { SpeechRecognizer.isRecognitionAvailable(context) }.getOrDefault(false)}")
        // language_details is deliberately NOT collected here: it blocks, and this
        // runs on the main thread. See requestLanguageDetails().
    }

    /**
     * Asks the recogniser which languages it supports, without blocking.
     *
     * `EXTRA_SUPPORTED_LANGUAGES` is only populated when the query is sent as an
     * ORDERED broadcast with a result receiver. Nothing obliges a recogniser to
     * answer at all, so "did not answer" is a legitimate, reportable result and
     * must not hang the screen.
     *
     * NO registerReceiver() CALL: a receiver passed straight to
     * sendOrderedBroadcast() does not need to be registered, and registering one
     * for a placeholder action would need RECEIVER_EXPORTED on API 34+ and crash
     * on older lint targets. One less moving part, and fewer platform rules that
     * could bite on a device we cannot test here.
     *
     * The timeout is delivered through the same handler, and a flag makes sure
     * exactly one of "answer" and "no answer" reaches the caller. A blocking
     * variant was written first and then removed: it was the only call that could
     * freeze the screen, and nothing needed it.
     */
    fun requestLanguageDetails(context: Context, onResult: (String) -> Unit) {
        val handler = Handler(Looper.getMainLooper())
        val answered = java.util.concurrent.atomic.AtomicBoolean(false)

        val receiver = object : android.content.BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                if (!answered.compareAndSet(false, true)) return
                val bundle = intent?.extras
                val languages =
                    bundle?.getStringArrayList(RecognizerIntent.EXTRA_SUPPORTED_LANGUAGES)
                val preference = bundle?.getString(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE)
                onResult(
                    "preference=${preference ?: "n/a"} " +
                        "supported(${languages?.size ?: 0})=" +
                        (languages?.joinToString(",") ?: "none")
                )
            }
        }

        val sent = runCatching {
            context.sendOrderedBroadcast(
                Intent(RecognizerIntent.ACTION_GET_LANGUAGE_DETAILS),
                null,
                receiver,
                handler,
                0,
                null,
                null
            )
        }

        if (sent.isFailure) {
            answered.set(true)
            onResult("error: ${sent.exceptionOrNull()?.message}")
            return
        }
        handler.postDelayed({
            if (answered.compareAndSet(false, true)) onResult("no response within 1500ms")
        }, 1600)
    }

    /**
     * Everything above, as one report block.
     *
     * THE LANGUAGE QUERY IS SKIPPED HERE ON PURPOSE. It waits up to 1.5 s for a
     * broadcast reply, and this function is called from `onCreate` and from a
     * button — both on the main thread. Blocking there would freeze the screen, so
     * the fast sections are rendered immediately and the language details arrive
     * separately through [requestLanguageDetails].
     */
    fun fullReport(context: Context): String = buildString {
        appendLine("## DEVICE")
        append(deviceInfo(context))
        appendLine()
        appendLine("## SPEECH SERVICES")
        val installed = services(context)
        if (installed.isEmpty()) {
            appendLine("none visible (package visibility?)")
        } else {
            installed.forEach { appendLine("  ${it.component.flattenToShortString()}  [${it.label}]") }
        }
        appendLine("default_service=${defaultService(context)}")
        appendLine()
        appendLine("## AUDIO")
        append(audioInfo(context))
        appendLine()
        appendLine("## CAPABILITIES")
        append(capabilities(context))
        appendLine(LANGUAGE_PENDING)
    }
}
