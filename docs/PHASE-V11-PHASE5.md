# V1.1 Phase 5 — Execution & History Contract Tests

## Scope

Phase 5 is test-only. The ViewModel, parser, executor, handlers, UI, history model/store, and existing test assertions were not changed. No dependency was added. This document records the approved contract and the tests added to pin it.

## Approved contract

1. **Unknown and Rejected:** the top-level `ActionExecutor` is invoked. `UnknownActionHandler` classifies the command and returns `NotUnderstood` or `Rejected`. “No execution” means zero device-action handler/effect calls—not zero executor invocations.
2. **History:** history is an interaction/outcome log. Unknown, Rejected, action failures, and speech-recognition failures produce persisted rows. Blank typed input and duplicate-suppressed repeats do not.
3. **TTS:** availability and speech failures are presentation warnings. They do not change the `ExecutionResult`, card message, or persisted command-result status.
4. **Unknown status:** `NotUnderstood` maps to `AssistantStatus.SUCCESS` and the green “COMPLETED” label. This is accepted V1.1 behavior. A distinct neutral state is a V1.2 candidate; this phase adds no status.
5. **Exact status mapping:** `Success → SUCCESS`; `NotUnderstood → SUCCESS`; `Rejected → REJECTED`; `Failure`, `NotSupported`, and `RequiresPermission → ERROR`. “COMPLETED” remains a display label, not an enum value.

## Test coverage added

### `AssistantViewModelPhase5ContractTest`

A table-driven ViewModel-to-real-router matrix runs each command outcome through **both VOICE and TEXT** input. The parser is injected per case: a fixed parser isolates selected executor outcomes, while the real `RuleBasedCommandParser` is used for Unknown and both Rejected parser paths. Existing fake Android ports are wired through the real `AndroidActionExecutor` and handlers; a recording decorator captures executor invocations and returned results.

For each ordinary interaction, the matrix asserts:

- parsed input, command type, executor invocation, and exact `ExecutionResult`;
- source, command type, handler, card message, and settled status (after `finishSpeaking`);
- history count and the row’s ID, timestamp, raw/normalized text, command type, handler, status, message, and source, including equality with the fake persisted store;
- exact acknowledgement and result speech text and queue priorities;
- action-port effects.

The cases cover volume read-back success, media pause-request wording, maps “Opening navigation…” hand-off wording, Unknown, compound Rejected, out-of-range Rejected, permission required (pending action with no automatic launch), fixed-volume `NotSupported`, and an attempted volume `Failure` where the fake device refuses the change.

Separate cases assert:

- speech-recognition failure creates and persists a voice failure row, without parsing, executor invocation, device-action port calls, or TTS output;
- duplicate input from either source parses again but does not make a second executor call, row, or utterance, and restores the first card;
- unavailable, rejected, and asynchronously failed TTS produce presentation warnings while preserving the successful execution result and history status.

### `AndroidActionExecutorTest`

Added an explicit Rejected-router test for both rejection reasons. It asserts the exact `Rejected` result and zero calls to the volume, ringer, media-key, launcher, and installed-app ports, mirroring the existing Unknown-router test.

The existing assertions in `AssistantViewModelTextInputTest` and the rest of the suite were not changed or weakened. In particular, the existing rejection tests still assert executor invocation, and the existing history tests still assert persisted Unknown/Rejected rows.

## Separate finding intentionally left unfixed

The stale-`SpeakStarted` utterance-ID risk remains a separate finding: the ViewModel filters IDs for finish/failure callbacks, but the `SpeakStarted` branch does not perform the same ID check. This phase makes no production changes and does not fix that risk.

## Verification state

**Not compiled, not executed.** The existing 413 static `@Test` annotations were not run, so no pass/fail or “green” claim is made. The new test declarations increase the static annotation count; that count is not a test result.
