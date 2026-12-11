# PHASE A-08 — contain recognizer creation/start failures at the Android boundary

**Status: VERIFIED — owner run, 2026-12-11, Samsung SM-A566B / Android 17, at `decc470`.**

JVM **689 executed / 0 failures / 0 errors / 0 skipped** (JUnit XML), instrumented
**56/56**, `lintDebug` BUILD SUCCESSFUL (0 errors, **53 pre-existing warnings**, confirmed
by the owner from `app/build/reports/lint-results-debug.txt`), `assembleRelease` BUILD
SUCCESSFUL. Both counts match the prediction in §7 exactly.

The 53 is the **same baseline §8 cites** and the same count recorded for A-09, so A-08
touched no lint warning at all — the "no lint-warning cleanup" scope rule held. An earlier
draft of this header carried **9** instead, a figure that predated A-05/A-09 and
contradicted this document's own §8; it was wrong, and the confirmed text report replaced
it.

The authoring environment had no JDK, Android SDK or Gradle, so nothing measured here is
the agent's. §7 lists *source* `@Test` counts; the executed figures above are the owner's.
The manual permission-deny observation in §9 was run on 2026-12-11 and passed for what it
shows — no crash, a usable card, a recoverable microphone. It does **not** prove the
containment ran, and §9a explains why it cannot. The evidence for the containment branch is
the 29 JVM boundary tests.

- Base: `origin/master` = `1b9288ca9dce1937517bd296e30db9cc2e7a592b`
- Branch: `fix/a08-recognizer-boundary`, head `decc4708bcd17cae27e65b6ded8984d2b61ae28e`
- Version metadata: **unchanged** (`versionCode = 6`, `versionName = "1.5.0"`). A-08 is
  a crash fix, not a release identity change.

---

## 1. The defect, stated exactly

The ViewModel checks `RECORD_AUDIO` and then asks the manager to open the microphone.
Those two steps are not atomic, and the platform calls in between can throw:

| Window | What throws | What happened before A-08 |
|---|---|---|
| grant revoked between the VM's check and the platform call | `SecurityException` | **uncaught** |
| vendor service refuses to bind / ROM tore the handle down | `RuntimeException`, `IllegalStateException` from the **constructor** | **uncaught** |
| recognizer already running or destroyed | `IllegalStateException` from `startListening` | caught → `RECOGNIZER_BUSY` |
| vendor `startListening` throws anything else | `SecurityException`, other `RuntimeException` | **uncaught** |

Every public manager method marshals itself with `runOnMain`. In the ordinary case that
posts to the main looper, so an uncaught exception there is not an error state — it is a
**process crash**. The user saw ARIA close, with no card, no history row and no
explanation.

The audit's phrasing — "creation is reportedly less guarded than start" — understated it.
Creation was not less guarded, it was **unguarded**: `recognizerSlot.getOrCreate()` sat
outside every `try` in `startListening()`.

## 2. What the code actually did before this change

Located by symbol, not by line number.

| Symbol | Behaviour found |
|---|---|
| `startListening()` | `startSession()` → `currentSession` → `recognizerSlot.getOrCreate()` → `setRecognitionListener` → `isListening = true` → diagnostics → `try { startListening(intent) } catch (IllegalStateException)`. **Creation was outside the try.** |
| `createRecognizer()` | On-device constructor wrapped in `catch (creationFailure: Exception)` with a debug log and fallback. The **system** `createSpeechRecognizer` was **not** wrapped. `isOnDeviceRecognitionAvailable` was wrapped in `catch (RuntimeException)`. |
| `runOnMain` | Executes inline on the main thread, else `mainHandler.post`. No catch, so an exception from the posted block reaches the looper. |
| `stopListening()` / `cancel()` / `release()` | Already `runCatching` around the platform call. Cancel invalidates the session **before** `cancel()`, so a late `ERROR_CLIENT` was already filtered. |
| `SpeechSessionLifecycle` | `dispatch` closes a session on `Failure`/`FinalResult` and counts non-cancel errors; `startSession()` consumes a pending recovery at the threshold (`3`). `cancel` clears both ids; `invalidateCurrent` clears both ids. |
| `SessionSpeechEventStream` | `MutableSharedFlow` of `(sessionId, event)`, filtered at collection by `isDeliverable`. Identity never enters the public `SpeechEvent`. |
| `ReusableRecognizerSlot` | `getOrCreate(recreate)` → `current ?: create().also { current = it }`. Nothing catches; nothing is assigned when `create()` throws. |
| `SpeechError` / `SpeechMessages` | 8 values; `forError` is an exhaustive `when`. No value truthfully described "the service would not open". |
| VM `onMicrophoneTapped()` / `onFailure()` | Permission checked **before** `startListening()` (A-11 ordering). `onFailure` dismisses a pending gate and app-choice, writes **one** `ERROR` row, persists, and sets `isAwaitingPermission = false`. |

