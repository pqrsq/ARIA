# V1.3 Package 3 — Quick notes

## Scope and storage

ARIA can save a short note and read the latest saved notes. The parser recognizes intent and preserves the note remainder; `NoteActionHandler` owns the use of the `NoteStore` port. `NoteEntry` and the handler are pure Kotlin. The Android adapter, `FileNoteStore`, stores notes in the app-private `filesDir/notes.json` file using the platform `org.json` API. No storage permission or new dependency is needed.

The JSON root is an array. The app-private file and its temporary sibling are excluded from cloud backup and device transfer, consistent with the existing local-only history policy. Each entry has this schema:

```json
{
  "id": 1730000000000,
  "timestampMillis": 1730000000000,
  "text": "Buy milk and bread"
}
```

The id is seeded from the injected clock and disambiguated by a monotonic counter; `timestampMillis` is the injected clock value. Reads sort newest first by timestamp, then id. Loading does not rewrite or migrate the file. Missing or corrupt JSON is treated as an empty notes list, and malformed rows are skipped. Appends write a replacement JSON file through a temporary file.

## Utterance forms

Save-note prefixes:

- `note that X`
- `take a note X`
- `take a note: X`
- `remember that X`

The non-empty remainder is kept as spoken, including capitalization, punctuation, and ordinary conjunctions. An `and` in note text is not by itself a second command: `note that buy milk and bread` saves `buy milk and bread`. The existing compound-tail guard still rejects a recognizable second command: `note that call dad and turn off wifi` is `Rejected`, not a partial save; ARIA says `I can only handle one command at a time.`

Read-note phrases:

- `read my notes`
- `what are my notes`
- `read my notes back`

Bare `note` or `remember`, an empty remainder, and embedded phrasing such as `I note that buy milk` remain `Unknown`.

## Response wording

| Outcome | Exact response |
| --- | --- |
| Save succeeds | `Saved your note.` |
| Save fails | `Could not save your note.` |
| No notes | `You have no notes yet.` |
| One note | `You have 1 note. The latest three: 1. <text>` |
| Multiple notes | `You have N notes. The latest three: 1. <newest> 2. <next> 3. <third>` |

The list contains at most three entries, newest first; when fewer than three exist, only those entries are listed. Note text is read back verbatim.

## One-minute smoke check

Use text input so the check does not require microphone permission. Start with empty app data if you want the exact count below; otherwise the count includes notes already stored:

1. Enter `note that buy milk and bread`. Expect `Saved your note.`
2. Enter `remember that Call Alex tomorrow`. Expect `Saved your note.`
3. Enter `read my notes`. Expect `You have 2 notes. The latest three: 1. Call Alex tomorrow 2. buy milk and bread`.
4. Enter `note that call dad and turn off wifi`. Expect `I can only handle one command at a time.`; no note is saved.

**Delivery verification status:** this package was not compiled or executed. Run the project's normal build, unit tests, and instrumented tests before release.
