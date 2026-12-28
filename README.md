# ARIA

A personal Android voice assistant: speak a supported command, ARIA parses it, carries out the Android action or hand-off it can actually perform, and reports **what happened**—including when the honest answer is no.

**V1.5 · `versionName` 1.5.0 · `versionCode` 6 · native Kotlin + Jetpack Compose · `minSdk 26` · `targetSdk 35`**

> **Verification has a source of truth:** [`PROJECT_STATUS.md`](PROJECT_STATUS.md) records owner-run results, source counts, dates, and the limits of this authoring change. This README describes the current implementation; it does not turn an annotation count or a smoke checklist into a passing run. See the [test inventory](#test-inventory-source-counts-not-test-results) and [note on the record](#a-note-on-the-record).

---

## Version history: V1.0 → V1.5

| Release | What changed |
|---|---|
| **V1.0 · 1.0.0** | Phases 1–6 established Compose, speech input/output, the typed command model, rule parser, and Android action layer (the old Phases 7–11 were folded into Phase 6). Phase 6.5 hardened actions/parser behavior; P1 tightened parser precision; P1.6 added the debug text box as a second input to the same pipeline; Phase 12 added private JSON history. Regression/R1 fixed history/TTS correctness; R2 corrected verification/version documentation. The preserved owner verification and corrections are in [`PROJECT_STATUS.md`](PROJECT_STATUS.md). |
| **V1.1 · 1.1.0** | Speech-session identity/recovery, stale TTS-start callback guard, parser-contract hardening, and a stronger execution/history test plan. Prefer Android's explicit on-device recognizer on API 31+ when the platform reports it available, with a system-recognizer fallback at creation time. English (`en-US`) remains the supported parser language. Recognition errors do not trigger a second-recognizer retry. |
| **V1.2 · 1.2.0** | **P1:** honest public music requests and transport-key dispatch. **P2:** flashlight, clock hand-offs, connectivity settings, brightness, auto-rotate, and timeout. **P3:** neutral `NOT UNDERSTOOD` UI/history and a version footer sourced from `BuildConfig.VERSION_NAME`. |
| **V1.3 · 1.3.0** | **P1:** read-only battery, validated-network, local-time, and local-date queries. **P2:** local unit conversion. **P3:** private quick notes. **P4:** direct calls and plain-text SMS with point-of-use permission checks and fail-closed contact ambiguity. Metadata at that release was `versionCode = 4`, `versionName = "1.3.0"` (the current tree is `versionCode = 6`, `versionName = "1.5.0"`). The release record date is in [`PROJECT_STATUS.md`](PROJECT_STATUS.md). |
| **V1.4 · 1.4.0** | **Fail-closed confirmation gate for calls and SMS.** A call or message is resolved first (permission checks and contact ambiguity stay before the gate), then `ExecutionResult.NeedsConfirmation` opens a `CONFIRMING` card showing the resolved contact name, the exact phone number, and — for SMS — the verbatim message text. Nothing is dispatched at that point. Dispatch happens only through `executeConfirmed` after explicit consent (Confirm button, or a spoken/typed "yes" through the same `runCommand` pipeline), exactly once; the gate is consumed before dispatch so a double tap or racing answer cannot send twice. Cancel, a 20-second timeout, backgrounding (`ON_STOP`), a superseding command, or a speech failure each write one truthful cancelled row and never dispatch. Also in this release: the lint fixes from PR #51 (optional telephony hardware feature; narrow `Instantiatable` suppression) and exclusion of `history.json.tmp` from cloud backup and device transfer. |
| **Phase A-05 (implemented in V1.5)** | **Status truth for unverified outcomes.** `ExecutionResult.Success` now carries an `Assurance` (`VERIFIED` / `REQUESTED` / `HANDED_OFF`), and the UI maps it to three different statuses: a verified change is `COMPLETED` / green `OK`, an accepted-but-unobserved request (torch callback timeout) is `REQUESTED` / `REQ`, and a hand-off to another app or system UI (app launch, media key, maps, alarm, connectivity/settings screen, consented call or SMS) is `SENT` / `SENT` — both neutral. `SPEAKING` no longer renders a green `OK`. History status names stay verbatim, and an unknown name now decodes to the neutral `NOT_UNDERSTOOD` instead of `SUCCESS`. See [`docs/PHASE-A05-ASSURANCE.md`](docs/PHASE-A05-ASSURANCE.md). |
| **Phase A-09 (implemented in V1.5)** | **No silent pick between installed apps.** A non-exact app name (`startsWith` / `contains`) that matches two or more apps no longer launches the shortest-labelled one: `AppNameMatcher.resolve()` returns an ambiguity outcome, the handler returns `ExecutionResult.NeedsChoice` (never a `Success`), and the card asks which app was meant — up to three numbered options plus a count of the rest. An exact label still launches unchanged, as does a non-exact name with exactly one candidate; no match is still `Could not find an app named "…"`. The question is answered by tapping an option, or by saying/typing its number ("2", "two", "the second one") or its exact label; anything else — including the ambiguous partial label itself, a bare "yes", or an unrelated sentence — cancels it. A 20-second timeout, `ON_STOP`, muting, a superseding command and a speech failure each write exactly one truthful `REJECTED` row ("nothing was opened") and launch nothing. A selection launches exactly once and reports the existing `Opening {label}.` wording as `SENT` (A-05's `HANDED_OFF`). Call/SMS consent is untouched: picking an app is not consenting to an irreversible action, so the two questions are separate states. See [`docs/PHASE-A09-APP-CHOICE.md`](docs/PHASE-A09-APP-CHOICE.md). |
| **Persian Phase 1 (unreleased; verification pending — owner run)** | Adds a debug-only, process-local `en-US`/`fa-IR` selector shared by recognition, parsing, and presentation-only Persian result cards. The deterministic parser covers the eleven measured ordinary command cases; `بله` and `لغو` are resolved only by a pending gate/choice pinned to its own language. English remains the default, handler/history/audit/TTS text remains English, and Persian TTS plus Persian app-choice numbers/labels remain follow-up work. See [`docs/PHASE-PERSIAN-PHASE-1.md`](docs/PHASE-PERSIAN-PHASE-1.md). |
| **V1.5 · 1.5.0** | **A-05 — result assurance:** every outcome now says how much was actually observed. `ExecutionResult.Success` carries an `Assurance` (`VERIFIED` / `REQUESTED` / `HANDED_OFF`) and the UI maps it to `COMPLETED` / `REQUESTED` / `SENT`, so a torch-request timeout or a hand-off to another app no longer reports "COMPLETED". **A-09 — never a silent pick between installed apps:** a non-exact app name matching two or more apps opens a `CHOOSING` card with up to three numbered options instead of launching the shortest-labelled one; the choice launches exactly once, and every other exit (cancel word, unrelated utterance, 20-second timeout, backgrounding, mute, superseding command, speech failure) writes one truthful "nothing was opened" row. Exact matches and single candidates launch unchanged. **Also in V1.5:** `isClientSilenced()` is read only on API 29+ (the value reports `unknown` on 26–28 rather than a fabricated `false`), which clears the four `[NewApi]` lint errors. Current Android metadata is `versionCode = 6`, `versionName = "1.5.0"`. After v1.5.0 (unreleased): A-11 — barge-in at listening start: the previous reply is silenced when the microphone opens, not after the transcript. Owner-verified: 660 JVM / 56 instrumented, 0 failures. |

The names in this table describe the product milestones; the historical owner-run build/test record and earlier corrections remain in `PROJECT_STATUS.md`. V1.3 adds the four packages above; it does not replace the architectural boundary or honesty contract established earlier.

## What ARIA means by “success”

- **Verified change:** when Android exposes a reliable read-back (for example, volume, ringer mode, flashlight callback, or system settings), ARIA reports that observed value—not just the requested value.
- **Hand-off or dispatch:** “Opening…”, “Asked…”, “Setting…”, “Calling…”, or “Sent…” means an intent/key/message was accepted for dispatch. It does **not** claim a map routed, an alarm was saved, music played, a call connected, or an SMS was delivered.
- **Status, not just wording (Phase A-05):** those three families now also *look* different. A verified change is `COMPLETED` (green `OK`), an accepted but unobserved request — today the torch callback timeout — is `REQUESTED` (`REQ`), and a hand-off to another app or the system UI is `SENT` (`SENT`); the last two are neutral, never green and never red. See [`docs/PHASE-A05-ASSURANCE.md`](docs/PHASE-A05-ASSURANCE.md).
- **Not understood:** no action was attempted. The result is neutral, not a red “failure”.
- **Rejected:** ARIA understood a request but deliberately did nothing (for example, two commands in one utterance or a volume outside 0–100). It does not partially execute the sentence.
- **No guesswork:** a missing permission, unavailable capability, missing app, or ambiguous contact is surfaced rather than silently substituted. An **ambiguous app name** (Phase A-09) is also surfaced: when a non-exact name matches more than one installed app, ARIA asks which one instead of launching the shortest-labelled match. See [“open X” asks when the name is ambiguous](#14-17--maps-and-app-launch).

---

## Architecture

Voice and the debug text box are two inputs to one command path. The text box is hidden unless Debug mode is enabled; it calls the same `runCommand` pipeline as a final speech transcript.

```text
 Microphone ──► SpeechRecognizerManager ──► SpeechEvent.FinalResult(String) ──┐
    │       Android adapter; on-device/system selection                         │
    │       emits events, not Bundle/error codes                                │
    │                                                                            ▼
    │                                                              AssistantViewModel
    │                                                                            ▲
    └─ RECORD_AUDIO checked on tap                                               │
                                                                               │
 Debug text field ──► onSubmitTextInput ────────────────────────────────────────┘
 (debug mode only; no microphone permission)
                                        │
                                        ▼
                              CommandParser (interface)
                             /                         \
         RuleBasedCommandParser (now)       future parser implementation
         pure Kotlin, deterministic,          (e.g. LlmCommandParser;
         English, no network/Android           not present in V1.3)
                             \                         /
                                        │
                                        ▼
                 AssistantCommand (sealed, pure-Kotlin model)
                                        │
                                        ▼
                  AndroidActionExecutor (exhaustive router)
              ┌───────────────┬──────────────────┬─────────────────┐
              ▼               ▼                  ▼                 ▼
       VolumeActionHandler  SoundModeActionHandler  MediaActionHandler  MapsActionHandler
       AppActionHandler     SettingsActionHandler   DeviceStatusActionHandler
       TorchActionHandler   AlarmActionHandler      ConnectivityActionHandler
       DeviceSettingsActionHandler                 UnitConverterActionHandler
       NoteActionHandler    CallActionHandler       SmsActionHandler
       UnknownActionHandler
              │               │                  │                 │
              └───────────────┴──────────────────┴─────────────────┘
                                         │
              ┌──────────────────────────┴──────────────────────────┐
              │ Project-owned ports (handlers depend on interfaces): │
              │ AudioVolumeController · RingerController             │
              │ MediaKeyController · Launcher · InstalledAppsProvider│
              │ BatteryProvider · NetworkProvider · ClockProvider    │
              │ TorchController · SystemSettingsController           │
              │ RuntimePermissionChecker · ContactsProvider           │
              │ SmsController · NoteStore                             │
              │ MicrophonePermissionChecker · PolicyAccessChecker     │
              │ WriteSettingsChecker · HistoryStore                   │
              └──────────────────────────┬───────────────────────────┘
                                         ▼
                       Android adapters / Android system APIs
              (action adapters bridge ports; UI opens permission screens
                   only after the user explicitly taps their hint)
                                         │
                                         ▼
                 ExecutionResult: Success · Failure · Rejected ·
                 NotUnderstood · RequiresPermission · NotSupported . NeedsConfirmation
                                         │
                                         ▼
                    ViewModel publishes immutable AssistantUiState
                         ┌───────────────┴────────────────┐
                         ▼                                ▼
                 result card + history              TextToSpeechManager
                         │                                (if enabled/available)
                         ▼
                 HistoryStore port ──► private JSON file, capped at 200

 Notes: NoteStore port ──► app-private notes.json; no storage permission
```

### The parser seam—and what it does not promise

`AssistantViewModel` depends on the `CommandParser` interface. V1.3 supplies `RuleBasedCommandParser`; the pure-Kotlin `AssistantCommand` model is the boundary to the action layer. A future parser could implement the same interface without changing the executor, handlers, Android adapters, UI, or history format. That is a seam, **not** an LLM feature: there is no model, model download, analytics, or network client in this release.

The current parser is deterministic, English-only, and intentionally conservative. It uses explicit anchors and entity checks; embedded or incomplete requests commonly remain `Unknown`. A compound command is rejected as a whole rather than executing only its first half. Examples below are representative, not a complete synonym list.

### Layer boundaries

- `SpeechRecognizerManager` converts Android callbacks, `Bundle`s, and integer error codes into `SpeechEvent`s. The ViewModel sees a transcript `String`, not Android speech types.
- Parsing runs separately from action execution. The ViewModel maps each of the six `ExecutionResult` variants to truthful card/history state; it also owns duplicate suppression, current interaction state, and speech reply coordination.
- `AndroidActionExecutor` is the exhaustive router. Each handler receives small ports, not a `Context`; production adapters are wired in `ActionExecutorFactory`.
- `Launcher` translates plain-Kotlin `LaunchSpec`s into Android `Intent`s in one adapter. An accepted launch means an activity accepted a request, not that the downstream task completed.
- The history `FileHistoryStore` and notes `FileNoteStore` are Android-side JSON adapters. Their contracts remain testable through ports/fakes; both user-authored records and transcripts stay in app-private storage and are excluded from backup/device transfer.

---

## The 42 command-model entries

There are **40 action/query command variants plus the two deliberate parser outcomes** (`Unknown` and `Rejected`) in `AssistantCommand.kt`. The examples show common accepted shapes; the result column gives exact current wording/templates, with dynamic values in braces. For behavior originally kept inline in a handler, the quote is from that handler; centralized templates/constants are in [`ActionMessages.kt`](app/src/main/java/com/example/aria/actions/ActionMessages.kt) and [`RejectionMessages.kt`](app/src/main/java/com/example/aria/actions/RejectionMessages.kt). The current code—not this table—is the final source if wording changes.

### 1–5 · Music and transport

| # | Command | Example | Exact result wording | What is confirmed |
|---:|---|---|---|---|
| 1 | `PlayMusic(query)` | “play” / “play Face Off” | Empty query: `Sent a play request to the media app.` Query: `Asked your music app to play {query}.` If search has no handler: `Opening your music app.` | Media-key or app hand-off only; playback is not observed. |
| 2 | `PauseMusic` | “pause the music” | `Sent a pause request to the media app.` | Pause key dispatch only. |
| 3 | `ResumeMusic` | “resume” / “play music” | `Sent a play request to the media app.` | Play key dispatch only. |
| 4 | `NextTrack` | “next track” | `Sent next-track and play requests to the media app.` | NEXT and PLAY key dispatch only. |
| 5 | `PreviousTrack` | “previous track” | `Sent previous-track and play requests to the media app.` | PREVIOUS and PLAY key dispatch only. |

### 6–10 · Volume

| # | Command | Example | Exact result wording | What is confirmed |
|---:|---|---|---|---|
| 6 | `VolumeUp` | “turn the volume up” | `Media volume up to {readBackPercent}%.` At the ceiling: `Media volume is at maximum.` | Current level is read back; a ceiling is reported as a ceiling. |
| 7 | `VolumeDown` | “turn the volume down” | `Media volume down to {readBackPercent}%.` At the floor: `Media volume is at minimum.` | Current level is read back; a floor is reported as a floor. |
| 8 | `SetVolume` | “set the volume to 30 percent” | Success: `{streamLabel} volume is now {readBackPercent}%.` A refused write: `{streamLabel} volume could not be set to {requestedPercent}%; it is {actualPercent}%.` | Read-back, not the requested percentage; `{streamLabel}` is `Media`, `Ring`, or `Alarm`. |
| 9 | `MuteMedia` | “mute the media” | `Media muted.` If the device does not reach zero: `Media could not be muted.` | Media stream read-back; does not silence the ringer. |
| 10 | `UnmuteMedia` | “unmute” / “turn the media back on” | `Media unmuted at {readBackPercent}%.` If already above zero: `Media is already at {readBackPercent}%.` | Reports the resulting non-muted level; does not promise to raise an already-unmuted stream. |

### 11–13 · Ringer modes

| # | Command | Example | Exact result wording | What is confirmed |
|---:|---|---|---|---|
| 11 | `SilentMode` | “silent mode” / “mute my phone” | `Silent mode is on.` or `Silent mode could not be turned on.` | Ringer mode read-back. Silent/vibrate requires Do Not Disturb access when Android requires it. |
| 12 | `VibrateMode` | “vibrate” / “vibrate mode” | `Vibrate mode is on.` or `Vibrate mode could not be turned on.` | Ringer mode read-back; missing DND access means no change. |
| 13 | `NormalRingMode` | “normal mode” / “turn off silent mode” | `The ringer is back on.` or `The ringer could not be turned back on.` | Ringer mode read-back. |

### 14–17 · Maps and app launch

| # | Command | Example | Exact result wording | What is confirmed |
|---:|---|---|---|---|
| 14 | `OpenMaps` | “open maps” | `Opening your map app.` | A map-app hand-off, not proof the map rendered. |
| 15 | `SearchLocation(query)` | “find cafes” | `Opening a map search for "{query}".` | A `geo:` hand-off; ARIA does not perform or verify the search. |
| 16 | `NavigateTo(destination)` | “navigate to Milan” | `Opening navigation to {destination} in your map app.` | A navigation-intent hand-off; routing is controlled by the receiving app. |
| 17 | `OpenApp(appName)` | “open Chrome” | One match: `Opening {matchedAppLabel}.` Several matches (a non-exact name matching 2+ installed apps): `Several apps match "{appName}"[ and N more]. Say 1 to {count}, or the app's name.` then, after a choice, `Opening {chosenLabel}.` No launchable match: `Could not find an app named "{appName}".` | An EXACT label launches directly. A non-exact name with exactly one candidate also launches directly. A non-exact name with **two or more** candidates launches nothing and asks — up to 3 numbered options are offered, the rest are counted, and the answer is a number, a spoken ordinal, or an exact label. Anything else — a partial label, a bare “yes”, an unrelated sentence — cancels: so do the 20-second timeout, backgrounding, muting, a superseding command and a speech failure, each with one truthful `REJECTED` row and nothing opened. Answering out loud means tapping the microphone first, which leaves the question open. ARIA never guesses a different app. |

### 18–21 · Open system screens

| # | Command | Example | Exact result wording | What is confirmed |
|---:|---|---|---|---|
| 18 | `OpenSettings` | “open settings” | `Opening settings.` | Settings-screen hand-off. |
| 19 | `OpenWifiSettings` | “open Wi-Fi settings” | `Opening Wi-Fi settings.` | Settings-screen hand-off; does not toggle Wi-Fi. |
| 20 | `OpenBluetoothSettings` | “open Bluetooth settings” | `Opening Bluetooth settings.` | Settings-screen hand-off; does not toggle Bluetooth. |
| 21 | `OpenBatterySettings` | “open battery settings” | `Opening battery settings.` | Settings-screen hand-off. |

### 22–25 · Read-only device status

| # | Command | Example | Exact result wording | What is confirmed |
|---:|---|---|---|---|
| 22 | `BatteryLevel` | “how much battery do I have” | `Battery is at {level} percent and {chargingState}.` (`{chargingState}` is `charging` or `not charging`.) | Device battery provider value; no settings changed. |
| 23 | `NetworkStatus` | “am I connected to the internet” / “is wifi on” | `You are not connected to the internet.` / `You are connected to Wi-Fi.` / `You are connected via {transport}.` / `You are connected to the internet.` | Active default network must have internet capability **and validation**. “Is Wi-Fi on?” does not claim the Wi-Fi radio is on when another transport is active. |
| 24 | `CurrentTime` | “what time is it” | `It is {h:mm AM/PM}.` | Device-local time. |
| 25 | `CurrentDate` | “what's today's date” | `Today is {weekday}, {month} {ordinalDay}.` | Device-local date, English weekday/month names. |

### 26–35 · Device capabilities and settings

| # | Command | Example | Exact result wording | What is confirmed |
|---:|---|---|---|---|
| 26 | `SetTorch(enabled)` | “turn on the flashlight” | Callback confirms: `Flashlight is on.` / `Flashlight is off.` If Android accepted the request but the callback wait expires: `Requested the flashlight to turn on.` / `Requested the flashlight to turn off.` | Only the first wording is state-confirmed; the timeout wording is explicitly an unverified request. |
| 27 | `SetAlarm(hour, minute)` | “set an alarm for 7 am” | `Setting an alarm for 7:00 in your clock app.` | Clock-app hand-off only; ARIA cannot confirm the alarm was saved. |
| 28 | `SetTimer(duration)` | “set a timer for 10 minutes” | `Setting a timer for 10 minutes in your clock app.` | Clock-app hand-off only; ARIA cannot confirm the timer was saved. |
| 29 | `SetWifiEnabled(enabled)` | “turn Wi-Fi on” | `Opening internet connectivity settings — flip Wi-Fi there.` | Opens Android's connectivity panel/settings; ARIA does not switch the radio. |
| 30 | `SetBluetoothEnabled(enabled)` | “turn Bluetooth off” | `Opening Bluetooth settings — flip it there.` | Opens settings; the user makes the change. |
| 31 | `SetLocationEnabled(enabled)` | “turn location on” | `Opening location settings — flip it there.` | Opens settings; the user makes the change. |
| 32 | `SetBrightness(percentage)` | “set brightness to 40 percent” | `Brightness setting is {readBackPercent}%.` — plus ` Adaptive brightness is on, so the screen may not match this value.` when the system is in automatic mode | Requires Write Settings special access. Confirms the **stored setting** was written and read back (A-05 `VERIFIED`), **not** the value on the screen: under adaptive brightness the system scales the stored number, which is exactly what the disclosure says, and when the mode cannot be read nothing is appended. |
| 33 | `AdjustBrightness(direction)` | “increase brightness” / “dim the screen” | `Brightness setting is {readBackPercent}%.` — same adaptive disclosure rule as #32 | Bounded step and read-back; at a bound it reports the current value. Same confirmed/not-confirmed split and the same disclosure rule. |
| 34 | `SetAutoRotateEnabled(enabled)` | “turn auto-rotate off” | `Auto-rotate is on.` / `Auto-rotate is off.` | Requires special access; setting is read back. |
| 35 | `SetScreenTimeout(timeout)` | “set screen timeout to 5 minutes” | `Screen timeout is 5 minutes.` | Requires special access; setting is read back. |

### 36 · Unit conversion

| # | Command | Example | Exact result wording | What is confirmed |
|---:|---|---|---|---|
| 36 | `ConvertUnit(value, from, to)` | “convert 5 meters to feet” | `5 meters is 16.4 feet.` | Pure local calculation; ordinary results round to 2 decimal places (non-zero results below 0.01 use 6 significant digits); no Android service, permission, or network request. |

### 37–38 · Quick notes

| # | Command | Example | Exact result wording | What is confirmed |
|---:|---|---|---|---|
| 37 | `SaveNote(text)` | “note that buy milk and bread” | `Saved your note.` / `Could not save your note.` | App-private local persistence; note text is stored as the payload (outer whitespace is trimmed), not interpreted as another command. |
| 38 | `ReadNotes` | “read my notes” | Empty: `You have no notes yet.` Otherwise: `You have {count} {noun}. The latest three: 1. {newest} 2. {next} 3. {third}` (`{noun}` is `note` for one and `notes` otherwise; only available entries are included). | Reads at most the three latest entries, newest first; text is read back verbatim. |

### 39–40 · Calls and SMS

| # | Command | Example | Exact result wording | What is confirmed |
|---:|---|---|---|---|
| 39 | `CallContact(name)` | “call Alex Morgan” | `Calling {name}.` | Android accepted the direct-call launch for one uniquely resolved number; it does not report call connection or duration. Resolve → NeedsConfirmation (nothing dispatched) → explicit consent (Confirm button or spoken yes) → dispatch once. |
| 40 | `SendMessage(name, text)` | “send a message to Alex Morgan saying Hello there” | `Sent your message to {name}.` | SMS was dispatched to Android's SMS service; delivery is not confirmed. Resolve → NeedsConfirmation (nothing dispatched) → explicit consent (Confirm button or spoken yes) → dispatch once. The shorter `text`/`sms` shape takes a one-word contact name; the explicit “send a message to … saying …” form supports multi-word names. |

### 41–42 · Deliberate parser outcomes

| # | Command | Example | Exact result wording | What is confirmed |
|---:|---|---|---|---|
| 41 | `Unknown(rawText)` | “make me a sandwich” | `I didn't understand that command.` | No action was attempted; V1.2's UI displays a neutral `NOT UNDERSTOOD` result. |
| 42 | `Rejected(reason)` | “turn volume up and turn Wi-Fi off” / “set volume to 120” | Compound: `I can only handle one command at a time.` Out of range: `Volume must be between 0 and 100 percent.` | The request was understood and deliberately not run. No clamping and no partial execution. |

---

## The cases where the truthful answer is “no”

| Case | Exact wording / result | What ARIA does—and does not do |
|---|---|---|
| Two commands in one utterance | `I can only handle one command at a time.` (`Rejected`) | Refuses the whole utterance; it does not execute the first command and ignore the tail. |
| Volume outside 0–100 | `Volume must be between 0 and 100 percent.` (`Rejected`) | Never clamps a misheard or impossible value to a different level. |
| Volume step refused away from a bound | `Media volume did not change.` | A `VolumeUp` / `VolumeDown` read-back did not move from the previous level; ARIA does not report a change. |
| Unmute stays at zero | `Media could not be unmuted.` | The read-back did not confirm a non-zero media level. |
| Incompatible unit dimensions | `Cannot convert {fromUnit} to {toUnit} — different kinds of measurement.` | The conversion is refused; no numeric result is produced. |
| Converted value is non-finite | `The converted value is outside the supported numeric range.` | The handler returns no numeric answer when the computed result is not finite. |
| DND access missing for silent/vibrate | `ARIA needs Do Not Disturb access to change sound modes.` | Makes no ringer-mode change. The UI offers settings only after an explicit user action; ARIA cannot grant the access itself. |
| DND access missing for ring-volume change | `ARIA needs Do Not Disturb access to change the ring volume.` | Does not claim a ring-volume change. |
| Device volume is fixed | `This device keeps its volume fixed, so ARIA cannot change it.` (`NotSupported`) | Does not pretend a fixed stream changed. |
| User asks “find my phone” | `I didn't understand that command.` (`Unknown`, neutral) | Does not search maps for the literal words or claim to locate personal property. |
| No map activity accepts the request | `No map app is installed` | Reports that no map hand-off could be made; it does not say the place was searched. |
| Music search denied / fallback denied / no app | `ARIA could not send the music search request.` / `Android blocked opening your music app.` / `No music app could be opened on this device.` | A denied search is not retried as an app launch; fallback occurs only when there is no search handler. |
| Media key dispatch unavailable | `ARIA could not reach the media app.` | Does not claim playback changed. |
| No flash hardware | `This device has no flash unit.` (`NotSupported`) | Does not open a camera or request camera permission. |
| Flashlight change fails | `Flashlight could not be turned on.` / `Flashlight could not be turned off.` | Reports failure rather than stating the requested state. |
| Flashlight callback times out | `Requested the flashlight to turn on.` / `Requested the flashlight to turn off.` | The request was accepted, but the requested state was not confirmed; check the device indicator. |
| No clock handler / launch denied | `No clock app could be opened on this device.` / `Android blocked opening the clock app.` | Does not claim an alarm/timer was saved. |
| Connectivity screen unavailable / blocked | `This device does not offer {screen}.` / `Android blocked opening {screen}.` | Reports the unavailable/blocked Android settings hand-off; no radio change is claimed. |
| Connectivity “toggle” | `Opening … settings — flip … there.` | Wi-Fi, Bluetooth, and location commands open Android UI. ARIA does not toggle those radios directly. |
| Settings screen unavailable | `This device does not offer that settings screen.` | `NotSupported`, not a claim that the screen opened. |
| Write Settings access missing | `ARIA needs Write Settings access to change screen settings.` | Performs no settings read or write before access is granted. A user tap opens the special-access page; after return, access is rechecked and the pending command is retried only if the grant is confirmed. |
| System settings write refused / not verified | `Android refused the system settings write. {readBackMessage}` / `The system did not apply the requested change. {readBackMessage}` | Failure wording includes the value read back; a successful write call alone is not treated as proof. |
| System settings unavailable | `ARIA could not read or change system settings.` | No setting value is claimed when Android cannot safely read/write it. |
| Permission missing for contacts/call/SMS | `ARIA needs Contacts access to look up a contact.` / `ARIA needs Phone permission to place this call.` / `ARIA needs SMS permission to send this message.` | Checks permission before contact lookup or action. It offers the app-details page; it does not automatically repeat the request. |
| No matching contact | `I couldn't find a contact named "{name}".` | No call or SMS is dispatched. |
| Several distinct phone numbers match | `Several contacts match "{name}". Please say the full name.` | Fails closed; never chooses the first number. Duplicate contact rows for the same normalized number collapse to one target. |
| Call launch fails / SMS dispatch throws | `Could not place a call to "{name}".` / `Could not send your message to {name}.` | Reports a failed action/dispatch; no successful connection or delivery is claimed. |
| SMS dispatch returns normally | `Sent your message to {name}.` | Means dispatched to `SmsManager`, **not delivered** to the recipient. |
| App name has no launchable match | `Could not find an app named "{appName}".` | Reports the miss rather than opening a different app. |
| App name matches several installed apps | `Several apps match "{name}". Say 1 to 3, or the app's name.` (then the numbered card) / on cancel or timeout: `Cancelled choosing an app for "{name}". Nothing was opened.` | Launches nothing while the question is open; a partial label, a bare "yes", an unrelated sentence, the 20-second timeout, `ON_STOP`, muting, a superseding command or a speech failure all cancel it with one `REJECTED` row. Only a number that is on the card, a spoken ordinal, or an exact label launches an app — exactly once. |
| Unexpected handler error | `Something went wrong while carrying out that command.` | Safety-net wording; does not mask the exception as success. |
| Unsupported or incomplete phrasing | `I didn't understand that command.` | Neutral no-op. No command was attempted, so this is not reported as an action failure. |

The parser favors precision over recall. For example, “open it,” an embedded command in a sentence, or an incomplete contact request does not get filled in by guessing. For package-specific anchors, wording, and smoke procedures, see the [documentation map](#documentation-map).

---

## Speech recognition: measurements and limits

V1.1 prefers Android's explicit on-device recognizer on API 31+ when Android reports it available. On lower API levels, when unavailable, or if creation fails, ARIA uses the system recognizer. It pins recognition to `en-US`; the parser is English-only. There is **no retry through the system recognizer after recognition has started and returned an error**. The availability boolean does not prove that an `en-US` model is installed.

The recorded owner comparison on the Galaxy A56 (SM-A566B, Android 17) with Google Hey Google / Voice Match enabled was **9/25 (36%)** for the system recognizer and **9/10 (90%)** for on-device recognition. The Galaxy A51 (Android 13) recorded **100% with both**. Sample sizes differed on the A56; these are observed results, not a guarantee or statistical claim. The V1.1 Phase 7 device re-check remains subject to the owner record in `PROJECT_STATUS.md`.

The earlier reproducible A56 finding was that recognition failed with always-on Hey Google/Voice Match enabled, worked when disabled, and failed again when re-enabled; the A51 was unaffected. In the recorded sessions `BUILTIN_MIC` was active on both devices. Successful A56 sessions had recognizer-reported RMS max around **10.0**, while failures measured **2.4–4.6**. This points to degraded audio reaching the recognizer on that device/OS combination; it does not establish a general microphone defect. See [`docs/TROUBLESHOOTING.md`](docs/TROUBLESHOOTING.md) and [`docs/SPEECH-LIFECYCLE.md`](docs/SPEECH-LIFECYCLE.md).

---

## Permissions and privacy

### Permission inventory

| Android declaration/access | Why it exists | When/how it is used |
|---|---|---|
| `RECORD_AUDIO` | Speech input | Runtime permission requested only when the user taps the microphone. Listening is stopped when the app goes to the background. |
| `ACCESS_NOTIFICATION_POLICY` | Silent/vibrate mode and some ring-volume operations | Special access controlled by the user in Android settings. Missing access means no protected change; ARIA only offers a settings action after user intent. |
| `WRITE_SETTINGS` | Brightness, auto-rotate, screen timeout | Special access; the handler fails closed before reading/writing when absent. It is not auto-granted. |
| `READ_CONTACTS` | Resolve a requested person to phone number(s) | Checked before contact-provider lookup. Missing access produces an app-details hint and no lookup. |
| `CALL_PHONE` | Direct call to a uniquely resolved contact | Checked before lookup/launch. Missing access means no call. |
| `SEND_SMS` | Dispatch plain-text SMS through `SmsManager` | Checked before lookup/send. Missing access means no SMS dispatch. |
| `ACCESS_NETWORK_STATE` | Read active default-network validation and transport | Normal install-time permission; no runtime prompt. Read-only; does not change connectivity. |
| `com.android.alarm.permission.SET_ALARM` | Hand alarm/timer requests to a clock app | Normal permission; no runtime prompt. An accepted intent does not prove the clock saved it. |

The manifest does **not** declare `INTERNET`, `CAMERA`, `QUERY_ALL_PACKAGES`, or a notification-listener service. The launcher/speech-service `<queries>` entries are scoped to the intents ARIA needs; they are not a device-wide app inventory. The flashlight uses `CameraManager`'s public torch API, not camera capture, and requires no `CAMERA` permission.

`RECORD_AUDIO` uses Android's runtime dialog at point of use. The call/SMS handlers check `READ_CONTACTS` first, then `CALL_PHONE` or `SEND_SMS`, before querying contacts or performing an action. If one is missing, the result offers the app-details page; the user grants it there and repeats the command. A successful direct-call launch only reports `Calling {name}.`; a normal SMS-service return only reports dispatch, not delivery.

### Data and recognition boundary

- ARIA code does not save microphone recordings or retain an audio buffer. The transcript/history may be sensitive: command history is app-private JSON, capped at 200 records, and excluded from cloud backup and device transfer. Notes use app-private `notes.json` and are excluded too.
- No ARIA-owned network client, LLM, analytics, or crash-reporting service is included. With no `INTERNET` permission, ARIA itself cannot make an internet connection.
- When the explicit on-device recognizer is selected, audio is processed by Android's on-device path. If ARIA selects the system recognizer, the system speech service is a separate app/process with its own settings and permissions; it **may** process audio off-device. ARIA cannot guarantee or control that service's processing location.
- The status-query permission `ACCESS_NETWORK_STATE` does not grant internet access and does not let ARIA switch radios. It only reads connection state.

> **Privacy in one sentence:** ARIA itself stores no audio and has no internet permission; on-device recognition is preferred when available, while Android's system-recognizer fallback may process audio off-device.

---

## Test inventory (source counts, not test results)

The counts below are the number of source `@Test` annotations under the two current test source sets. They are **not** the number of passing tests, and they do not establish that this checkout was built or run.

| Source set | `@Test` annotations | Main coverage |
|---|---:|---|
| `app/src/test` (JVM) | **817** | Command/parser contracts, view-model state and speech flow, execution handlers, ports/fakes, local persistence logic, app-name resolution and the A-09 choice question, A-11 barge-in ordering and gate survival, A-12 history IDs, Audit Log decision/dispatch coverage, deterministic concurrency/regression cases, and the Persian Phase 1 debug-language slice. |
| `app/src/androidTest` (instrumented) | **56** | Compose screens/debug input/status cards, the A-09 choice card, the A-11 listening-card case, history and notes file adapters, and Android launcher behavior. |
| **Total source annotations** | **873** | Source inventory only; not a test-run result. |

The exact file-level inventory is included so these counts can be checked against the tree. A file not named `*Test.kt` is included if it contains an actual `@Test` annotation.

Run results are separate from this inventory and are recorded in [`PROJECT_STATUS.md`](PROJECT_STATUS.md). Latest owner run, at `b48a71a869ed6789cd54881e3412b0fee20542eb` on **2026-12-28**, JDK 17, Samsung SM-A566B (Android 17), covering the merged A-12 + Audit Log tree: JVM **771 executed / 0 failures / 0 errors / 0 skipped** from JUnit XML (timestamps **00:08:51**, same run), instrumented **56/56**, `lintDebug` **BUILD SUCCESSFUL**, and `assembleRelease` **BUILD SUCCESSFUL**. The count rose from **743 to 771**, exactly the **28 new Audit Log tests**; nothing dropped and no existing test was edited. The Audit Log device script in [`docs/PHASE-AUDIT-LOG.md`](docs/PHASE-AUDIT-LOG.md) has **not been run**.

**Persian Phase 1 is `verification pending — owner run`.** The current working tree has **817 JVM / 56 instrumented source annotations**, not an executed total. No full Gradle build, lint, or device run has occurred for this integration. The owner commands, stop rule, and spoken A56/A51 checklist are in [`docs/PHASE-PERSIAN-PHASE-1.md`](docs/PHASE-PERSIAN-PHASE-1.md); `PROJECT_STATUS.md` remains authoritative.

The 20 JVM and 1 instrumented tests added by **A-11 have been run and pass**: owner run at `efb8c6c` on a Samsung SM-A566B (Android 17) reported **660 JVM executed / 0 failures** from the JUnit XML and **56/56 instrumented**, with `lintDebug` and `assembleRelease` successful. A-11 is complete; the A56 recognition-quality device script in [`docs/PHASE-A11-BARGE-IN.md`](docs/PHASE-A11-BARGE-IN.md) §8 is a separate observation and has not been run.

**A-08** adds **29 JVM** tests and no instrumented ones, and **has been run and passes**: owner run at `decc470` on a Samsung SM-A566B (Android 17) reported **689 JVM executed / 0 failures** from the JUnit XML and **56/56 instrumented** — both exactly the predicted counts, so nothing dropped and no existing test was edited. Lint is clean and the release build assembles. **A-06** adds **21 JVM** tests and no instrumented ones (expect **710 JVM / 56 instrumented**). It is `verification pending — owner run`; the decision and device script are in [`docs/PHASE-A06-BRIGHTNESS.md`](docs/PHASE-A06-BRIGHTNESS.md). A-08 is complete; the containment contract is in [`docs/PHASE-A08-BOUNDARY.md`](docs/PHASE-A08-BOUNDARY.md). A manual permission-deny check passed on the same device (deny mic → tap → usable error card, no crash → re-grant → next command worked), but that exercises the ViewModel's existing permission guard, **not** this containment — Logcat was not checked and the platform call is almost certainly never reached. Note also that `adb shell pm revoke … RECORD_AUDIO` is **not** a valid test for it — the system kills the process, which is correct behaviour and proves nothing about the in-process race that the 29 JVM boundary tests cover.

### Source inventory (817 JVM + 56 instrumented = 873 annotations)

| Source file under `app/src/test/java/com/example/aria/` (or `app/src/androidTest/...` for instrumented) | `@Test` |
|---|---:|
| `LanguageSettingsTest.kt` | 2 |
| `actions/AndroidActionExecutorTest.kt` | 22 |
| `actions/AppActionHandlerTest.kt` | 16 |
| `actions/AppChoiceTest.kt` | 21 |
| `actions/BrightnessTruthTest.kt` | 21 |
| `actions/CallActionHandlerTest.kt` | 10 |
| `actions/ContactNameMatcherTest.kt` | 4 |
| `actions/DeviceStatusActionHandlerTest.kt` | 11 |
| `actions/ExecutionResultTest.kt` | 24 |
| `actions/Fakes.kt` | 13 |
| `actions/MapsActionHandlerTest.kt` | 11 |
| `actions/MediaActionHandlerTest.kt` | 15 |
| `actions/NoteActionHandlerTest.kt` | 7 |
| `actions/Package2ActionHandlersTest.kt` | 11 |
| `actions/PersianActionMessagesTest.kt` | 8 |
| `actions/ResultAssuranceTest.kt` | 15 |
| `actions/SettingsActionHandlerTest.kt` | 4 |
| `actions/SmsActionHandlerTest.kt` | 7 |
| `actions/SoundModeActionHandlerTest.kt` | 10 |
| `actions/UnitConverterActionHandlerTest.kt` | 7 |
| `actions/VolumeActionHandlerTest.kt` | 17 |
| `actions/VolumeHardeningTest.kt` | 11 |
| `audit/AuditBackupRulesTest.kt` | 1 |
| `audit/FileAuditLogTest.kt` | 7 |
| `command/AssistantCommandTest.kt` | 24 |
| `command/LanguageAwareCommandParserTest.kt` | 2 |
| `command/ParserCoverageTest.kt` | 34 |
| `command/ParserHardeningTest.kt` | 31 |
| `command/PersianCommandParserTest.kt` | 6 |
| `command/Phase3ParserDecisionTest.kt` | 10 |
| `command/RuleBasedCommandParserTest.kt` | 84 |
| `history/HistoryCapTest.kt` | 8 |
| `ui/AppChoiceAnswersTest.kt` | 15 |
| `ui/AssistantUiStateTest.kt` | 6 |
| `ui/AssistantViewModelAppChoiceTest.kt` | 24 |
| `ui/AssistantViewModelAssuranceTest.kt` | 10 |
| `ui/AssistantViewModelAuditLogTest.kt` | 21 |
| `ui/AssistantViewModelBargeInTest.kt` | 20 |
| `ui/AssistantViewModelBoundaryFailureTest.kt` | 7 |
| `ui/AssistantViewModelConfirmationGateTest.kt` | 22 |
| `ui/AssistantViewModelHistoryIdTest.kt` | 13 |
| `ui/AssistantViewModelHistoryTest.kt` | 18 |
| `ui/AssistantViewModelPhase5ContractTest.kt` | 4 |
| `ui/AssistantViewModelPhase6Test.kt` | 37 |
| `ui/AssistantViewModelTest.kt` | 35 |
| `ui/AssistantViewModelTextInputTest.kt` | 15 |
| `ui/PermissionSettingsIntentTest.kt` | 8 |
| `ui/PermissionSettingsLaunchTest.kt` | 12 |
| `ui/PersianPhase1ViewModelTest.kt` | 13 |
| `ui/components/StatusCardStyleTest.kt` | 7 |
| `voice/RecognizerBoundaryTest.kt` | 22 |
| `voice/RecognizerCapabilityFallbackTest.kt` | 7 |
| `voice/ReusableRecognizerSlotTest.kt` | 2 |
| `voice/SessionSpeechEventStreamTest.kt` | 4 |
| `voice/SpeechMessagesTest.kt` | 2 |
| `voice/SpeechRecognizerManagerPolicyTest.kt` | 6 |
| `voice/SpeechSessionLifecycleTest.kt` | 6 |
| `voice/TtsAcknowledgementsTest.kt` | 7 |

### Instrumented source inventory (56 annotations)

| Source file under `app/src/androidTest/java/com/example/aria/` | `@Test` |
|---|---:|
| `AndroidLauncherInstrumentedTest.kt` | 2 |
| `AssistantScreenTest.kt` | 8 |
| `DebugTextInputTest.kt` | 5 |
| `HistoryStoreInstrumentedTest.kt` | 20 |
| `NoteStoreInstrumentedTest.kt` | 6 |
| `StatusCardTest.kt` | 10 |
| `AppChoiceCardTest.kt` | 5 |

`PROJECT_STATUS.md` is the verification authority. It preserves a V1.0.0 owner-verification entry stating 390 JVM tests and 30/30 instrumented tests on SM-A566B / Android 17, plus the documented manual/R1 checks, recorded as dated 2026-11-16. It is **not** evidence that the V1.3 source inventory passed. The V1.3 package smoke results are not recorded as owner-verified there. The status file also retains source/version and historical release dates as recorded without treating them as V1.3 publication or verification.

---

## Build and install

**Prerequisites:** JDK 17 and Android SDK (Android Studio installs both). The Gradle wrapper supplies Gradle; no separate Gradle installation is needed.

```powershell
git clone https://github.com/pqrsq/ARIA.git
cd ARIA

.\gradlew :app:assembleDebug       # app/build/outputs/apk/debug/app-debug.apk
.\gradlew :app:testDebugUnitTest   # JVM suite; no device needed
```

### Install on a physical Android device

1. Enable **Developer options** (Settings → About phone → tap **Build number** seven times).
2. Enable **USB debugging** in Developer options.
3. Connect and unlock the phone; accept Android's **Allow USB debugging?** prompt. If needed, select **File transfer / MTP** rather than **Charging only**.
4. Check the connection:
   ```powershell
   adb devices
   ```
   The device should appear as `device`.
5. Install and launch:
   ```powershell
   .\gradlew :app:installDebug
   adb shell am start -n com.example.aria/.MainActivity
   ```
   Or install the APK directly:
   ```powershell
   adb install -r app\build\outputs\apk\debug\app-debug.apk
   ```
6. Tap the microphone. Android requests `RECORD_AUDIO` on first use; speak after granting it.

Instrumented tests need a connected device or emulator:

```powershell
.\gradlew :app:connectedDebugAndroidTest
```

These commands explain how an owner can run the suites; this documentation update did not run them.

### Regional Maven mirrors

[`settings.gradle.kts`](settings.gradle.kts) lists Iranian and Chinese regional Maven mirrors before `google()`, `mavenCentral()`, and `gradlePluginPortal()`. They were added because the official repositories were unreachable from the author's network, and Gradle cannot fetch a plugin from a repository it cannot reach.

On a network where the mirrors are slow or unreachable, you can remove the mirror blocks: the official repositories are already listed after them. No dependency version is stored in `settings.gradle.kts`, so removing the mirrors does not change dependency versions. Do not change the version catalog as part of that network workaround.

### Try the parser without a microphone

Open the settings gear → enable **Debug mode**. A text field appears beneath the microphone. Submit a command with the keyboard's **Done** action or **Send**; `onSubmitTextInput` calls the same `runCommand` path as voice. Typing does not request microphone access and is useful for separating parser behavior from speech-recognition behavior. The field is hidden during normal use.

---

## Screenshots

### Home
![ARIA home screen](docs/screenshots/Home.jpg)

### Successful command
![ARIA successful command](docs/screenshots/Success.jpg)

### Rejected command
![ARIA rejected command](docs/screenshots/Failure.jpg)

---

## Roadmap and gates before any LLM parser

The parser remains intentionally rule-based (V1.5 is still a rule parser — no model, no
network client). **Implemented since V1.3:** the fail-closed call/SMS confirmation gate
(V1.4), result assurance (A-05), and the app-name ambiguity question (A-09). The
following are recorded as deferred work, not defects silently waiting to be “fixed”:

- **On-device language-model preflight:** Android's recognizer-availability check does not prove the `en-US` model is installed. A missing model can fail recognition, and the selected on-device path does not retry through the system recognizer after a recognition error.
- **Persian / multilingual parsing and TTS:** the unreleased Persian Phase 1 debug slice supports the eleven measured ordinary command cases and pending-gate/choice `بله`/`لغو` with presentation-only Persian cards. English remains the default and TTS remains English; Persian TTS, broader call/SMS parsing, Persian app-choice numbers/labels, persisted preferences, and release-language UI remain follow-up scope. See [`docs/PHASE-PERSIAN-PHASE-1.md`](docs/PHASE-PERSIAN-PHASE-1.md).
- **Capability registry:** handlers currently discover device support through their own ports. A shared “can this device do this?” registry would be a separate design change.
- **Risk and confirmation model:** calls and SMS now pass through the V1.4 fail-closed gate, and app launching asks instead of guessing (A-09), but there is still no *general* confirmation model covering every higher-impact action. Reassess before adding further irreversible actions.
- **Conversation memory:** each utterance is parsed independently; no “turn it down a little more” context is retained.
- **Interaction-ID deduplication:** current duplicate suppression is one second and compares command values. A more precise interaction identity is deferred.
- **History/storage growth:** current history is a flat, whole-file JSON list capped at 200. Room remains a future option if queries, filters, or migrations justify it.
- **UI strings:** a number of action/speech messages remain testable Kotlin strings; resource centralization is a separate UI-polish task.

### Pre-LLM acceptance gate

Before introducing any LLM-backed `CommandParser`, add and run a table-driven end-to-end contract that takes the same transcript through: expected `AssistantCommand` → full `ExecutionResult` → final card/history state → exact spoken text or silence. At minimum it must cover verified success, hand-off-only success, `Unknown`, `Rejected`, failure, `NotSupported`, and permission-required outcomes. Assert stable command type, input source, status, message, history cardinality, pending settings action, and TTS behavior; include a speech failure that causes **no command execution**. Run the identical contract vectors against the rule parser and any proposed replacement. Preserve whole-command rejection, contact ambiguity/privacy behavior, and the “dispatch is not completion” wording. A future remote-model design would also need an explicit privacy/network review; it is not implied by this parser seam.

---

## Documentation map

`PROJECT_STATUS.md` wins if another document's verification statement conflicts with it. The package records below contain their own scope, behavior, and smoke procedures; a checklist is not evidence that a smoke run occurred.

| File | What it records |
|---|---|
| [`PROJECT_STATUS.md`](PROJECT_STATUS.md) | Verification authority: release state, exact source counts, owner-run history, smoke-record status, and agent execution limits. |
| [`docs/PROJECT_GUIDE.md`](docs/PROJECT_GUIDE.md) | Architecture, implementation rules, technical decisions, and historical phase summary; status statements defer to `PROJECT_STATUS.md`. |
| [`docs/PHASE1.md`](docs/PHASE1.md) | Project setup, Compose screen, structure, and initial build phase. |
| [`docs/PHASE2.md`](docs/PHASE2.md) | Speech-to-text foundation and permission-on-use behavior. |
| [`docs/PHASE3.md`](docs/PHASE3.md) | Text-to-speech, reply state, and unavailable-engine handling. |
| [`docs/PHASE4.md`](docs/PHASE4.md) | Typed `AssistantCommand` model and pure-Kotlin vocabulary. |
| [`docs/PHASE5.md`](docs/PHASE5.md) | Rule parser design, anchors, priority, and refusal boundaries. |
| [`docs/PHASE6.md`](docs/PHASE6.md) | Original action/executor architecture and action contracts; read its V1.2 correction for superseded music behavior. |
| [`docs/PHASE6-fixes.md`](docs/PHASE6-fixes.md) | Early real-build defects and why source review is not a substitute for execution. |
| [`docs/PHASE6.5.md`](docs/PHASE6.5.md) | Action/parser hardening audit (D1–D11, A1–A3). |
| [`docs/PHASE-P1.md`](docs/PHASE-P1.md) | Parser coverage and precision fixes. |
| [`docs/PHASE-P1.6.md`](docs/PHASE-P1.6.md) | Debug text input, its shared pipeline, and recorded UI-test corrections. |
| [`docs/PHASE12.md`](docs/PHASE12.md) | Local JSON history, 200-record cap, backup exclusion, and persistence contract. |
| [`docs/PHASE-R1.md`](docs/PHASE-R1.md) | History/TTS correctness pass, concurrency/durability findings, and owner-check record. |
| [`docs/PHASE-V11-AUDIT.md`](docs/PHASE-V11-AUDIT.md) | V1.1 repository audit, backlog, existing test seams, and pre-LLM contract-test gate. |
| [`docs/PHASE-V11-PHASE1.md`](docs/PHASE-V11-PHASE1.md) | V1.1 speech lifecycle, session identity, recovery, and language decisions. |
| [`docs/PHASE-V11-PHASE3.md`](docs/PHASE-V11-PHASE3.md) | V1.1 parser-contract hardening. |
| [`docs/PHASE-V11-PHASE5.md`](docs/PHASE-V11-PHASE5.md) | V1.1 execution/history contract test plan. |
| [`docs/PHASE-V11-PHASE6.md`](docs/PHASE-V11-PHASE6.md) | V1.1 stale TTS-start callback guard and required owner check. |
| [`docs/PHASE-V11-PHASE7.md`](docs/PHASE-V11-PHASE7.md) | On-device recognizer selection, fallback, measurements, and residual model-availability edge. |
| [`docs/PHASE-V12-P1-MUSIC.md`](docs/PHASE-V12-P1-MUSIC.md) | V1.2 P1 music requests, exact wording, fallbacks, and real-player smoke script. |
| [`docs/PHASE-V12-P2-CAPABILITIES.md`](docs/PHASE-V12-P2-CAPABILITIES.md) | V1.2 P2 torch/clock/settings capabilities, permissions, read-back rules, and smoke script. |
| [`docs/PHASE-V12-P3-UI-TRUTH.md`](docs/PHASE-V12-P3-UI-TRUTH.md) | V1.2 P3 neutral unknown state, history compatibility, dynamic footer, and UI smoke script. |
| [`docs/PHASE-V13-P1-STATUS.md`](docs/PHASE-V13-P1-STATUS.md) | V1.3 P1 read-only battery/network/time/date behavior and smoke checklist. |
| [`docs/PHASE-V13-P2-CONVERT.md`](docs/PHASE-V13-P2-CONVERT.md) | V1.3 P2 unit dimensions/aliases, rounding, exact output, and smoke check. |
| [`docs/PHASE-V13-P3-NOTES.md`](docs/PHASE-V13-P3-NOTES.md) | V1.3 P3 private note schema, parsing, ordering, wording, and smoke check. |
| [`docs/PHASE-V13-P4-CALLS-SMS.md`](docs/PHASE-V13-P4-CALLS-SMS.md) | V1.3 P4 whole-utterance call/SMS forms, permission order, ambiguity policy, dispatch limit, and device smoke test. |
| [`docs/PHASE-PERSIAN-PHASE-1.md`](docs/PHASE-PERSIAN-PHASE-1.md) | Persian Phase 1: debug-only language selection, the eleven-command parser slice, presentation-only cards, gate/choice language pinning, focused-check limits, and the owner verification/device protocol. |
| [`docs/PHASE-LANG-CAPABILITY.md`](docs/PHASE-LANG-CAPABILITY.md) | Earlier recognizer capability fallback and its owner-measured A56/A51 evidence; separate from the current Phase 1 tree. |
| [`docs/PHASE-A09-APP-CHOICE.md`](docs/PHASE-A09-APP-CHOICE.md) | Phase A-09: the three-outcome app resolution policy, the choice question and its answer vocabulary, why it is separate from the call/SMS gate, and what it does not promise. |
| [`docs/PHASE-A11-BARGE-IN.md`](docs/PHASE-A11-BARGE-IN.md) | Phase A-11: why TTS is stopped when listening begins rather than when the command ends, the exact ordering, why a pending gate survives the tap, the stale-callback contract, the test matrix, and the A56/A51 device script. |
| [`docs/DEVICE-DIAGNOSIS.md`](docs/DEVICE-DIAGNOSIS.md) | Debug-only two-device speech-recognition measurement/report procedure. |
| [`docs/SPEECH-LIFECYCLE.md`](docs/SPEECH-LIFECYCLE.md) | How to read `ARIA_STT` recognition lifecycle and capture diagnostics. |
| [`docs/TROUBLESHOOTING.md`](docs/TROUBLESHOOTING.md) | Build/environment troubleshooting and the historical Samsung speech-recognition finding. |
| [`LICENSE`](LICENSE) | MIT License. |
| [`FILE_MANIFEST.txt`](FILE_MANIFEST.txt) | SHA-256 prefix and relative path for each tracked file except the manifest itself. |
| [`docs/screenshots/Home.jpg`](docs/screenshots/Home.jpg), [`Success.jpg`](docs/screenshots/Success.jpg), [`Failure.jpg`](docs/screenshots/Failure.jpg) | Home, successful-result, and rejected-result screenshots shown above. |

## Licence

**MIT** — see [`LICENSE`](LICENSE).

## A note on the record

A source annotation count is not a green test run, and a package smoke script is not an owner result. The historical V1.0.0 baseline preserved in [`PROJECT_STATUS.md`](PROJECT_STATUS.md) remains dated 2026-11-16 and does not verify the V1.3 source tree; the latest A-12/Audit Log owner run is recorded there at `b48a71a869ed6789cd54881e3412b0fee20542eb` on 2026-12-28. That V1.3 documentation/release-prep change was **not compiled and no tests or device smoke checks were executed as part of that delivery**. The current source inventory is **817 JVM and 56 instrumented `@Test` annotations** (source counts, not run results). The four V1.3 package documents describe their smoke procedures but no owner outcome for those four checks is present in the authoritative record, so none is claimed here. Keeping the code's history, owner-verification record, and a change's execution status separate is the honesty culture this README is meant to protect.

**Historical V1.5 owner-run results (JDK 17 / Windows, Samsung SM-A566B Android 17):** `testDebugUnitTest` 640 executed / 0 failures / 0 errors / 0 skipped; `connectedDebugAndroidTest` 55/55; `assembleRelease` BUILD SUCCESSFUL (unsigned). `lintDebug --rerun-tasks` found 4 `[NewApi]` errors on this tree (`isClientSilenced` requires API 29 against `minSdk = 26`); they are fixed in the V1.5 branch and **the lint re-run was pending at that time**.
