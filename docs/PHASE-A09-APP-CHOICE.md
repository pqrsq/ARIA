# Phase A-09 — an ambiguous installed-app name is a question, not a guess

**Status: implementation complete; verification pending — owner run.**

This document describes what the code in this branch does. It is **not** a test
result: the change was authored in an environment with no JDK, no Android SDK and
no Gradle, so nothing here was compiled or executed by the author. The owner-run
commands and the counts to expect are in §9.

- Base: `origin/master` = `da65a770341f3fb4f170029eeb1d754957f7c6b5` (the merge of
  PR #53, Phase A-05)
- Branch: `fix/a09-app-ambiguity`
- Version metadata: **unchanged by A-09** (`versionCode = 5`, `versionName = "1.4.0"`
  at the time) — version bumps are handled separately per release. The V1.5 micro-fix
  that followed A-09 set `versionCode = 6` / `versionName = "1.5.0"`; no behavioural
  code in this document changed with it.

---

## 1. The defect, stated exactly

`AppNameMatcher.bestMatch()` ranked candidates in three tiers — exact,
starts-with, contains — and then, inside the winning tier, took the **shortest
label**, breaking ties by package name. It always returned a single `AppEntry?`,
and `AppActionHandler.openApp()` launched it immediately.

So with Chrome and Chrome Beta both installed:

| Utterance | Before | Problem |
|---|---|---|
| “open chrome” | launched Chrome | correct by luck: the exact tier matched |
| “open chro” (a truncated transcript) | launched Chrome | two apps matched a non-exact tier; the shorter label won silently |
| “open you” | launched YouTube | matched YouTube *and* YouTube Music; the user was never asked |
| “open maps” with Google Maps + Maps Beta | launched Maps Beta or Maps by label length | the tie-break decided, not the user |

There was no ambiguity outcome and no clarification path: the ranking *was* the
guess, and the card said `SENT` as though the app had been identified.

The honest answer to “two apps match the words you said” is not “the shorter
label” — it is a question.

---

## 2. The resolution policy (implemented exactly)

Precision over recall. The winning tier is the first non-empty one, exactly as
before — tiers are never compared with each other.

| Spoken name | Winning tier | Candidates in it | Outcome |
|---|---|---|---|
| an exact label (case/space-insensitive) | exact | 1 or more | `Exact(entry)` → **launch**, unchanged from Phase 6 |
| not exact | starts-with | exactly 1 | `Unique(entry)` → **launch**, unchanged |
| not exact | starts-with | 2 or more | `Ambiguous(ranked)` → **launch nothing**, ask |
| not exact | starts-with empty, contains | exactly 1 | `Unique(entry)` → **launch**, unchanged |
| not exact | starts-with empty, contains | 2 or more | `Ambiguous(ranked)` → **launch nothing**, ask |
| nothing matches any tier | — | 0 | `None` → the unchanged `APP_NOT_FOUND` failure |

Notes that are decisions, not accidents:

- **An exact match still tie-breaks.** Two entries with the same label (“Same”
  from two packages) are the same words to the user: no question ARIA can ask
  would distinguish them, and the card would show two identical rows. That case
  keeps the pre-existing deterministic package-name order and launches.
- **Ranking inside a tier is unchanged** — shortest label, then package name — and
  the ranking is now what *numbers* the options. It is deterministic: the same
  input and the same installed-app set produce the same list in the same order, so
  “say 2” cannot mean two different apps on two runs.
- **Blank names never become a question.** A blank or whitespace-only name has no
  winning tier and returns `None`, as before; it must not offer every installed
  app.
- **Candidates without a package or a label are still discarded** before ranking.

### The API

```kotlin
sealed interface AppResolution {
    data class Exact(val entry: AppEntry) : AppResolution
    data class Unique(val entry: AppEntry) : AppResolution
    data class Ambiguous(val ranked: List<AppEntry>) : AppResolution   // full winning tier, ordered
    data object None : AppResolution
}

object AppNameMatcher {
    fun resolve(spokenName: String, candidates: List<AppEntry>): AppResolution
    fun bestMatch(spokenName: String, candidates: List<AppEntry>): AppEntry?   // kept, no longer used by the handler
}
```

`bestMatch` is kept because it pins the ranking rules and remains a correct
“give me your best single answer” helper — but it cannot express “several apps
match”, which is the whole defect, so **the handler no longer calls it**.
`Ambiguous` carries the whole winning tier rather than a pre-capped three: the
remainder is counted from it, and hiding the truth from the type would have made
“and 2 more” impossible to state honestly.

The matcher stays pure Kotlin: no `android.*`, no `PackageManager`. Every case
above is a JVM test.

---

## 3. The result type

```kotlin
data class NeedsChoice(
    override val message: String,
    val spokenName: String,
    val options: List<AppChoice>,
    val remainingCount: Int
) : ExecutionResult

data class AppChoice(val packageName: String, val label: String)
```

`NeedsChoice` is **never a `Success`**: `isSuccess` and `isVerified` are both
false, because nothing was launched when it is returned.

### Why not reuse `NeedsConfirmation`

The two outcomes look alike — a prompt, a window, one explicit answer — and they
answer different questions:

| | `NeedsConfirmation` (V1.4) | `NeedsChoice` (A-09) |
|---|---|---|
| the question | “shall I place this *already resolved* call?” | “*which* app did you mean?” |
| what is at stake | one irreversible action, ready to go | nothing yet; no launch is prepared |
| the answers | yes / no | one of N (a number or an exact label) |
| the default | anything but an explicit yes **cancels** | anything that names none of the options cancels |
| shared state? | no — separate enum constant, separate pending field | no |

Reusing the consent type would have forced the call/SMS wording, the yes/no
vocabulary and the fail-closed consent rules onto a numbered pick — and would have
let an app pick inherit the shape of a consent the V1.4 security model keeps
deliberately narrow. Picking an app is not consenting to an irreversible action,
so it is a distinct type, a distinct status (`CHOOSING_APP`), a distinct pending
field (`pendingAppChoice`) and a distinct answer resolver
(`AppChoiceAnswers`). §7 shows the tests that pin they cannot resolve each other.

---

## 4. What changed, file by file

| File | Change |
|---|---|
| `actions/AppNameMatcher.kt` | Adds `AppResolution` + `resolve()`; `bestMatch()` now delegates and is documented as the legacy single-answer API. Ranking and filtering are shared. |
| `actions/AppActionHandler.kt` | Branches on the resolution: exact/unique → `launch()`, ambiguous → `choice()` (`NeedsChoice`), none → the unchanged `APP_NOT_FOUND`. Adds `launch()` (shared by all three launch paths) and `resolveChoice()` (re-reads the installed list, then launches). |
| `actions/ExecutionResult.kt` | Adds `NeedsChoice` + `AppChoice`, both documented; the outcome list in the file header gains its entry. |
| `actions/ActionMessages.kt` | Adds `APP_CHOICE_LIMIT = 3`, `appChoicePrompt`, `appChoiceCancelled`, `appChoiceTimedOut`. |
| `actions/ActionExecutor.kt` | Adds `executeAppChoice(choice)` with a documented default that reports `NotSupported`, so the choice can never be silently ignored by an implementation. |
| `actions/AndroidActionExecutor.kt` | Implements `executeAppChoice` → `AppActionHandler.resolveChoice`, with the same cancellation/exception containment as `execute`. |
| `ui/AppChoice.kt` | **New.** `PendingAppChoice` (id, spoken name, options, remaining count, the command, transcript, source) and `AppChoiceAnswers` (the answer vocabulary). |
| `ui/AssistantUiState.kt` | Adds `AssistantStatus.CHOOSING_APP`, `AssistantUiState.pendingAppChoice`, and `hasResult` coverage for the question. |
| `ui/AssistantViewModel.kt` | `publish()` opens the question; `statusFor()` maps `NeedsChoice` → `CHOOSING_APP`; new `openAppChoice` / `selectPendingAppChoice` / `dismissPendingAppChoice` / `consumeAppChoice` / `executeAppChoiceSafely` plus the two public entry points; the answer is resolved inside `runCommand` before the consent gate; `isSettled()` includes `CHOOSING_APP`; every silent-exit hook (ON_STOP, supersede, speech failure, unavailable recogniser, mute, `dismissResult`) closes it. |
| `ui/AssistantScreen.kt` | Wires the two new callbacks. |
| `ui/components/StatusCard.kt` | Renders the numbered options, the “N more” line and a “None of these” button; adds `statusLabel()` `CHOOSING` and the neutral accent; adds `appChoiceOptionTag(n)` and `APP_CHOICE_CANCEL_TAG`. |
| `ui/components/HistoryList.kt` | `CHOOSING_APP` gets `?` and the neutral accent (exhaustiveness; a question writes no row of its own). |
| `res/values/strings.xml` | `label_app_choice` ("Which app?"), `app_choice_cancel` ("None of these"), `app_choice_remaining` ("%1$d more match your words but are not shown"). |

---

## 5. The interaction vocabulary

The question is answered inside the same `runCommand` pipeline as everything else,
so a spoken answer, a typed answer and a tap cannot drift apart.

| Input | Meaning |
|---|---|
| `1`, `2`, `3` | the option at that position — only positions that are on the card |
| `one`, `two`, `three`, `first`, `second`, `third`, `1st`, `2nd`, `3rd` | the same positions, in words |
| `the second one`, `number 2`, `option 3`, `app 1` | the same positions, with a lead-in word |
| the **exact label** of an offered app (“Chrome Beta”) | that app |
| `cancel`, `no`, `stop`, `never mind` (as the *whole* answer) | dismiss; nothing is opened |
| anything else | dismiss; nothing is opened |

Everything in the last row is deliberate:

- **A partial label is not an answer.** “chrome” is what made the question
  necessary; accepting it would answer the question with the question.
- **“yes” is not an answer.** It belongs to the consent gate, and a bare yes can
  never pick an app.
- **A number that is not on the card is not an answer.** Asking about three
  options and accepting “4” would be a guess.
- **"no" only counts as a refusal when it is the whole answer.** "no, the second
  one" is a correction, not a cancel — punctuation and fillers are stripped first,
  so that utterance selects option 2.
- **Homophones are rejected.** “to” and “too” are not “two” here: the cost of
  ignoring an unclear word is a re-ask, the cost of guessing is the wrong app.

### Exits, and the one row each writes

| Exit | Launches | Row |
|---|---|---|
| tap on option *n* | that app, exactly once | the launch: `Opening {label}.` → `SENT` (`HANDED_OFF`) |
| spoken/typed number or exact label | that app, exactly once | the launch: `Opening {label}.` → `SENT` |
| “None of these” / a cancel word | nothing | `REJECTED`: `Cancelled choosing an app for "{name}". Nothing was opened.` |
| 20 s timeout | nothing | `REJECTED`: `Timed out waiting to choose an app for "{name}". Nothing was opened.` |
| `ON_STOP` | nothing | the cancel row, not spoken (we are leaving the foreground) |
| a superseding command | nothing | the cancel row, then the new command's own row |
| a speech failure / unusable recogniser | nothing | the cancel row, then the failure row on top |
| muting the prompt mid-question | nothing | the cancel row, not spoken |
| dismissing the card | nothing | the cancel row, not spoken |
| a stale callback after any of the above | nothing | nothing |

The question itself writes **no** row: a question is not an outcome, and the
recording rule is “one row, when the question leaves”.

---

## 6. Why the choice is safe by construction, not by flags

The V1.4 gate's mechanics are reused as a *pattern*, not as shared state:

- **Consume before dispatch.** `consumeAppChoice()` removes the question from the
  state synchronously on the main thread (and cancels the timeout job in the same
  step). A double tap, a racing spoken answer or a late callback finds no question
  and is a no-op — “launched exactly once” is structural.
- **Bounded window.** 20 seconds, the same injected `ConfirmationWindow` port, and
  the timeout path re-checks the question's id before acting, so a window that
  outlives its question can never cancel the next one.
- **Cleared on every silent exit.** `ON_STOP`, a superseding command, a speech
  failure, an unusable recogniser, the mute switch and `dismissResult()` all close
  it with one truthful row. That matters: an armed question with no prompt on
  screen would let a stray “2” launch an app minutes later.
- **A microphone tap does NOT close it — and that is deliberate.** The prompt says
  “Say 1 to 2, or the app's name”, and *saying* an answer means opening the
  microphone. The first version of this phase dismissed the question on the tap,
  which made the advertised way to answer impossible: the recognised answer arrived
  with no question left to resolve it. The tap therefore only starts listening, and
  the answer resolves the question — or the words supersede it — through the normal
  `runCommand` path, exactly as the V1.4 consent gate behaves. The “never leave a
  question armed” concern is answered where a stray “2” would actually come
  from (the transcript path), plus `ON_STOP`, the mute switch and the failure paths
  above; a tap that produces no transcript reaches one of those.
- **The question cannot be spoken away.** `CHOOSING_APP` is in the `speak()`
  keep-set (`isSettled`), so the end of the prompt cannot repaint the card and hide
  the options the user is being asked to pick from.
- **The chosen package is re-checked.** `resolveChoice()` re-reads the installed
  list before launching, so an app uninstalled inside the window produces the
  ordinary “could not find” failure instead of a crash — and the label comes from
  the current list, so a renamed app is described as it is now.

---

## 7. Tests

All JVM unless marked. **All rows below have been executed:** 640 JVM / 0 failures on
`e742976`, and 55 instrumented / 0 failures on a Samsung SM-A566B (Android 17) — the
instrumented row (11) included. See §9 for the full record.

| Requirement | Where |
|---|---|
| 1 — exact match with similar apps installed → launch, no prompt | `actions/AppChoiceTest` (2), `actions/AppActionHandlerTest` |
| 2 — prefix tier with 2+ candidates → ambiguity, no launch, deterministic order | `actions/AppChoiceTest` (4, incl. shuffled input) |
| 3 — contains tier with 2+ candidates → ambiguity, no launch | `actions/AppChoiceTest` (2) |
| 4 — single non-exact candidate → launch | `actions/AppChoiceTest`, `actions/AppActionHandlerTest` |
| 5 — no candidate → `APP_NOT_FOUND` | `actions/AppChoiceTest`, `actions/AppActionHandlerTest` |
| 6 — selection by number / label / tap → exactly once, correct package; double tap and racing answers | `ui/AssistantViewModelAppChoiceTest` (5), `ui/AppChoiceAnswersTest` (every option reachable by both forms) |
| 7 — unrelated utterance / cancel / timeout / `ON_STOP` / supersede / speech failure → no launch, one truthful row | `ui/AssistantViewModelAppChoiceTest` (9) |
| 8 — stale callbacks after resolution → no-ops | `ui/AssistantViewModelAppChoiceTest` (2) |
| 9 — typed debug input follows the identical choice path | `ui/AssistantViewModelAppChoiceTest` (typed and spoken entries both covered) |
| 10 — determinism under shuffled candidate order | `actions/AppChoiceTest` (2), both orders |
| 11 — instrumented: options render, selection works | `androidTest/AppChoiceCardTest` (5) |
| the answer vocabulary, exhaustively | `ui/AppChoiceAnswersTest` (15) |
| the question is never a `Success`, and is not a consent gate | `actions/ExecutionResultTest` (2) |
| the card is never green and says `CHOOSING` | `ui/components/StatusCardStyleTest` (2) |
| the question is a visible result | `ui/AssistantUiStateTest` (1) |
| through the real router | `actions/AndroidActionExecutorTest` (2) |

**Source inventory: 640 JVM `@Test` annotations and 55 instrumented ones**
(up from 573 / 50 after A-05: +21 `AppChoiceTest`, +15 `AppChoiceAnswersTest`, +24
`AssistantViewModelAppChoiceTest`, +2 `AndroidActionExecutorTest`, +2
`ExecutionResultTest`, +2 `StatusCardStyleTest`, +1 `AssistantUiStateTest`, +5
instrumented `AppChoiceCardTest`; `AppActionHandlerTest` keeps its 16 because the
three ambiguity cases it used to hold moved into `AppChoiceTest`).
A source annotation count is not a test run. Both figures are now confirmed by actual
runs (640 JVM / 0 and 55 instrumented / 0, see §9). This figure moved 639 → 640 when the owner's run showed that one test
asserted on a question the matcher can never produce (a label equal to the spoken
words); the replacement pins that impossibility as its own test.

---

## 8. What this phase does not change

- **No fuzzy matching, no edit distance.** The tiers are the same three.
- **No `QUERY_ALL_PACKAGES`.** Package visibility is unchanged, so an app that
  hides from launcher queries still cannot be opened by name.
- **No cache-invalidation redesign.** `CachingInstalledAppsProvider` is untouched;
  `resolveChoice()` reads through the same provider the prompt used.
- **No change to call/SMS confirmation semantics.** `NeedsConfirmation`,
  `executeConfirmed`, the yes/no vocabulary and the 20-second consent window are
  untouched, and the two questions are separate types, statuses and fields.
- **No parser grammar expansion.** “open X” is parsed exactly as before; the
  difference is only what happens when X matches several apps.
- **No dependency, version or `applicationId` change.**
- **No version bump in A-09.** `versionCode`/`versionName` stayed `5` / `1.4.0` through
  this phase; the separate V1.5 micro-fix set them to `6` / `1.5.0`.

## 9. Owner verification commands

The agent authored this change with no JDK, Android SDK or Gradle available, so it
compiled and ran nothing; every result below is the owner's. The commands:

```bash
# JVM suite — from a clean rerun, not an incremental one
./gradlew :app:testDebugUnitTest --rerun-tasks

# Instrumented suite (device/emulator) — the choice card is pinned only here
./gradlew :app:connectedDebugAndroidTest

# Build + lint
./gradlew :app:assembleDebug :app:lintDebug
```

**Verified by the owner on 2026-12-11 (Samsung SM-A566B, Android 17):**

- `:app:testDebugUnitTest --rerun-tasks` — **640 executed, 0 failures, 0 errors,
  0 skipped** (post-A-05 baseline 573 + 67 new tests; read from the JUnit XML under
  `app/build/test-results/testDebugUnitTest/`, not from the source inventory),
- `:app:connectedDebugAndroidTest` — **55 completed, 0 failures**, including the 5
  `AppChoiceCardTest` cases: numbered options render, a tap reports its position,
  "None of these" reports cancel, the remaining-matches count is shown, and the card
  empties once the question is gone,
- `:app:lintDebug` — BUILD SUCCESSFUL, 0 errors **at the time of this run**;
  `:app:assembleDebug` — BUILD SUCCESSFUL. (A later `--rerun-tasks` on the merged
  tree found 4 pre-existing `[NewApi]` errors from `isClientSilenced()`; see
  `PROJECT_STATUS.md`. None was introduced by A-09.)

The device run is what proves the two things no JVM test can: that `<queries>` really
returns both Chromes (so the ambiguity is *detected*, rather than collapsing to a
`Unique` match and launching one), and that the real lifecycle and the real 20-second
window behave like the injected fakes.

Manual smoke — **run by the owner on 2026-12-11, 5/5 PASSED**, with Chrome, Chrome
Beta and Chrome Dev installed. Recorded in the order they were actually performed:

| # | Step | Result |
|---|---|---|
| 1 | “open Chrome” (exact) | Chrome launched directly, **no question** |
| 2 | “open chro” (ambiguous) | `CHOOSING` card with numbered options, **nothing launched** |
| 3 | tap the microphone, then say “two” | the second option (Chrome Dev) opened **exactly once** |
| 4 | “open chro” → Home → say “2” | question closed on backgrounding; the later “2” launched **nothing** |
| 5 | “open chro” → wait 20 s | auto-cancelled, history shows a “Nothing was opened” row |

Step 3 is the one that would have caught the microphone-tap bug this phase shipped and
then had to fix, so it was worth doing by hand. Two paths were deliberately *not*
re-drilled on the device because they are covered elsewhere: selecting with a **tap on
the card** (instrumented `AppChoiceCardTest` — a tap reports its position) and selecting
by **typed** “2” (JVM `AssistantViewModelAppChoiceTest` — typed and spoken share one
`runCommand` pipeline, which is itself pinned by a test).

Results are recorded in `PROJECT_STATUS.md`; the `verification pending — owner run`
label has been dropped.

## 10. Known limits, stated rather than hidden

- **The question lists at most three apps.** A long tier (say “browser” matching
  five apps) shows three and counts the rest. The remaining candidates are not
  reachable by number; the user must say a more specific name. That is a deliberate
  trade — a card is not a scrollable picker — but it does mean a legitimate
  candidate can be unselectable.
- **A selection requires an exact label.** If the user says a *different* partial
  name, or the app's label is genuinely hard to say, they have to pick by number.
- **Persisted status names are untouched.** `CHOOSING_APP` is never written to
  history (a question writes no row), so the history format and its
  unknown-status fallback (`NOT_UNDERSTOOD`, from A-05) are unchanged. An older
  build reading a file from this build sees nothing new.
- **The count is a source inventory until the owner runs the suite** (§9).
- **`executeAppChoice` has a default implementation** so pre-existing
  `ActionExecutor` implementations keep compiling. The production executor
  overrides it; the default reports `NotSupported` rather than pretending to
  launch, but a future executor that forgets to override it would produce that
  failure rather than a compile error. The stub in `AssistantViewModelPhase5ContractTest`
  is the only non-production implementation that relies on the default.
