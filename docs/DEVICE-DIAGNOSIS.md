# Device Diagnosis (Phase 1-DIAGNOSIS)

A debug-only screen for measuring **two phones side by side**, written because the
ARIA speech failure has been narrowed to a single device and can no longer be
explained by reading code.

## Why this exists

ARIA works on a **Galaxy A51 (Android 13)** and fails on a **Galaxy A56 (Android
17)**. Eight hypotheses have been excluded — TTS feedback, ARIA's own recogniser
lifecycle, result selection, start-up readiness, endpointing, recogniser reuse,
microphone hardware, and the Bluetooth *microphone* as the active input — every one
of them tested on the failing phone alone.

The only surviving correlate is the **presence of a paired Bluetooth device**, and
a correlate measured on one device cannot be confirmed or refuted. The question is
no longer "what is wrong in ARIA" but **"what differs between these two phones"**,
and that needs the same measurements taken on both, at the same time, by the same
code.

Nothing here is a fix. This phase produces a comparison, and a comparison produces
the decision: workaround, device-specific fix, or documented limitation.

## What was built

| File | Role |
| --- | --- |
| `app/src/debug/AndroidManifest.xml` | Registers both debug activities |
| `app/src/debug/java/.../probe/SttProbeActivity.kt` | Phase 1-PROBE instrument (unchanged) |
| `app/src/debug/java/.../probe/DiagnosticActivity.kt` | The diagnosis screen, utterance runner, compare mode |
| `app/src/debug/java/.../probe/DeviceInfoCollector.kt` | Facts about this device, as text |
| `app/src/debug/java/.../probe/ReportDiff.kt` | Pure text comparison of two reports |
| `app/src/debug/java/.../probe/ProbeAttempt.kt` | One attempt's record and its one-line format |
| `app/src/debug/java/.../probe/RecognizerTarget.kt` | Recogniser discovery and creation |

Everything is under `app/src/debug`. The release build type is the only one
customised in `app/build.gradle.kts`, so this source set is compiled into the debug
variant and cannot reach a release APK. No file outside `app/src/debug` was
modified.

## How to open it

**There is no debug menu in ARIA, and adding one would be a production change.** The
brief asked for a screen "accessible from the debug menu"; the app has never had
one, so the two debug screens are registered as launcher entries instead:

- **ARIA Diagnosis** — the screen described here
- **ARIA STT Probe** — the earlier instrument, kept because it still works

They appear in the app drawer of a debug build alongside the normal ARIA icon. Both
run in their own processes (`:sttdiagnosis`, `:sttprobe`), not in ARIA's, and not in
each other's: a measurement taken inside ARIA's process would not be comparable with
one taken outside it, and two recognisers sharing a process would be a confound in a
test whose entire purpose is identical conditions.

## The protocol

Run the **same sequence on both phones**, ideally within the same hour.

1. Open **ARIA Diagnosis**.
2. Press **REFRESH INFO**. The report fills in; `language_details` appears a moment
   later (it comes from an asynchronous query — see *Caveats*).
3. Choose a mode. **A** is the default recogniser and is the one to start with, since
   the failure was observed under it. B forces an explicit service, C forces
   on-device recognition.
4. Press **NEXT TEST** five times, speaking the five fixed utterances in order:
   `volume up`, `volume down`, `next song`, `open maps`, `play face off`.

   The utterance advances only when an attempt really happened, so a permission
   prompt or a missing recogniser does not silently consume one and leave the run
   four utterances long.
5. Press **COPY FOR COMPARISON**. The whole report — device facts plus all five test
   results — goes to the clipboard.
6. Send it to yourself (any messaging app), and repeat steps 1–5 on the other phone.
7. On one phone, paste the *other* phone's report into the **left** box and press
   **COMPARE PASTED**. The right box fills with this phone's report and the
   differences appear below.

The comparison is included in the export, so the file you send back already contains
the answer rather than needing it to be recomputed by hand.

### Why the clipboard, and not a file

The brief asked for an export button saving a text file. **A file needs a
`FileProvider`, and ARIA declares no content provider.** Adding one means a new
manifest entry and a new dependency in production packaging, which this phase is not
allowed to do.

So the export is offered as three zero-dependency routes:

- **COPY FOR COMPARISON** — clipboard, which is the one that moves text between two
  phones.
- **EXPORT / SHARE** — an `ACTION_SEND` intent carrying the report as `EXTRA_TEXT`,
  to any app that accepts text. Nothing is written to disk, so there is no file to
  find, no permission to grant and nothing to clean up.
- **Selectable report** — the report view is `textIsSelectable`, so it can be copied
  directly.

If a real file is needed later, that is a small change, but it is a production
change and belongs in its own phase.

## What the report contains

### `## DEVICE`
`model`, `manufacturer`, `android_release`, `sdk_int`, `build_id`, `build_display`,
`fingerprint`, `oneui`, `packages`.

`oneui` is read from the vendor system property `ro.build.version.oneui` through
reflection on `android.os.SystemProperties`, because there is no public API for it and
no Samsung SDK is linked. On a non-Samsung device, or if the class is unavailable, it
reports `n/a` — which is itself a comparable fact.

