# PROJECT STATUS — the single source of truth

**This file is the authority on what has been verified, by whom, and when.**
If any other document disagrees with it — including `docs/PROJECT_GUIDE.md`, which
keeps the phase table purely as a summary — **this file wins.** Update it at the end
of every phase, before anything else.

Version: **1.0.0** (`versionName`), `versionCode` 1.

---

## THE SPLIT THAT MATTERS

There are **two separate records** in this project, and they must never be merged
into one sentence:

| | Who | What they could do |
|---|---|---|
| **A. Environment verified** | the **owner**, on real hardware | built the app, ran the unit suite, ran the instrumented suite on a device, walked the manual checklist |
| **B. Agent execution status** | the **authoring agent**, in a sandbox | read and wrote code; **could not compile or execute anything** |

Both are true at the same time. The project is **built, tested and device-verified**,
*and* the agent that wrote most of it never ran a compiler. Every "⚠️ not executed"
note in `docs/PHASE*.md` refers to **B**. It does **not** mean the phase is unverified.

> **This is exactly the confusion this file exists to prevent.** An external reviewer
> read the "not executed" warnings in the phase documents, concluded that device
> testing had never happened at all, and reported the project as unverified. The
> warnings were accurate about the agent and silent about the owner, and the record
> read as a whole said the wrong thing. From now on: **the agent's limitations are
> described as the agent's limitations, and the owner's verification is recorded here,
> by name, with counts and a date.**

---

## 1. A — ENVIRONMENT VERIFIED (what the owner actually ran)

| | |
|---|---|
| **Device** | Samsung **SM-A566B**, **Android 17** |
| **Unit tests** | **PASSING** — `./gradlew :app:testDebugUnitTest --rerun-tasks`, **390** tests |
| **Instrumented tests** | **30 / 30 PASSING** on the device — `./gradlew :app:connectedDebugAndroidTest` |
| **Manual regression checklist A–F** | **PASSED** |
| **R1 device checks** | **PASSED** — cold-start persistence · clear-during-load · rotation · barge-in |
| **Date of last verification** | **2026-11-16** |
| **Merged state** | master — all phases through R3-final merged (see tag v1.0.0) |

### R1 device checks, item by item

1. **Cold-start persistence.** Debug text box ON → cold start → a command typed
   *immediately* → force-stop → reopen → the older history **and** the new command are
   both present. (This was the data-loss race R1 fixed; it failed before.)
2. **Clear during load.** Clear history → force-stop → reopen → still empty.
3. **Rotation mid-session.** History intact.
4. **Barge-in.** TTS unmuted → a command, then immediately another → the card is not
   repainted by the previous utterance's late callback.

### Phase 1-Resolution — Samsung hotword / ARIA STT finding (2026-11-19)

Owner-confirmed, reproducible setting test:

- **Samsung Galaxy A56 (SM-A566B), Android 17:** ARIA recognition fails with
  Google's Hey Google / Voice Match hotword detection enabled, works when it is
  disabled, and fails again when re-enabled.
- **Samsung Galaxy A51, Android 13:** recognition is unaffected with the hotword
  setting either on or off.
- Voice Recorder captures good audio on both phones. ARIA's recognizer-reported
  RMS max is about **10.0** in successful sessions and **2.4–4.6** in failures;
  `BUILTIN_MIC` is active in both. The evidence points to always-on hotword
  capture degrading the audio delivered to ARIA on the A56 / Android 17, not to
  a defective microphone.

