# ARIA — Project Guide

A personal Android voice assistant. **Native Kotlin + Jetpack Compose.**
This document is the handover file for both the human owner and any future AI
coding agent. Keep it updated at the end of every phase.

---

## 1. Where the project stands

> **STATUS LIVES IN `PROJECT_STATUS.md`.** This file is the architecture and
> decisions record; it is not the tracker. The table below used to be both, and it
> drifted: Phase 12 was listed as both ✅ done and ⬜ not started in the same table,
> and phases that actually happened (6.5, P1, P1.6, Regression, R1) were missing
> entirely. Anything below that reads as a status claim is a summary;
> `PROJECT_STATUS.md` wins in a conflict.

| Phase | Scope | State |
|---|---|---|
| **1** | Project setup, Compose, structure, base UI, builds + tests | ✅ done |
| **2** | Speech-to-text (microphone → `String`) | ✅ done |
| **3** | Text-to-speech (reply out loud) | ✅ done |
| **4** | `AssistantCommand` model | ✅ done |
| **5** | Rule-based parser + unit tests | ✅ done |
| **6** | Command execution layer (volume, sound modes, media, maps, apps, settings). **7–11 were folded into this phase** — volume, music, maps, app launching and sound modes all ship here, with `ACCESS_NOTIFICATION_POLICY` | ✅ done |
| **6.5** | Hardening pass on the action layer: audit defects D1–D11, A1–A3 | ✅ done |
| **P1** | Parser coverage & precision (word order, politeness, modes, "find my X", skip) | ✅ done |
| **P1.6** | Debug text input — a second input into the existing pipeline | ✅ done |
| **12** | History persistence — JSON file, capped at 200, excluded from backup | ✅ done |
| **Regression** | Full suite green on hardware (the counts grew after each pass; see `PROJECT_STATUS.md`) | ✅ done |
| **R1** | Correctness pass: startup-race data loss, clear-during-load, stale TTS failure, non-atomic save | ✅ done, device-verified |
| **R2** | Documentation truth and version metadata (`1.0.0`). **No behaviour change** | ✅ done (this phase) |
| 7–11 | *Retired.* Folded into Phase 6 — see above | 🔀 folded into 6 |
| **A-05** | Result assurance: verified change vs. accepted request vs. hand-off — `Assurance` on `Success`, neutral `REQUESTED`/`HANDED_OFF` statuses, neutral unknown-status decode, `SPEAKING` no longer a green `OK`. See `PHASE-A05-ASSURANCE.md` | ✅ implemented · owner-verified JVM 573/0 on its own branch |
| **A-09** | App ambiguity: a non-exact name matching 2+ installed apps asks which one instead of launching the shortest label — `AppResolution`, `NeedsChoice`, neutral `CHOOSING_APP`, separate from the call/SMS gate. See `PHASE-A09-APP-CHOICE.md` | ✅ verified 2026-12-11 — JVM 640/0, instrumented 55/0 (SM-A566B), assembleDebug OK, smoke 5/5. *Lint later found 4 `[NewApi]` errors on the merged tree (see V1.5)* |
| **V1.5** | Version identity `1.5.0` / `versionCode 6`, and the `isClientSilenced()` API-29 guard that clears the four `[NewApi]` lint errors (value reports `unknown` on API 26–28, never `false`). See `PROJECT_STATUS.md` | ⏳ lint re-run + suites pending owner run |
| **A-11** | Barge-in at listening start: TTS is silenced when the microphone opens, not after the transcript, so the user no longer speaks over the previous reply. Permissions are checked first; pending gate/app-question state survives the tap. See `PHASE-A11-BARGE-IN.md` | ⏳ verification pending — owner run |
| **R3** | Release build | ⬜ next |
| 13 | Error handling pass | ⬜ not started |
| 15 | UI polish (also: move `*Messages` strings into `strings.xml`) | ⬜ not started |
| 16 | Release — *numbering superseded by R3* | ⬜ see R3 |

**The original 16-phase plan is no longer the map.** Three of its later phases
(13, 15, 16) are still open as *work*, but the release is now R3, and the numbering
in between no longer corresponds to anything that happened.

