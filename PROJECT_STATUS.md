# PROJECT STATUS — the single source of truth

**This file is the authority on what has been verified, by whom, and when.**
If any other document disagrees with it — including `docs/PROJECT_GUIDE.md`, which
keeps the phase table purely as a summary — **this file wins.** Update it at the end
of every phase, before anything else.

## PERSIAN PHASE 1 — WORKING-TREE IMPLEMENTATION; verification pending — owner run

**Verification: verification pending — owner run.**

- **Base:** `5b66f809d185293c21f55d9f04f1315e0090c602`; the Phase 1 integration
  edits are uncommitted working-tree changes at the time of this record.
- **Scope:** debug-only, process-local `en-US`/`fa-IR` selection shared by the
  recognizer, parser, ViewModel, and presentation-only Persian cards. English is
  the default. Handler messages, history, audit, and TTS input remain English;
  Persian TTS and Persian app-choice numbers/labels are not included.
- **Current source inventory:** **817 JVM / 56 instrumented `@Test` annotations**
  (873 total). HEAD had 794 JVM annotations; the working-tree delta is 23 JVM and
  no instrumented change. These are annotations, not execution results.
- **Verification boundary:** source inventory and focused authoring checks are not
  project test results. See `docs/PHASE-PERSIAN-PHASE-1.md` for that distinction
  and the owner procedure.
- **Full authoring execution:** no successful Gradle build/test, Android lint, or
  device run has occurred for this integration. The APKs under `artifacts/` do not
  establish correspondence to this working tree.
- **Owner commands (JDK 17 + Android SDK):** run `.\verify-persian-phase1.ps1`, or
  run `.\gradlew :app:testDebugUnitTest --rerun-tasks`,
  `.\gradlew :app:connectedDebugAndroidTest`, `.\gradlew :app:lintDebug --rerun-tasks`,
  and `.\gradlew :app:assembleRelease` individually.
- **Required result and stop rule:** read exact totals from
  `app/build/test-results/testDebugUnitTest/*.xml`; for an unchanged tree expect
  **817 JVM executed / 0 failures / 0 errors / 0 skipped** and **56 instrumented /
  0 failures**. Any different count, failure, or dropped test is a STOP condition.
  The spoken A56/A51 protocol in `docs/PHASE-PERSIAN-PHASE-1.md` is also required
  before claiming device verification.
- **Documentation:** `docs/PHASE-PERSIAN-PHASE-1.md` contains the scope, test
  matrix, owner commands, and device checklist. `verify-persian-phase1.ps1` is an
  owner helper, not an executed result.

## PRIOR LANGUAGE CAPABILITY FALLBACK — PENDING — owner run

**Verification: PENDING — owner run.**

This is the earlier, separately based fallback-phase record. It does not verify
the Persian Phase 1 working tree above; its source counts and commands describe
that earlier change only.

