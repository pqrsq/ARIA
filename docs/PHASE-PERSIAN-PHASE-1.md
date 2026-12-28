# Persian Phase 1 — debug-language integration

**Status: implementation present in the working tree; verification pending — owner run.**

**Base commit:** `5b66f809d185293c21f55d9f04f1315e0090c602`.
The integration edits and this document are working-tree changes; no full Gradle
build, project JUnit run, lint run, or device run has been performed by the agent.

## Deliberate scope

Phase 1 adds a **debug-only, process-local `en-US`/`fa-IR` selection** shared by
recognition, parsing, and card presentation. English remains the default. The
selector is available only in the debug settings sheet and is disabled while a
recognition, processing, speaking, gate, or app-choice interaction is active.

This is not Persian TTS and not a general multilingual release:

- Recognition language is captured once at each explicit user start. A same-session
  recognizer fallback reuses that captured tag instead of silently changing language.
- The deterministic Persian parser covers the eleven measured ordinary command
  cases. It does not add an LLM, network client, call/SMS command forms, or Persian
  app-choice numbers/labels.
- Persian `بله` and `لغو` remain `Unknown` when no gate/choice is open. They are
  resolved only by the language pinned to that pending question.
- Handler messages, durable history, audit entries, and TTS input remain the original
  English strings. Persian wording is presentation-only; an unmapped outcome falls
  back to the exact English message.
- TTS remains English because the owner measured Persian `fa`/`fa-IR` as
  `LANG_NOT_SUPPORTED` on A56. No Persian voice is selected or claimed to work.
- Language selection is in memory only. It is not persisted and is not exposed in
  release UI.

The earlier recognizer capability fallback in
[`PHASE-LANG-CAPABILITY.md`](PHASE-LANG-CAPABILITY.md) is a separate phase. Its
owner-measured recognition and TTS limitations are inputs to this narrowing, not a
new device verification of Phase 1.

## Implementation map

| Area | Files |
|---|---|
| Language state and parser selection | `LanguageSettings.kt`, `command/LanguageAwareCommandParser.kt`, `command/PersianCommandParser.kt` |
| Recognition language capture | `voice/SpeechRecognizerManager.kt`, `AriaApplication.kt` |
| ViewModel/factory wiring | `ui/AssistantViewModel.kt`, `ui/ViewModelFactory.kt` |
| Pending-question language pinning | `ui/ConfirmationGate.kt`, `ui/AppChoice.kt` |
| Presentation-only cards | `actions/PersianActionMessages.kt`, `ui/AssistantUiState.kt`, `ui/components/StatusCard.kt` |
| Debug selector and interaction guards | `ui/AssistantScreen.kt`, `ui/components/DebugSettingsSheet.kt` |
| Focused regressions | `app/src/test/java/com/example/aria/actions/PersianActionMessagesTest.kt`, `app/src/test/java/com/example/aria/ui/PersianPhase1ViewModelTest.kt`, `app/src/test/java/com/example/aria/voice/SpeechRecognizerManagerPolicyTest.kt` |

`AssistantCommand` and the handler/result contracts are unchanged. The no-gate
`Unknown` path still goes through the existing `unknownHandler`; the regression
requires an `executed` call for that established behavior and an empty
`confirmedExecuted` list. It does not require `executed` to be empty.

## Contracts pinned by the focused tests

- Persian `بله` confirms an fa-IR gate exactly once through `executeConfirmed`.
- Persian `لغو` writes one truthful `REJECTED` cancellation row and dispatches no
  confirmed action.
- No-gate `بله` is `Unknown`; it never reaches the consented dispatch path.
- An en-US gate rejects Persian `بله`; an fa-IR gate rejects English `yes`.
- A Persian app choice accepts only the measured Persian cancel word in Phase 1.
  Persian numbers and labels such as `یک` are intentionally a follow-up.
- A duplicate command restores the settled card's own language and outcome.
- An unrelated newest history row cannot repaint a speaking result card.
- A stale utterance event cannot settle a card after history is cleared.
- Language cannot change while speaking or while its execution job is active.
- Timeout and cancellation remain distinguishable by their existing English
  sentences; the presentation mapper does not treat every `REJECTED` message as a
  user cancellation.

## Execution evidence — not the project test suite

The authoring sandbox had no usable Gradle/Android SDK/JUnit4 runtime. Temporary
tools and stubs under `/tmp` were used only for focused source checks; they are not
repository deliverables and are not JUnit XML results. The final rerun used the
project-matching Kotlin **2.0.21** compiler on Java 17 with a temporary coroutines
**1.8.0** jar (the project declares 1.8.1); this is still not a Gradle dependency
resolution or Android build.