### Verification: two records, never one

Every phase from 2 onwards was written in an environment with **no JDK and no Android
SDK**, so the agent could not compile or run anything. Every phase was then built and
run **by the owner** on a physical Samsung device. Both facts are true at the same
time, and conflating them has already caused real damage:

- A reader who sees "⚠️ not compiled" throughout these docs can conclude, as an
  external reviewer did, that **nobody ever ran this**.
- A reader who sees "done ✅" can conclude the agent verified it.

So the two are recorded separately and by name. The agent's record is "written and
hand-reviewed, not executed here". The owner's record — device, commands, counts,
manual checklist, dates — is `PROJECT_STATUS.md`. When the two disagree, or when this
guide disagrees with either, **`PROJECT_STATUS.md` is the authority.**

The per-phase notes that used to sit here (Phase 5's 125 tests, Phase 6's 257
methods, Phase 6.5's audit table, P1's 345, P1.6's 362, Phase 12's 385) were all
superseded by later phases and pushed readers to compare stale numbers. They now live
in the phase documents, which state their own scope, and the current counts are in
`PROJECT_STATUS.md`.

---

## 2. What is intentionally NOT built yet

Phases 1-6 are built: speech in, parsing, real Android actions, speech out.
A recognised sentence is now parsed, executed and reported with the real outcome
("Media volume down to 47%."), and the history row carries the parsed command type
(`VOLUME_DOWN`) and the handler that served it (`VolumeActionHandler`).

Persisted history arrived in Phase 12 (JSON in `filesDir`, capped, excluded from
backup); the mute preference is still **not** persisted.

Still absent, on purpose: no LLM interpretation, no music *playback* control beyond
dispatching transport keys, no notification-listener or accessibility access. The
deliberately deferred work (better/offline STT, Persian, capability registry,
risk/confirmation model, conversation memory, dedupe by interaction id) is listed in
`PROJECT_STATUS.md` §4.

Two Phase 6 outcomes that look like errors but are not:

- An unrecognised sentence is `ExecutionResult.NotUnderstood`, shown as a
  **COMPLETED** card with "I didn't understand that command." — nothing failed.
- An action the device refuses (fixed volume, no map app, missing DND access) is
  a failure or a `NotSupported`, and the message says exactly what did *not*
  happen.

---

## 3. Architecture rules (do not break these)

```
SpeechRecognizer ──► String ──► CommandParser ──► AssistantCommand ──► ActionExecutor ──► Android API
   (Phase 2 ✅)      (Phase 2 ✅)  (Phase 5 ✅)        (Phase 4 ✅)        (Phase 6 ✅)     (Phase 6 ✅)

                        ▲                                              │
                        └──────── TextToSpeechManager ◄───────────────┘
                                     (Phase 3 ✅)
```

**The pipeline is now closed end to end.** `AssistantViewModel` parses the
transcript (on `Dispatchers.Default`), executes it (on `Dispatchers.IO`) and turns
the returned `ExecutionResult` into the card, the history row and the spoken
reply. `AndroidActionExecutor` is the only class that knows the whole
command→handler map; each handler touches only the Android APIs its own commands
need, through a small interface so the logic stays JVM-testable.

- **Never** let a UI or voice class call an Android action API directly.
- **Never** let an `android.*` type cross into `AssistantViewModel` or
  `AssistantUiState`. Three seams enforce it: `SpeechRecognizerManager` (events,
  not `Bundle`s), `TextToSpeechManager` (events, not status codes) and
  `MicrophonePermissionChecker` (a boolean, not a `Context`). That is what makes
  the whole speech round-trip unit-testable on the JVM.
- **Audio callbacks may only touch audio fields.** `onSpeechEvent` and
  `onTtsEvent` must never rewrite a finished result or a history row; a late
  callback that flips the card back to an earlier state is the classic bug here.
- **Never** let the parser execute anything — it only returns a typed command.
- **Every action goes through `ActionExecutor`.** No composable, no ViewModel and
  no voice class calls `AudioManager`, `PackageManager`, `Settings` or
  `startActivity`. `Intent`s are built in exactly one file (`AndroidLauncher`).