**The gap, precisely:** the containment existed for *one* exception on *one* call, and
both the creation call and the recovery creation were upstream of it.

## 3. What was already safe — reported, not rewritten

This phase deliberately changed as little as possible. Everything below was already
correct and is untouched:

1. **`IllegalStateException` on `startListening` → `RECOGNIZER_BUSY`.** Correct before and
   after. A-08 keeps the identical classification and copy, so the change is a strict
   superset of the old behaviour rather than a replacement. Pinned by
   `an IllegalStateException while starting keeps the pre-existing busy mapping`.
2. **`stopListening`, `cancel`, `release`** already used `runCatching`, and `cancel`
   already invalidated before the platform call. Untouched.
3. **Creation-time on-device → system fallback** already caught `Exception` around the
   on-device constructor. Untouched; the fallback policy is unchanged.
4. **The session-id / deliverable mechanism** existed and already filtered stale
   callbacks. A-08 did not build a new one — it made the failure path feed the existing
   one.
5. **Slot reuse and the recovery counter** are unchanged: a healthy recognizer is
   still reused across sessions, and the threshold is still three.

## 4. The containment contract

Lives in `voice/RecognizerBoundary.kt`, which is **Android-free on purpose**: there is no
Robolectric in this project, so anything written directly against `SpeechRecognizer`
cannot be executed on the JVM. The manager keeps the mechanical platform call; the
*decision* — which exceptions are contained, which error each becomes, and which
exception must never be contained — is where ordinary JVM tests can prove it. Same split
the project already uses for `chooseRecognizer` and `SpeechSessionLifecycle`.

### Boundary call → exceptions contained → emitted event

| Boundary call | Exception | Emitted `SpeechError` | Rationale |
|---|---|---|---|
| `Create` (system or on-device) | `SecurityException` | `PERMISSION_DENIED` | The grant really is not held; the existing copy already tells the user to tap again to grant. |
| `Create` (system or on-device) | `IllegalStateException` | `RECOGNIZER_START_FAILED` | Nothing is busy; the handle could not be built. `RECOGNIZER_BUSY` would be a lie. |
| `Create` (system or on-device) | any other `RuntimeException` | `RECOGNIZER_START_FAILED` | Vendor implementation detail; the truthful statement is "the service would not open". |
| `Create` (recovery callback) | `RuntimeException` | `RECOGNIZER_START_FAILED` | Captured in the callback, reported by `startListening` on the new session. |
| `Start` | `SecurityException` | `PERMISSION_DENIED` | The documented revoked-grant race. |
| `Start` | `IllegalStateException` | `RECOGNIZER_BUSY` | **Pre-existing** mapping, preserved exactly. |
| `Start` | any other `RuntimeException` | `RECOGNIZER_START_FAILED` | As above. |
| any | `CancellationException` | *none — rethrown* | See §4.2. |
| any | `Error` / `Throwable` | *none — propagated* | See §4.2. |

### 4.1 Ordering: freeze first, then report

On a contained failure the session is **frozen** before the event is emitted. Freezing is
one atomic lifecycle step: it clears the session's *current* status (so late callbacks
from the broken handle are rejected) while opening its deliverable slot for exactly one
report.

