# PHASE A-11 — barge in when listening begins

**Status: COMPLETE — owner-verified at `efb8c6c`, 2026-12-10, Samsung SM-A566B
(Android 17).** JVM **660 executed / 0 failures / 0 errors / 0 skipped**,
instrumented **56/56**, `lintDebug` and `assembleRelease` BUILD SUCCESSFUL. Counts in §7
are *source* `@Test` counts; they matched the run exactly.

Two things stay outside that verdict, and §8 records them as observations only: the
A56/A51 **recognition-quality** script has not been run, and whether removing
overlapping speech improves recogniser accuracy is unproven — this phase removes one
plausible cause.

**Correction history.** The first delivery claimed the id-bearing stale-callback
contract already held. It did not; the owner run exposed a real leak (§6.2). That is
recorded rather than rewritten, because the passing test that hid it was itself a lesson.

- Base: `origin/master` = `e23820c61173b4f6a45fe4d11ffd78b3f5efd72f` (the merge of
  PR #55, the V1.5 micro-fix)
- Branch: `fix/a11-barge-in`
- Version metadata: **unchanged** (`versionCode = 6`, `versionName = "1.5.0"`). A-11 is
  a behaviour fix, not a release identity change.

---

## 1. The defect, stated exactly

TTS was silenced in exactly one place on the command path: inside `runCommand`, after
a **final transcript** had arrived.

That means the ordering for an ordinary barge-in was:

```
user taps mic ─→ recogniser starts ─→ user speaks ─→ final transcript ─→ STOP TTS
                                          ↑
                            ARIA's previous reply is still playing HERE
```

The reply is audible for the entire recognition session. That audio goes out of the
speaker while the microphone is open, so it masks the user's words and degrades
recognition — a plausible contributor to the owner-reported A56 recognition problems
(see `docs/SPEECH-LIFECYCLE.md` for the measurements that motivated asking this
question at all).

The fix is a move, not a mechanism: stop when listening **begins**.

## 2. What the code actually did before this change

Located by symbol, not by line number (the file is ~1960 lines).

| Symbol | Behaviour found |
|---|---|
| `onMicrophoneTapped()` | Handling order was: already-listening → stop recogniser and return; **recogniser unavailable** → dismiss any gate/question, write an ERROR row, return; **no permission** → request it and return; otherwise `startListening()`. No TTS call anywhere. |
| `startListening()` | Published `LISTENING`, cleared the visible fields, then `speechRecognizerManager.startListening()`. **No TTS call.** |
| `runCommand()` | (1) cancel any in-flight execution, (2) parse, (3) duplicate suppression, (4) `stopCurrentUtterance()`, (5) `acknowledgeOutLoud()`, (6) execute, (7) `publish()`. The TTS stop lived only here. |
| `stopCurrentUtterance()` | `currentUtteranceId?.let { tts.stop() }` then cleared `currentUtteranceId` and `awaitingUtteranceId`. Already idempotent — a null id meant no engine call at all. |
| `speak(reply)` | `SpeakPriority.APPEND`; sets `SPEAKING` only when the status is **not** settled. |
| `acknowledgeOutLoud()` | `SpeakPriority.REPLACE`; increments `spokenTurns` and sets `SPEAKING`. |
| `onTtsEvent()` | `SpeakStarted` used `isCurrentUtteranceStart`; `SpeakFinished`/`SpeakFailed` used `isCurrentUtterance` and settled a `SPEAKING` card via `settledStatusFor`. `SpeakFinished` was status-guarded; `SpeakFailed` was **not**. |
| `isCurrentUtterance(id)` | `id == null \|\| awaitingUtteranceId == null \|\| id == awaitingUtteranceId` — the middle term admitted **any** event whenever nothing was awaited. See §6.2 for what that cost, and §6.3 for the current form. |
| `isSettled(status)` | True for `ERROR`, `REJECTED`, `NOT_UNDERSTOOD`, `REQUESTED`, `HANDED_OFF`, `CONFIRMING`, `CHOOSING_APP`. |
| `settledStatusFor(state)` | Derived from the newest history row; transient states fall back to `SUCCESS`. |
| `onAppBackgrounded()` | Dismisses gate/question, cancels execution and recognition, calls `tts.stop()` **directly** (not via `stopCurrentUtterance`), clears both ids, settles to `IDLE`. |
| `onCleared()` | Cancels execution and recognition, `tts.stop()` directly, leaves the Application-scoped engines usable. |
| `TextToSpeechManager.stop()` | `engine.stop()` then emits **id-less** `TtsEvent.SpeakFinished()`. |
| `SpeechRecognizerManager` | Session gate (`SpeechSessionLifecycle`) invalidates a cancelled session before `cancel()`, so stale callbacks are filtered at the source. |

**The gap, precisely:** every TTS stop on the command path sat *after* the transcript,
and the two listening-start entry points touched TTS not at all.

## 3. The change

One call, in one function, at the top of `startListening()`:

```kotlin
private fun startListening() {
    // 1. detach the ids and silence the engine
    stopCurrentUtterance()
    // 2. publish LISTENING
    _uiState.update { it.copy(status = AssistantStatus.LISTENING, /* … */) }
    // 3. start the recogniser
    speechRecognizerManager.startListening()
}
```

### The required ordering, and why the permission check sits outside it

```
onMicrophoneTapped()
  ├─ already LISTENING?           → stop the recogniser, return   (unchanged)
  ├─ recogniser unavailable?      → dismiss gate/question, ERROR row, return (unchanged)
  ├─ permission missing?          → request it, return            ← NO TTS STOP (A)
  └─ startListening()
        ├─ stopCurrentUtterance()  ← STOP (A)
        ├─ publish LISTENING
        └─ speechRecognizerManager.startListening()
```

**Why the stop is in `startListening()` and not in `onMicrophoneTapped()`:**
`startListening()` has exactly two callers, and both mean "a microphone session is
about to open":

- `onMicrophoneTapped()`, after the permission check passes;
- `onMicrophonePermissionResult(granted = true)`, when the system dialog returns a grant.

Silencing a reply on a tap that then hits the permission dialog would be a lie by
omission: the reply would stop for no audible reason and nothing would be listened to.
Placing the stop where listening actually begins also makes the grant path barge in
correctly without a second call site.

**Why `runCommand`'s stop stays.** Three reasons, each load-bearing:

1. `runCommand` is also reached by **typed** input, which never opens a microphone and
   must keep its existing command-path barge-in (acceptance F).
2. A reply can begin *during* the recognition session — e.g. the consent prompt of a
   previous gate, or a late `speak()` from a racing job.
3. Removing it would be a second behavioural change in a phase scoped to one.

It is **idempotent**: `stopCurrentUtterance()` only calls the engine when an utterance
id is still attached. After the listening-start stop the id is null, so the
`runCommand` stop performs no engine call and emits no extra id-less finish. A test
pins this (`a full voice turn stops exactly once even though both stops can run`).

## 4. Acknowledgement ordering (acceptance B)

Unchanged, and structurally safe. The acknowledgement is spoken in `runCommand`, which
is *after* the tap and therefore after the stop. It keeps `SpeakPriority.REPLACE` and
the `spokenTurns` rotation.

If the order were reversed — acknowledge first, then stop — `REPLACE` would cut off the
acknowledgement that had just been queued. The current order cannot do that: the stop
happens before the transcript exists.

Test: `the acknowledgement is spoken after the stop, with REPLACE, and still counts the
turn`.

## 5. Why the pending gate / app question survives (acceptance C)

`stopCurrentUtterance()` touches **three** things: the engine call, `currentUtteranceId`
and `awaitingUtteranceId`. It touches **no** pending state.

- `pendingConfirmation` — object, `id` and `confirmationTimeoutJob` all survive.
- `pendingAppChoice` — object, `id` and `appChoiceTimeoutJob` all survive.

Only the existing exits may dismiss them: explicit cancel, the 20-second window,
`ON_STOP`, a superseding command, a speech failure, and (for the app question) muting
the prompt. Each keeps its one truthful row.

**Why this matters more than it looks:** the tap is how a hands-free user *answers* the
question. If the tap cleared the gate, voice consent would be unreachable — the defect
A-09 already had to fix once in the opposite direction. Tests pin the object identity,
the id, the absence of a new history row, and that the gate is still answerable by
voice afterwards.

Note the audible consequence, which is intended: the prompt stops being read aloud the
moment the user starts answering it. That is barge-in working, not the question being
cancelled.

## 6. The stale-callback contract (acceptance D)

**Correction, recorded rather than quietly rewritten.** The first version of this
document claimed the id-bearing contract already held and that A-11 could rely on
ordering alone. The owner run disproved that: one new test failed, and the failure was
a real leak in the production code, not a fixture mistake. This section now describes
what is true after the correction on `fix/a11-barge-in` (`474d5b6`).

### 6.1 The two rules

`isCurrentUtterance(id)` is `id == null || (awaitingUtteranceId != null && id == awaitingUtteranceId)`.

1. **An id-less event is always accepted.** `TextToSpeechManager.stop()` emits an
   id-less `SpeakFinished`; that is the engine's intentional "audio stopped" report.
   `onAppBackgrounded()` depends on it being honoured, and a silent engine failure
   reported without an id must still reach the user. **This branch is still
   deliberately permissive and was not touched.** R1's T5
   (`barge-in still settles the previous utterance whose id was cleared`) guards it.
2. **An id-bearing event must match a live awaited id.** A non-null id is a positive
   claim about one specific utterance. After a detach, nothing is awaited, so the
   claim cannot be true and the event is inert.

### 6.2 What the old predicate actually did

The old predicate was `id == null || awaitingUtteranceId == null || id == awaitingUtteranceId`.
The middle term admitted **any** event whenever nothing was awaited. That was benign
only while ids stayed attached — and A-11 detaches them first, in
`stopCurrentUtterance()`, which is the entire point of the phase. From that moment
`awaitingUtteranceId` is null, so every late callback from the silenced reply, all of
which carry its old id, was judged "ours":

- `SpeakFinished` survived **by luck**: its settle branch only acts on a `SPEAKING`
  card, and the tap has already made it `LISTENING`.
- `SpeakFailed` has no such guard — it writes `ttsMessage` unconditionally, because a
  genuine mid-utterance failure must warn over a settled card. So a stale failure from
  the reply the user barged in on painted *"ARIA could not speak that reply"* over the
  new `LISTENING` card. That is the failing test.

The lesson is worth keeping: **ordering alone was not sufficient, and the passing
`SpeakFinished` test gave false confidence** because the status guard masked the same
predicate defect. A test that passes for a reason unrelated to the property under test
is not evidence for that property.

### 6.3 The fix, and what it deliberately does not change

- Id-bearing events that match nothing are inert in **all three** handlers.
- `isCurrentUtteranceStart` was **deleted**. It existed to stop an id-bearing start from
  reopening a card that an id-less stop had settled; rule 2 now gives that for free, and
  two functions implementing one rule would drift. `SpeakStarted` uses
  `isCurrentUtterance`.
- `acknowledgeOutLoud()` now records `awaitingUtteranceId`. It previously set only
  `currentUtteranceId`, so its own events were "ours" only through the permissive middle
  term. Leaving that alone would have silently dropped a genuine failure of the
  acknowledgement — the fix must not create a new silence.
- The id-less branch, the settle guard (`status == SPEAKING`), `settledStatusFor`, and
  the "a genuine failure still warns" rule are all unchanged.

An id-less `SpeakFailed` therefore still warns **and** still leaves `LISTENING` alone:
the warning is written, the status is not repainted. Both halves are pinned.

### 6.4 Tests

Six now cover this area: id-bearing finish, id-bearing start, id-bearing failure, the
id-less finish, an all-three-events-at-once invariant test that does not depend on
ordering at all, and an id-less-failure test that keeps the permissive branch honest.

## 7. Test matrix

JVM (`app/src/test/.../ui/AssistantViewModelBargeInTest.kt`, **20 tests**), unless marked.

| Acceptance | Test |
|---|---|
| A — order | `a mic tap stops TTS before the recogniser starts` (shared call log: `tts.stop` then `speech.start`) |
| A — order is a state property | `the tap publishes LISTENING after the stop, so the stale finish cannot settle it` |
| A + B | `the acknowledgement is spoken after the stop, with REPLACE, and still counts the turn` |
| A — permission first | `a tap without microphone permission does not stop TTS` |
| A — grant path | `a grant arriving later stops TTS when listening actually begins` |
| C — gate | `a tap while a call gate is pending silences the prompt but keeps the gate answerable` |
| C — gate still answerable | `the gate is still answerable by voice after the tap, and dispatches exactly once` |
| C — timeout survives | `the gate's timeout job survives the tap` |
| C — app question | `a tap while an app question is pending silences the prompt but keeps the question` |
| C — question answerable | `the app question is still answerable by voice after the tap` |
| D — stale finish | `an id-bearing finish from the stopped utterance cannot settle the LISTENING card` |
| D — stale start | `an id-bearing start from the stopped utterance cannot reopen a settled card` |
| D — stale failure | `an id-bearing failure from the stopped utterance cannot warn on the new card` |
| D — id-less | `the id-less finish emitted by stop does not turn LISTENING into SUCCESS` |
| D — predicate, not ordering | `an id-bearing failure cannot warn even though the ids were detached by the tap` (all three stale events, no reliance on the status guard — this is the test the owner run turned red) |
| D — permissive branch kept | `an id-less failure from the stopped utterance still warns, so the contract stays permissive` |
| B — muted | `a muted engine still starts listening and stops nothing` |
| B — dead engine | `an unavailable engine still starts listening without a stop-related state change` |
| F — typed | `typed input never opens a microphone and keeps its own barge-in` |
| one stop path | `a full voice turn stops exactly once even though both stops can run` |

Instrumented (test 10): `AssistantScreenTest.statusCard_listeningDoesNotResurrectThePreviousReply`
— renders the previous `SENT` card beside the `LISTENING` card one tap later, and asserts
exactly one stale result sentence is on screen. The `androidTest` source set drives
composables directly (no ViewModel), so this pins the *visible* half of the ordering.

Supporting change: both fakes gained a shared `callLog` so "before" is asserted as a
sequence rather than inferred from two independent counters.

**Counts are source `@Test` annotations, not run results.** Pre-change owner baseline
on this tree: JVM 640 executed / 0 failures / 0 errors / 0 skipped; instrumented 55/55
on a Samsung SM-A566B (Android 17). A-11 adds 20 JVM and 1 instrumented test, so the
expected counts were **660 JVM** / **56 instrumented**.

**Owner run at `efb8c6c` — CONFIRMED GREEN.** `:app:testDebugUnitTest --rerun-tasks`
reported **660 tests, 0 failures, 0 errors, 0 skipped**, summed from
`app/build/test-results/testDebugUnitTest/*.xml`; `:app:connectedDebugAndroidTest`
reported **56/56 on an SM-A566B (Android 17)**, 0 skipped, 0 failed; `:app:lintDebug` and
`:app:assembleRelease` were both BUILD SUCCESSFUL.

That the red test went green after a change to the **production predicate**, with no
pre-existing test edited, is the proof that it had been measuring a real defect. Counts
rose 658 → 660 by exactly the added tests; nothing dropped.

The unit suite does not cover the observation in §8 below. Whether overlapping speech
was affecting recogniser accuracy on the A56 is still an open device question.

## 8. Owner device-test script (A56 and A51)

What to observe, not claimed results. Run on a device with a reply long enough to
interrupt.

**A — barge-in on a plain reply**

1. Tap the microphone and say something whose reply is a full sentence, e.g.
   "turn the volume up". Let the reply start speaking.
2. While the reply is still audible, tap the microphone again.
   - **Observe:** the reply stops **immediately on the tap** — before you speak, not
     after your sentence is recognised. The card reads `LISTENING`.
   - **Before A-11:** the reply kept playing until your sentence was recognised.
3. Immediately say "turn the volume down".
   - **Observe:** the new command is recognised and executed; the card settles on the
     new result, never the previous one.

**B — the gate is still answerable by voice**

1. Say "call Alex" (a contact with exactly one match) and let the `CONFIRMING` prompt
   start speaking.
2. Tap the microphone mid-prompt.
   - **Observe:** the prompt goes quiet, the card reads `LISTENING`, and **the card
     still shows `CONFIRMING`'s details** — contact, number, and for SMS the message
     text — i.e. the question was not cancelled by the tap.
3. Say "yes".
   - **Observe:** the call is dispatched exactly once, and exactly one history row is
     written for it.
4. Repeat 1–2, then wait 20 seconds instead of answering.
   - **Observe:** one `NOT DONE` row ("Cancelled… Nothing was…") appears; nothing was
     dispatched.

**C — the app question behaves the same**

1. With Chrome and Chrome Beta installed, say "open chro" and let the `CHOOSING` prompt
   start speaking.
2. Tap the microphone mid-prompt, then say "two".
   - **Observe:** the prompt stops on the tap, the numbered options stay on screen
     throughout, and the second app opens exactly once.

**D — recognition quality (the reason for the phase)**

Record the same five utterances you used in the earlier A56 failure reports, with a
reply deliberately left playing (say a command, then immediately tap and speak the next
one). Compare the recognised transcripts against the earlier traces. The hypothesis is
that removing overlapping speech raises the recogniser's success rate; **this phase does
not prove that**, it only removes one plausible cause. Report what you observe either
way — a null result is still a result.

## 9. What this phase does not change

- No acoustic echo cancellation, no audio-focus request, no wake word, no continuous
  listening, no recogniser retry policy.
- No change to parser grammar, handlers, assurance levels, gate/choice semantics,
  duplicate-suppression window, history persistence or permission flows.
- Typed input is untouched: it never starts a microphone, and its existing
  command-path barge-in is preserved.
- No dependency, version, `applicationId` or mirror change. No tag, no GitHub Release.
- The 4 `[NewApi]` lint fixes from PR #55 and the 53 pre-existing lint warnings are
  not revisited.