| Temporary focused run | Result | What it covers |
|---|---:|---|
| Settings, Persian/English parsers, and presentation mapper | **18 passed / 0 failed** | Actual pure sources and the Persian mapper tests |
| Actual `AssistantViewModel` with fake ports and temporary lifecycle/dispatcher stubs | **13 passed / 0 failed** | Gate/choice, language, duplicate, stale-event, and stale-row regressions |
| Pure UI state and app-choice answer tests | **21 passed / 0 failed** | Actual state/answer sources |
| Recognizer policy declarations with temporary Android constants | **6 passed / 0 failed** | Language capture, intent extra, and existing policy cases |
| Existing assurance, barge-in, gate, app-choice, history, phase-6, and text-input ViewModel tests | **146 passed / 0 failed** | Regression coverage for the established English behavior |

The Phase 1 checks are **58 focused checks across four temporary harness runs**; the
additional regression run is **146 checks in a fifth run**. Neither group is a test
count from the project's Gradle suite or JUnit XML. In particular, the ViewModel
harness does not replace Android lifecycle, Compose, the real recognizer/TTS engines,
or the project's JUnit configuration. The full Android manager and UI sources still
require the owner's Gradle build and tests.

## Source inventory — annotations, not executed totals

The current working tree contains **817 JVM `@Test` annotations** and **56
instrumented `@Test` annotations** (873 total). HEAD contained 794 JVM annotations;
the working-tree delta is 23 JVM annotations and no instrumented change. These
numbers are a source inventory only. They are not a claim that 817 tests executed,
passed, or were skipped.

## Owner verification — required commands and stop rule

Run from the repository root on **JDK 17 with the Android SDK**, using the current
working tree:

```powershell
.\gradlew :app:testDebugUnitTest --rerun-tasks
.\gradlew :app:connectedDebugAndroidTest
.\gradlew :app:lintDebug --rerun-tasks
.\gradlew :app:assembleRelease
```

The repeatable owner script [`verify-persian-phase1.ps1`](../verify-persian-phase1.ps1)
runs each task once.

Read exact totals from `app/build/test-results/testDebugUnitTest/*.xml` (or run
`.\test-report.ps1`). For an unchanged source tree, the comparison is **817 JVM
executed / 0 failures / 0 errors / 0 skipped** and **56 instrumented / 0 failures**.
**Any failure, any count drop, or any dropped test is a STOP condition.** Report the
XML totals and leave the status as `verification pending — owner run`; do not call
the change verified. The existing APKs under `artifacts/` are not evidence of a
build or pass for this working tree.

## Owner device protocol

Use the debug build and grant ARIA's existing microphone permission. Enable Debug
mode, open Debug settings, and select `fa-IR`. Confirm that the selector is disabled
during an active interaction and that the note still says TTS remains English.

Speak each line once per attempt and record the raw recognizer transcript without
correcting it. Also record whether recognition itself succeeded; a parser/card test
must not be presented as a successful recognition test when the platform returns an
error or no transcript.

```text
Volume: «صدا رو زیاد کن»
Volume: «صدا رو کم کن»
Silent: «گوشی رو سایلنت کن»
Flashlight: «چراغ قوه رو روشن کن»
Flashlight: «چراغ قوه رو خاموش کن»
App: «کروم رو باز کن»
Status: «ساعت چنده»
Status: «باتری چقدره»
Media: «آهنگ رو پخش کن»
Media: «آهنگ بعدی»
Numbers: «صدا رو سی و پنج درصد کن»
Consent without a gate: «بله»
Consent without a gate: «لغو»
```

For each ordinary command, check the raw transcript, parsed command, result card,
history row, and spoken reply separately. The card may be Persian; history, audit,
and TTS input must remain the exact existing English strings. For the two standalone
consent words, expect `Unknown`/no consented dispatch rather than a call or SMS
action.

The gate/choice answer contracts are JVM tests with controlled executors because the
Persian command set deliberately does not include call/SMS forms. On device, use an
actual ambiguous app-choice card when available to check that `لغو` dismisses it
without launching and that Persian numbers/labels are not silently accepted. Do not
claim an fa-IR call-gate device test from a synthetic English-parser fixture.

Repeat the fixed recognition list on A56 and A51 with Hey Google **OFF** and **ON**
where applicable, and record device, Android version, recognizer path, Hey Google
setting, raw transcript, and any terminal error. The earlier Phase A measurements
are not a substitute for this run.

## Follow-up boundary

Persian app-choice numbers/labels, Persian TTS, broader call/SMS parsing, persisted
language preferences, and release-language UI are not included. They require a new
scope decision and fresh device evidence; they are not silently deferred as completed
support.