```
platform call throws
  → freezeForTerminalFailureReport(session)   (current cleared, deliverable opened, counted)
  → one SpeechEvent.Failure                   (through the existing session stream)
  → consumeDeliverable(session)               (slot cleared as it is read: exactly once)
```

If reversed, a half-created recognizer's late `onError` would still be current and could
produce a **second** error row. `isCurrent` stays `false` throughout, so platform
callbacks are still rejected; only the manager's own terminal report takes the deliverable
path, and the slot is consumed as it is read so it cannot be taken twice.

This is the same consume-before-publish discipline the V1.4 gate uses.

**Why "freeze" and not "invalidate, then make deliverable".** The first version of this
change did exactly that, and auditing it against a state model found two defects:

1. **A cancelled session could be resurrected.** `invalidateCurrent()` clears the same ids
   that `cancel()` clears, so the two-step version could not tell *"the boundary just
   failed this live session"* from *"the user cancelled this session earlier"* — and a late
   report would produce an error card for a session the user had deliberately abandoned.
   Fix: freeze requires `activeSessionId == sessionId`, so only a **live** session can be
   frozen. That is the pre-A-08 `isCurrent` guard, expressed atomically.
2. **The second consecutive failure could be silent.** The first version's guard was
   `activeSessionId == null || activeSessionId == sessionId`, so a previous failure's
   leftover deliverable id could refuse the next live session's report. Consecutive
   boundary failures — exactly when the user most needs telling — would have reported only
   the first.

Both are pinned by tests (`a report for a session the user CANCELLED stays silent`,
`reporting a boundary failure does not block the NEXT session's report`). They were found
by simulating the lifecycle against the intended contract, not by a failing run — this
environment cannot run the suite.

### 4.2 What must NOT be contained

- **`CancellationException` is rethrown untouched.** This is not ceremonial.
  `kotlinx.coroutines.CancellationException` extends `IllegalStateException` on the JVM,
  so a plain `catch (IllegalStateException)` inside a coroutine silently converts
  cancellation into a user-facing error. The test suite pins it for both boundary calls
  **and** for the recovery callback.
- **`Throwable` / `Error` are not caught.** `OutOfMemoryError`, `StackOverflowError` and
  `LinkageError` are not "the recognizer was unavailable". Converting them into a
  friendly, retryable card would hide a broken process and advertise a retry that cannot
  work. Pinned by `Error is not contained…`.

### 4.3 Preserving the old `isCurrent` guard

The pre-A-08 start catch checked `sessionLifecycle.isCurrent(session.id)` before emitting,
so a platform failure arriving after the user cancelled did not pop an error card for an
already-abandoned session. Containment takes that as a `shouldReport` predicate and keeps
it: a superseded session's failure is still **contained** (never propagated) but
deliberately **silent**. Both halves are pinned.

## 5. The error taxonomy decision

Reused where honest, added exactly one value.

| Candidate | Verdict |
|---|---|
| `PERMISSION_DENIED` | **Reused** for `SecurityException`. Truthful, and its existing sentence already offers the repair. |
| `RECOGNIZER_BUSY` | **Reused** for `IllegalStateException` on *start*. Truthful and pre-existing. |
| `SERVICE_UNAVAILABLE` | **Rejected** for creation failures. The VM has already proved a recognition service *is* available (`isRecognitionAvailable()` passed). Saying "No speech recognition service is available on this device" would be a false statement about the user's device. |
| `RECOGNIZER_BUSY` | **Rejected** for creation failures. Nothing is busy; the handle could not be built. |
| `UNKNOWN` | **Rejected as insufficient.** Honest but useless: it says "try again" without telling the user the service failed to open, which is the one fact worth surfacing. |
| **`RECOGNIZER_START_FAILED`** | **Added** — the single new value. Reached *exclusively* through `RecognizerBoundaryCall`, so a recognition error can never produce it. |

User-facing sentence, in the existing `SpeechMessages` style:

> "The speech service could not be started on this device. Tap the microphone and try again."

Not a technical string, offers the next step, and — deliberately — does **not** claim the
service is missing. A test asserts all three properties.

