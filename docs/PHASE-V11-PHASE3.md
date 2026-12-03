# V1.1 Phase 3 — parser contract hardening

## Scope and status

Phase 3 implements only the five parser decisions recorded in `docs/PHASE-V11-AUDIT.md` §2 and §8. The rule parser remains deterministic, pure Kotlin, stateless, Android-free, and dependency-free. Unclear or incompletely parsed input stays `Unknown`; out-of-range volume values are refused and never clamped.

**Status: not compiled, not executed.** No build, test, device, or speech-recognition check was run.

No STT, media, on-device recognition, E1, string-resource, ViewModel, or action-handler code was changed. `TextNormalizer` behavior was left intact; D5 is pinned by regression tests only.

## Approved decisions and grammar

### D1 — bounded spoken volume numbers

A spoken number is accepted only when the complete amount matches this English grammar:

- `zero` through `nineteen`;
- `twenty`, `thirty`, `forty`, `fifty`, `sixty`, `seventy`, `eighty`, or `ninety`, optionally followed by `one` through `nine`;
- `one hundred`; or
- `one hundred and` followed by a value from one through ninety-nine.

In compact form: `0..19 | (20..90 by tens) [unit 1..9] | one hundred | one hundred and (1..99)`. The `and` is required above 100; `one hundred and zero`, `two hundred`, mixed digit/word amounts, and any unconsumed tail are not valid word-number parses. Such incomplete or unsupported word forms return `Unknown`, never a partial volume action.

A complete spoken amount has the same meaning as its digit equivalent. Values 0–100 produce `SetVolume(value, MEDIA)` unless a supported `ring`/`ringer` or `alarm` qualifier selects another stream; 101–199 produce `Rejected(VOLUME_OUT_OF_RANGE)`. Existing digits-only behavior remains, including `volume 25`. The exact refusal text remains **“Volume must be between 0 and 100 percent.”** No clamping is introduced.

Conventional volume phrases may place the complete amount after `volume`, with the existing optional `of` / `to` / `at`, `set` / `the`, and stream qualifiers; a final `percent` is also allowed. The word-number amount itself must be consumed in full.

### D2 — reversed percent-volume order

Only the complete utterance `<n> percent volume` or `set <n> percent volume` is added. `<n>` may be a supported digit or word number; the result targets `MEDIA`. Values outside 0–100 return the existing `VOLUME_OUT_OF_RANGE` rejection. Trailing text is not discarded or matched as a partial command.

### D3 — exact `normal mode`

The exact whole normalized utterance `normal mode` maps to `NormalRingMode`. The new rule is not a substring rule; for example, `normal mode is better` remains `Unknown`.

### D4 — `find my location`

Keep the existing safe behavior: `find my location` is `Unknown`, not a literal map search. No current-location action or permission behavior is added.

### D5 — comma-only open-vocabulary courtesy stripping

Keep the existing boundary rule: open-vocabulary entities retain trailing courtesy without a comma and may strip it when comma-marked. Thus `find Starbucks please` retains `please`, while `find Starbucks, please` yields `Starbucks`. `play Please Please Please` keeps the complete title. Closed-vocabulary app-name courtesy handling remains unchanged and is separately pinned.

## Regression tests

New tests are in `app/src/test/java/com/example/aria/command/Phase3ParserDecisionTest.kt`:

- **D1 positives/parity:** explicit `volume zero`, `volume thirty`, `volume thirty five`, `volume twenty five`, `volume one hundred`, `volume 25`, `set volume to thirty five`, and ring-stream selection; a generated table checks every word number 0–199 against its digit equivalent.
- **D1 refusal/negative:** `volume one hundred and one` and `volume one hundred and twenty` match their digit-form refusals and exact existing wording; `volume 2 five`, `volume thirty five extra`, `volume one hundred and zero`, `volume one hundred and`, and `volume two hundred` are `Unknown`.
- **D2 positives/refusals:** `50 percent volume`, `set 50 percent volume`, `fifty percent volume`, and `set one hundred percent volume`; 101 and 120 are refused without clamping.
- **D2 negative:** `50 percent volume please turn on wifi` and `50 percent volume extra` are `Unknown`, not partial `SetVolume` commands.
- **D3:** exact `normal mode` is `NormalRingMode`; `normal mode is better` is `Unknown`.
- **D4:** `find my location` is exactly `Unknown` with its raw utterance preserved, hence cannot become a map-search command.
- **D5:** `play Please Please Please` preserves the title; the `find Starbucks please` / `find Starbucks, please` pair pins the comma boundary; `open chrome please` confirms app-name handling stays separate.

No existing test method was removed, and no unrelated expectation was weakened. The former digits-only word-number test in `RuleBasedCommandParserTest.kt` was revised to assert the newly approved D1 outputs while retaining malformed/partial-input `Unknown` checks. The baseline of 403 JVM test methods is preserved; 10 new methods bring `app/src/test` to 413 `@Test` methods by static annotation count. This is a source count only, not a test run.

## Typed and spoken spot-check matrix

These examples are the owner-facing manual check list. The typed column is covered by the parser regression test where noted. Speech recognition and device behavior were not checked; for spoken trials, verify the transcript first, then compare its parser result.

| Typed input | Spoken phrase / expected transcript | Expected parser result | Check status |
|---|---|---|---|
| `volume zero` | “volume zero” | `SetVolume(0, MEDIA)` | Parser case added; speech/device check not run |
| `volume thirty five` | “volume thirty five” | `SetVolume(35, MEDIA)` | Parser case added; speech/device check not run |
| `volume one hundred and one` | “volume one hundred and one” | `Rejected(VOLUME_OUT_OF_RANGE)` | Parser case added; speech/device check not run |
| `50 percent volume` | “fifty percent volume” | `SetVolume(50, MEDIA)` | Parser case added; speech/device check not run |
| `normal mode` | “normal mode” | `NormalRingMode` | Parser case added; speech/device check not run |
| `find my location` | “find my location” | `Unknown`; no map action | Parser case added; speech/device check not run |
| `play Please Please Please` | “play Please Please Please” | `PlayMusic("Please Please Please")` | Parser case added; speech/device check not run |

The negative typed cases `normal mode is better` and `50 percent volume please turn on wifi` are also pinned as `Unknown` in the regression test.
