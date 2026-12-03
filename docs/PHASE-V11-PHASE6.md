# V1.1 Phase 6 — stale TTS start callbacks

**Scope:** Phase 6 adds a regression test and the narrowly scoped `SpeakStarted` utterance-ID guard. It also records the required owner device check. No dependency was added.

**Verification: NOT COMPILED, NOT EXECUTED.** No build, JVM test, instrumented test, APK install, or device check was run for this phase. The test and device steps below are proposed verification, not completed checks.

## Reachability and behavior

`TextToSpeechManager` reports `SpeakStarted` with an utterance ID, including a platform `onStart` callback posted back to the main thread. That callback can be delayed past a newer command or an intentional id-less stop. Previously, the ViewModel's `SpeakStarted` branch ignored the event ID, so a late start could repaint the current, already-settled card as `SPEAKING`.

`AssistantViewModelPhase6Test` now covers the reachable sequence: speak one command, issue a newer command, accept the id-less `SpeakFinished` that represents the deliberate stop, then deliver `SpeakStarted` for the old result ID. The id-less finish must still settle the newer card; the stale start must leave the complete card unchanged. The test checks that the old and current result utterance IDs differ.

The `SpeakStarted` handler now accepts an ID-bearing start only when it matches a non-null awaited utterance ID. Id-less starts remain accepted. The existing permissive finish/failure matching is unchanged, so an id-less intentional stop still works after utterance IDs have been cleared; the existing barge-in test remains in place. Call sites continue setting `SPEAKING` after `speak()` returns its ID, so a synchronous start notification emitted before that return does not need to be accepted by the ID guard.

## Owner device check — not run

After building and installing on a target Android device:

1. Enable TTS and issue a command whose reply is still starting or playing. Quickly issue a different command to barge in. Confirm the latest card, message, and newest history row belong to the second command.
2. Confirm the id-less callback from the intentional stop still settles the current card after the newer command is published. Then verify that a delayed start callback carrying the first result's ID cannot restore `SPEAKING` or otherwise alter that card.
3. Verify a start callback carrying the currently awaited ID still shows the current result as `SPEAKING` while it is read aloud.
4. If the device engine does not naturally deliver the old callback late, use a local debug/test harness to replay `SpeakStarted(oldId)` after the id-less stop, then compare the full current card before and after. Do not add a production event-injection hook for this check.

The deterministic JVM regression test is the direct stale-ID check; a normal device smoke test may not reproduce the platform callback timing on every run. Report the device result separately after owner verification.