- **Handlers return `ExecutionResult`, never throw and never guess.** The five
  outcomes are `Success`, `Failure`, `NotUnderstood`, `RequiresPermission` and
  `NotSupported`; the ViewModel maps them to the card colours, and only
  `Success` may be worded as if something happened.
- **Honesty rules for actions.** Report the value read *back*, not the value
  requested. Say "Opening …" for a hand-off, never "Opened"/"Playing"/
  "Navigated". A missing permission produces `RequiresPermission` and changes
  nothing — ARIA never launches settings by itself.
- Every handler is independent and receives only what its command carries.
- `CommandParser` stays an **interface** so a later phase can add an
  `LlmCommandParser` without touching the action layer.
- **The command model stays pure Kotlin.** `command/` may not import `android.*`
  (it currently imports nothing at all). Android concepts enter as domain enums
  (`AudioStream`) and are mapped to platform constants only inside the executor.
- **Nothing constructs an `AssistantCommand` except the parser**, and only
  `AssistantViewModel` calls the parser. Do not shortcut that from a composable.
- **The parser is a total, pure function.** `parse` never throws, never returns
  null, never logs, has no state, and always falls back to
  `AssistantCommand.Unknown` — precision over recall, always.
- **Normalisation strips leading filler from BOTH the original and the normalised
  text** (`TextNormalizer`). Stripping it from only one breaks entity slicing by
  word position; that bug existed and is documented in `docs/PHASE5.md` §2.
- No root, no hidden APIs, no accessibility abuse, no continuous recording.

### Where each concern goes

| Concern | Location |
|---|---|
| One screen + layout | `ui/AssistantScreen.kt` |
| State model (`AssistantUiState`, `CommandRecord`) | `ui/AssistantUiState.kt` |
| State ownership / coroutines | `ui/AssistantViewModel.kt` |
| Reusable widgets | `ui/components/` |
| Colours / type / theme | `ui/theme/` |
| Speech recognition (Phase 2 ✅) | `voice/SpeechRecognizerManager.kt` (+ `SpeechMessages.kt`) |
| App-scoped singletons (Phase 2 ✅) | `AriaApplication.kt` (owns the one recogniser) |
| Permission *check* (Phase 2 ✅) | `permissions/PermissionManager.kt` |
| Permission *dialog* (Phase 2 ✅) | `ui/MicrophonePermissionController.kt` (needs an Activity) |
| TTS (Phase 3 ✅) | `voice/TextToSpeechManager.kt` (+ `TtsAcknowledgements.kt`, `TtsMessages.kt`) |
| Command model (Phase 4 ✅) | `command/AssistantCommand.kt` (+ `command/AudioStream.kt`) |
| Parser interface + rules (Phase 5 ✅) | `command/CommandParser.kt`, `command/RuleBasedCommandParser.kt` |
| Text normalisation (Phase 5 ✅) | `command/TextNormalizer.kt` |
| Execution fan-out (Phase 6 ✅) | `actions/AndroidActionExecutor.kt` + one handler per category |
| Action outcome vocabulary (Phase 6 ✅) | `actions/ExecutionResult.kt` (+ `ActionMessages.kt`) |
| Android seams for actions (Phase 6 ✅) | `actions/*Controller.kt`, `InstalledAppsProvider.kt`, `Launcher.kt` |
| Installed-app discovery (Phase 6 ✅) | `actions/InstalledAppsProvider.kt` |
| History persistence (Phase 12 ✅) | `history/HistoryStore.kt` (pure contract + `capHistory`) and `history/FileHistoryStore.kt` (the only Android code) — *R2 correction: this row named a `CommandHistoryRepository.kt` that was never created* |
| Permission helpers (Phases 2, 6 ✅) | `permissions/PermissionManager.kt`, `permissions/PolicyAccessChecker.kt` |
| Rejection vocabulary (Phase 6.5 ✅) | `actions/RejectionMessages.kt` (+ `AssistantCommand.Rejected`) |
| Speech event/error vocabulary (Phase 2 ✅) | `voice/SpeechRecognizerManager.kt` |
| Speech sentences shown to the user (Phase 2 ✅) | `voice/SpeechMessages.kt` |

