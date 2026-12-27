# PHASE A-12 — collision-free history record IDs

**Verification: COMPLETE — owner, 2026-12-28, JDK 17, Samsung SM-A566B / Android 17.**
A-12 is included in owner-verified head `b48a71a869ed6789cd54881e3412b0fee20542eb`.
The combined A-12 + Audit Log run records **771 JVM executed / 0 failures / 0 errors / 0
skipped** from JUnit XML (timestamps **00:08:51**, same run), instrumented **56/56**, and
`lintDebug` / `assembleRelease` **BUILD SUCCESSFUL**. The preceding A-12 count was **743
JVM**; the increase to **771** is exactly the **28 new Audit Log tests**. The device script
in §5 has **not been run**.

## 1. Collision window and the red-before-fix test

The base was re-fetched from `origin/master` at
`fac3a345d13942138e29d6a65c8e7fe56467d54a`. The requested branch name
`fix/a12-history-ids` could not be created or pushed in this Arena session: its
fixed working branch is `arena/bb9f65a5-aria`. The PR uses that branch as head.

Before A-12, `AssistantViewModel` initialized `nextId` to `1` and called
`getAndIncrement()` for every row. The initial `HistoryStore.load()` ran in a
separate coroutine. A command could publish and speak before it returned; if the
file contained the legacy row with id `1`, that new row also received `1`. The
load later advanced the counter to `max(stored) + 1`, but it could not repair the
already-published row. `HistoryList` currently renders plain rows without Compose
`key()`, so the duplicate was latent rather than a visible crash. R1 §8 recorded
it as knowingly open.

**Named red-before-fix test:**
`AssistantViewModelHistoryIdTest.coldStartCommandBeforeLoadHasNoDuplicateIdsAndPublishesBeforeDisk`.
It gates `FakeHistoryStore.load()`, seeds restored ids `1000, 3, 2, 1`, publishes
`turn the volume up` while the gate is shut, and asserts that the final ids are
unique and the pre-load row is unchanged. On the base implementation that test
**fails**: the new row gets `1` and collides with restored `first`. The `1000`
fixture also catches a naive `clockMillis()` allocation when the fake clock is
`1000`. The test is in the first commit so it is separate from the production
fix. It was **not executed here** because the wrapper stops before Gradle when
no JDK is present; the red outcome is established by the base code and fixture,
not represented as an observed JUnit run. The owner-reported fixed-head run is
recorded in §5; no new red/green base run is claimed here.

## 2. Design and argument

`CommandRecord.id` stays `Long`; `history.json`, its keys, its writer and its
reader are unchanged. There is no persisted counter file, UUID, dependency or
schema migration.

The allocator has two modes:

1. **A successful initial load has resolved.** The allocator observes only the
   maximum restored id and then allocates `last + 1`. An empty load starts at
   `1`, preserving the existing Phase-5 contract assertions without editing any
   test. A nonempty load starts above its maximum, even if the injected clock
   moves backwards. The list itself is never rewritten or renumbered.
2. **The initial load is unresolved (or failed).** The allocator cannot know
   the stored maximum, so it uses a separate, high positive range:
   `max(last + 1, (1L shl 62) + clampedClockMillis, processHighWater + 1)`.
   The offset is the existing injectable `clockMillis`; it is clamped only to
   keep arithmetic in the positive `Long` range. The high range is far above
   the legacy 1-based counter values in existing history; it is not obtained by
   incrementing that counter. IDs produced by A-12 are clock-ordered, so a prior
   process's restored A-12 rows have older timestamps/ids. The process high-water
   also covers same-millisecond optimistic ViewModel recreation in the JVM; a
   weak per-store high-water retains assigned ids across clear/recreation in the
   same process without coupling independent fake stores. Neither is persisted,
   and neither is needed once a valid load has supplied its maximum. The
   allocator checks for `Long` overflow rather than wrapping into a duplicate.

All row creation paths use the same allocator: normal publish, confirmation-gate
cancellation, app-choice cancellation and speech failures (both event and
service-unavailable paths). Speech failure timestamps now use the same injected
clock; in production its default is still `System.currentTimeMillis()`.

Why this is collision-free rather than timing luck: an unknown load never falls
back to `1`; it uses the reserved high range. A known load observes the restored
maximum before the next allocation. The two modes therefore do not depend on
which coroutine wins. The legacy counter and the optimistic range are separate;
restored A-12 ids are from earlier clock values, and the process high-water
covers equal fake milliseconds in the same process. The in-memory lock is only
for allocation/observation, never disk I/O. No join was added to publish: the
result card and spoken reply are available while the fake disk gate is closed.
The existing `persistHistory()` join is unchanged.

## 3. Why restored rows are never renumbered

The startup coroutine checks `historyGeneration` after `load()` returns, exactly
as R1 required. A stale load is discarded before observing ids or merging rows;
`clear()` never resets the allocator, and an invalidated load leaves it in
optimistic mode. The in-flight command retains the exact id it published, and
restored `CommandRecord` instances are appended verbatim. No `copy(id = ...)` is
performed in a coroutine that a clear could invalidate. The merge remains
`capHistory(state.history + stored)`, preserving newest-first order and the
200-row cap. The UI and `HistoryList` are untouched; there is no Compose `key()`
change.

