# V1.2 Package 3 — Neutral Not-Understood UI and Truthful Version Footer

Package 3 makes the visible result match what ARIA actually did. An unrecognised request is neither a completed action nor a failure: no action was attempted, so the result is neutral.

## Result status contract

| Execution result | Assistant status | Card label | History pill |
| --- | --- | --- | --- |
| `Success` | `SUCCESS` | `COMPLETED` | `OK` |
| `NotUnderstood` | `NOT_UNDERSTOOD` | `NOT UNDERSTOOD` | `UNKNOWN` |
| `Rejected` | `REJECTED` | `NOT DONE` | `N/A` |
| Failure / unsupported / permission required | `ERROR` | `FAILED` | `FAIL` |

`NOT_UNDERSTOOD` uses the neutral text-secondary color, not the success green or failure red. It is a settled result: TTS start, finish, and failure events may update speech-related fields but must not repaint the card as `SPEAKING`, `SUCCESS`, or `ERROR`.

The `NotUnderstood` to `NOT_UNDERSTOOD` mapping is the owner-approved V1.2 behavior and supersedes V1.1's green `SUCCESS` mapping for newly created results.

## History compatibility and migration

History continues to serialize `AssistantStatus.name` and to fall back to `SUCCESS` when a stored enum name is unknown. There is **no data migration or rewrite**:

- Existing rows stored as `SUCCESS` remain `SUCCESS`, including historical `NotUnderstood` rows created by V1.1.
- Only `NotUnderstood` rows created after this change are stored as `NOT_UNDERSTOOD`.
- Loading history does not rewrite the file.

## Version and developer copy

The footer resource is `Version %1$s`; the screen supplies `BuildConfig.VERSION_NAME`. There is no hardcoded UI version and Package 3 does not bump the release version. The Developer sheet now says that ARIA runs supported commands and reports outcomes in text or speech when available; it no longer shows the obsolete Phase 3 claim that commands are not understood or executed.

## One-minute smoke check

1. Open ARIA. If speech output is available, leave **Speak replies** enabled.
2. Say **“make me a sandwich”** (or submit that text with Debug mode enabled). Confirm the card label is **NOT UNDERSTOOD**, its accent is neutral, and its history pill says **UNKNOWN**. It must not flash to `SPEAKING` or settle as `COMPLETED` when the spoken explanation starts or ends.
3. Look at the footer and confirm it reads **Version `<the installed app versionName>`**.
4. Open **Developer** and confirm its summary describes supported commands and current text/speech reporting; the old Phase 3 “not understood or executed yet” text must be absent.
5. Optionally try a supported command and confirm its existing success/error behavior is unchanged.

## Automated coverage added or updated

Coverage pins the `NotUnderstood` mapping and history row, TTS start/finish preservation, `hasResult`, neutral card color and label, the `UNKNOWN` history pill, dynamic footer formatting, truthful Developer copy, enum-name round-trip, and preservation of historical `SUCCESS` rows. The existing unknown-enum fallback remains pinned to `SUCCESS`.
