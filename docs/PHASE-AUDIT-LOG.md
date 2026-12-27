# PHASE AUDIT LOG — ARIA's own decision record (v1)

**Verification: COMPLETE — owner, 2026-12-28, JDK 17, Samsung SM-A566B / Android 17.**
Owner verification at `b48a71a869ed6789cd54881e3412b0fee20542eb` records **771 JVM executed /
0 failures / 0 errors / 0 skipped** from JUnit XML (timestamps **00:08:51**, same run),
instrumented **56/56**, and `lintDebug` / `assembleRelease` **BUILD SUCCESSFUL**. The count rose
from **743 to 771**, exactly the **28 new Audit Log tests**. The device script in §8 has
**not been run**.

## 1. Purpose and security boundary

This is a small, app-private record of **decisions and dispatch attempts made by ARIA
itself**. It is not a security monitor, an OS audit trail, a permission monitor, or a
network monitor. It proves nothing about other apps, other users, or activity outside
ARIA's sandbox.

The record intentionally uses facts already available at the decision point. It does not
observe other packages, installed-app inventories, permissions, network traffic, audio
buffers, or files outside ARIA's app-private directory. No new permission, network client,
background service, scheduled work, or export/share feature is introduced in v1.

Transcripts and user-facing result/prompt messages are sensitive. A raw command can contain
a contact name, a destination, or other personal text; a prompt/result message can also
contain resolved contact or app details. Treat the file as sensitive as the transcript that
produced it.

## 2. Storage and crash recovery

### Files

| File | Contents | Privacy treatment |
|---|---|---|
| `files/audit.jsonl` | One UTF-8 JSON object per line; the audit record | App-private; excluded from backup and device transfer |
| `files/audit.jsonl.tmp` | Complete temporary file used only for capped rotation | Excluded from backup and device transfer |
| `files/audit.jsonl.lock` | Stable file lock and an eight-byte high-water id; no transcript or decision data | Excluded from backup and device transfer |

`history.json` is not reused or modified by the audit adapter. Audit entries are never
added to history rows. `clearHistory()` remains a history operation and does not erase the
audit log.

### Why append-only JSONL

An ordinary decision appends one complete JSON object and a newline, flushes, and syncs the
file. It does not rewrite the whole history-like list on every command. Rotation is the
exception: at the named cap, the adapter writes the retained suffix and the new entry to the
temp file, syncs it, and replaces the target with a temp/atomic-move operation. The target
is never deleted first. Where atomic move is unsupported, the adapter uses a replacing move
without a delete-first window; that fallback is weaker for a power loss than an atomic move
and is not claimed to be crash-atomic.

A process death during an in-place append can leave a partial final line. On the next
append, only the bytes after the previous newline are truncated; earlier bytes are left
untouched. `load()` ignores malformed lines and retains earlier valid entries. A complete
final JSON object that survived without its newline is preserved and receives a separator
before the next object. Tail recovery uses byte offsets, not character counts, so a UTF-8
transcript before a truncated tail is not damaged.

### Monotonic ids across processes

Callers pass `id = 0`; the adapter assigns a positive id. A stable lock file serialises
cooperating processes (the in-process mutex alone would not do this). The lock file holds a
durable high-water mark, and the adapter also scans readable ids in the JSONL. The mark is
updated only after the JSONL write completes. Rotation retains the newest entries, reopen
uses the same allocator, and removing only the JSONL does not reset the high-water mark.
Thus two cooperating processes cannot allocate the same next id while the lock/high-water
files are preserved. External deletion or replacement of the lock/high-water file is outside
this v1 contract.

If the filesystem cannot provide the required lock or write, the append fails. The
A-10 `AuditRecorder` ordinary-failure boundary (reached through the ViewModel) swallows
that failure and continues the command, so an audit entry can be lost on a broken storage
volume; the command is not failed because of the audit.

## 3. Entry schema (schemaVersion 1)

