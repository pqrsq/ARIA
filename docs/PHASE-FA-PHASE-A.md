# Persian Phase A — MEASURE ONLY (debug-only)

**Verification: PENDING — owner run.**

**Base:** `63e98e82776204f7533c3364599805db51eaf96b`

**Scope:** `app/src/debug/` and this document only.

This phase is **not Persian support**. It does not add a Persian parser, Persian
messages, Persian TTS selection, language settings, or Persian consent vocabulary.
English recognition, parser, and TTS production behavior and defaults are unchanged.

## What this phase establishes

**This phase establishes nothing about Persian support.** It produces the evidence
needed to decide scope and approach (rule-based vs model-assisted). A poor result is
a valid result; nothing in this phase tunes the platform or the app to make it look
better.

## What the probes already did before this phase

- `SttProbeActivity` ran in `:sttprobe` with default, explicit-service, and on-device
  modes. It recorded creation/start failures, ready/beginning/end timings, maximum
  RMS, capture visibility, partials, and the first final transcript in the existing
  `ARIA_PROBE` / `ProbeAttempt.logLine()` format. It did not store audio or speak.
- `DiagnosticActivity` ran in `:sttdiagnosis`, collected device, audio, service, and
  recognition-capability facts, ran its older five-English-utterance flow, and offered
  copy/share/compare reports. Its language-details query was asynchronous.
- `DeviceInfoCollector` reported device identity, installed/default recognition
  services, audio state, and on-device recognition availability. It did not report
  `TextToSpeech.isLanguageAvailable`.
- The lifecycle document's `ARIA_STT` trace remains the production debuggable-only
  diagnostic channel. This phase does not alter that gate or any production logging.

## What the STT probe now does

1. **Language selector:** `en-US` remains the default; `fa-IR` is a debug-only
   measurement choice. Both probe intent builders use the production
   `putSpeechLanguageExtra` seam. `V1_1_RECOGNITION_LANGUAGE_TAG` and every production
   default remain untouched. The older `DiagnosticActivity` English flow also uses
   that same helper; it has not been converted into Persian support.
2. **Per-attempt evidence:** the existing trace fields remain, with optional
   `language=`, `path=`, `creation=`, and `raw_final=` fields appended by
   `ProbeAttempt.logLine()`. `path` identifies the selected creation path
   (`system-default`, `explicit-service`, or `on-device`); it is not a claim about
   undisclosed internal routing inside a platform service. `creation` records whether
   `SpeechRecognizer` creation succeeded or failed. Existing ready/begin/end/RMS,
   capture, partial, final, and error fields are retained.
3. **Exact platform transcript:** `raw_final` is the first final hypothesis without
   trimming or dropping an empty string. The existing trimmed `final` field is kept
   for trace compatibility. Partials in the STT probe are also recorded without
   trimming. No result and an explicitly empty result are therefore distinguishable.
4. **TTS availability:** a temporary debug `TextToSpeech` engine reports the raw
   `init_status` and `TextToSpeech.isLanguageAvailable` integer/status for `fa`,
   `fa-IR`, and the current voice's locale. The current voice name/locale and its raw
   status are shown; `none`/`n/a` or an explicit error is reported rather than guessed.
   No `setLanguage`, Persian voice selection, or speech synthesis is performed. The
   temporary engine is shut down after the line is captured; wait for that line before
   starting recognition attempts.
5. **Fixed copyable list:** the 13 lines below are shown at the top of the selectable
   results view in the same order as this document.

## Fixed measurement list

```text
Volume: «صدا رو زیاد کن»
Volume: «صدا رو کم کن»
Silent: «گوشی رو سایلنت کن»
Flashlight: «چراغ قوه رو روشن کن»
Flashlight: «چراغ قوه رو خاموش کن»
App: «کروم رو باز کن»
Status: «ساعت چنده»
Status: «باتری چقدره»
Media: «آهنگ رو پخش کن»
Media: «آهنگ بعدی»
Consent: «بله»
Consent: «لغو»
Numbers: «صدا رو سی و پنج درصد کن»
```

## Owner run protocol

1. Install the **debug** build on both phones. Open **ARIA STT Probe** for this phase;
   the older ARIA Diagnosis five-English-utterance flow is not the new measurement
   list.