The Hey Google toggle is the confirmed workaround; see
[`docs/TROUBLESHOOTING.md`](docs/TROUBLESHOOTING.md#speech-recognition-is-unreliable-on-some-samsung-devices)
for the settings path and evidence. Phase 1-Resolution's audio-focus request is
still an experiment awaiting the owner's A56 A/B and music-impact test. **No
in-app fix is claimed yet.**

### A note for anyone cloning this repo

`settings.gradle.kts` lists **regional Maven mirrors** (Iranian and Chinese) *before*
`google()`, `mavenCentral()` and `gradlePluginPortal()`. This is not a preference: the
official repositories were unreachable from the author's network, and Gradle cannot fetch
a plugin it cannot see.

If you are cloning this on a normal network and the mirrors are slow or unreachable, you
may **replace the mirror block with `google()` and `mavenCentral()`** — they are already
last in both lists, so deleting the mirrors leaves a working configuration. No dependency
version lives in that file, so this cannot change what gets built.

### How to reproduce the verification

From the repo root, on a machine with JDK 17 and the Android SDK:

```powershell
.\gradlew :app:testDebugUnitTest --rerun-tasks
.\gradlew :app:connectedDebugAndroidTest     # needs a connected device
```

The instrumented suite includes the **Compose UI tests**, which are the ones that
historically failed and are now fixed (`createAndroidComposeRule<ComponentActivity>()`
plus non-vacuity `onRoot().assertExists()` guards).

---

## 2. B — AGENT EXECUTION STATUS (what the authoring environment could not do)

- **No JDK, no Android SDK, no device.** Every phase was authored in a sandbox where
  `java`, `javac`, `ANDROID_HOME`, `ANDROID_SDK_ROOT` and `adb` were all absent, and
  where Gradle could not provision itself either.
- **Consequence: nothing was compiled or executed by the agent.** Not once, in any
  phase. Test counts in the phase documents were **counted from the source**
  (`@Test` annotations), not observed from a run.
- **What the agent did instead:** wrote the code, read it back, and replayed state
  machines and the test assertions by hand. That method has a real and documented
  failure rate — see `docs/PHASE6-fixes.md`, and note that across seven build rounds
  the failures were **all in the agent's tests, none in the shipped feature**.
- **"Reviewed by hand" means UNVERIFIED, not "probably fine".** Phase 3 shipped three
  compile errors that only a real compiler caught.

**None of this is a statement about the project.** It is a statement about one
environment. Section 1 is the statement about the project.

---

## 3. Where the work is

**Current milestone: V1.0 release.** Code is correct and verified; R2 fixed the
record. R3 is the release build.

### DONE

| Phase | What |
|---|---|
| 1 | Project setup, Compose, structure, base UI, build + tests |
| 2 | Speech-to-text (microphone → `String`) |
| 3 | Text-to-speech (reply out loud) |
| 4 | `AssistantCommand` model |
| 5 | Rule-based parser + unit tests |
| 6 | Execution layer — volume, sound modes, media, maps, apps, settings. **Phases 7–11 were folded in here** |
| 6.5 | Hardening pass: audit defects D1–D11, A1–A3 |
| P1 | Parser coverage & precision |
| P1.6 | Debug text input — a second input into the existing pipeline |
| 12 | History persistence — JSON file, capped at 200, excluded from backup |
| Regression | Full suite green on hardware |
| R1 | Correctness: startup-race data loss, clear-during-load, stale TTS failure, non-atomic save. **Merged and device-verified** |
| R2 | Documentation truth + version metadata `1.0.0`. **No behaviour change** |

### NEXT — R3 → Release (presentation is finished; the release build is not)

1. **R3: the release build.** Signing config, `assembleRelease`, R8/ProGuard check
   against the reflection-free Compose + `org.json` paths, and a final
   `connectedDebugAndroidTest` on the release-equivalent build.
2. Confirm the on-device footer reads **"Version 1.0.0"**.
3. Phase **13** (error-handling pass) and **15** (UI polish, including moving the
   `*Messages` objects into `strings.xml`) remain open as *work*, but they are **not**
   release blockers and are not part of R3.

### DEFERRED, deliberately — V1.1 / V2

Not forgotten, not defects. Each was a decision, and reversing one is a phase of its
own:

- **Guaranteed on-device recognition** (`createOnDeviceSpeechRecognizer` + an
  availability check, with a documented fallback) — **V1.1**. Today the recogniser
  service decides. ARIA calls `SpeechRecognizer.createSpeechRecognizer` — never
  `createOnDeviceSpeechRecognizer` — so it binds to whichever `RecognitionService` the
  platform selects, a **separate app's process with its own permissions**. Whether
  audio leaves the device is that service's policy, not ARIA's, and `EXTRA_PREFER_OFFLINE`
  (which ARIA only sends when `preferOfflineRecognition` is set, and which the platform
  may ignore) is a hint rather than a guarantee. **Why this matters beyond privacy:** the
  README and the on-screen subtitle previously promised on-device-only recognition. That
  was an overclaim and has been corrected. Doing it properly is a behaviour change and
  needs its own device testing, so it is deliberately not being smuggled into a text
  phase.
- **Better / offline speech recognition as a preference.** The `EXTRA_PREFER_OFFLINE`
  flag exists (`preferOfflineRecognition`) but defaults to `false`, because devices
  without a downloaded model answer with an error instead of falling back.
- **Persian language support.** Recognition and every parser rule are English-only,
  and the TTS voice selection assumes en-US.
- **Capability registry.** Today each handler independently discovers what the device
  can do. A registry that answers "can this phone change the ringer?" up front would
  replace several `NotSupported` paths.
- **Risk / confirmation model.** Destructive-sounding commands are not gated behind a
  confirmation step. Deliberate: the current command set changes volume, ringer, media
  transport and opens things — nothing irreversible.
- **Conversation memory.** Each utterance is parsed independently; there is no
  multi-turn context ("turn it down a bit more").
- **Dedupe redesign by interaction id.** Duplicate suppression is one second and
  command-value based (D1). An interaction id would be more precise; the current rule
  is simple, tested, and never merges two *different* commands.
- **Record-id collision noted in `docs/PHASE-R1.md` §8.** A command that completes
  while the initial history load is still in flight can receive an id that collides
  with a restored row. Pre-existing, not caused by R1, harmless today (`HistoryList`
  does not use Compose `key()`), and fixing it means rewriting history rows inside a
  coroutine a `clear()` may already have invalidated. **Left open by decision** —
  recorded rather than silently patched.

---

## 4. The honest summary

- The **code** is correct against the audits it has been through (Phase 6's four
  defects, Phase 6.5's D1–D11/A1–A3, R1's four concurrency/durability findings), and
  every one of those fixes was verified **on the device**.
- The **documentation** had drifted — phase tables disagreeing with themselves, KDoc
  promising guarantees the code did not deliver, and "not executed by the agent"
  reading as "never executed". R2 corrected that; this file is the result.
- The **agent** never compiled anything. That is a limitation of one environment, and
  it is now recorded as exactly that.

**Date of last verification: 2026-11-16.** Next update due: after R3.

*(R3a: the table in §1 and this line disagreed — 2026-11-16 vs 2026-11-11. The owner
corrected this line on `master` first; the two now agree, and the repo's own commit
date confirms 2026-11-16 is the right one.)*


---

## RELEASED — v1.0.0

- **Date:** 2026-11-19
- **Artifact:** signed release APK (`app-release.apk`) — versionName 1.0.0, versionCode 1
- **Reference:** git tag `v1.0.0`
- **Installed and smoke-tested on:** Samsung SM-A566B, Android 17
- **Known limitation:** speech recognition uses the device's own recogniser.
  Accuracy is currently poor on the test device. Guaranteed on-device
  recognition is planned for v1.1.


## V1.1 — IN PROGRESS (branch: develop/v1.1)

Baseline: tag v1.0.0, master frozen at e39353f. Phase 0 = audit + backlog.
No behavior changes until the audit is reviewed.

### Device-specific STT finding (owner-verified)
On the author's Galaxy A56 (SM-A566B, Android 17), ARIA speech recognition is
unreliable while Google "Hey Google" / Voice Match hotword detection is enabled;
disabling it restores reliable recognition, and re-enabling reproduces the failure.
The Galaxy A51 (Android 13) is unaffected in either state. Recorded as a device/OS
interaction, not an established ARIA-wide defect. ARIA does not depend on this
workaround. The untested audio-focus mitigation (027fe1e, reverted in 82ff55d)
is preserved in history for a controlled V1.1 experiment.


## V1.1 Phase 0 — CLOSED (owner-verified)
- Date: 2026-12-04
- Branch: develop/v1.1 @ dd0ef46 (audit via PR #26 + debug compile fix)
- Unit: 390 passing — :app:testDebugUnitTest --rerun-tasks
- Instrumented: 30/30 on Samsung SM-A566B (Android 17) — :app:connectedDebugAndroidTest
- Release: assembleRelease clean; src/debug probe/diagnostics absent from release APK
- Audit: docs/PHASE-V11-AUDIT.md — 16 items (1 High, 9 Medium, 6 Low)
- Next: V1.1 Phase 1 — STT correctness

## V1.1 Phase 3 — parser contract hardening (owner-verified)
- Date: 2026-12-04 · Merged: PR #29 (d678d13) on develop/v1.1
- Unit: 413 passing · Instrumented: 30/30 on SM-A566B (Android 17) · Release: clean
- D1–D5 implemented; word/digit parity 0..199; 100 valid, 101–199 refused, never clamped.
- Manual spot-check (typed+spoken): [بعد از اجرا اینجا نتیجه رو بنویس]
- Recorded limitations (safe, recall-only): word numbers with prefixes outside the
  bounded grammar ("set my volume to thirty") and word-number compound tails return
  Unknown instead of the digit-equivalent result; no wrong action executes.
- Next: Phase 5 contract-test matrix; Phase 2 on-device measurement owner-run.

## V1.1 Phase 5 — Execution & History contract tests (owner-verified)
- Date: 2026-12-04 · Merged: PR #30 (cbe23be) + compile fix-forward (3eada1e)
- Unit: 418 passing · Instrumented: 30/30 on SM-A566B · Release: clean
- Pre-LLM contract gate CLOSED: transcript→command→ExecutionResult→card/history→TTS
  pinned for voice+typed parity; Unknown/Rejected invoke executor with zero device
  effect; history = interaction/outcome log; TTS faults = presentation warnings.
- Accepted V1.1: NotUnderstood→SUCCESS(green). Neutral "not understood" status = V1.2 candidate.
- Separate finding (unfixed): stale SpeakStarted utterance-ID risk.

## V1.1 Phase 6 — stale TTS start guard + docs truth (owner-verified)
- Date: 2026-12-04 · Merged: PR #32 (659192c guard + 4f80d1e KDoc)
- Unit: 419 passing · Instrumented: 30/30 on SM-A566B · Release: clean
- SpeakStarted now rejects a stale ID-bearing start after an id-less stop; id-less
  starts and finish/failure permissive matching unchanged (R1 C2b barge-in preserved).
- KDoc truth: 7 statuses, 6 ExecutionResults, NotSupported→ERROR rationale,
  CommandRecord = interaction/outcome log, normalizedText = text.lowercase().trim().
- Device barge-in check: [بعد از اجرا پر شود]

## V1.1 Phase 2 — on-device STT measurement (owner-run, 2026-12-04)
- Same debug APK on A56 (Android 17) + A51 (Android 13); A56 Hey Google ON throughout.
- Success = final matches target: A56 system 9/25 (36%) · A56 on-device 9/10 (90%)
  · A51 system 20/20 · A51 on-device 25/25 (both 100%).
- A56 "volume up"/"open maps": 0/5 on system; on-device recognized both.
- Samples: A56-C stopped after 2 rounds (gap decisive); A51-A round2 not exported (20).
- On-device ready-latency higher on A56 (~0.6–1.8s); accuracy tradeoff accepted.
- DECISION: prefer on-device recognizer when available (API31+), explicit fallback to
  system on unavailability/creation-failure → Phase 7.


## V1.1 Phase 7 — prefer on-device recognition (owner-verified)
- Merged: PR #33 (53cb980) · Unit: 420 · Instrumented: 30/30 · Release: clean
- A56 (Hey Google ON): path=on-device in ARIA_STT; 10-attempt smoke in the real app: [نتیجه]
- A51: no regression; path=[...] · normal round-trip OK on both
- Fallback: creation-time only; residual edge (available-but-model-missing) recorded.
- Privacy copy update deferred to V1.1 release.

## V1.2 capabilities

- **Real music control:** play specific queries, pause, next/previous with play
- **Device capabilities:** flashlight (with read-back), alarm/timer hand-offs, 
  connectivity hand-offs (Wi-Fi/Bluetooth/Location), settings writes 
  (brightness, auto-rotate, timeout) with explicit WRITE_SETTINGS grant flow
- **Neutral UI:** "NOT UNDERSTOOD" card for unrecognized commands
- **Robust time parsing:** handles both "7 am" and STT-formatted "7:00 am"
