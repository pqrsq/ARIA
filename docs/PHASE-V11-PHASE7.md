# V1.1 Phase 7 — prefer on-device recognition, explicit system fallback

## Phase 2 evidence and decision

The owner-reported Phase 2 comparison met the migration gate: a repeatable A56 improvement with no observed A51 regression.

| Device | System recognizer | On-device recognizer | Decision signal |
|---|---:|---:|---|
| Galaxy A56 | 9/25 (36%) | 9/10 (90%) | Material observed improvement; prefer on-device when available |
| Galaxy A51 | 100% | 100% | No observed recognition regression |

The sample sizes differ on A56; these figures are the recorded Phase 2 results, not a claim about statistical significance. The approved change is deliberately limited to recognizer creation: on API 31+ choose the explicit on-device recognizer when Android reports it available; otherwise keep using the system recognizer. If on-device recognizer creation throws, log the reason in debuggable builds and fall back to the system recognizer.

There is **no fallback after recognition starts**. Recognition errors from the selected on-device path are reported through the existing `SpeechEvent` handling and do not trigger a system-recognizer retry. Public interfaces, `SpeechEvent`, and Phase 1 session identity/recovery behavior are unchanged. No dependency or provider abstraction was added.

## Selection policy and residual edge

The Android-free `chooseRecognizer(sdkInt, onDeviceAvailable)` policy returns `ON_DEVICE` only when `sdkInt >= 31` and availability is true. API levels below 31 and API 31+ with availability false select `SYSTEM`. Production checks `SpeechRecognizer.isOnDeviceRecognitionAvailable(appContext)` only on API 31+ and records the selected path (`on-device` or `system`) in the debuggable `START_LISTENING` diagnostic line.

**Known residual edge:** Android's availability boolean does not prove that the `en-US` model is installed. A device can report on-device recognition as available while lacking the language model; this is not detected by recognizer creation fallback. Because this phase intentionally does not fall back on recognition errors, such a device can still fail recognition on the selected on-device path. Revisit only if device verification demonstrates the issue; do not add a system retry to the recognition-error path here.

## Privacy note

ARIA prefers the explicit on-device recognizer when it is available. When the system recognizer is selected as a fallback, its recognition service may process audio off-device; ARIA does not control that service's processing location. This phase does not update user-facing privacy copy. **Review and update the privacy copy at release** so it describes the on-device preference and the possibility of system/off-device processing accurately.

## Owner device verification — not run

After building and installing the change:

1. On the Galaxy A56, inspect the debuggable `ARIA_STT` `START_LISTENING` line and confirm it reports `path=on-device` when the availability check is true. Repeat the Phase 2 recognition trials and record the actual result and any errors.
2. On the Galaxy A51, repeat the same recognition trials and confirm there is no regression from its Phase 2 100% result. Record the selected path in diagnostics; system selection is expected if on-device recognition is unavailable.
3. Run a normal command round-trip on both devices: recognition, command execution, result card, and speech presentation.
4. If either device reports `path=system`, record the API level and on-device availability result. Do not interpret that as a code failure if the explicit availability check is false.

## Tests and verification state

A table-driven JVM test covers the selection policy: API below 31 selects `SYSTEM` even if the input availability flag is true; API 31 with availability false selects `SYSTEM`; API 31 and newer with availability true select `ON_DEVICE`. Existing tests were not removed or weakened.

**Not compiled, not executed.** No build, JVM test, instrumented test, APK install, or device verification was run for this phase. The Phase 2 data above is prior owner-provided evidence, not verification of this implementation.
