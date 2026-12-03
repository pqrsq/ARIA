# V1.1 Phase 1 — lifecycle, session identity, recovery, and language

**Status:** Phase 1 implementation is drafted on `arena/6f201f7a-aria`; owner verification is still required.

**Verification: NOT COMPILED, NOT EXECUTED.** No build, JVM test, instrumented test, install, or device check was run for this phase. The local sandbox has no `java` executable or `JAVA_HOME`. The owner must build and verify before treating the changes as complete.

**Scope:** the five Phase 1 items from `docs/PHASE-V11-AUDIT.md` §2, in the requested order. No parser, media, on-device-recognition, E1, or resource-string work was done; no dependency was added; the public `SpeechEvent` shape is unchanged.

## 1. Ownership: ViewModel cancellation, Application release

- `AssistantViewModel.onCleared()` now cancels its current speech session and no longer terminally releases the shared recognizer. The Application remains the release owner through `AriaApplication.onTerminate()`.
- Corrected `AndroidSpeechRecognizerManager` KDoc: it is process/Application-scoped and shared by successive ViewModels, not one instance per ViewModel.
- Extracted `createAssistantViewModelFactory()`, the dependency-to-factory path used by production `stateViewModelFactory()`. The A→B lifecycle test creates a fresh factory for each ViewModel, clears A, then proves B can start on the same manager instance without a process restart.
- Tests added/updated: `clearing a ViewModel cancels but does not release the Application manager`; `factory-created ViewModel B can start after ViewModel A is cleared`.

**Specific gap:** the JVM test exercises the shared production dependency-to-factory path with a process-shared fake; it does not instantiate `AriaApplication` or verify Android's `onTerminate()` callback. Owner device verification remains necessary.

## 2. Session identity: reject cancelled and superseded events

- Added Android-free `SpeechSessionLifecycle`; a monotonically increasing session ID is allocated for every start in every build, independent of diagnostic logging.
- Each platform listener captures its start's session ID. Callback dispatch rejects a session that is no longer current. `stopListening()` keeps its own ID valid so the platform's final result remains accepted; `cancel()` invalidates it before calling platform cancellation.
- Added `SessionSpeechEventStream`, used by both the production manager and test fake. It retains IDs inside the bounded queue and filters again when a subscriber collects, covering an old event that was queued before cancel or a new start. Session IDs do not escape through `SpeechEvent`.
- Deterministic tests cover late error dispatch before and after a newer start, stale partial/final rejection, buffered stale events after cancel/new start, current final acceptance, stop-final acceptance, cancelled-session silence, and a stale final not reaching command execution or history.

**Specific gap:** these tests exercise the exact Android-free lifecycle/event-routing seam used by production, not callbacks from a real Android `SpeechRecognizer` service. The owner script below checks the real callback timing on-device.

## 3. `ERROR_CLIENT`: generic, non-cancel failure

- Non-cancel `SpeechRecognizer.ERROR_CLIENT` maps to `SpeechError.UNKNOWN`, rather than claiming that no recognition service is installed. Cancellation remains a separate session-invalidation path and its late error is suppressed.
- The existing `SpeechMessages.forError(UNKNOWN)` copy is retained: **“Speech recognition stopped unexpectedly. Please try again.”** No resource or other string change was made.
- Tests pin the platform mapping and the exact card/history message; cancellation suppression is tested separately.

## 4. Bounded recovery after repeated failures

- Defined a recovery sequence as three accepted, consecutive non-cancel `SpeechEvent.Failure` events with no accepted `FinalResult` event between them. Cancelled/stale callbacks do not count; any accepted final-result event resets the counter.
- No automatic retry is scheduled. On the next explicit start after the third failure, the manager destroys and recreates its recognizer once before starting the new session. The following ordinary start reuses the recovered instance.
- Tests cover the threshold, one destroy/recreate, normal post-recovery use/reuse, and reset after an accepted final-result event.

## 5. Recognition language: explicitly `en-US`

- The production manager now defaults to the explicit `en-US` BCP-47 tag instead of the device locale. The recognition-language extra is written through a captureable helper.
- Tests capture the language extra while the default device locale is English and non-English; both must remain `en-US`.
- Decision: V1.1 recognition stays aligned with the existing English-only command parser. This does **not** add non-English parser support or claim that other locales work.

## Test inventory and status

A source scan counted **403 JVM `@Test` methods across 26 files** and **30 instrumented `@Test` methods across 4 files** after these edits. The branch baseline was 390 JVM and 30 instrumented annotations, so **13 JVM test methods were added for Phase 1**. These are source counts only; **none have been compiled or executed**.

The 13 additions are: 3 ViewModel tests (A→B ownership/factory path, exact generic client-error card/history copy, stale-final command/history rejection); 6 lifecycle-policy tests; 2 mapping/language tests; 1 recognizer-slot recovery/reuse test; and 1 buffered event-stream ordering test. Existing ViewModel, parser/executor, result-contract, card/history, and TTS coverage remains substantial; this phase adds targeted ownership and session-race coverage rather than replacing that suite.

**Remaining verification gaps:** Android framework callback behavior and Application teardown are not exercised by JVM tests; no test/build command has run; no device has been used. The 30 instrumented tests are unchanged and unexecuted.

## Owner device script — build and verify

1. **ViewModel ownership:** open ARIA → go back → reopen ARIA → confirm the microphone starts.
2. **Session race:** start listening → go Home → resume ARIA → start quickly → confirm no old-session card or command appears.
3. **Regression:** run a normal command round-trip and confirm it is unchanged.

The owner must build, run the JVM and instrumented suites, and perform this device script before Phase 1 is accepted. Do not infer a pass from the source-level test count.
