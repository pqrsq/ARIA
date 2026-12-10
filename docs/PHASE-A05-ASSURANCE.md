# Phase A-05 — verified change vs. request vs. hand-off

**Status:** authored by the agent, which **could not compile or run anything**
(no JDK, Android SDK or Gradle distribution; the sandbox network allows only
GitHub/PyPI/npm hosts). **Owner-verified on JDK 17 / Windows, 2026-12-10**, at
head `28c921f`:

- JVM: **573 executed / 0 failures / 0 errors / 0 skipped** (JUnit XML summed),
  i.e. exactly the predicted count, from the 543 / 0 baseline.
- `lintDebug --rerun-tasks`: BUILD SUCCESSFUL (the 9 pre-existing warnings remain,
  untouched as scoped). `assembleDebug`: BUILD SUCCESSFUL.
- Device smoke: "turn on flashlight" → COMPLETED / OK (callback fired, verified
  branch unchanged); "set volume to 50" → COMPLETED / OK (read-back);
  "open chrome" → **SENT / SENT** (a launch is a hand-off) — the headline change,
  behaving as designed.
- **Still outstanding:** `connectedDebugAndroidTest` (50 instrumented tests), and
  a hardware observation of the REQUESTED / REQ path (this device's torch callback
  fires, so the timeout branch was exercised on the JVM only). See §10.

**Delivery:** branch `fix/a05-result-assurance`, one bounded commit per concern,
label *verification pending — owner run* (kept until the instrumented suite runs).

---

## 1. The defect

`ExecutionResult.Success` carried one meaning on the outside and three different
kinds of outcome on the inside:

| What actually happened | Who returns it today |
|---|---|
| ARIA changed the state **and read it back** | volume, sound mode, device settings, torch-with-callback, device-status queries, unit conversion, notes |
| Android **accepted a request** and nothing confirmed it | `TorchActionHandler` on `TorchOutcome.RequestAcceptedUnverified` |
| ARIA **handed the work to another app** | app launch, media keys and play-from-search, maps, alarm/timer, connectivity panels, settings screens, consented dial, consented SMS |

`AssistantViewModel.statusFor()` mapped **every** `Success` to
`AssistantStatus.SUCCESS`, which renders as **“COMPLETED”** on the card and a
green **“OK”** pill in history. An unconfirmed torch request and an app hand-off
were therefore presented to the user as completed actions.

Second, smaller defect found during the audit: `HistoryList.ResultPill` mapped
`AssistantStatus.SPEAKING` to a green **“OK”** — an in-progress state rendered as
a finished success.

**Spoken wording is not changed by this phase.** “Requested the flashlight on.”,
“Opening Spotify.”, “Sent a play request to the media app.” are already honest.
The defect was the *status*, not the sentence.

---

## 2. The three assurance levels

`ExecutionResult.Success` gained ONE metadata field with a default, so every
existing call site keeps compiling and keeps its meaning:

```kotlin
enum class Assurance { VERIFIED, REQUESTED, HANDED_OFF }

data class Success(
    override val message: String,
    val assurance: Assurance = Assurance.VERIFIED
) : ExecutionResult
```

| Level | Means | Card label | History pill | Colour |
|---|---|---|---|---|
| `VERIFIED` | performed **and observed** (read-back, callback, local computation) | `COMPLETED` | `OK` | success green |
| `REQUESTED` | accepted by Android, resulting state never observed | `REQUESTED` | `REQ` | neutral accent |
| `HANDED_OFF` | passed to another app / system UI; outcome outside ARIA | `SENT` | `SENT` | neutral accent |

Mapping: `Success(VERIFIED) → SUCCESS`, `Success(REQUESTED) → REQUESTED`,
`Success(HANDED_OFF) → HANDED_OFF`. Every other result → status mapping is
unchanged (`NotUnderstood → NOT_UNDERSTOOD`, `Rejected → REJECTED`,
`Failure/NotSupported/RequiresPermission → ERROR`,
`NeedsConfirmation → CONFIRMING`).

### Why metadata and not a new result type

A new type would have forced every existing `Success(...)` site to pick a level
on the day it was written — including sites that genuinely are verified — and
would have broken the sealed-hierarchy consumers for no benefit. A default of
`VERIFIED` changes nothing that was already true and makes only the unverified
families explicit.