---

## 4. Key technical decisions (and why)

1. **Single Activity, all Compose.** Standard modern Android pattern. Future
   screens are composables, not Activities.
2. **MVVM with plain `StateFlow`, no DI framework.** The dependency graph is
   tiny; a factory (`ui/ViewModelFactory.kt`) is enough and keeps builds fast and
   readable. Swapping in Hilt later touches only the factory.
3. **One immutable `AssistantUiState`.** Impossible to render contradictory
   things (e.g. "listening" + "error"). Also makes UI tests trivial.
4. **`minSdk 26`, `targetSdk 35`, `compileSdk 35`.** Broad device coverage, and
   audio/sound-mode APIs behave consistently from API 26 up. `targetSdk 35`
   satisfies Play requirements and keeps Samsung's foreground/permission
   behaviour predictable.
5. **Dark-only theme.** A voice utility is glanceable; one good dark palette
   removes a whole class of visual bugs. Extending to light mode is a one-file change.
6. **No `material-icons-extended`.** That artifact ships thousands of vectors,
   inflated APK size and *broke the memory-limited build here*. The single custom
   icon needed lives in `ui/theme/AriaIcons.kt`; the settings gear comes from
   Material's small core icon set.
7. **One permission, requested at the moment of use.** The manifest declares
   `RECORD_AUDIO` (Android requires the declaration) but nothing prompts until
   the microphone button is tapped. A `<queries>` entry for
   `android.speech.RecognitionService` is required from API 30 on, otherwise
   `isRecognitionAvailable()` can wrongly report `false`; it grants no data
   access. **Phase 6 added no permission at all** — volume, ringer mode, media
   keys, maps and settings screens need none — and Do Not Disturb access stays a
   user-granted settings toggle that ARIA can only *report* as missing.
9. **Speech goes through the platform recogniser — and ARIA does not control where
   it runs.** Recognition uses `SpeechRecognizer.createSpeechRecognizer`, which binds to
   whichever `RecognitionService` the platform selects: a **separate app's process with
   its own permissions**. Audio may therefore be processed off-device, and ARIA cannot
   prevent it. `EXTRA_PREFER_OFFLINE` is available as an opt-in flag
   (`preferOfflineRecognition`) but is only a **hint** the platform may ignore, and it
   defaults to `false` because devices without a downloaded offline model answer with an
   error instead of falling back. What ARIA *can* guarantee: it stores no audio, sends
   nothing itself, and holds no `INTERNET` permission. **R3-final correction:** this
   point used to be titled "Speech is on-device first" and ended "stores no audio and
   sends none", which reads as an on-device promise the code cannot keep. Guaranteed
   on-device recognition (`createOnDeviceSpeechRecognizer` + availability check with
   fallback) is deferred to V1.1.
10. **One recogniser, owned by the `Application`.** `SpeechRecognizer` must be
    created once and reused; creating it per tap rebuilt the platform object on
    every recomposition. `AriaApplication` holds it, the factory injects it.
11. **The permission dialog lives in the UI layer.** A ViewModel must not hold an
    `Activity`, so it only raises a flag (`isAwaitingPermission`); the screen
    performs the request through an activity-result contract, which also
    survives rotation.
12. **TTS is Application-scoped, not ViewModel-scoped.** Binding to the speech
    engine is expensive; shutting it down in `onCleared()` would rebind on every
    launch. The ViewModel only *stops* speech; the Application owns the engine.
13. **`SPEAKING` is a status, not a boolean flag.** One immutable state must be
    able to say "audio is playing while the transcript stays on screen" without
    contradicting itself — the same reason `AssistantStatus` exists at all.
14. **A broken engine is never a failed command.** TTS problems set
    `ttsMessage` and leave the card green; the reply is always written as text
    as well, so muting or a dead engine can never look like data loss.
15. **Acknowledgements are a separate, pure object.** `TtsAcknowledgements` has no
    Android and no state, so the one part of TTS that can be exhaustively tested
    on the JVM is, and Phase 5 swaps its contents without touching the call site.