- **Base:** `0cca75f227b66ce0c5f8ac6735a477262c628d9a` (`origin/master`, containing
  merged PR #65). The branch was aligned to that hash after verifying that all
  pre-existing modified/untracked workspace files matched it; no unique workspace
  edit was discarded.
- **Scope:** only the narrow runtime fallback for on-device platform errors 12
  (`ERROR_LANGUAGE_NOT_SUPPORTED`, API 33+) and 13 (`ERROR_LANGUAGE_UNAVAILABLE`).
  One system-recognizer retry is allowed in the same user-initiated session. All
  other error codes retain their existing no-retry behavior. This is deliberately
  not a general retry mechanism and is not Persian support.
- **Preserved behavior:** English recognition and the `en-US` default, session
  identity and stale-callback filtering, A-08 containment, A-11 ordering,
  gate/choice semantics, history/A-12 allocation, parser, and TTS are unchanged.
  No Persian parser, production messages, TTS selection, consent vocabulary,
  language-setting UI, permission, network, or production language-default change
  is included.
- **Typed evidence:** non-terminal `SpeechEvent.RecognizerFallback` is handled by
  the ViewModel and recorded as `AuditEvent.SPEECH_RECOGNIZER_FALLBACK` without a
  failure history row. Terminal capability failures use `LANGUAGE_NOT_SUPPORTED`
  or `LANGUAGE_UNAVAILABLE` rather than `UNKNOWN`. A-08 terminal reports use a
  separate report generation so they remain deliverable after callback freezing,
  while cancellation or a newer session still filters them.
- **Probe cleanup:** `SttProbeActivity` names errors 12/13 with API-safe numeric
  mappings. The dead hardcoded `EXTRA_LANGUAGE = "en-US"` line was already absent
  in the base and was verified absent, not newly removed.
- **Last owner-verified baseline:** head `b48a71a869ed6789cd54881e3412b0fee20542eb`
  recorded **771 JVM executed / 0 failures / 0 errors / 0 skipped** from JUnit XML
  and **56 instrumented / 0 failures**, plus successful lint/release builds on
  JDK 17. That run does not verify this change.
- **Phase-base source inventory:** **784 JVM / 56 instrumented `@Test` annotations**
  (13 new JVM tests at that phase's base). These are annotations, not execution
  results; the current Phase 1 inventory is recorded in the section above.
- **Phase-base authoring execution:** none for that earlier change. No JDK, Android
  SDK, Gradle, or ADB was available here; no compilation, lint, test, or device
  pass is claimed for that phase.
- **Owner commands (JDK 17 + Android SDK):**
  `.\gradlew :app:testDebugUnitTest --rerun-tasks`,
  `.\gradlew :app:connectedDebugAndroidTest`,
  `.\gradlew :app:lintDebug --rerun-tasks`, and
  `.\gradlew :app:assembleRelease`.
- **Required result and stop rule:** read exact totals from
  `app/build/test-results/testDebugUnitTest/*.xml`; expected comparison is
  **784 JVM executed / 0 failures / 0 errors / 0 skipped** and **56 instrumented /
  0 failures** if nothing was dropped or added. Any different count, failure, or
  dropped test requires STOP and a report. The owner must also run the fixed
  13-utterance A56/A51 probe protocol in `docs/PHASE-LANG-CAPABILITY.md` before
  claiming device verification.
- **Documentation:** `docs/PHASE-LANG-CAPABILITY.md` contains the measured
  evidence table, why 12/13 are capability errors, the exact narrowed policy,
  non-retried errors, test matrix, XML procedure, and re-measurement script.

## CURRENT RELEASE RECORD — V1.5 / 1.5.0
- **Version metadata (source):** `versionName = "1.5.0"`, `versionCode = 6` in
  `app/build.gradle.kts`. This is the declared identity in the tree; no tag has been
  created for it and no APK has been signed or published from this branch.
- **Scope:** V1.4 (PR #52, fail-closed call/SMS confirmation gate) + A-05 (PR #53,
  result assurance) + A-09 (PR #54, app-name ambiguity) + this micro-fix (the PR carrying this commit:
  `isClientSilenced` API-29 guard and the version identity itself).
- **Superseded record:** the V1.4 entry that stood here (versionCode 5 / 1.4.0, JVM
  543 executed on 2026-12-10) is preserved in the V1.4 / A-05 section below — it is the
  record of that release, not of this tree.

### Owner verification — observed results (JDK 17, Windows, Samsung SM-A566B / Android 17)

Measured on the merged V1.5 sources (A-05 + A-09), i.e. everything except the
API-guard commit in this PR:

| Check | Result |
|---|---|
| `:app:testDebugUnitTest --rerun-tasks` | **640 executed / 0 failures / 0 errors / 0 skipped** |
| `:app:connectedDebugAndroidTest` | **55/55 passing** on SM-A566B (Android 17) |
| `:app:assembleRelease` | BUILD SUCCESSFUL (unsigned — no signing config yet) |
| `:app:lintDebug` | **FAILED — 4 errors, all `[NewApi]`**: `AudioRecordingConfiguration#isClientSilenced` requires API 29 while `minSdk = 26` |
| A-09 device smoke | 5/5 (recorded in the A-09 section below) |
| A-05 device smoke | recorded in the A-05 section below |

Those four `[NewApi]` errors are what this PR fixes. The call sites were:

| File | Line (pre-fix) | Source set |
|---|---|---|
| `probe/DeviceInfoCollector.kt` | 142 | debug |
| `probe/DiagnosticActivity.kt` | 384 | debug |
| `voice/SpeechRecognizerManager.kt` | 745 | **main** |
| `probe/SttProbeActivity.kt` | 288 | debug |

All four now call one helper, `voice/RecordingDiagnostics.clientSilenced(config)`,
which reads the property only on API 29+ and returns the literal `unknown` below it —
never `false`, because "the system is not silencing this client" is a measurement an
API 26–28 device cannot make (the same rule that makes a missing capability
`NotSupported` rather than `false`). The `src/main` site matters most: it is the
ARIA_STT input-route trace, guarded at runtime by `FLAG_DEBUGGABLE`, but it ships in
the release binary and would have thrown `NoSuchMethodError` on a debuggable API 26–28
build.

### Agent execution status for this PR

**Not compiled and not executed here** (the authoring environment has no JDK, Android
SDK or Gradle). Nothing in this PR is claimed as verified: the lint re-run and the
three suites are the owner's to run after merge. Source counts below are annotations,
not results.

- **Source-level test counts** (`grep -c "@Test"`): **640** JVM, **55** instrumented
  (695 total). Run results are the table above, which is a different thing.

## PHASE AUDIT LOG — COMPLETE — owner run

**Verification: COMPLETE — owner, 2026-12-28, JDK 17, Samsung SM-A566B / Android 17.**
Owner verification at head `b48a71a869ed6789cd54881e3412b0fee20542eb` (PR #62; merge commit
`0d5c6b19c306b0dbe510d0106804a7a78676bf98`) records **771 JVM executed / 0 failures / 0 errors /
0 skipped** from JUnit XML, with timestamps **00:08:51 in the same run**; instrumented **56/56**,
`lintDebug` **BUILD SUCCESSFUL**, and `assembleRelease` **BUILD SUCCESSFUL**. The count rose from
**743 to 771**, exactly the **28 new Audit Log tests**; nothing dropped and no existing test was
edited. The Audit Log device script has **not been run**.

- **Delivery:** the pinned `arena/bb9f65a5-aria` branch was merged through PR #62; PR #62's
  merge commit is `0d5c6b19c306b0dbe510d0106804a7a78676bf98`.
- **Scope:** app-private `audit.jsonl` JSONL storage, a pure `AuditLog` port, a JVM fake,
  decision/dispatch hooks, gate/choice and speech/TTS outcomes, capped rotation, and
  backup/device-transfer exclusions. It records ARIA's own decisions; it is not a security
  monitor and proves nothing about other apps.
- **Privacy/retention:** transcripts and sensitive result/prompt messages stay app-private.
  `audit.jsonl`, `audit.jsonl.tmp`, and the transcript-free `audit.jsonl.lock` are excluded
  from cloud backup and device transfer. No export/share feature is included in v1. The
  named cap is 1,000 entries; rotation keeps the newest 500 plus the new entry, deliberately
  trading older evidence for bounded growth.
- **Tests authored and executed:** 28 new JVM `@Test` annotations (20 ViewModel, 7 file adapter,
  1 XML), for a source inventory of **771 JVM / 56 instrumented annotations**. The owner run
  executed **771 JVM tests**; no instrumented test was added or edited.
- **Baseline distinction:** the preceding A-12 count was **743 JVM / 56 instrumented**; the
  combined verified head is **771 JVM / 56 instrumented**. The delta is exactly 28 tests.
- **Authoring execution:** none. The authoring environment still has no JDK/Android SDK; the
  numbers above are the owner-reported JUnit XML and build results, not a local pass claim.
- **Documentation:** `docs/PHASE-AUDIT-LOG.md` contains the append-only/crash-recovery
  rationale, schema, decision-point list, privacy boundary, retention trade-off, test
  matrix, and the owner `adb shell run-as com.example.aria` device script. That script
  **has not been run**.

## PHASE A-10 — pure audit-emission refactor (step 1)

**Verification: PENDING — owner run.**

- **Base:** `7c2ca4a522d1e97aae2f3e7897ab94994a7c91a2` (the master containing PR #62 and
  the Audit Log documentation). The A-10 PR description records the exact final head hash.
- **Scope:** behavior-preserving extraction of audit entry construction and guarded writing
  into the Android-free `audit/AuditRecorder.kt`; the ViewModel retains decision/context
  state and calls intent-named coordinator methods. No gate/choice state machine, dispatch
  guard, publish/speech ordering, history row, ID allocation, or A-12 high-water state moved.
- **Moved responsibilities:** result/cancellation/decision entry fields and their per-entry
  clock read; audit-only command-type/result/assurance/side-effect derivation; the existing
  non-blocking `NO_OP`/coroutine/dispatcher/mutex write, ordinary-error swallowing, and
  `CancellationException` rethrow. `guardAudit` remains a ViewModel compatibility delegate.
  `FileAuditLog` continues to emit its existing `schemaVersion: 1` wire field unchanged.
- **Line count:** `AssistantViewModel.kt` **2651 → 2561 lines** by `wc -l`.
- **no existing test edited**. No new test file was added for this optional step; the source
  inventory remains **771 JVM / 56 instrumented** annotations. These are source counts, not
  A-10 run results, and the earlier owner run at `b48a71a` does not verify this refactor.
- **Follow-up:** the `AuditLog.NO_OP` eager-entry-construction question remains unresolved;
  this extraction preserves its existing ordering.
- **Owner commands (JDK 17 + Android SDK):**
  `.\gradlew :app:testDebugUnitTest --rerun-tasks` (expect **771 or more, zero failures**),
  `.\gradlew :app:connectedDebugAndroidTest` (expect **56, zero failures**),
  `.\gradlew :app:lintDebug --rerun-tasks` (expect **zero errors**), and
  `.\gradlew :app:assembleRelease` (expect **BUILD SUCCESSFUL**).
- **Authoring execution:** no JDK/Android SDK was available; no local pass is claimed. The
  Audit Log and A-12 device scripts remain **not run**.

## PHASE A-12 — collision-free history record IDs (COMPLETE — not a release)

**Verification: COMPLETE — owner, 2026-12-28, JDK 17, Samsung SM-A566B / Android 17.**
A-12 is included in owner-verified head `b48a71a869ed6789cd54881e3412b0fee20542eb`
(PR #62 merge commit `0d5c6b19c306b0dbe510d0106804a7a78676bf98`). That combined
A-12 + Audit Log run records **771 JVM executed / 0 failures / 0 errors / 0 skipped**
from JUnit XML, with timestamps **00:08:51 in the same run**; instrumented **56/56**,
`lintDebug` **BUILD SUCCESSFUL**, and `assembleRelease` **BUILD SUCCESSFUL**. The preceding
A-12 count was **743 JVM**; the increase to **771** is exactly the **28 new Audit Log tests**,
with nothing dropped and no existing test edited. No A-12 device-script result is claimed;
the Audit Log device script has also **not been run**.

- **Delivery:** A-12 was merged through PR #61; the combined A-12 + Audit Log tree was
  verified at `b48a71a869ed6789cd54881e3412b0fee20542eb` and merged through PR #62.
- **Design:** a known successful load observes the restored maximum and keeps
  legacy sequential ids (including `1` for a known-empty store, pinned by the
  baseline tests). While the load is unresolved, ids come from a separate high
  positive `Long` range derived from the existing injectable clock, with a
  process-local high-water for same-millisecond optimistic recreation and a weak
  per-store high-water for same-process clear/recreation. The startup merge
  appends restored rows verbatim; it never renumbers them. `persistHistory()`
  retains its existing join and publish/speech do not wait for disk.
- **Red-before-fix evidence:**
  `AssistantViewModelHistoryIdTest.coldStartCommandBeforeLoadHasNoDuplicateIdsAndPublishesBeforeDisk`
  describes the base collision: the command gets `1` before the gated load returns and
  collides with restored id `1`. The test was committed separately from the fix and was
  not executed in the authoring environment. This update records the owner-reported
  fixed-head run above; it does not claim a new red/green base run.
- **Counts:** the source inventory is **771 JVM / 56 instrumented annotations**. The
  owner-run combined head executed **771 JVM / 0 failures / 0 errors / 0 skipped**, with
  instrumented **56/56**. The progression is **730 → 743** from A-12's 13 tests and
  **743 → 771** from Audit Log's 28 tests; no instrumented test was added or edited.
- **Scope:** `CommandRecord.id` and the JSON schema are unchanged; no Compose
  key, Room/DataStore, ViewModel extraction, gate/choice/barge-in/boundary,
  dependency, version, applicationId, mirror, lint cleanup, tag or release edit.
- **Documentation:** `docs/PHASE-A12-HISTORY-IDS.md` records the collision window,
  design argument, test matrix and cold-start → immediate command → force-stop →
  reopen owner device script. That device script **has not been run**.

## PHASE A-06 — brightness says "setting" and discloses adaptive mode (NOT a release)

**Verification: PENDING — owner run.** Authored in an environment with no JDK, Android SDK
or Gradle. Nothing in this section is a build, lint or test result.

- **PR:** the PR that carries this section. Base `origin/master` =
  `261e165600f487821272c66c1215ab8b0996c084` (the merge of PR #58). The head is read from
  the PR rather than frozen here.
- **Scope:** `DeviceSettingsActionHandler` wrote `Settings.System.SCREEN_BRIGHTNESS` and
  reported the read-back as *"Screen brightness is 40%."* That value is the **stored
  setting**, not the brightness on the glass: when `SCREEN_BRIGHTNESS_MODE` is `AUTOMATIC`
  the system scales it against ambient light. The card therefore asserted something ARIA
  never observed. The audit was right.
- **Owner decision — wording plus disclosure, never a mode change.** *"Brightness setting is
  {p}%."* replaces the old sentence for both `SetBrightness` and `AdjustBrightness`, and when
  the mode reads `AUTOMATIC` one sentence is appended to the **same** message:
  *"Adaptive brightness is on, so the screen may not match this value."* Because it is one
  message, the card and TTS both carry it and no second utterance is introduced. Nothing in
  A-06 writes `SCREEN_BRIGHTNESS_MODE`; there is no consent gate because there is no side
  effect to consent to.
- **Fail-safe on an unreadable mode:** append **nothing**. An unreadable mode is an unknown,
  not a `false` — rendering it as "adaptive is off" would be fabricated certainty, a fresh
  instance of the defect this phase removes. The port returns a named tri-state
  (`BrightnessMode { AUTOMATIC, MANUAL, UNKNOWN }`) rather than a nullable `Boolean`
  precisely because `null` and `false` are one autobox apart, and that collapse is the bug.
  A throwing read (vendor ROM, absent key, `SecurityException`) also appends nothing, and is
  logged behind a debug gate.
- **A mode-read failure does not corrupt a successful write.** If the write and read-back
  succeeded and only the mode read threw, the result stays `Success`; reporting
  `SYSTEM_SETTINGS_UNAVAILABLE` would claim a failure that did not happen.
- **Assurance stays `VERIFIED`.** A-05's `VERIFIED` means the stored value was written and
  read back, which is still exactly true. The observation was not weakened; the sentence got
  narrower. A downgrade would assert ARIA is less sure the setting was written, which is
  false — the uncertainty is about the *screen*, which was never claimed. Argument recorded
  in `docs/PHASE-A06-BRIGHTNESS.md` §4 rather than changed silently.
- **Already safe, untouched:** the Write Settings gate (still first — no settings read at all
  before the grant, so no mode read either); bounds reporting; refusal and read-back-mismatch
  wording; auto-rotate and screen-timeout wording (the disclosure does not leak into them).
- **Also unchanged:** A-05 status mapping, A-08 boundary, A-11 ordering, gate/choice
  semantics, parser grammar, dependencies, version metadata (still 6 / 1.5.0),
  `applicationId`.
- **Tests (source counts, not run results):** **+21 JVM** in `actions/BrightnessTruthTest`,
  no instrumented tests. Expected run: **710 JVM / 56 instrumented** against the
  owner-verified A-08 baseline of 689 / 56.
- **Authorized test edits — six string literals**, listed with before/after in
  `docs/PHASE-A06-BRIGHTNESS.md` §8. **One further edit is flagged for approval** (§9):
  `Package2ActionHandlersTest` asserted an exact call list, and the newly required
  `readBrightnessMode` must appear in it. That is not a wording change, so it is reported
  rather than assumed. The assertion's intent is unchanged and no behaviour expectation was
  weakened.
- **Documented in** `docs/PHASE-A06-BRIGHTNESS.md`: the three options considered, the
  wording table including the failure rows, the fail-safe rule, why `VERIFIED` stands, the
  test matrix, the authorized edits, and a four-part device script (adaptive on, off, Write
  Settings denied, at a bound).

## PHASE A-08 — contain recognizer creation/start failures (NOT a release)

**Verification: COMPLETE — owner, 2026-12-11, Samsung SM-A566B / Android 17.**
JVM **689 executed / 0 failures / 0 errors / 0 skipped** (JUnit XML), instrumented
**56/56**, `lintDebug` BUILD SUCCESSFUL (**0 errors, 53 warnings**, from
`app/build/reports/lint-results-debug.txt`), `assembleRelease` BUILD SUCCESSFUL — all at
**`decc470`**. Counts match the predicted 689 / 56 exactly; nothing dropped, no
pre-existing test was edited.

**The 53 is the pre-existing baseline, not a figure this phase introduced.** It is the same
count recorded by A-09 and quoted in `docs/PHASE-A08-BOUNDARY.md` §8's scope note, so A-08
neither added nor removed a single lint warning — which is what "no lint-warning cleanup"
in that section requires. An earlier draft of this header said **9**; that number predated
A-05/A-09 and contradicted the file's own §8. Corrected here once the owner confirmed the
text report.

Authored in an environment with no JDK, Android SDK or Gradle. No build, lint or test
result below is the agent's; the run figures are the owner's.

- **PR:** #57 — <https://github.com/pqrsq/ARIA/pull/57>. Base `origin/master` =
  `1b9288ca9dce1937517bd296e30db9cc2e7a592b`. The head is read from the PR rather than
  frozen here.
  - **Base history.** The branch was first cut from `4643da1` (the merge of PR #56 /
    A-11). `origin/master` then advanced by one commit, `1b9288c` ("Update README.md",
    which edits the V1.5 row of the milestone table). The branch has been **rebased onto
    `1b9288c`**, so the base below is current and no longer stale. The upstream README
    change and this phase's README counts touch the same file but different hunks; the
    rebase merged them cleanly and both edits are present.
- **Scope:** the ViewModel checks `RECORD_AUDIO` and then the manager opens the
  recognizer. Those steps are not atomic, and the platform calls can throw. Before this
  phase, `recognizerSlot.getOrCreate()` ran **outside every try** in `startListening()`,
  and the start call caught **only** `IllegalStateException`. A `SecurityException`
  (grant revoked in that window) or a vendor `RuntimeException` therefore escaped through
  `runOnMain` into the main looper — a process crash with no card, no history row and no
  explanation. The audit said creation was "less guarded"; it was **unguarded**.
- **Already safe, and reported rather than rewritten:** `IllegalStateException` on start
  was caught and mapped to `RECOGNIZER_BUSY` (correct, and kept exactly, so the change is
  a strict superset); `stopListening`/`cancel`/`release` already used `runCatching`;
  `cancel` already invalidated before the platform call; the on-device → system fallback
  already caught `Exception` around the on-device constructor; the session-id filter
  already existed. None of these were touched.
- **Change — three guarded sites, not two.** Creation, start, **and the recovery create**.
  The third was also upstream of every catch: once the three-failure threshold trips, the
  next explicit start runs `recognizerSlot.recreate()` inside `startSession()`, before any
  containment. Left alone, a device that failed three times would crash on the fourth tap
  — exactly when the safety net should engage. The callback now captures the failure and
  `startListening` reports it on the session it just started.
- **Containment contract** (`voice/RecognizerBoundary.kt`, Android-free so it is provable
  on the JVM — this project has no Robolectric). `SecurityException`,
  `IllegalStateException` and `RuntimeException` are caught at the boundary and become one
  typed `SpeechEvent.Failure`. `CancellationException` is **rethrown**: kotlinx's version
  extends `IllegalStateException` on the JVM, so a plain catch would turn coroutine
  cancellation into a user-facing error. `Throwable`/`Error` are **not** caught — an
  `OutOfMemoryError` is not "the recognizer was unavailable" and must not be dressed up as
  retryable.
- **Ordering on a contained failure:** invalidate the session FIRST, then report through a
  new deliverable slot. `isCurrent` stays false, so a half-created recognizer's late
  callback is rejected, while the one explanation still gets out. Reversed, a late
  `onError` could add a **second** error row.
- **Taxonomy:** three values reused (`PERMISSION_DENIED` for `SecurityException`,
  `RECOGNIZER_BUSY` for `IllegalStateException`-on-start) and **exactly one added**,
  `RECOGNIZER_START_FAILED`. `SERVICE_UNAVAILABLE` was rejected as a lie — the VM has
  already proved a service exists — and `RECOGNIZER_BUSY` as a lie too, since nothing is
  busy. The copy: *"The speech service could not be started on this device. Tap the
  microphone and try again."* It arrives as an ordinary `SpeechEvent.Failure` through the
  existing stream, so there is **no parallel error channel**.
- **Policies preserved unchanged:** bounded consecutive-failure recovery (contained
  failures feed the **same** counter, through `freezeForTerminalFailureReport`, so A-08
  creates no invisible second recovery path); **no** automatic provider retry after a recognition
  error (the documented residual limitation, deliberately not "fixed"); creation-time-only
  fallback; A-11 ordering; gate/app-choice semantics; the `debuggable`-only `ARIA_STT`
  gate, which now also carries a `BOUNDARY_CONTAINED` line so containment is not silence.
- **Not changed:** parser, handlers, assurance, TTS, duplicate-suppression window, history
  persistence, permission flows, typed input, dependencies, version metadata (still 6 /
  1.5.0), `applicationId`.
- **Tests (source counts, not run results):** +29 JVM — 22 in
  `voice/RecognizerBoundaryTest`, 7 in `ui/AssistantViewModelBoundaryFailureTest` — and no
  instrumented tests. No pre-existing test was modified. Expected run: **689 JVM / 56
  instrumented** against the owner-verified A-11 baseline of 660 / 56. **Re-run pending
  owner run.**
- **Documented in** `docs/PHASE-A08-BOUNDARY.md`: the containment contract, the boundary
  call → exception → event table, the taxonomy decision, what stays unguarded on purpose,
  the test matrix, and the device script — including why
  `adb shell pm revoke … RECORD_AUDIO` is **not** a valid test (the system kills the
  process, which is correct behaviour and proves nothing).
- **What this does NOT establish:** that this containment is what the user sees on a
  denied permission. See the device observation below — it cannot establish that, and the
  manual check cannot be made to.

### Manual device check — PASSED for the user-visible outcome only

Owner observation, 2026-12-11, Samsung SM-A566B (Android 17), debug build: Settings → Apps
→ ARIA → Permissions → Microphone → **Deny** → return to ARIA → tap mic → **usable error
card, no crash** → re-grant → **next command worked**.

**That is a real pass for what it shows:** no crash on a denied permission, a usable
message, and a recoverable microphone after re-granting.

**It is NOT proof that the containment ran.** Logcat was not inspected, so the
`BOUNDARY_CONTAINED` line — the only positive signal that the new code path executed — was
never confirmed. And with the permission already denied, the ViewModel's own `RECORD_AUDIO`
check almost certainly short-circuits **before** any platform call, so the card the user saw
is most likely the **pre-existing `RequiresPermission` path**, which has always behaved this
way and is untouched by A-08. The observation is consistent both with the containment
working and with it never being reached.

**Why this cannot be closed by hand, and why that is expected, not a gap:** reproducing the
defect means revoking `RECORD_AUDIO` in the milliseconds **between** the ViewModel's check
and `recognizerSlot.getOrCreate()`. No human can hit that window, and `adb shell pm revoke`
does not reproduce it either — revoking a permission typically makes the **system** kill the
process, which is correct platform behaviour and says nothing about ARIA. A race that exists
because two operations are not atomic cannot be reproduced by performing them slowly.

**The evidence for the containment branch is the 29 JVM boundary tests** (`
voice/RecognizerBoundaryTest` ×22, `ui/AssistantViewModelBoundaryFailureTest` ×7), which
drive the boundary directly with `SecurityException`, `IllegalStateException` and vendor
`RuntimeException` and assert the freeze-then-emit ordering, exactly one event,
stale-callback filtering and `CancellationException` pass-through. The device check is
evidence for the user-visible outcome, which is a different and narrower claim.

**Nothing on this phase is now outstanding**, and this section deliberately does not say
"containment verified on device".

### Owner run 1 — two separate things went wrong, and only one was the compiler

**Superseded by the verified run at `decc470` below. Kept because the diagnosis matters.**

The first owner run failed at `:app:compileDebugKotlin` / `:app:compileReleaseKotlin`, so
**no test ran** in that run. Two independent things were wrong:

**(a) The pushed head `e00bf5c` genuinely did not compile.** This is not in doubt and does
not depend on which checkout the owner used: the committed tree still contains both
defects. `e00bf5c:…/SpeechRecognizerManager.kt` declares `private fun createRecognizer`
**twice** (identical text), and `e00bf5c:…/RecognizerBoundary.kt` still marks
`containRecognizerBoundary` `inline` while passing its lambda parameters onward as values.
Both faults were committed, not a checkout artifact.

**(b) The compile log the owner sent came from a stale local checkout**, not from
`e00bf5c`. The owner identified this: their local branch pointed at a stale merge commit
`f1ec443`, and after `git reset --hard origin/fix/a08-recognizer-boundary` the tree
compiled. That commit `f1ec443` is not present in this repository, so its exact contents
cannot be inspected here.

**What this means for the fixes below, stated plainly:** they are correct and were
required — the duplication in (a) had to go regardless. But this record does **not** claim
that each specific line in the owner's log maps to a fix, because that log was produced from
a tree that is not in the repository. The honest attribution is: (a) was real and is fixed;
(b) explains why the log did not correspond one-to-one to (a).

The fixes are in `e04d8e4` (rebased; it is `222fefb` on the pre-rebase branch):

| Compiler error | Real cause | Fix |
|---|---|---|
| `Illegal usage of inline parameter 'freezeSession: (Long) -> Unit'` (and `'emitFailure'`) at `RecognizerBoundary.kt:167` | `containRecognizerBoundary` was `inline` but passed function-typed parameters **as values** into a non-inline function. | Dropped `inline` (and the now-pointless `@PublishedApi`). The suggested `noinline` would have left `inline` doing nothing. |
| `Conflicting overloads` for `createRecognizer`, `buildRecognizerIntent`, `platformListener`, `emitForSession` | The class body held **two byte-identical copies** of the whole private block (574–751 and 753–930). | Verified with `diff` that the copies were identical, deleted one, then asserted each member occurs exactly once. |
| `Overload resolution ambiguity` (13 sites), `Cannot infer type` (5), `Unresolved reference` on `destroy` / `setRecognitionListener` / `startListening` / `stopListening` / `cancel` | **Not separate defects** — every one is a cascade from the duplicated block above. | Resolved by removing the duplicate; no call site changed. |

Two test-side type errors the compiler had not reached yet were also fixed:
`Recorder.contain` in `RecognizerBoundaryTest` was declared `: SpeechError?` but
returned the containment's `Unit?` (it now derives the emitted error from the recorder,
which is the stronger assertion), and two `block = { throw … }` sites could not infer
`T` for `<T : Any>` and now pass `<Boolean>` explicitly rather than casting to `Nothing`.

**The lesson worth keeping:** brace/paren balance and import checks were all clean on
`e00bf5c` and still it did not compile. Textual balance cannot detect a duplicated
definition. The check that does is counting each declared member by name and asserting
a count of 1 — see `docs/PHASE-A08-BOUNDARY.md` §11.

**Second lesson, about this workflow generally:** a verification result is only meaningful
if the tree that produced it is identified by hash. Report 1 arrived as a compile log with
no head named, from a checkout that had drifted, and the natural reading — "the pushed code
is broken in exactly these ways" — was wrong in its details even though it was right in
substance. Naming the commit alongside the result removes the ambiguity entirely.

### Owner run 2 — VERIFIED at `decc470` (2026-12-11)

After `git reset --hard origin/fix/a08-recognizer-boundary`, all four commands passed on
the pushed head:

| Command | Result |
|---|---|
| `:app:testDebugUnitTest --rerun-tasks` | **689 executed / 0 failures / 0 errors / 0 skipped** |
| `:app:connectedDebugAndroidTest` | **56 / 56** on SM-A566B (Android 17) |
| `:app:lintDebug --rerun-tasks` | BUILD SUCCESSFUL — 0 errors, 53 warnings |
| `:app:assembleRelease` | BUILD SUCCESSFUL |

Both counts match the prediction exactly (689 JVM, 56 instrumented) against the
owner-verified A-11 baseline of 660 / 56. **Nothing dropped. No pre-existing test was
edited** — the test diff for this branch contains only the two new files. The 9 lint
warnings are the pre-existing baseline; A-08 neither added nor cleaned any, as scoped.

**Attribution, since run 1 blamed the code:** the compile fixes in `e04d8e4` were real and
necessary — the duplicated block in `e00bf5c` would have failed on any checkout. Run 2 did
not need *further* code changes, which is what the owner means by "no further code changes
were needed": the fixes already in the branch were sufficient.

## PHASE A-11 — barge in when listening begins (NOT a release)

**Verification: COMPLETE — owner, 2026-12-10, Samsung SM-A566B / Android 17.**
JVM **660 executed / 0 failures / 0 errors / 0 skipped** (JUnit XML), instrumented
**56/56**, `lintDebug` BUILD SUCCESSFUL, `assembleRelease` BUILD SUCCESSFUL — all at
`efb8c6c`. Counts match the predicted 660 / 56 exactly; nothing dropped.

Authored in an environment with no JDK, Android SDK or Gradle. No build, lint or test
result below is the agent's; the run figures are the owner's.

- **PR:** the PR that carries this section (base `origin/master` =
  `e23820c61173b4f6a45fe4d11ffd78b3f5efd72f`, the merge of PR #55). The head is read
  from the PR rather than frozen here.
- **Scope:** TTS was silenced only inside `runCommand`, i.e. after a final transcript,
  so the user spoke a whole sentence over ARIA's previous reply. The stop now happens
  at listening start (`startListening()`), before the recogniser opens. Order is
  permission → stop → publish LISTENING → start recogniser. No second stop mechanism:
  the existing `stopCurrentUtterance()` is reused, and it is idempotent, so the voice
  path stops a playing reply exactly once.
- **Why the stop is not in `onMicrophoneTapped`:** a tap that hits the permission
  dialog listens to nothing, and silencing the reply there would be a lie by omission.
  `startListening()` has two callers and both mean a session will genuinely open.
- **Gate safety:** `stopCurrentUtterance()` touches the utterance ids only. A pending
  call/SMS confirmation and a pending A-09 app question keep their object, their id
  and their armed timeout job, so both stay answerable by voice after the tap — which
  is the only reason voice consent is reachable at all.
- **Stale callbacks:** the **id-less** branch was NOT tightened (it is the engine's
  intentional stop and `onAppBackgrounded()` depends on it). The **id-bearing** rule was
  corrected — see the correction below. Ordering alone was not sufficient.
- **Not changed:** parser grammar, handlers, assurance levels, gate/choice semantics,
  duplicate-suppression window, history persistence, permission flows, typed-input
  behaviour, dependencies, version metadata (still 6 / 1.5.0), `applicationId`.
- **Tests (source counts, not run results):** +20 JVM in
  `ui/AssistantViewModelBargeInTest`, +1 instrumented in `ui/AssistantScreenTest`.
  Expected run: **660 JVM / 56 instrumented** against the V1.5 baseline of 640 / 55.
- **Documented in** `docs/PHASE-A11-BARGE-IN.md`, including the ordering, the gate
  argument, the stale-callback contract, the test matrix and the A56/A51 device script.
- **Owner run (`3b4d623`):** instrumented **56/56**, `lintDebug` BUILD SUCCESSFUL and
  `assembleRelease` BUILD SUCCESSFUL — the production change and its instrumented test
  are fine. `testDebugUnitTest` executed **658 with 4 failures**, all four in
  `AssistantViewModelBargeInTest`, i.e. in this phase's own new tests.
- **Three of those four were genuine test defects**, fixed in `68ec27c`:
  1. `speech.startCount` asserted as `1` after a voice turn that had already opened a
     microphone — the counter is cumulative, so the assertion had to be `before + 1`;
  2. the timeout exit's row asserted with the CANCEL wording — the timeout has its own
     message (`callConfirmationTimedOut`), and a timeout is not a cancellation;
  3. `FakeActionExecutor.executeConfirmed` falls back to `result`, which was the gate, so
     the consented dispatch opened a *new* gate — `confirmedResult` was never set (the
     existing gate tests set it for exactly this reason).
- **The fourth was NOT a test defect.** It was a **real leak in the production code**, and
  the test was right to fail. It was first misdiagnosed as a fixture problem ("the engine
  must already have warned, so compare against the captured value instead of asserting
  null"). That change of shape was harmless and is still there, but the diagnosis was
  wrong: the warning the test saw was the leak itself. Owner re-run at `68ec27c`:
  `testDebugUnitTest` executed **658 with 1 failure** —
  `an id-bearing failure from the stopped utterance cannot warn on the new card`,
  `expected:<null> but was:<ARIA could not speak that reply. The text is still above.>`
- **The leak, from the source:**
  1. `stopCurrentUtterance()` clears **both** ids on the tap, so `awaitingUtteranceId`
     is null for the whole barge-in — by design, that is what the phase does;
  2. `isCurrentUtterance` was `id == null || awaitingUtteranceId == null || id == awaiting`,
     so with nothing awaited its **middle term admitted the stale id-bearing
     `SpeakFailed(stoppedId)` as "ours"**;
  3. `SpeakFailed` writes `ttsMessage` **unconditionally** — deliberately, because a
     genuine mid-utterance failure must warn even over a settled card. So the stale
     failure painted "ARIA could not speak that reply" onto the new LISTENING card.
- **Why the neighbouring `SpeakFinished` test passed all along:** its settle branch is
  guarded by `status == SPEAKING`, and the tap had already made the card `LISTENING`.
  **That test passed for a reason unrelated to the property it named**, which is why the
  predicate defect survived the first delivery. `SpeakFailed` warns on any card, so it
  was the only handler that could expose it.
- **Fix:** an id-bearing event must now match a **live awaited id** —
  `id == null || (awaitingUtteranceId != null && id == awaitingUtteranceId)`. The
  id-less branch is untouched and remains deliberately permissive (it is the engine's
  intentional stop, and `onAppBackgrounded()` depends on it). `isCurrentUtteranceStart`
  was deleted: one rule, one function. `acknowledgeOutLoud()` now records
  `awaitingUtteranceId` — it previously set only `currentUtteranceId`, so its own events
  were "ours" only through the term just removed, and leaving that alone would have
  silently swallowed a genuine acknowledgement failure.
- **+2 JVM tests** pin the correction: one asserts all three stale id-bearing events are
  inert **without relying on the status guard**, one keeps the id-less failure permissive
  (it still warns, and still does not repaint LISTENING). Counts now **660 / 56**.
- **Owner re-run at `efb8c6c` — GREEN, and it confirms the correction.** The suite that
  had 1 failure now has none:

  | Command | Result |
  |---|---|
  | `:app:testDebugUnitTest --rerun-tasks` | **660 tests, 0 failures, 0 errors, 0 skipped** (summed from `app/build/test-results/testDebugUnitTest/*.xml`) |
  | `:app:connectedDebugAndroidTest` | **56/56 on SM-A566B (Android 17)**, 0 skipped, 0 failed |
  | `:app:lintDebug` | BUILD SUCCESSFUL |
  | `:app:assembleRelease` | BUILD SUCCESSFUL |

  This is the evidence the diagnosis needed: fixing the **production** predicate turned
  the red test green without touching any pre-existing test, so the test was measuring a
  real defect rather than a fixture property. The count rose 658 → 660 by exactly the two
  added tests, with no drop anywhere.
- **Still not established:** the device script in `docs/PHASE-A11-BARGE-IN.md` §8 (A56
  recognition quality with and without overlapping speech) has **not** been run. Nothing
  about recognition accuracy is claimed. The green suite proves the ordering and the
  stale-callback contract, not that A56 misrecognition improves.
- **What this does NOT establish:** that removing overlapping speech improves
  recognition on the A56. It removes one plausible cause; the device script asks for
  the same utterances the earlier failure reports used so the answer can be compared.
  A null result is a result.

## PHASE A-09 — ambiguous installed-app names (NOT a release)

**Verification: COMPLETE — owner, 2026-12-11, Samsung SM-A566B / Android 17.**
JVM 640 executed / 0 failures · instrumented 55 / 0 · assembleDebug OK · device smoke
5/5. No phase of this PR remains unverified.

**Correction (V1.5 micro-fix, applied above).** This section originally read "lint 0
errors". A later `:app:lintDebug --rerun-tasks` on the merged tree found **4 `[NewApi]`
errors**, none of them introduced by A-09: three in debug-only probe files and one in
`SpeechRecognizerManager.kt`, all pre-existing `isClientSilenced()` calls that require
API 29 against `minSdk 26`. The earlier green lint result is therefore best explained
as an incremental run that did not re-analyse those files, not as evidence that they
were clean — `--rerun-tasks` is what made the difference visible. Recorded rather than
quietly overwritten, because a lint result that was not a full analysis is not a
result.

- **PR:** #54 — <https://github.com/pqrsq/ARIA/pull/54>; **base** `origin/master`
  = `da65a770341f3fb4f170029eeb1d754957f7c6b5` (merge of PR #53) at the time the
  branch was cut. **Head:** the tip of `fix/a09-app-ambiguity`; the exact hash is
  the commit that carries this line's successor, so it is read from the PR rather
  than frozen here (a hash written into the file it describes would be stale).
- **Scope:** a non-exact app name (starts-with / contains) that matches two or more
  installed apps no longer launches the shortest-labelled one. `AppNameMatcher`
  gained `resolve()` returning `Exact` / `Unique` / `Ambiguous` / `None`;
  `ExecutionResult.NeedsChoice` (never a `Success`) carries up to three ranked
  options plus a count of the rest; the card asks which app was meant and the
  answer may be a number, a spoken ordinal or an exact label. Anything else —
  including the ambiguous partial label, a bare "yes", an unrelated sentence, the
  20-second timeout, `ON_STOP`, muting, a superseding command or a speech failure —
  cancels with one truthful `REJECTED` row ("nothing was opened") and launches
  nothing. An exact match and a single non-exact candidate still launch unchanged;
  no match is still `APP_NOT_FOUND`. Call/SMS consent is untouched (separate
  status, separate pending field, separate answer vocabulary). Documented in
  `docs/PHASE-A09-APP-CHOICE.md`.
- **Not changed:** parser grammar, package visibility (`<queries>` only, never
  `QUERY_ALL_PACKAGES`), app-list caching, confirmation-gate semantics,
  dependencies or `applicationId`. A-09 itself did not bump the version (it was 5 /
  1.4.0 at that point); the separate V1.5 micro-fix set it to 6 / 1.5.0.
- **Agent execution status:** authored in an environment with **no JDK/Android
  SDK/Gradle**, so the authoring agent cannot compile or run anything and claims no
  build or anything else. The owner's runs are the only results that exist, and they
  are recorded below: it took three runs to get the JVM suite green. Both kinds of
  failure were this phase's own — one in product code (the microphone tap) and one in
  a test fixture asserting a state the matcher cannot produce — not flaky
  infrastructure.
- **Source-level test counts** (`grep -c "@Test"`, not run results): 573 → **640**
  JVM; 50 → **55** instrumented. The JVM figure is now confirmed by a run (640 / 0);
  the instrumented 55 is still source-only.
- **What those 3 failures changed, in this phase's own design:**
  1. the microphone tap no longer dismisses an open question — dismissing it made
     the prompt's own "Say 1 to 2, or the app's name" impossible to obey, since
     saying an answer requires opening the microphone (it now behaves like the V1.4
     consent gate: the tap starts listening, the transcript resolves or supersedes);
  2. two test fixtures now use only the questions the matcher can actually produce —
     a label equal to the spoken words would have been launched by the exact tier and
     never asked about, so asserting "a partial label is not an answer" against such
     a fixture tested an impossible state (the replacement pins that impossibility).
  Both were confirmed fixed by the run below.
- **Second owner run (`11cf55e`):** `lintDebug` and `assembleDebug` succeeded;
  `testDebugUnitTest --rerun-tasks` executed **640 tests with 1 failure** — a stale
  literal in `AssistantViewModelAppChoiceTest` ("Opening Chrome Beta." asserted after
  selecting index 1, which the reshaped fixture makes Chrome *Dev*). The assertion was
  about the wording, not about which label sits at a given index, so the three such
  assertions are now built from the selected option (`"Opening ${options[i].label}."`)
  and cannot desync from the fixture again. No production code changed. Confirmed
  green by the run below.
- **VERIFIED BY OWNER — 2026-12-11, Samsung SM-A566B, Android 17.** Full result set
  for this phase:
  - `:app:testDebugUnitTest --rerun-tasks` — **640 executed, 0 failures, 0 errors,
    0 skipped**,
  - `:app:connectedDebugAndroidTest` — **55 completed, 0 failures**, including the 5
    `AppChoiceCardTest` cases that are the only place the choice card is exercised,
  - `:app:lintDebug` — BUILD SUCCESSFUL, 0 errors,
  - `:app:assembleDebug` — BUILD SUCCESSFUL,
  - **device smoke 5/5** with Chrome + Chrome Beta + Chrome Dev installed: exact name
    launches with no question; an ambiguous name shows `CHOOSING` and launches
    nothing; mic tap + "two" opens the second option exactly once; backgrounding
    closes the question and a later "2" launches nothing; the 20-second window
    auto-cancels with a "Nothing was opened" row.
  Crucially this clears the two things no JVM test could see: `<queries>` really does
  return both Chromes on a real device (so the ambiguity is detected rather than
  collapsing to a `Unique` match), and the real lifecycle/window behaviour matches the
  faked one.
- **Owner run (`e742976`), authoritative:** `:app:testDebugUnitTest --rerun-tasks`
  executed **640 tests, 0 failures, 0 errors, 0 skipped**; `:app:lintDebug` and
  `:app:assembleDebug` BUILD SUCCESSFUL. That clears the JVM suite against the
  post-A-05 baseline of 573 executed / 0 failures with 67 new tests.
- **Nothing in this phase remains unverified.** The `verification pending — owner
  run` label is dropped; see the verified record at the top of this section. This
  section is kept as the audit trail of the three runs it took to get here: the
  first exposed a product bug (the microphone tap), the second a stale test literal,
  and the third passed.

## PHASE A-05 — result assurance (NOT a release; JVM + build verified by owner, instrumented pending)
- **Scope:** distinguish a verified change from an accepted request and from a
  hand-off to another app. `ExecutionResult.Success` gained an `Assurance` field
  (default `VERIFIED`); new neutral statuses `AssistantStatus.REQUESTED` ("REQUESTED" /
  "REQ") and `AssistantStatus.HANDED_OFF` ("SENT" / "SENT"); `SPEAKING` no longer
  renders a green "OK". Documented in `docs/PHASE-A05-ASSURANCE.md`.
- **Compatibility:** history status names persist verbatim; an unknown status name
  now decodes to the neutral `NOT_UNDERSTOOD` instead of `SUCCESS`, so a newer
  build's REQUESTED/HANDED_OFF row cannot appear as COMPLETED on an older build.
- **Agent execution status:** authored, **not compiled and not executed** in the
  authoring environment (no JDK/Android SDK/Gradle available there).
- **Source-level test counts** (`grep -c "@Test"`, not run results): 543 → 573
  JVM; 44 → 50 instrumented.

### Owner verification (JDK 17, Windows, 2026-12-10) — branch `fix/a05-result-assurance`, head `28c921f`
- JVM: **573 executed / 0 failures / 0 errors / 0 skipped**, summed from
  `app/build/test-results/testDebugUnitTest/*.xml` after
  `:app:testDebugUnitTest --rerun-tasks`. This **confirms the predicted 573** and
  the 543 → 573 delta exactly (baseline 543 executed / 0 failures).
- `lintDebug --rerun-tasks`: BUILD SUCCESSFUL (no new errors; the 9 pre-existing
  warnings remain untouched, as scoped).
- `assembleDebug`: BUILD SUCCESSFUL.
- **Device smoke (owner-run on device):**
  - "turn on flashlight" → card **COMPLETED**, history **OK** — the torch callback
    fired, so the verified branch is unchanged by A-05.
  - "set volume to 50" → card **COMPLETED**, history **OK** — read-back verified.
  - "open chrome" → card **SENT**, history **SENT** — a launch is a hand-off, not
    a completed action. This is the headline behaviour change of the phase and it
    behaved as designed (previously this would have read COMPLETED / OK).
- **Conditional, not yet exercised on device:** the `REQUESTED` / **REQ** path
  (torch request whose `TorchCallback` times out) is covered on the JVM but was
  **not** observed on hardware in this run, because the test device's torch
  callback fires. It remains owner-verifiable by using a device/camera setup where
  no callback arrives; until then, the on-device rendering of `REQUESTED` is
  covered only by the instrumented UI test, not by a smoke observation.
- **Not run this session:** `connectedDebugAndroidTest` (the 50 instrumented
  tests, including the new REQUESTED/SENT pill and history-compatibility cases).
  The device smoke above was manual.

## HISTORICAL RELEASE RECORD — V1.3

- **Release status:** V1.3 is marked **released** as version 1.3.0, dated **2026-11-11**. This is the recorded source/version status; the documentation change that recorded it did not build, sign, or publish an APK.
- **Android version metadata:** `versionCode = 4`, `versionName = "1.3.0"`.
- **Release scope:** V1.3 Packages 1–4 — device status queries, unit conversion, local quick notes, and calls/SMS.
- **Source inventory at the time of the V1.3 record:** 516 JVM and 44 instrumented `@Test` annotations (560 total). Those were source counts only, not run results, and they describe the V1.3 tree — the current tree is **640 JVM / 55 instrumented** (source counts; see the V1.5 record at the top).
- **Current delivery execution:** this documentation/release-prep change was **not compiled**; no JVM tests, instrumented tests, or device smoke checks were executed as part of this delivery.
- **Owner verification:** no V1.3 green build/test result or owner smoke outcome for Packages 1–4 is recorded here. The file preserves a V1.0.0 owner-verification entry stating **390 JVM tests and 30/30 instrumented tests** on Samsung SM-A566B / Android 17, plus manual and R1 checks, recorded as dated **2026-11-16**. It is preserved as written and is **not** evidence that the V1.3 tree passed.

### V1.3 four-package device-smoke record

The phase documents contain procedures, not outcomes. No owner result for any of these four device-smoke checks is present in this authoritative record, so all four remain **not recorded / not claimed as passed** here.

### V1.3 owner verification (real device, 2026-12-06)
Owner-run on Samsung SM-A566B (Android 17):
- JVM: 516/516 passing (`:app:testDebugUnitTest --rerun-tasks`)
- Instrumented: 44/44 passing (`:app:connectedDebugAndroidTest`)
- Release: `assembleRelease` green
- Package smokes (owner): P1 status (battery/network/time/date correct, embedded→Unknown) PASS;
  P2 conversion (5 m→16.4 ft, 0 C→32 F, incompatible→Failure, embedded→Unknown) PASS;
  P3 notes (newest-first, text preserved, compound refused) PASS;
  P4 calls/SMS (permission order, direct dispatch, not-found/ambiguous→Failure no action) PASS.
This owner record supersedes the authoring agent's "not recorded" table (the agent never
observed owner runs). Calendar dates are Dec 2026.

---

## RELEASE RECORD — v1.2.0
- **Date:** 2026-12-05 · **tag:** `v1.2.0` · versionName 1.2.0, versionCode 3
- **Scope:** P1 music (play-from-search hand-off + fallback, bare play/resume, NEXT/PREV+PLAY,
  song-title protection); P2 capabilities (flashlight TorchCallback read-back, alarm/timer
  hand-offs, Wi-Fi/Bluetooth/location settings hand-offs, brightness/auto-rotate/timeout via
  user-granted WRITE_SETTINGS with read-back); P3 UI truth (neutral NOT UNDERSTOOD + UNKNOWN
  pill, dynamic BuildConfig footer, "7:00 am" STT normalization).
- **Owner verification:** 454 JVM / 36 instrumented passing; device smokes for music,
  flashlight, alarm/timer, connectivity, brightness, neutral card, footer. PASS.
- **Release-integrity note:** the first v1.2.0 tag pointed at a label-only commit (version/docs
  bumped, V1.2 code not yet on master). Repaired by merging develop/v1.2 into master (8780bee)
  and re-pointing the tag to that real release commit.

## RELEASE RECORD — v1.1.0
- **Date:** 2026-12-04 · **tag:** `v1.1.0` · versionName 1.1.0, versionCode 2
- **Scope (reliability):** STT session identity + recognizer ownership + bounded recovery +
  explicit en-US; stale TTS-start guard; spoken numbers 0–199 with digit parity and
  refuse-not-clamp; "50 percent volume"; exact "normal mode"; end-to-end contract matrix;
  documentation-truth pass.
- **On-device recognition:** prefer explicit on-device recognizer on API 31+ when available,
  system fallback at creation. Owner measurement (A56, Hey Google ON): system 9/25=36% vs
  on-device 9/10=90%; A51 100% both.
- **Owner verification:** 420 JVM / 30 instrumented passing; device round-trip + STT
  comparison. PASS.

## HISTORICAL SNAPSHOT — V1.1 release prep (superseded)

Version at the time of that snapshot: **1.1.0** (`versionName`), `versionCode` 2.

## V1.1 release prep (historical)

- **Source test inventory:** 420 JVM `@Test` annotations and 30 instrumented
  `@Test` annotations. These are source counts, not test-run results; the later V1.1
  owner-run release result is recorded in the release record above.
- **Phase 7 owner device verification: PENDING at the time of this prep snapshot.**
  The planned check was to verify the A56's on-device recognition, the A51 baseline,
  and a normal command round-trip on both; the completed V1.1 outcome is recorded above.
- **Agent verification for this release-prep change:** not compiled or executed.

---

## HISTORICAL CONTEXT — owner verification vs. agent execution (V1.1-era)

There are **two separate records** in this project, and they must never be merged
into one sentence:

| | Who | What they could do |
|---|---|---|
| **A. Environment verified** | the **owner**, on real hardware | built the app, ran the unit suite, ran the instrumented suite on a device, walked the manual checklist |
| **B. Agent execution status** | the **authoring agent**, in a sandbox | read and wrote code; **could not compile or execute anything** |

Both statements describe that historical record. The preserved V1.0.0 baseline was
owner-built, tested and device-verified; that does not verify V1.3. The V1.1-era
"⚠️ not executed" notes in `docs/PHASE*.md` referred to the authoring agent's
sandbox, not to owner runs. The current V1.3 documentation delivery's execution
status is recorded separately at the top of this file.

> **This is exactly the confusion this file exists to prevent.** An external reviewer
> read the "not executed" warnings in the phase documents, concluded that device
> testing had never happened at all, and reported the project as unverified. The
> warnings were accurate about the agent and silent about the owner, and the record
> read as a whole said the wrong thing. From now on: **the agent's limitations are
> described as the agent's limitations, and the owner's verification is recorded here,
> by name, with counts and a date.**

---

## 1. HISTORICAL OWNER VERIFICATION — V1.0.0 baseline

The owner-run results below are the preserved **1.0.0 baseline**. They are not
verification of V1.1 Phase 7, V1.3, or this documentation delivery.

| | |
|---|---|
| **Device** | Samsung **SM-A566B**, **Android 17** |
| **Unit tests** | **PASSING** — `./gradlew :app:testDebugUnitTest --rerun-tasks`, **390** tests |
| **Instrumented tests** | **30 / 30 PASSING** on the device — `./gradlew :app:connectedDebugAndroidTest` |
| **Manual regression checklist A–F** | **PASSED** |
| **R1 device checks** | **PASSED** — cold-start persistence · clear-during-load · rotation · barge-in |
| **Date of last verification** | **2026-11-16** |
| **Repo state at the time of this historical entry** | `master` at `ccb20c7` — R1 (PR #21), R2 (PR #22) and R3a (PR #23) merged; R3-final was open and not merged |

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

The Hey Google toggle remains the workaround for the system-recognizer path; see
[`docs/TROUBLESHOOTING.md`](docs/TROUBLESHOOTING.md#speech-recognition-is-unreliable-on-some-samsung-devices)
for the historical setting path and evidence. V1.1 prefers on-device recognition
when available: with Hey Google ON, the Phase 2 A56 comparison measured 9/25 (36%)
with the system recognizer and 9/10 (90%) on-device; the A51 measured 100% with
both. The toggle is not needed on the on-device path. Phase 7 owner device
verification remains **PENDING**. The earlier audio-focus experiment was reverted
and is not part of the current implementation.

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

## 2. HISTORICAL AGENT EXECUTION STATUS — V1.1-era authoring environment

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

**None of this is a statement about V1.3.** It is a statement about one historical
authoring environment. Section 1 records the separate V1.0.0 owner-verification
baseline; the current V1.3 record is at the top of this file.

---

## 3. HISTORICAL WORK TRACKER — V1.1 snapshot

At the time this snapshot was written, the milestone was V1.1 release prep. The
V1.0 owner verification above is a historical baseline; Phase 7 device verification
was pending at that time. This tracker is superseded by the current V1.3 record at
the top of this file.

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
| V1.1 Phase 7 | Prefer on-device recognition when available; explicit system fallback. **Merged; owner device verification was pending at the time of this snapshot** |

### Historical NEXT — V1.1 release gate (owner verification pending at the time)

1. **Owner test run:** execute and record the JVM and instrumented suites for V1.1.
   The source counts above are not pass results.
2. **Phase 7 device verification (PENDING):** confirm the A56 uses the on-device
   path reliably, the A51 retains its 100% baseline, and a normal command
   round-trip works on both.
3. **R3 release build:** signing config, `assembleRelease`, R8/ProGuard check against
   the reflection-free Compose + `org.json` paths, and a final instrumented run on
   the release-equivalent build.
4. Confirm the footer reads `versionName`, displaying **"Version 1.1.0"**.
5. Phase **13** (error-handling pass) and **15** (UI polish, including moving the
   `*Messages` objects into `strings.xml`) remain open as *work*, but they are **not**
   release blockers.

### DEFERRED, deliberately — historical V1.1 / V2 decisions

Not forgotten, not defects. Each was a decision, and reversing one is a phase of its
own:

- **Language-specific on-device model preflight.** Android's availability boolean
  does not prove that an `en-US` model is installed. If the model is missing,
  creation-time fallback will not detect it, and recognition errors intentionally do
  not trigger a system retry. This residual edge is documented in
  `docs/PHASE-V11-PHASE7.md`.
- **Persian language support.** Recognition and every parser rule are English-only,
  and the TTS voice selection assumes en-US.
- **Capability registry.** Today each handler independently discovers what the device
  can do. A registry that answers "can this phone change the ringer?" up front would
  replace several `NotSupported` paths.
- **Risk / confirmation model (V1.1 snapshot only).** At that time, destructive-sounding
  commands were not gated because the command set changed volume, ringer, media transport
  and opened screens. This rationale predates V1.3's direct calls and SMS and is no
  longer a description of the current risk surface. V1.3 still has no separate per-call
  or per-message confirmation step; current guardrails are the point-of-use permissions,
  whole-utterance parsing, and fail-closed contact ambiguity policy (see P4).
- **Conversation memory.** Each utterance is parsed independently; there is no
  multi-turn context ("turn it down a bit more").
- **Dedupe redesign by interaction id.** Duplicate suppression is one second and
  command-value based (D1). An interaction id would be more precise; the current rule
  is simple, tested, and never merges two *different* commands.
- **Record-id collision noted in `docs/PHASE-R1.md` §8 (historical R1 decision).**
  At that time a command completing while the initial history load was in flight
  could receive an id colliding with a restored row. The R1 audit left it open
  rather than renumbering restored rows in a coroutine a `clear()` could
  invalidate. A-12 addresses it without renumbering rows; its owner verification
  is **COMPLETE** in the A-12 section above (2026-12-28), while its device script
  remains **not run**.

---

## 4. Historical summary (V1.0/R1/V1.1)

- The historical V1.0/R1 owner record below states that the code had been checked
  against the Phase 6, Phase 6.5, and R1 findings, including the listed device checks.
  Those results remain scoped to that V1.0/R1 work.
- The V1.1-era documentation review recorded drift between phase documents and code;
  R2 notes describe the corrections made at that time.
- The owner-run V1.1, V1.2, and V1.3 release results are recorded in their release
  records above. The V1.1 release-prep snapshot below preserves an earlier pending
  state; it is not the final V1.1 result.
- The agent-execution statement above describes the earlier authoring environment.
  The current V1.3 documentation delivery's build/test status is at the top of this
  file.


---

## HISTORICAL RELEASE RECORD — v1.0.0

- **Date:** 2026-11-19
- **Artifact:** signed release APK (`app-release.apk`) — versionName 1.0.0, versionCode 1
- **Reference:** git tag `v1.0.0`
- **Installed and smoke-tested on:** Samsung SM-A566B, Android 17
- **Known limitation:** speech recognition uses the device's own recogniser.
  Accuracy is currently poor on the test device. Guaranteed on-device
  recognition is planned for v1.1.


## HISTORICAL V1.1 WORK SNAPSHOT — IN PROGRESS at the time (branch: develop/v1.1)

The following lines are preserved as historical context, not current branch state.

Baseline at that time: tag v1.0.0, master frozen at e39353f. Phase 0 = audit + backlog.
No behavior changes until the audit is reviewed.

### Device-specific STT finding (owner-verified)
On the author's Galaxy A56 (SM-A566B, Android 17), ARIA speech recognition is
unreliable while Google "Hey Google" / Voice Match hotword detection is enabled;
disabling it restores reliable recognition, and re-enabling reproduces the failure.
The Galaxy A51 (Android 13) is unaffected in either state. Recorded as a device/OS
interaction, not an established ARIA-wide defect. ARIA does not depend on this
workaround. The untested audio-focus mitigation (027fe1e, reverted in 82ff55d)
is preserved in history for a controlled V1.1 experiment.