---

## 3. Classification table — handler → assurance → why

| Handler | Command family | Assurance | Why |
|---|---|---|---|
| `TorchActionHandler` | torch, callback arrived | `VERIFIED` | `TorchCallback` reported the actual state and it matches the request. |
| `TorchActionHandler` | torch, callback timed out | **`REQUESTED`** | `setTorchMode` returned but no callback observed the state. May have worked; ARIA cannot say. |
| `VolumeActionHandler` | up/down/set/mute/unmute | `VERIFIED` | Index read back (retried, D9) and the claim is built from what was read. |
| `SoundModeActionHandler` | silent/vibrate/normal | `VERIFIED` | `currentRingerMode()` read after `setRingerMode()`; success only when they agree. |
| `DeviceSettingsActionHandler` | brightness/rotate/timeout | `VERIFIED` | `Settings.System` read after every write; agreed value required. The at-bound brightness Success reports a value it just read. |
| `DeviceStatusActionHandler` | battery/network/time/date | `VERIFIED` | The provider value returned by this call **is** the claim; a query has nothing left to confirm. |
| `UnitConverterActionHandler` | convert | `VERIFIED` | Pure local computation. |
| `NoteActionHandler` | save/read notes | `VERIFIED` | Backed by the store’s own answer (`append` result, `readAll` rows). See the limit noted below. |
| `AppActionHandler` | open `<app>` | **`HANDED_OFF`** | `launcher.launch(...) == ACCEPTED` means the system accepted an intent. |
| `MediaActionHandler` | play/pause/next/previous, play `<query>` | **`HANDED_OFF`** | Media keys are dispatched, not observed; play-from-search is a launch. |
| `MapsActionHandler` | maps/search/navigate | **`HANDED_OFF`** | URIs handed to another app; ARIA cannot see the route. |
| `AlarmActionHandler` | alarm/timer | **`HANDED_OFF`** | `SetAlarm`/`SetTimer` intents; the clock app decides. |
| `ConnectivityActionHandler` | Wi-Fi/Bluetooth/location | **`HANDED_OFF`** | Opens the system panel; ARIA may not toggle the radio. |
| `SettingsActionHandler` | settings screens | **`HANDED_OFF`** | Opens a screen; nothing is changed by ARIA. |
| `CallActionHandler` | consented dial | **`HANDED_OFF`** | `ACTION_CALL` intent accepted ≠ connected call. |
| `SmsActionHandler` | consented SMS | **`HANDED_OFF`** | Handed to `SmsManager`; delivery is not observable through this port. |
| `UnknownActionHandler` | unknown / rejected | n/a | Returns `NotUnderstood` / `Rejected`, untouched by this phase. |

### Sites audited and deliberately left `VERIFIED` — with one reported limit

All of the “verified” rows above were re-read for a genuine read-back or a local
computation; each one has it. One limit is **reported rather than silently
accepted**:

- **`NoteActionHandler` (save note).** `NoteStore.append` returns a `Boolean` and
  its contract is “does not throw”. A store that returned `true` without writing
  would produce an unverified success. `FileNoteStore` writes through a temp file
  and an atomic move and returns `false` on any failure, so the in-tree
  implementation is sound; the *port* could lie. Recommendation for a later
  phase (not done here, out of scope): make `append` return a sealed outcome, or
  verify by reading the note back. Recorded here so the limit is not invisible.
- `DeviceStatusActionHandler`: “verified” here means “this is the value the
  device reported”, not “a change was confirmed”. That is the honest claim for a
  read-only query.

No other handler was found to lack its stated evidence.

---

## 4. UI changes

`ui/components/StatusCard.kt`
- `AssistantStatus.statusLabel()` (renamed from the private `displayLabel` and made
  `internal` so it is JVM-assertable): `REQUESTED → "REQUESTED"`,
  `HANDED_OFF → "SENT"`; `SUCCESS → "COMPLETED"` kept, now truthful.
- `accentColor()`: both new statuses use `AriaColors.Accent` — never `Success`
  green, never `Error` red.