16. **`AssistantCommand` is a `sealed interface`, not a `sealed class`.** Its
    members share no implementation, so a sealed class would imply a base that
    carries nothing. Members are `data object` (singleton) or `data class` (value).
17. **The model carries `displayName` itself.** One fewer exhaustive `when` in the
    UI, and a new command cannot ship without wording.
18. **`SetVolume` validates in `init`; nothing else validates.** A numeric range is
    objectively wrong at any layer, whereas "is this good enough speech to make a
    command?" belongs to the parser.
19. **Android audio streams are a domain enum (`AudioStream`).** The executor maps
    it to `AudioManager` constants in one place, so the model stays JVM-testable.
20. **The parser is an ordered chain of small rule stages, not one giant `when`.**
    Each stage is independently readable, testable and re-orderable, and the order
    itself is documented as a design decision (see `docs/PHASE5.md` §3).
21. **`NormalizedText` carries three views: `original`, `entitySource`,
    `normalized`.** Matching needs lowercase; entities need the user's
    capitalisation; `Unknown` needs the untouched input.
22.  **The parser refuses, the model validates.** Since Phase 6.5 (D11), out-of-range
    values are refused, never clamped: "volume 150" returns
    `AssistantCommand.Rejected(VOLUME_OUT_OF_RANGE)`. `SetVolume` still validates in
    `init` as a second line of defense. (This decision used to describe clamping;
    the code has refused since 6.5.)
23. **Handlers take ports, not `Context`.** `AudioVolumeController`,
    `RingerController`, `MediaKeyController`, `InstalledAppsProvider` and
    `Launcher` are small interfaces; the Android classes behind them make one call
    per method. That is what lets "the device ignored the change", "no map app is
    installed" and "the package refused to launch" be tested on the JVM instead of
    guessed at on a phone.
24. **`ExecutionResult` has five outcomes, not two.** `NotUnderstood` (nothing was
    attempted) and `NotSupported` (the device cannot) are genuinely different from
    `Failure`, and the card colour depends on the distinction — a red FAILED card
    for "I didn't understand that" would misreport reliability.
25. **Nothing pre-checks with `resolveActivity()`.** Under Android 11+ package
    visibility it returns `null` for launches that would succeed. ARIA attempts
    the launch and treats `ActivityNotFoundException` (and `SecurityException`)
    as "no app".
26. **Narrow `<queries>` only — never `QUERY_ALL_PACKAGES`.** Four intent filters
    cover the launcher list, `geo:`, `google.navigation:` and `CATEGORY_APP_MUSIC`.
    The cost is documented in `docs/PHASE6.md` §8: an app that hides from
    launcher queries cannot be opened by name, and ARIA says so instead of asking
    for a blanket permission.
27. **Sound modes are verified, never assumed.** `setRingerMode` is a request, so
    the mode is read back; `setInterruptionFilter()` is deliberately unused
    because it would mean Do Not Disturb (muting alarms) rather than a silent
    ringer.
28. **Dispatchers and the clock are constructor parameters with production
    defaults.** `computeDispatcher`, `ioDispatcher` and `clockMillis` exist so the
    Phase 6 tests can be deterministic without a single new dependency; production
    code never passes them.
29. **Duplicate suppression is one second, command-value based.** It absorbs a
    doubled recogniser callback or a double tap; it never merges two *different*
    commands, and it does not suppress a deliberate repeat after the window.
8. **`local.properties` is not committed.** It contains the SDK path of the
   machine that built the project. Android Studio regenerates it automatically.

---

## 5. Build & run

**In Android Studio (recommended for you):** see "How to run" in the chat
response / `PHASE1.md`.

**From the command line**, if you have JDK 17 + Android SDK installed:

```bash
cd ARIA
./gradlew :app:assembleDebug        # APK → app/build/outputs/apk/debug/
./gradlew :app:testDebugUnitTest    # unit tests, no device needed (390)
./gradlew :app:installDebug         # install on a connected device

# Phase 3 acceptance (all three must pass before calling it done):
./gradlew :app:assembleDebug :app:testDebugUnitTest :app:assembleDebugAndroidTest
```