**No parallel error channel.** The value travels as an ordinary `SpeechEvent.Failure`
through the existing session-filtered stream into the existing `onFailure` path. A-08 adds
a member to the taxonomy, not a second way of reporting things.

## 6. What remains unguarded ON PURPOSE

- **No automatic provider retry after a recognition error.** This is the documented
  residual limitation and A-08 does not "fix" it. A recognition error still ends the
  session and waits for an explicit tap.
- **The bounded recovery is unchanged**: three consecutive non-cancel failures request
  exactly one recreation on the **next explicit start**. Contained failures feed the same
  counter (`markDeliverableAndCountFailure`) rather than a second one, so A-08 cannot
  create an invisible second recovery path.
- **Creation-time-only fallback.** A system-recognizer failure at *start* does not fall
  back to on-device; that policy is out of scope and unchanged.
- **A `SecurityException` is not re-checked against the permission controller.** The
  manager reports the truth it observed; offering the grant flow is the ViewModel's
  existing job and it already does it.
- **`Error`s propagate** (§4.2).

## 7. Test matrix

JVM. New files: `voice/RecognizerBoundaryTest.kt` (**22 tests**) and
`ui/AssistantViewModelBoundaryFailureTest.kt` (**7 tests**) — **29 new**, no existing
test modified.

| Requirement | Test |
|---|---|
| 1 — creation `SecurityException` | `a SecurityException while creating the recognizer becomes one permission error, never propagates` |
| 1 — next start works | `the next explicit mic tap is not wedged by a contained failure` |
| 2 — creation `IllegalStateException` | `an IllegalStateException while creating becomes the new start-failed error` |
| 2 — creation vendor `RuntimeException` | `an arbitrary vendor RuntimeException while creating is contained, not just the named ones` |
| 2 — system-fallback path | `boundary failure taxonomy is deliberate for every call and throwable pair` (both `RecognizerChoice` paths share one create site) |
| 3 — start `SecurityException` | `a SecurityException while starting becomes the permission error` |
| 3 — one truthful row via VM | `a contained boundary failure shows ONE error card and exactly ONE history row` |
| 3 — gate dismissed per V1.4 | `a contained boundary failure dismisses a pending gate with ONE truthful cancelled row` |
| 3 — permission recovery | `a contained permission failure is recoverable once the grant comes back` |
| 4 — `IllegalStateException` regression pin | `an IllegalStateException while starting keeps the pre-existing busy mapping` |
| 5 — stale callback filtered | `an invalidated session can still report its one failure while its callbacks stay rejected` |
| 5 — superseded session silent | `a contained failure for a superseded session is silent but still not propagated` |
| 5 — cancelled session silent | `a report for a session the user CANCELLED stays silent` |
| 5 — consecutive reports not blocked | `reporting a boundary failure does not block the NEXT session's report` |
| 5 — still-current reported | `a contained failure for a still-current session is reported` |
| 6 — cancellation rethrown | `CancellationException is rethrown, never converted into an error event` (+ the recovery-callback variant) |
| 6 — `Error` not contained | `Error is not contained, because a broken process must not look recoverable` |
| 7 — recovery policy unchanged | `a contained boundary failure feeds the bounded recovery policy exactly like a platform error` |
| 7 — recovery create contained | `a creation failure inside the recovery callback is captured, not propagated` |
| 8 — no duplicate rows | `a contained failure cannot be reported twice for the same session`, `an idle boundary failure writes one row, not one per listener callback` |
| ordering | `a SecurityException while creating…` asserts `invalidate` before `emit` |
| success path inert | `a call that does not throw produces no event and reports no failure` |
| copy quality | `the new error has user-facing copy that does not claim the service is missing`, `the error copy is usable and never claims the service is missing` |
| listening state cleared | `the listening state is cleared, so the card is not left pretending to listen` |