`ui/components/HistoryList.kt`
- `AssistantStatus.resultPillText()` / `resultPillColor()` split out of the
  composable: `REQUESTED → "REQ"`, `HANDED_OFF → "SENT"`, both neutral accent.
- **`SPEAKING` no longer renders a green “OK”**: it is an in-progress state and
  now shows the neutral `"…"` used by `LISTENING`/`PROCESSING`.

`ui/AssistantViewModel.kt`
- `statusFor()` maps by assurance (section 2).
- `isSettled()` now includes `REQUESTED` and `HANDED_OFF`; `speak()` uses
  `isSettled()` as its keep-set (replacing the inline duplicated condition), so
  TTS can no longer repaint either status as `SPEAKING` and then settle it to
  `SUCCESS`.
- `settledStatusFor()` returns the row’s own `REQUESTED` / `HANDED_OFF` instead of
  falling through to `SUCCESS`.

`ui/AssistantUiState.kt`
- `AssistantStatus.REQUESTED` and `AssistantStatus.HANDED_OFF` added with their
  rationale.

---

## 5. `isSuccess` semantics — decision, documented and pinned

**Decision:** `isSuccess` stays `true` for *all three* assurance levels.
**Decision:** a new `isVerified` is `true` only for `Success(VERIFIED)`.

Why: `isSuccess` answers “did the handler complete the part of the work ARIA
controls?”. An accepted launch, an awaited torch request and a verified volume
change all answer yes. Changing it to `false` for `REQUESTED`/`HANDED_OFF` would
reclassify accepted work as *failure* at every existing caller (the executor
boundary, older tests, any future retry policy) — a change to execution
behaviour, which this phase is not. The UI asks for `assurance`, not `isSuccess`.

Pinned by `ResultAssuranceTest.every assurance level is a Success for callers,
only VERIFIED is verified` and the equality test beside it.

---

## 6. Backward compatibility of persisted history

Status names are persisted verbatim (`status.name`), so `REQUESTED` and
`HANDED_OFF` round-trip with no schema change.

The real hazard was the **decoder’s fallback**:
`FileHistoryStore.toRecord()` used to decode an unknown status name as
`AssistantStatus.SUCCESS`. With the new enum values that means *a newer build’s
unverified row read by an older build would show **COMPLETED*** — the same lie,
reintroduced through the file.

- **Decision:** the unknown-status fallback is now
  `FileHistoryStore.UNKNOWN_STATUS_FALLBACK = AssistantStatus.NOT_UNDERSTOOD` — a
  documented neutral: not green, not red, label “NOT UNDERSTOOD”, pill “UNKNOWN”.
  Rendering “this build cannot interpret that row” is honest.
- **Old files are unaffected:** they contain only names every build knows, so they
  decode exactly as before and their bytes are never rewritten (loading is not a
  migration path — unchanged from R2).
- **Tests:** `HistoryStoreInstrumentedTest.unknownEnumNames_fallBackInsteadOfFailing`
  now asserts the neutral fallback and that it is *not* `SUCCESS`;
  `assuranceStatuses_roundTripByEnumName` and `legacyOnlyFileStillLoadsUnchanged`
  were added.

---

## 7. Tests

New JVM suites (29 tests):
- `app/src/test/.../actions/ResultAssuranceTest.kt` — handler-level assurance per
  family, the `isSuccess`/`isVerified` decision, and the “default is VERIFIED”
  compatibility promise.
- `app/src/test/.../ui/AssistantViewModelAssuranceTest.kt` — status mapping, TTS
  keep-set, settling, persistence, and the consented-dial row.

Extended JVM suites:
- `ui/components/StatusCardStyleTest.kt` — neutral colour for the new statuses,
  `REQUESTED`/`SENT`/`COMPLETED` labels, `REQ`/`SENT`/`…` pills, exhaustiveness.
- `ui/AssistantViewModelPhase5ContractTest.kt` — the full outcome matrix now
  carries the expected assurance and status per row (media/maps/alarm/
  connectivity/call/SMS → `HANDED_OFF`; torch timeout → `REQUESTED`; the rest
  `VERIFIED`).
- `ui/AssistantViewModelConfirmationGateTest.kt` — consented dispatch rows are
  `HANDED_OFF` (gate behaviour itself untouched).