If `JAVA_HOME` is not set to a JDK 17, Android Studio's bundled JBR is fine, or:

```bash
export JAVA_HOME=/path/to/jdk-17
```

---

## 6. Definition of done for a phase

A phase is finished only when *all* of these are true:

0. **Runnable Android work happens in an environment that can compile it.** If the
   agent has no JDK/Android SDK, say so explicitly and hand over a review-only
   build — Phase 2 was written that way and that transcript must not repeat.
1. `./gradlew :app:assembleDebug` succeeds.
2. `./gradlew :app:testDebugUnitTest` succeeds (add tests for new logic).
3. New behaviour is explained to the owner in plain language.
4. Owner is told exactly what to tap/say to verify it on the phone.
5. `PROJECT_STATUS.md` is updated — the counts, the device results and the date.
   This guide only needs touching if the **architecture** changed.
6. No unrelated changes were bundled in.

---

## 7. Style rules for the next agent

- Kotlin, 4-space indent, official Kotlin code style.
- Public classes/functions get a short KDoc **explaining why**, not what.
- User-facing strings go in `res/values/strings.xml`.
- No new dependency without a one-line justification in the commit/response.
- Prefer `StateFlow` + immutable state over mutable fields.
- Tests: parser/handler logic as **JUnit unit tests**; screen behaviour as
  **Compose UI tests** (`app/src/androidTest/`). Only put Android APIs behind
  thin, mockable wrappers so the logic underneath stays unit-testable.
- Any ViewModel that collects a flow needs `MainDispatcherRule`
  (`src/test/.../MainDispatcherRule.kt`) — `viewModelScope` is bound to
  `Dispatchers.Main`, which does not exist on a plain JVM.
- When you need a `Context`, ask for the interface instead (see
  `MicrophonePermissionChecker`) so the fake stays trivial.
- New Android capability = new interface + fake in `src/test`, never a direct
  `android.*` call from the ViewModel. `SpeechRecognizerManager` and
  `TextToSpeechManager` are the templates.
- Anything the ViewModel must show as text lives in a `*Messages` object
  (`SpeechMessages`, `TtsMessages`), because the ViewModel cannot call
  `stringResource`. Phase 15 moves them all into `strings.xml` in one pass.

---

## 8. Known environment notes

- This sandbox has ~2 GB RAM. Heavy Gradle steps must run with a reduced heap
  (`-Xmx720m`, `--max-workers=1`, `kotlin.compiler.execution.strategy=in-process`).
  **Your own machine does not need any of that** — the committed
  `gradle.properties` uses normal settings.
- Samsung devices: sound-mode changes require "Do Not Disturb access" on many
  builds. As of Phase 6 ARIA detects it, changes nothing, and explains it — it
  never requests or grants that access itself.
- The agent sandbox used for every phase had **no JDK and no Android SDK**, and its
  network allowlist does not include `services.gradle.org` or Google's Maven repo,
  so Gradle cannot provision itself either. Android phases there can only be
  written and reviewed. Plan the build/verification step for a machine that has
  Android Studio — which is exactly what the owner did, on real hardware, for every
  merged phase. "The sandbox cannot build" never meant "the project is unbuilt".
- Phase 2 added exactly two dependencies: `kotlinx-coroutines-test` (test-only,
  `1.8.1`) and an explicit `material-icons-core` (it no longer arrives
  transitively from material3, and the settings gear needs it).
- **Phase 3 added no dependencies at all** and changed no toolchain versions.
- **Phase 6 added no dependencies and changed no versions either.** The whole
  action layer is built on framework classes that were already available; the
  tests use the `kotlinx-coroutines-test` that Phase 2 introduced.
- Hand-reviewing Kotlin without a compiler is not free: Phase 3 shipped three real
  compile bugs that only a careful read caught (`event.error` accessed on the
  `when` subject instead of the smart-cast value, `Lazy.isInitialized` used on a
  `by lazy` delegated property, and `@Deprecated` applied to an override). Treat
  "reviewed by hand" as *unverified*, not as *likely fine*.