**Counts are source `@Test` annotations, not run results.** Last owner-verified baseline
(PR #56): JVM **660 executed / 0 failures**, instrumented **56/56**. A-08 adds 29 JVM
tests and no instrumented ones, so the expected counts are **689 JVM / 56 instrumented**.

## 8. What this phase does not change

- No retry or fallback policy change; no A-11 ordering change; no TTS, gate or parser
  change.
- No ViewModel extraction, no dependency/version/`applicationId`/mirror change.
- No lint-warning cleanup (the 53 pre-existing warnings and the fixed 4 `[NewApi]` errors
  are not revisited). No tag, no GitHub Release.
- The debug-only `ARIA_STT` logging gate is unchanged; A-08 adds one line *behind* it
  (`BOUNDARY_CONTAINED`, naming `at=CREATE|START`), so containment is observable in a bug
  report without ever logging a transcript in a release build.

## 9. Owner device check — run 2026-12-11, PASSED for what it shows

**Result (Samsung SM-A566B, Android 17, debug build):** Settings → Apps → ARIA →
Permissions → Microphone → **Deny** → return to ARIA → tap mic → **usable error card, no
crash** → re-grant → **next command worked**.

Read §9a before treating that as containment. It is not.

**What the JVM tests can and cannot prove.** They prove the in-process contract for each
boundary call: throw → invalidate → exactly one typed event → no propagation → next start
works. They **cannot** prove that a real vendor service throws the way the tests script
it. The steps below are retained as the reproducible description of what was observed.

**Why the obvious `adb` command does not prove the race.** Do **not** treat this as the
test:

```powershell
adb shell pm revoke com.example.aria android.permission.RECORD_AUDIO
```

Revoking a permission out-of-band makes the **system** kill the app process. An app that
disappears because the platform killed it is working correctly, so that command cannot
distinguish a contained failure from a crash. It is **acceptable** if the process dies
here; it is not evidence either way. The in-process race (grant revoked *between* the VM's
check and the platform call) is covered by the JVM boundary tests, which is why they exist.

**A — denied microphone produces a usable card, not a crash** — *observed: passed*

1. In system Settings, deny the Microphone permission for ARIA (or deny it from the
   in-app dialog and choose "don't ask again").
2. Return to ARIA and tap the microphone.
3. **Observe:** a usable error card with a sentence that tells you what to do — *not* a
   closed app.
   **Observed:** the card appeared and the app stayed up. **Logcat was not inspected**, so
   `BOUNDARY_CONTAINED` was never confirmed — and with the grant already denied this step
   most likely never reaches the boundary at all (see §9a).

**B — re-granting recovers on the next command** — *observed: passed*

1. Grant the Microphone permission again in Settings.
2. Return to ARIA, tap the microphone, and say "turn the volume up".
3. **Observe:** the command is recognised and executed. The next tap is not wedged and no
   stale error card survives.
   **Observed:** the next command worked.

**C — repeated failure still recovers (the bounded policy)** — *not run*

1. Cause a start failure three times in a row if the device allows it (e.g. by toggling
   the permission between taps).
2. Tap once more.
3. **Observe:** the recognizer is recreated and, on a healthy device, that fourth tap
   works. This is the pre-existing recovery policy; A-08 only makes sure a failure *inside*
   the recovery create cannot crash instead.

Report what you observe either way. A null result — no crash, because the permission check
fires first and the device never throws — is still a result, but it is a result about the
ViewModel's guard, not about this containment. The containment is defensive and a device
that behaves will never exercise it.

## 9a. What verification does and does not cover

Verification at `decc470` established the things that can be established by building and
running: the code compiles on both variants, all 689 JVM tests pass including the 22
boundary-contract tests, the instrumented suite stays at 56/56, lint reports no errors, and
a release build assembles. It also proved the numbers moved by exactly the expected amount:
660 → 689 and 56 → 56, so nothing was silently dropped and no existing test was edited.

What it **cannot** establish is that a real vendor recogniser throws the way the JVM tests
script it. The tests exercise [containRecognizerBoundary] with a throwing lambda; they
cannot make a physical device's speech service actually raise `SecurityException` mid-call.

This matters for how to read a green run: **the containment is defensive, so a device that
behaves correctly will never exercise it.** A successful four-command run is therefore
strong evidence that A-08 broke nothing — it is not evidence that the containment works on
a hostile device. Those are different claims.

### The manual device check — observed result, and what it does NOT show

Owner observation, 2026-12-11, Samsung SM-A566B (Android 17), **debug build**:

> Settings → Apps → ARIA → Permissions → Microphone → **Deny** → return to ARIA → tap mic
> → **usable error card, no crash** → re-grant → **next command worked**.

**PASSED for what it actually shows:** the app did not crash on a denied permission, the
user was told something usable, and the microphone was recoverable after re-granting.

**It does NOT show that [containRecognizerBoundary] ran.** Two reasons, both important:

1. **Logcat was not inspected**, so the `BOUNDARY_CONTAINED` line that only this
   containment emits was never confirmed. That line would have been the one positive
   signal that the new code path executed.
2. **With the permission denied, the ViewModel's own `RECORD_AUDIO` check almost certainly
   short-circuits before any platform call is made.** In that case the card the user saw is
   the **pre-existing `RequiresPermission` path**, which has always produced exactly this
   outcome — correct, friendly, and entirely outside A-08.

So the observed behaviour is consistent with the containment working, consistent with it
never being reached, and does not distinguish the two.

### Why a manual device check cannot close this, and why that is expected

Denying the permission through Settings closes the race from the *other* side: the app is
restarted or re-resumed with the grant already gone, so the ViewModel's guard fires first
and the boundary is never touched. Causing the real condition means revoking
`RECORD_AUDIO` in the few milliseconds **between** that guard and
`recognizerSlot.getOrCreate()` — a window no human can hit by hand, and one that `adb shell
pm revoke` does not reproduce either, because revoking a permission typically makes the
system kill the process outright. That kill is correct platform behaviour and proves
nothing about ARIA.

This is a property of the defect, not a hole in the verification. **A race that exists
because two operations are not atomic cannot be reproduced by doing them slowly.** The
in-process contract is therefore established where it can be observed deterministically:
by the **29 JVM boundary tests**, which drive [containRecognizerBoundary] directly with
`SecurityException`, `IllegalStateException` and vendor `RuntimeException` and assert
freeze-then-emit ordering, exactly one event, stale-callback filtering and
`CancellationException` pass-through. That is the evidence for the containment branch. The
device observation is evidence for the user-visible outcome, which is a different and
narrower claim.

Recorded this way deliberately: an unqualified "verified on device" would be a stronger
statement than the observation supports, and the next reader would inherit a false belief
about which code path had been exercised.

## 10. What the first submission got wrong (kept in the record)

The first head of this branch did not compile, and the reason is worth writing down
because the checks that were run on it all passed.

Two edits broke it, both mine:

1. `containRecognizerBoundary` was marked `inline` while passing its function-typed
   parameters `freezeSession` and `emitFailure` **as values** into
   `onContainedBoundaryFailure`, which is not inline. Kotlin forbids that. The fix is to
   drop `inline`; adding `noinline` as the compiler suggested would have left the keyword
   achieving nothing. Nothing is lost — the function runs at most once per microphone tap.

2. `SpeechRecognizerManager` carried **two byte-identical copies** of its entire private
   helper block. Every "conflicting overloads", "overload resolution ambiguity", "cannot
   infer type" and "unresolved reference" error in the log was a cascade from that one
   duplication — not eighteen separate defects. Deleting the second copy resolved all of
   them and changed no call site.

## 11. The check that would have caught #2

Brace and parenthesis balance was **zero** on the broken file, and the imports were clean.
Textual balance cannot see a duplicated definition — the file was perfectly balanced and
still invalid. The cheap check that does catch it counts each declared member:

```bash
grep -c "private fun createRecognizer" SpeechRecognizerManager.kt   # must be 1
```

Do this for every member named in a "conflicting overloads" error, and prefer a scan that
asserts *every* `private`/`internal` `fun`/`val`/`var` in a touched file occurs once.
Note that an interface declaration plus its `override` is a legitimate pair (this codebase
does it for every port), so the count-1 rule applies to the implementing class body, not
naively to the whole file.

Corollary for this workflow: a multi-replace script that asserts midway can abort *after*
earlier writes have landed, which is exactly how a block ends up duplicated. If such a
script fails, re-read the file rather than assuming it is unchanged.