- Handler suites updated to the new tuple (torch, app, media, maps, settings,
  alarm, connectivity, call, SMS, executor) — **wording assertions unchanged**.

Extended instrumented suites:
- `StatusCardTest` — `REQUESTED` / `SENT` labels render and `COMPLETED` does not.
- `AssistantScreenTest` — `REQ` / `SENT` pills, no green `OK`; `SPEAKING` renders
  `…` with no `OK`.
- `HistoryStoreInstrumentedTest` — the compatibility tests above.

Counts — source annotations, and (JVM) the owner's **executed** result:

| | before (HEAD `94dc3f5`) | after | executed by owner |
|---|---:|---:|---|
| JVM | 543 `@Test` | 573 `@Test` | **573 executed / 0 failures / 0 errors / 0 skipped** |
| instrumented | 44 `@Test` | 50 `@Test` | not run yet |

The 573 delta is +15 `ResultAssuranceTest`, +10
`AssistantViewModelAssuranceTest`, +4 `StatusCardStyleTest`, +1
`AppActionHandlerTest`, which is what the owner's run measured; no test was
skipped and none failed.

---

## 8. Out of scope (unchanged on purpose)

No wording changes to `ActionMessages`; no confirmation-gate behaviour change; no
parser changes; no app-ambiguity work (A-09); no dependency, version,
applicationId or mirror changes; no lint-warning cleanup.

---

## 9. Owner verification commands

```bash
# 1. JVM suite, full re-run  — DONE by owner 2026-12-10: 573/0/0/0
./gradlew :app:testDebugUnitTest --rerun-tasks
#    Expect: 573 executed / 0 failures.
#    Confirm from the XML, not the console summary:
python - <<'PY'
import glob, xml.etree.ElementTree as ET
t=f=e=s=0
for p in glob.glob('app/build/test-results/testDebugUnitTest/*.xml'):
    r=ET.parse(p).getroot(); t+=int(r.get('tests')); f+=int(r.get('failures')); e+=int(r.get('errors')); s+=int(r.get('skipped'))
print(t,'executed /',f,'failures /',e,'errors /',s,'skipped')
PY

# 2. Compile everything the JVM suite does not (main + androidTest sources)
./gradlew :app:assembleDebug :app:assembleDebugAndroidTest

# 3. Instrumented (device)
./gradlew :app:connectedDebugAndroidTest

# 4. Device smoke (2 minutes)
#    a. "turn on the flashlight" on a device whose torch callback times out
#       → card REQUESTED, history REQ. On a device with a working callback
#       → card COMPLETED, history OK.
#    b. "open spotify" / "pause the music" / "set an alarm for 7 am"
#       → card SENT, history SENT (never COMPLETED / OK).
#    c. "turn the volume up" → card COMPLETED, history OK (unchanged).
#    d. While ARIA is speaking any reply, the history pill must never show "OK"
#       for a row that is still SPEAKING.
#    e. Upgrade path: install the previous build over a history written by this
#       one; no row may show COMPLETED where the new build showed REQUESTED/SENT
#       (unknown names decode to NOT UNDERSTOOD / UNKNOWN).
```

## 10. Known limits of this delivery

- The agent did not compile or execute anything; composition was checked by hand
  plus a bracket/string-aware structural scan of every touched `.kt` file. The
  owner's compile and JVM run then confirmed it (573/0/0/0, lint and assembleDebug
  green) — the scan was a stopgap, not a substitute.
- **The REQUESTED / REQ path is verified by tests, not yet by a device run.** The
  owner's device fires its torch callback, so "turn on flashlight" exercised the
  VERIFIED branch. The timeout branch is pinned on the JVM
  (`TorchActionHandler`, `ResultAssuranceTest`, `AssistantViewModelAssuranceTest`)
  and its rendering by `StatusCardTest`/`AssistantScreenTest`, but no smoke
  observation on hardware exists yet. A camera-busy / callback-less device would
  produce it.
- **`connectedDebugAndroidTest` has not been run** for this branch (50 tests). The
  instrumented additions (REQUESTED/SENT labels and pills, SPEAKING pill,
  history round-trip and unknown-status fallback) are therefore unexecuted so far.
- The note-store port could report a save it did not perform (section 3). Not
  fixed here; recorded.