| Field | Meaning |
|---|---|
| `id` | Positive, storage-assigned monotonic id |
| `timestampMillis` | Decision-point timestamp from the ViewModel's injectable clock |
| `event` | `COMMAND`, gate/choice lifecycle event, `SPEECH_FAILURE`, or `BOUNDARY_FAILURE` |
| `decision` | Derived gate/choice outcome: `NONE`, `OPENED`, `CONFIRMED`, `SELECTED`, `CANCELLED`, `TIMED_OUT`, or `SUPERSEDED` |
| `source` | `VOICE` or `TEXT` for the original command/interaction |
| `rawText` | Original final transcript or typed text; speech failures use the existing no-speech sentinel |
| `commandType` | Parsed stable command name, or `NO_COMMAND_YET` when no command was parsed |
| `resultType` | `SUCCESS`, `FAILURE`, `NOT_UNDERSTOOD`, `REJECTED`, `REQUIRES_PERMISSION`, `NEEDS_CONFIRMATION`, `NEEDS_CHOICE`, `NOT_SUPPORTED`, or `CANCELLED`; nullable when no result exists |
| `assurance` | `VERIFIED`, `REQUESTED`, or `HANDED_OFF` for a successful result; otherwise null |
| `sideEffectDispatched` | Attempt marker for entering the executor dispatch path for a command capable of a side effect; not proof of a downstream effect |
| `message` | Existing user-facing result/prompt/error sentence, when available |
| `decisionText` | Actual voice/typed gate or choice answer; null for a button, timeout, or lifecycle exit |
| `speechError` | Existing recogniser `SpeechError`, when applicable |
| `ttsError` | Existing `TtsError`, when a speech-output failure is associated with the entry |
| `boundaryContained` | True only for the A-08 contained recogniser-boundary failure path |

The writer also stores `schemaVersion: 1`. The reader accepts unknown fields and the legacy
`rawSpeech` key, ignores malformed rows, and recomputes the derived `decision` from `event`.

`sideEffectDispatched` deliberately means **ARIA entered the dispatch path**, not “another
app completed something.” Pre-dispatch permission, ambiguity, rejection, and unsupported
outcomes remain false. A cancellation after dispatch retains the attempt marker.

## 4. Decision-point coverage

The audit hooks are on the assistant's decision/dispatch path, not a second history-writing
path:

- parsed command result, including unknown/rejected/permission/unsupported outcomes;
- executor dispatch and cancellation, including cancellation after dispatch but before a
  result can be published;
- gate opened, confirmed, cancelled, timed out, and superseded;
- app choice opened, selected, cancelled, timed out, and superseded;
- ordinary recogniser speech failures and A-08 `BOUNDARY_FAILURE` events;
- TTS unavailable/speak failures, including the null-return fallback and synchronous-event
  deduplication;
- a settings permission retry as a separate decision after the original refusal;
- ViewModel cleanup of a still-open gate/choice as an audit-only cancellation, without a
  new history row.

For a normal result, emission is deliberately after the unchanged publish/speech call so a
synchronous TTS failure can be included in that command's entry. The execution/cancellation
guard is earlier and covers the §7 dispatched-then-cancelled case. Audit I/O is dispatched
to the existing I/O dispatcher and is never joined to the card or spoken reply. Duplicate
recognition suppression does not create another audit entry.

Deliberately not recorded: audio samples, partial recognition hypotheses, other apps'
actions, package inventories, permission/network observations, files outside the sandbox,
and automatic exports. No audit content is added to Logcat; the existing debug-only STT
logging gate is unchanged.

## 5. Retention and failure policy

Named defaults in `FileAuditLog.kt`:

- `MAX_AUDIT_ENTRIES = 1_000`
- `AUDIT_ROTATION_KEEP = 500`
- at the cap, rotation retains the newest 500 entries plus the new entry (501 retained).

This bounds growth and avoids whole-file rewrites on ordinary commands. The trade-off is
 deliberate loss of older audit evidence at rotation. An unbounded file would preserve more
evidence but grow forever and eventually make recovery/rotation expensive. Longer retention
or an explicit user export would be a separate phase; v1 intentionally omits export/share.

