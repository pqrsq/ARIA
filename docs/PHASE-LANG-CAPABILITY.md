# Language-capability aware recognizer selection

**Verification: PENDING — owner run.**

**Base:** `0cca75f227b66ce0c5f8ac6735a477262c628d9a` (`origin/master`, containing
merged PR #65). This document and the corresponding branch change do not claim a
local build, test, lint, or device pass: the authoring environment has no JDK,
Android SDK, Gradle, or ADB.

> **Phase boundary:** this is the earlier recognizer-fallback record, not the
> Persian Phase 1 integration record. The current working tree and its separate
> verification procedure are in [`PHASE-PERSIAN-PHASE-1.md`](PHASE-PERSIAN-PHASE-1.md).
> The **784 JVM / 56 instrumented** inventory below belongs to this phase's base,
> not to the current 817/56 Phase 1 source inventory.

## Scope and deliberate narrowing

This change implements only the owner-approved runtime capability-error fallback.
It is **not** a general recognition retry mechanism and is **not Persian support**.
No Persian parser, production messages, TTS selection, consent vocabulary,
language-setting UI, permission, network behavior, or production language default
is added. English recognition and the `en-US` default remain unchanged.

This deliberately supersedes the earlier Phase 7 “no fallback after recognition
starts” residual decision **only for errors 12/13 on the active on-device path**;
it does not reopen a general provider retry policy.

The fallback is deliberately limited to platform errors **12** and **13** on an
active on-device attempt. Every other error keeps its existing terminal/no-retry
policy. In particular, this is not a retry for `NO_MATCH`, `SPEECH_TIMEOUT`,
`AUDIO`, `NETWORK`, `CLIENT`, or any other code.

## Owner-measured evidence (not re-measured in this change)

The following are the owner-reported measurements preserved from the Phase A
probe work. They are evidence for the capability decision, not a new agent run
and not a claim that the new fallback has passed on a device.

| Device / condition | Fixed probe result |
|---|---|
| A56, Hey Google OFF, system recognizer | **13/13 correct** |
| A56, Hey Google ON, system recognizer | **approximately 2–3/13**; only short words and repeated attempts succeeded |
| A51, Hey Google ON | **11/13** |
| Mode C / on-device with `fa-IR` | `creation=success`, then immediate `error=12`; ready/begin/end `-`, `rms_max=-2.0`, and the owner recorded that no audio reached the recognizer |
| A56 TTS availability, `fa` and `fa-IR` | `isLanguageAvailable = -2` (`LANG_NOT_SUPPORTED`) |

Error **12** is `ERROR_LANGUAGE_NOT_SUPPORTED` (API 33+). Error **13** is
`ERROR_LANGUAGE_UNAVAILABLE`. Both describe a language-capability failure of the
selected recognizer, rather than a no-match, timeout, microphone/audio failure,
network failure, or busy client. The runtime policy therefore handles those two
codes directly; it does not depend on a support-preflight result.

## Exact runtime policy

| Active attempt and event | Result |
|---|---|
| On-device, current user session, listening, error 12 or 13 | Consume the session's one fallback budget; retain the same user session id; invalidate the old attempt generation; emit `SpeechEvent.RecognizerFallback`; destroy the old handle; create and start the system recognizer once. |
| System path, error 12 or 13 | Emit one terminal `SpeechEvent.Failure` with `LANGUAGE_NOT_SUPPORTED` or `LANGUAGE_UNAVAILABLE`; never fall back again. |
| On-device, any other error code | Preserve the existing mapping and one terminal failure; no retry. |
| System retry returns any error | Emit one truthful terminal failure for that result; no third attempt. |
| Late callback from the old on-device handle | Reject it by attempt generation, including events already queued before the fallback. |
| Cancel/supersede/release | Preserve the existing invalidation and stale-callback filtering. |
| `CancellationException` | Rethrow; never convert cancellation into a recognition error or swallow it in the new destroy path. |

The retry budget belongs to a user session, not to an individual recognizer
handle. A new explicit user session gets a new budget; a fallback within one
session cannot spend it twice. Existing recognizer-slot reuse is unchanged; this
change does not add a separate next-session provider-selection policy. No
callback schedules a new user session or calls the public `startListening()`
recursively.

### API-level boundary

The implementation uses the numeric values 12 and 13 at the runtime mapping and
policy boundary. It does not reference API-33-only fields as a runtime
prerequisite and does not require a support-preflight API. Consequently the
runtime handling is present on every supported API level, including minSdk 26;
on API levels where on-device selection is unavailable, the existing system path
simply reports the typed capability failure without retrying.

## Typed event and audit boundary

`SpeechEvent.RecognizerFallback(error, from, to)` is non-terminal. The
ViewModel handles it by recording `AuditEvent.SPEECH_RECOGNIZER_FALLBACK`; it does
not call `onFailure`, allocate a history id, or add a failure history row. A later
terminal `SpeechEvent.Failure` follows the existing speech/boundary failure path.
This keeps the fallback visible to ViewModel/audit without changing gate, choice,
history/A-12, parser, TTS, or A-11 behavior.

## Debug probe cleanup

`SttProbeActivity` now names errors 12 and 13 as
`ERROR_LANGUAGE_NOT_SUPPORTED` and `ERROR_LANGUAGE_UNAVAILABLE` using numeric
values safe on minSdk 26. The other existing standard error names remain in
place. The dead hardcoded `EXTRA_LANGUAGE = "en-US"` line was already absent in
the base containing PR #65; it was verified absent rather than claiming a new
removal. The probe's language selector and `putSpeechLanguageExtra` path are
unchanged.

## Debug-only production-manager fallback harness

**Harness base:** `4af9b2733e15d9b30de347f8b9207bb2109691a0` (`origin/master`
after merged PR #66).

`ManagerFallbackProbeActivity` is a new debug-only activity in a separate
`:managerfallbackprobe` process. It does not alter `SttProbeActivity`, its A/B/C
modes, or their traces. The older raw-recognizer probe can reproduce an on-device
error 12, but it cannot prove the production manager's fallback; this harness is
the end-to-end instrument for that question.

- The radio group defaults to `en-US` and offers `fa-IR` as a debug override.
  The selected tag is supplied as `languageTag` to the production
  `AndroidSpeechRecognizerManager`; its existing intent builder uses the existing
  `putSpeechLanguageExtra` seam. No production language selection is changed.
- The activity owns its manager instance, subscribes to `manager.events` before
  `startListening()`, and prints every public event and its fields. In particular
  it shows `RecognizerFallback(error, from, to)` and terminal `Failure` values.
- `LISTEN ONCE` starts one manager session and `CANCEL` calls `manager.cancel()`.
  The owned manager is released on replacement/destruction. No permission is
  requested, and no network, parser, production file, or test change is included.

### Owner procedure on A56

1. Install the **debug** build on A56 (Android 17) and ensure ARIA's existing
   microphone permission is granted. Open **ARIA Manager Fallback Probe**.
2. Select `fa-IR` (`en-US` is the default control), tap **LISTEN ONCE**, and speak
   once. Do not use the older raw STT Probe for this end-to-end check.
3. Record the activity's event list and the existing debuggable logcat trace:
   `adb logcat -s ARIA_STT`. The expected successful sequence is a
   `RecognizerFallback(error=LANGUAGE_NOT_SUPPORTED, from=ON_DEVICE, to=SYSTEM)`
   UI event, followed by a system-path result. In `ARIA_STT`, look for
   `START_LISTENING ... path=on-device`, the `RECOGNIZER_FALLBACK` line, and
   `START_LISTENING ... path=system` with the same `session=` id. Then record the
   UI's `FinalResult(text=...)` or one terminal `Failure(error=...)` event.
4. Tap **CANCEL** if another attempt is needed. Repeat with Hey Google **OFF**
   and **ON**, recording both complete traces and conditions exactly. A terminal
   `LANGUAGE_NOT_SUPPORTED` or `LANGUAGE_UNAVAILABLE` failure from the system path
   is a valid failed fallback, not a successful recognition result.

The harness does not duplicate the raw probe's `creation=` field or manufacture
an `ARIA_STT` event line. Creation/start containment is visible through the
manager's existing boundary failure events and `ARIA_STT` diagnostics. This phase
establishes nothing about Persian support; it only tests whether the real
production fallback path can be observed.

## JVM test matrix

The new tests use the existing JVM fakes/policy seams, not Robolectric:

- on-device + 12 → exactly one system retry in the same session, with no loop;
- on-device + 13 → the same single-retry bound;
- on-device + `NO_MATCH`, `SPEECH_TIMEOUT`, `AUDIO`, `NETWORK`, `CLIENT`, and
  network-timeout → no retry;
- system path + 12/13 → no fallback, with truthful typed terminal failure;
- failed system retry → one terminal failure and no third attempt;
- stale attempt/new user session → old callbacks cannot spend the new budget;
- `CancellationException` from fallback handle destruction → rethrown, with no
  replacement created;
- attempt-generation filtering → queued old-attempt callbacks are dropped while
  the user session id is retained;
- existing fake ViewModel/audit path → fallback is audited without a failure row
  or session termination;
- existing A-08 create/start-throw and cancellation containment tests remain in
  `RecognizerBoundaryTest` and are regression coverage for the new call sites;
- frozen A-08 terminal reports are delivered once, while cancellation or a newer
  session filters an already-queued report (the separate report generation also
  prevents a fallback create/start failure from becoming silent).

The source inventory is **784 JVM / 56 instrumented `@Test` annotations**
(the previous owner-verified baseline was **771 / 56**, plus 13 new JVM tests).
These are source counts, **not executed results**.

## Owner verification — required commands and stop rule

Run on JDK 17 with the Android SDK, from the repository root:

```powershell
.\gradlew :app:testDebugUnitTest --rerun-tasks
.\gradlew :app:connectedDebugAndroidTest
.\gradlew :app:lintDebug --rerun-tasks
.\gradlew :app:assembleRelease
```

After the JVM task, read the exact totals from
`app/build/test-results/testDebugUnitTest/*.xml` (the repository's
`test-report.ps1` can also be used). The expected comparison is **784 JVM
executed / 0 failures / 0 errors / 0 skipped** and **56 instrumented / 0
failures**, assuming no test was dropped or added by the owner. **Any different
count, any failure, or any dropped test is a STOP condition:** report the XML
totals and do not describe the change as verified. The historical **771 JVM /
56 instrumented** run at `b48a71a869ed6789cd54881e3412b0fee20542eb` does not
verify this change.

## Fixed re-measurement list

Use the fixed debug `ARIA STT Probe`, not the older five-utterance diagnosis
flow. Select `fa-IR` and the recognizer mode under test; keep the device,
Hey Google setting, and other conditions explicit. Speak each line once per
attempt and record the raw probe result without correcting it.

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

### Owner-run ADB checklist/capture script

The script below repeats that exact list on two ADB serials. It deliberately
stops for the owner at each utterance because the fixed probe requires a spoken
attempt and a UI action; sending text over ADB would not be a recognition test.
Run it separately for each mode/Hey Google condition and use a distinct run
label so logs are not overwritten. Logs contain transcripts and stay in the
ignored `captures/` directory; do not publish them.

```bash
#!/usr/bin/env bash
set -euo pipefail

if [[ $# -ne 3 ]]; then
  echo "usage: $0 A56_ADB_SERIAL A51_ADB_SERIAL RUN_LABEL" >&2
  exit 2
fi

serials=("$1" "$2")
labels=(A56 A51)
run_label=$3
utterances=(
  'Volume: «صدا رو زیاد کن»'
  'Volume: «صدا رو کم کن»'
  'Silent: «گوشی رو سایلنت کن»'
  'Flashlight: «چراغ قوه رو روشن کن»'
  'Flashlight: «چراغ قوه رو خاموش کن»'
  'App: «کروم رو باز کن»'
  'Status: «ساعت چنده»'
  'Status: «باتری چقدره»'
  'Media: «آهنگ رو پخش کن»'
  'Media: «آهنگ بعدی»'
  'Consent: «بله»'
  'Consent: «لغو»'
  'Numbers: «صدا رو سی و پنج درصد کن»'
)

mkdir -p captures/lang-capability
logcat_pid=''
cleanup() {
  if [[ -n "$logcat_pid" ]]; then
    kill "$logcat_pid" 2>/dev/null || true
  fi
}
trap cleanup EXIT

for index in 0 1; do
  serial=${serials[$index]}
  label=${labels[$index]}
  output="captures/lang-capability/${label}-${run_label}.log"

  adb -s "$serial" shell am start \
    -n com.example.aria/com.example.aria.probe.SttProbeActivity
  echo "[$label] Select fa-IR and the mode under test in the fixed probe."
  read -r -p 'Press Enter after the language/mode is selected: ' _

  adb -s "$serial" logcat -v threadtime -s ARIA_PROBE:V >"$output" &
  logcat_pid=$!
  for utterance_index in "${!utterances[@]}"; do
    printf '\n[%s %d/13] Say once: %s\n' \
      "$label" "$((utterance_index + 1))" "${utterances[$utterance_index]}"
    read -r -p 'Tap Start in the probe, speak once, wait for the result, then press Enter: ' _
  done

  kill "$logcat_pid" 2>/dev/null || true
  wait "$logcat_pid" 2>/dev/null || true
  logcat_pid=''
  echo "[$label] Capture saved to $output; record the on-screen raw results too."
done
```

Repeat with the fixed probe's system and on-device modes and with Hey Google ON
and OFF as applicable on A56 (Android 17) and A51 (Android 13). Record creation,
ready/begin/end, RMS, raw final transcript, and error code/name exactly as the
probe prints them. Do not tune the probe or repeat an utterance to improve a
result.