### `## SPEECH SERVICES`
Every installed `RecognitionService`, discovered at runtime by querying for
`RecognitionService.SERVICE_INTERFACE`. **No package name is hardcoded**: the brief
forbids it, and hardcoding would also make the report useless on a phone whose
recogniser is supplied by someone else.

`default_service` is what `PackageManager.resolveService()` returns for a plain
recognition intent — i.e. what ARIA gets when it does not ask for anything specific.

### `## AUDIO`
`mode`, `sco_on`, `speakerphone_on`, `music_active`, `input_devices`,
`output_devices`, `active_recordings`, `communication_output_device`.

### `## CAPABILITIES`
`on_device_available` (`SpeechRecognizer.isOnDeviceRecognitionAvailable`, guarded
behind `SDK_INT >= S` because the API does not exist below 31 — the A51 runs 13, so
the guard matters), `recognition_available`, `language_details`.

### `## FIVE UTTERANCE TESTS`
One line per attempt via `ProbeAttempt.logLine()`:

```
mode=A | component=com.google.android.googlequicksearchbox/... | ready_ms=134 |
begin_ms=402 | end_ms=1980 | rms_max=8.3 | capturing=1/Built-in Mic |
partials="open" | "open maps" | final="open maps" | error=- (NONE)
```

- `ready_ms`, `begin_ms`, `end_ms` — elapsed since `startListening()`, measured with
  `SystemClock.elapsedRealtime()`.
- `rms_max` — the single largest `onRmsChanged` value of the session, one decimal. It
  is the only audio-derived number recorded: **no samples, no buffers, no files.**
  `n/a` means the callback never fired, which is a permitted outcome.
- `partials` — every partial exactly as received, in arrival order, never merged.
- `capturing` — what the system reported capturing when the session started.

## Reading the comparison

`compared=N fields, unequal=M` is the headline. Rows are grouped by section and show
both values side by side, labelled by device model.

Some differences are expected and meaningless: a different `android_release`,
`fingerprint`, `build_id` and `oneui` will always appear between a phone on 13 and one
on 17. **Look past those.** The rows that matter are in `## SPEECH SERVICES`,
`## AUDIO` and `## CAPABILITIES`, and in the `capturing`, `rms_max` and `error` fields
of the five tests.

A blank `no differing fields among those present on both` means the two phones behave
identically on everything measurable from inside an ordinary app — which would itself
be a decisive result, and would move the investigation to what the recogniser *service*
is doing, where an app cannot see.

## Caveats — read before drawing conclusions

**`active_recordings=[]` does not mean no microphone was open.** Without
`MODIFY_AUDIO_ROUTING` an app cannot see other apps' capture configurations, so an
empty list means only "not visible to this app". The earlier 1F run had five
*succeeding* sessions with an empty list.

**`communication_output_device` is not the input device.** `getCommunicationDevice()`
reports where communication audio is routed *to*. It can never show which microphone
is capturing, and reading it as the input is a mistake that already cost this project
a round of investigation. The label in the report says so.

**`language_details` arrives late, and may say nothing.** The query is an *ordered*
broadcast, and nothing obliges a recogniser to answer. `no response within 1500ms` is a
legitimate result. It is deliberately never waited on: the screen renders immediately
and the answer is filled in when it comes, so the screen cannot freeze.

**`errorName` is checked before `errorCode`** when describing an outcome, because a
failure can occur without a platform error code — mode C on a phone with no on-device
recogniser, or a `startListening()` that threw. Those must read as `UNAVAILABLE: …`
rather than a bare `NO RESULT`, which would hide the most informative outcome the
screen can produce.

**A field present on one phone and absent on the other is counted, not listed.** That
is usually an API-level gap, not the fault. The count is shown so the gap is visible
instead of silently shrinking the table.

## API safety

Every platform symbol used was checked against AOSP source rather than assumed. Three
earlier rounds in this project failed on `@hide` constants and on constants belonging
to the wrong class — `SpeechRecognizer.RESULTS_RECOGNIZED` does not exist, and
`PackageManager.GET_SERVICE_INFO` does not exist — so the rule is now to read the
source before writing the call.

Verified public: `Build.MODEL` / `MANUFACTURER` / `DISPLAY` / `ID` / `FINGERPRINT` /
`VERSION.RELEASE`, `PackageManager.queryIntentServices(Intent, int)` and
`resolveService(Intent, int)`, `RecognitionService.SERVICE_INTERFACE`,
`SpeechRecognizer.isOnDeviceRecognitionAvailable` and `isRecognitionAvailable`,
`RecognizerIntent.ACTION_GET_LANGUAGE_DETAILS` with `EXTRA_SUPPORTED_LANGUAGES` and
`EXTRA_LANGUAGE_PREFERENCE`, `AudioManager.GET_DEVICES_INPUTS` / `OUTPUTS`,
`Intent.ACTION_SEND` / `EXTRA_TEXT` / `createChooser`.

`queryIntentServices(Intent, ResolveInfoFlags)` is avoided: it throws
`UnsupportedOperationException` in the base class.

## What to send back

For each phone:

1. The pasted report text (clipboard or share).
2. The same run in modes A, B and C if the first run is ambiguous.

With both reports in hand the next decision is one of three: a **workaround** in ARIA,
a **device-specific fix**, or a **documented limitation**.