Ordinary audit read/write failures are swallowed at the `AuditRecorder` boundary like
`guardHistory`, so a read-only/full volume does not prevent a command, card, or spoken
reply. The ViewModel retains only the existing `guardAudit` compatibility delegate for
its JVM tests. `CancellationException` is rethrown rather than converted into a successful
audit write. Audit writes are fire-and-forget with respect to the UI.

## 6. Compatibility and additive behavior

- Production wires one application-owned `FileAuditLog` through the existing factory.
  `AuditLog.NO_OP` is only a source-compatibility default for older JVM fixtures.
- History rows, history ids (including A-12), wording, caps, parser, handlers, assurance
  mapping, gate/choice semantics, A-08 ordering, and A-11 ordering are not intentionally
  changed.
- `SpeechEvent.Failure` gains only a defaulted `boundaryContained` provenance field; the
  A-08 emitter sets it true and existing constructor calls remain valid.
- No dependency/version/applicationId/mirror change, UI redesign, new permission, background
  work, or release/tag operation is part of this phase.

## 7. Test matrix — owner-verified at `b48a71a`

| Required coverage | New test source |
|---|---|
| Dispatched-then-cancelled entry; no publish row | `AssistantViewModelAuditLogTest` |
| One command/one entry; suppressed repeat | `AssistantViewModelAuditLogTest` |
| Gate opened/confirmed/cancelled/timed-out/superseded | `AssistantViewModelAuditLogTest` |
| App choice opened/selected/cancelled/timed-out/superseded | `AssistantViewModelAuditLogTest` |
| A-08 boundary and ordinary speech failure | `AssistantViewModelAuditLogTest` |
| TTS failure propagation | `AssistantViewModelAuditLogTest` |
| Throwing audit write; cancellation rethrow | `AssistantViewModelAuditLogTest` |
| Slow append does not delay card/TTS | `AssistantViewModelAuditLogTest` |
| Settings retry and background/mute exits | `AssistantViewModelAuditLogTest` |
| A-12 history id/row regression | `AssistantViewModelAuditLogTest` |
| Escaped JSON, truncated tail, UTF-8 tail, missing newline | `FileAuditLogTest` |
| Cap/rotation ordering and id continuity | `FileAuditLogTest` |
| Backup/device-transfer XML assertions | `AuditBackupRulesTest` |

There are **28 new `@Test` annotations**: 20 ViewModel, 7 file-adapter, and 1 XML test.
The current source inventory is **771 JVM / 56 instrumented annotations**. The owner run at
`b48a71a869ed6789cd54881e3412b0fee20542eb` executed **771 JVM / 0 failures / 0 errors / 0
skipped** from JUnit XML (timestamps **00:08:51**, same run), with instrumented **56/56**.
The count rose from **743 to 771**, exactly these 28 tests; nothing dropped and no existing
test was edited.

Attempted command:

```text
bash ./gradlew :app:testDebugUnitTest --rerun-tasks
```

It stopped before Gradle with:

```text
ERROR: JAVA_HOME is not set and no 'java' command could be found in your PATH.
```

No local JUnit XML was produced in the authoring environment. The owner-reported JUnit XML
above is the result of record; the device script in §8 has **not been run**.

## 8. Owner device script

Use a debuggable build so `run-as` is available. These commands inspect ARIA's own file;
they do not inspect another app.

1. **Command.** Open ARIA's debug text input and submit `turn the volume up`. Confirm the
   existing card/history behavior, then run:

   ```text
   adb shell run-as com.example.aria cat files/audit.jsonl
   ```

   Look for one `COMMAND` object with `source=TEXT`, the raw typed text, parsed command
   type, result/assurance, and the dispatch marker. Confirm no audit row was appended to
   `history.json`.

2. **Gate cancellation.** Using a contact that resolves on the test device, open a call/SMS
   confirmation and tap **Cancel** (or say an explicit cancellation). Inspect the same file:
   `GATE_OPENED` is followed by `GATE_CANCELLED` (or the corresponding typed-answer event),
   with no confirmed dispatch. Verify that no call/SMS was placed.