## 4. JVM test matrix

All new tests are in
`app/src/test/java/com/example/aria/ui/AssistantViewModelHistoryIdTest.kt` and use
the existing fakes plus the injected clock. The baseline owner-verified count was
**730 JVM / 56 instrumented**; A-12 adds **13 JVM** tests and **no** instrumented
tests, bringing the preceding count to **743 JVM**. Audit Log then adds **28 JVM**
tests, bringing the combined source inventory and owner-run count to **771 JVM /
56 instrumented**. No pre-existing test was edited or relaxed.

| Test | Requirement / assertion |
|---|---|
| `coldStartCommandBeforeLoadHasNoDuplicateIdsAndPublishesBeforeDisk` | **RED on base**; gated cold start, restored ids include `1` and `1000`; card/TTS publish before disk; ids unique and the new/restored rows retain their ids |
| `idsAreStrictlyIncreasingWithinSessionEvenWhenClockMovesBackwards` | Three distinct commands; ids strictly increase despite a backward clock |
| `idsContinueAcrossSimulatedRestartAtSameMillisecondAfterLoad` | New ViewModel over the same fake store; restored maximum is observed; next id is greater at the same fake millisecond |
| `optimisticIdsContinueAcrossGatedRestartAtSameMillisecond` | Two gated ViewModels in one process; process high-water prevents reuse at the same fake millisecond |
| `restoredLegacyIdsArePreservedVerbatimAndLoadDoesNotWrite` | `0`, a gap, and `4_000_000_000` survive verbatim; no save on load; next id exceeds the maximum |
| `clearDuringLoadDoesNotResurrectRowsOrReuseAnAssignedId` | Command before clear, stale load discarded, no stale save, subsequent id greater |
| `clearBeforeAnyCommandDuringLoadDoesNotReuseRestoredIds` | Clear invalidates the load before any allocation; later id cannot reuse restored `1` |
| `sameStoreReopenAfterClearDoesNotReuseAnAssignedId` | A fresh ViewModel over the same cleared fake store cannot reuse an id assigned before clear |
| `twoCommandsInSameMillisecondHaveDistinctIds` | Same fake timestamp, distinct and increasing ids |
| `forceStopReopenRoundTripPreservesIdsAndOrder` | `ViewModelStore.clear()` simulates force-stop; fresh ViewModel reads the same fake store; full rows, ids and order are unchanged |
| `newestFirstAndCapRemainUnchangedWhenLoadFinishesAfterCommand` | 200 restored rows plus an in-flight command; newest first, oldest evicted, 200 retained, ids unique |
| `allHistoryRowPathsShareTheIdSequence` | Publish, speech failure, gate cancellation and choice cancellation all use the same monotonic allocator |
| `rotationRetainsTheSameViewModelAndHistoryIds` | Same ViewModelStore returns the retained instance and unchanged ids; load count stays one |

Actual JSON compatibility remains covered by the existing instrumented
`HistoryStoreInstrumentedTest.legacyOnlyFileStillLoadsUnchanged`: it writes a
legacy file, reads it, and asserts the bytes are untouched. No instrumented test
was added or edited; the owner baseline remains **56**.

## 5. Owner verification and short device script

Run on JDK 17 with the Android SDK/device:

```text
./gradlew :app:testDebugUnitTest --rerun-tasks
./gradlew :app:connectedDebugAndroidTest
```

The owner run at `b48a71a869ed6789cd54881e3412b0fee20542eb` on 2026-12-28
(JDK 17, Samsung SM-A566B / Android 17) recorded **771 JVM / 0 failures / 0 errors /
0 skipped** from `app/build/test-results/testDebugUnitTest/*.xml` (timestamps
**00:08:51**, same run), **56/56 instrumented**, and `lintDebug` /
`assembleRelease` **BUILD SUCCESSFUL**. The preceding A-12 count was **743 JVM**;
the increase to **771** is exactly Audit Log's 28 tests. The authoring attempts
stopped immediately with `JAVA_HOME is not set and no 'java' command could be found
in your PATH`; no local JUnit XML was produced, so the owner-reported XML above is
the result of record.

Short debug-build device script — **not run**:

1. Start with at least one older history row. Force-stop ARIA, reopen it and
   immediately type `turn the volume up` in the debug text box before waiting
   for history to settle. The card and spoken reply must appear immediately.
2. Inspect the debug app's private file after the save settles:
   `adb shell run-as com.example.aria cat files/history.json`. Record the ids
   and order; the new row is first, all ids are unique, and older rows are
   unchanged.
3. `adb shell am force-stop com.example.aria`, then reopen ARIA. Inspect the file
   again: the same ids and order must remain, and no row may be lost. Rotate
   once; the same history must remain.
4. Optional clear check: clear history, force-stop, reopen, and confirm it stays
   empty; then issue a distinct command and confirm its id is not reused.

The owner-reported JUnit XML, instrumented, lint, and release-build results are
recorded in `PROJECT_STATUS.md`. This device script **has not been run**, so no
device-script outcome is claimed.