2. Wait for the TTS availability line. Select `en-US` or `fa-IR` and a recognizer
   mode, then read each fixed utterance once per attempt. Record the actual path,
   creation result, lifecycle/RMS diagnostics, and `raw_final` exactly as returned.
3. Repeat on **A56 / Android 17** and **A51 / Android 13**, with **Hey Google ON and
   OFF**. Repeat with a Bluetooth headset if available. Keep the conditions explicit
   in the notes; do not tune anything to improve a result.
4. Fill in the tables below from the observed output. Blank cells are intentionally
   empty for the owner to complete.

## Empty recognition results — owner fills in

One row per utterance per device. Use the raw platform transcript, including an empty
result where applicable; do not substitute a corrected or expected transcript.

| Device | Utterance | Recognizer path | Transcript returned | Correct / truncated / empty | Notes |
|---|---|---|---|---|---|
| A56 / Android 17 | Volume: «صدا رو زیاد کن» |  |  |  |  |
| A56 / Android 17 | Volume: «صدا رو کم کن» |  |  |  |  |
| A56 / Android 17 | Silent: «گوشی رو سایلنت کن» |  |  |  |  |
| A56 / Android 17 | Flashlight: «چراغ قوه رو روشن کن» |  |  |  |  |
| A56 / Android 17 | Flashlight: «چراغ قوه رو خاموش کن» |  |  |  |  |
| A56 / Android 17 | App: «کروم رو باز کن» |  |  |  |  |
| A56 / Android 17 | Status: «ساعت چنده» |  |  |  |  |
| A56 / Android 17 | Status: «باتری چقدره» |  |  |  |  |
| A56 / Android 17 | Media: «آهنگ رو پخش کن» |  |  |  |  |
| A56 / Android 17 | Media: «آهنگ بعدی» |  |  |  |  |
| A56 / Android 17 | Consent: «بله» |  |  |  |  |
| A56 / Android 17 | Consent: «لغو» |  |  |  |  |
| A56 / Android 17 | Numbers: «صدا رو سی و پنج درصد کن» |  |  |  |  |
| A51 / Android 13 | Volume: «صدا رو زیاد کن» |  |  |  |  |
| A51 / Android 13 | Volume: «صدا رو کم کن» |  |  |  |  |
| A51 / Android 13 | Silent: «گوشی رو سایلنت کن» |  |  |  |  |
| A51 / Android 13 | Flashlight: «چراغ قوه رو روشن کن» |  |  |  |  |
| A51 / Android 13 | Flashlight: «چراغ قوه رو خاموش کن» |  |  |  |  |
| A51 / Android 13 | App: «کروم رو باز کن» |  |  |  |  |
| A51 / Android 13 | Status: «ساعت چنده» |  |  |  |  |
| A51 / Android 13 | Status: «باتری چقدره» |  |  |  |  |
| A51 / Android 13 | Media: «آهنگ رو پخش کن» |  |  |  |  |
| A51 / Android 13 | Media: «آهنگ بعدی» |  |  |  |  |
| A51 / Android 13 | Consent: «بله» |  |  |  |  |
| A51 / Android 13 | Consent: «لغو» |  |  |  |  |
| A51 / Android 13 | Numbers: «صدا رو سی و پنج درصد کن» |  |  |  |  |

## Empty TTS availability results — owner fills in

Record the actual integers/statuses from the probe line, including initialization
status and the current voice. `n/a` is acceptable only when the platform supplies no
current voice; do not infer availability from the recognition result.

| Device | TTS init status | `fa` isLanguageAvailable | `fa-IR` isLanguageAvailable | Current voice and its isLanguageAvailable | Notes |
|---|---|---|---|---|---|
| A56 / Android 17 |  |  |  |  |  |
| A51 / Android 13 |  |  |  |  |  |

## Decision boundary and verification

The measurements may inform a later rule-based or model-assisted decision; they do
not themselves establish Persian recognition or TTS support. No parser, message,
gate, consent vocabulary, production language default, permission, network, UI
production code, tag, or release change is part of this phase.

**no existing test edited.** No JVM tests were added: the changes are Android probe
UI/platform measurement code and debug-only trace formatting, with no new production
pure-logic module. No JDK/SDK is available here, so no build, lint, test, or device pass
is claimed.
The owner must install and run the debug build on both phones as described above.