3. **Force-stop/reopen and id continuity.** Force-stop and relaunch ARIA:

   ```text
   adb shell am force-stop com.example.aria
   # relaunch ARIA, execute another command
   adb shell run-as com.example.aria cat files/audit.jsonl
   ```

   Earlier JSONL objects remain readable, and the next id is greater than the previous
   high-water id. Check that existing history rows/ids are unchanged.

4. **Optional truncated-tail check.** With the app stopped, append an incomplete object as
   the debug user, then trigger another command and inspect the file:

```text
adb shell run-as com.example.aria sh <<'EOF'
printf '%s' '{"id":999999,"timestampMillis":' >> files/audit.jsonl
EOF
```

   The earlier valid objects must survive; the incomplete tail must not become an audit
   entry or cause a duplicate id.

5. **Privacy evidence.** Confirm `backup_rules.xml` excludes `audit.jsonl`,
   `audit.jsonl.tmp`, and `audit.jsonl.lock` under `full-backup-content`, and
   `data_extraction_rules.xml` excludes all three under both `cloud-backup` and
   `device-transfer`. The JVM XML test asserts the same source rules. Do not treat a
   `run-as` inspection as a cloud-backup test or as evidence about other apps.

## 9. A-10 step 1 — pure audit-emission coordinator

**Verification: PENDING — owner run.** This is a behavior-preserving extraction, not a new
audit feature or a new verification claim. The base is
`7c2ca4a522d1e97aae2f3e7897ab94994a7c91a2`; the PR head is recorded in the A-10 PR
description. `AssistantViewModel.kt` is **2651 → 2561 lines** by `wc -l` (a 90-line reduction).

### New seam

`app/src/main/java/com/example/aria/audit/AuditRecorder.kt` is Android-free and now owns:

- construction of result, cancellation, and already-known decision `AuditEntry` values,
  including the existing `id = 0` placeholder and every entry field;
- the per-entry `clockMillis()` read supplied by the ViewModel;
- audit-only command-type normalization, result-vocabulary mapping, assurance extraction,
  and side-effect-attempt derivation;
- the existing fire-and-forget guarded write: the `AuditLog.NO_OP` identity check,
  `CoroutineStart.UNDISPATCHED`, `NonCancellable`, the existing I/O dispatcher, the
  write mutex, ordinary-`Exception` swallowing, and `CancellationException` rethrow.

The ViewModel keeps `AuditContext`, active-TTS context, once-only result/cancellation
markers, dispatch/cancel guards, gate/choice state, publish/speech ordering, history rows,
and the A-12 allocator/companion high-water state. Its intent-named wrappers only pass the
facts and retain the existing `guardAudit` delegate for the unchanged JVM test seam. No join
was added to either the card or spoken-reply path.

The JSON writer still emits `schemaVersion: 1` in `FileAuditLog`. That value was not an
`AuditEntry` or ViewModel field, so it remains serializer-owned and the wire schema is
unchanged.

**Follow-up, deliberately unresolved:** whether constructing an entry eagerly before the
`AuditLog.NO_OP` check is necessary. A-10 step 1 preserves that ordering and does not change
it.

### Tests and owner run

**no existing test edited**. No new test file was added for this optional extraction step;
the source inventory remains **771 JVM / 56 instrumented** annotations. These are source
counts, not local run results. The earlier owner run at `b48a71a` does **not** verify A-10.

The owner must run from the repository root with JDK 17 and the Android SDK:

```powershell
.\gradlew :app:testDebugUnitTest --rerun-tasks
.\gradlew :app:connectedDebugAndroidTest
.\gradlew :app:lintDebug --rerun-tasks
.\gradlew :app:assembleRelease
```

Expected results are **771 or more JVM tests with zero failures**, **56 instrumented tests
with zero failures**, **zero lint errors**, and **BUILD SUCCESSFUL** for the release build.
No JDK/SDK was available in the authoring environment, so no local pass is claimed. The
Audit Log and A-12 device scripts also remain **not run**.
