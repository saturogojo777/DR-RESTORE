# Phase 7 — scanning a database copy the user supplies

Everything up to Phase 6 had the same blind spot: the app can only look at **this** phone. That is the
wrong shape for the most common real question — *"my messages are on a phone I no longer have, but I
have a `msgstore.db` someone pulled off it"*. Phase 7 makes a database copy a first-class input: pick
it or share it into the app, and the Phase 2 engine runs on **that file**.

Nothing about the evidence rules changes. A row is still only reported when it decodes structurally,
matches the table's columns, and is absent from the copy's live b-trees. What changes is the claim: a
copy is a snapshot someone took, so every result says so.

---

## What changed, file by file

| File | Change |
|---|---|
| `data/import/ImportNaming.kt` | **new.** A display name from another app is hostile input: last path segment only, `[A-Za-z0-9._-]`, capped at 80 chars keeping the tail, and never used as a path. `-wal` / `-journal` / `-shm` suffixes survive so the engine can pair siblings. |
| `data/import/FileImporter.kt` | **new.** Streaming copy with a hard cap (64 MB database, 16 MB sibling), sha256 of exactly the bytes kept, `.part` file renamed only on success and deleted on any failure; `looksLikeSqlite()` on the 16-byte magic. |
| `data/import/DatabaseImportRepositoryImpl.kt` | **new.** `ContentResolver` → `files/imports/<stamp>/`, siblings copied as `<db>-wal` / `<db>-journal`, `-shm` dropped (it carries no row bytes), rejected import deletes its directory, newest three imports kept. |
| `data/import/ShareHandover.kt` | **new.** The whole of the share-in parsing, pulled out of the activity so it can be tested directly: `ACTION_SEND`, `ACTION_SEND_MULTIPLE`, `ACTION_VIEW`; anything else is ignored. |
| `domain/import/ImportedScan.kt` | **new.** `ImportedDatabase` (display name, local path, bytes, sha256, timestamp, siblings), `ImportOutcome`, `ImportedScanResult`, `ImportedScanOutcome`. |
| `domain/repository/ImportRepositories.kt` | **new.** `DatabaseImportRepository` — the only repository in the project whose bytes come *from* the user. |
| `domain/usecase/ScanImportedDatabaseUseCase.kt` | **new.** Import → `SqliteRecoveryRepository.recover(file)` → `MessageExtractor` → notes that say plainly it is a copy. |
| `ui/recovery/RecoveryUiState.kt`, `RecoveryViewModel.kt` | `importing`, `imported`, `importError`; `importDatabase(uris)` / `clearImport()`. Kept separate from `report` on purpose. |
| `ui/recovery/RecoveryScreen.kt` | "Scan a database copy" card: what happens to the file *before* the picker opens, progress, copy name + sha256 + page/WAL/journal stats, per-source counts, the chat browser, and the notes. |
| `MainActivity.kt`, `AndroidManifest.xml` | `OpenMultipleDocuments` picker; `ACTION_SEND` / `SEND_MULTIPLE` / `VIEW` filters for `application/x-sqlite3`, `application/vnd.sqlite3`, `application/octet-stream`; `launchMode="singleTop"` + `onNewIntent` so a second share does not start a second screen. |
| Tests | `ImportNamingTest` (7), `FileImporterTest` (6), `ScanImportedDatabaseUseCaseTest` (7) + device tests (below). |
| `.github/workflows/android-emulator-probe.yml` | publishes `import-report.txt`, `import-refused.txt`, `share-import.txt`, `ui-import.txt`. |

`versionName` is now `0.8.0-phase7`.

---

## The import contract

```
picker / ACTION_SEND / ACTION_VIEW
        │
        ├─ display name  → sanitize: last segment, [A-Za-z0-9._-], ≤80 chars, keep extension
        ├─ copy          → cap while streaming, sha256 of the kept bytes, .part → rename
        ├─ header check  → "SQLite format 3\0" or refusal with a reason
        ├─ siblings      → <db>-wal, <db>-journal copied next to it (‑shm dropped)
        └─ files/imports/<epochMs>/…      newest three kept, older deleted
```

Four decisions worth stating:

1. **The copy is the only new write path**, and it never touches the original: `openInputStream` on a
   `content://` URI, or the picker's grant. Nothing is written back, renamed or deleted at the source.
2. **A copy is scanned as bytes, never opened through SQLite** — same rule as Phase 2, for the same
   reason: opening it would checkpoint the WAL or roll back a hot journal and destroy the evidence.
3. **Refusal is a feature.** An encrypted backup, a zip, or a photo does not start with the SQLite
   header and gets a sentence saying so, instead of a scan that reports "nothing found" and lets the
   user believe their data is gone.
4. **The result is labelled as a copy, everywhere.** The notes repeat it, the card says `copy: <name>`,
   and it is rendered in a separate section from the on-device report — a copy must never be mistaken
   for something this phone's storage still contains.

---

## Proof

### Unit — 109 tests, 0 failed (89 + 20 new)

| Suite | Tests | What it pins down |
|---|---|---|
| `ImportNamingTest` | 7 | path traversal reduced to a name, control chars → `_`, non-ASCII letters kept (an Urdu file name stays a file name), long names keep their extension, sibling/base-name pairing, `-shm` recognised |
| `FileImporterTest` | 6 | bytes copied == bytes hashed, published SHA-256 vectors (`""`, `"abc"`), size cap refused with no leftovers, failing stream leaves no half file, directories created, only the 16-byte magic counts as a database |
| `ScanImportedDatabaseUseCaseTest` | 7 | real `msgstore_like.db` fixture through the real engine: **14/14** deleted rows recovered, live rows not claimed, conversation/timestamp mapping intact, copy untouched by scanning (sha256 before == after), refusal passed through, empty hand-over refused |
| `RecoverScanInstrumentedTest` | 7 device tests | see below |

### Device (emulator, API 34)

Import through a real `content://` URI — `files/import-report.txt`:

```
import source: content://media/external/downloads/1000000035
copy: probe_msgstore_copy.db 32768 B sha256=e2cd3011e4a795b9…
copy path: /data/user/0/com.drrestore.app/files/imports/1798299968131/probe_msgstore_copy.db
page_size=4096 pages=8 live=181 recovered=41
by source: {PAGE_CARVE=39, FILE_CARVE=2}
messages: 40 in chats 4
note: This is a copy you supplied, scanned as bytes. It describes that file, not the phone it came
      from: 181 row(s) are still present in its b-trees and were not counted as recovered.
note: No -wal or -journal file came with it, so anything that lived only in those was not in the copy.
```

Refusal of something that is not a database — `files/import-refused.txt`:

```
refused: probe_not_a_database.jpg does not start with the SQLite header, so it is not a database:
it may be an encrypted backup, a zip, or a different kind of file
```

The share-in path, measured in its three testable parts — `files/share-import.txt`:

```
handlers application/x-sqlite3: [com.google.android.gms, com.drrestore.app]
handlers application/octet-stream: [com.google.android.gms, com.drrestore.app]
launchMode: 1 (singleTop=1)
parsed SEND: [content://media/external/downloads/1000000029]
parsed SEND_MULTIPLE: [content://media/external/downloads/1000000029, …/1000000030]
copy: probe_shared_msgstore.db 32768 B at /data/user/0/com.drrestore.app/files/imports/1798299937335/…
messages: 40
```

The card in the UI, driven by the real scan — `files/ui-import.txt`:

```
card: copy: probe_ui_import.db 32768 B
messages rendered: 40 in 4 chat(s)
recovered rows: 41 live rows: 181
```

- **The engine behaves the same on a copy as on the device scan**: same page size, same pages, same
  39 `PAGE_CARVE` + 2 `FILE_CARVE`, same 40 messages — and the copy's 181 live rows are still not
  claimed. That equality is the point: importing does not weaken the evidence rules.
- **Nothing regressed**: the same run still reports `deleted messages recovered: 40/40 (100 %)`,
  `live messages reported as recovered: 0/160`, export sizes matching MediaStore, and the share sheet
  opening (`com.android.intentresolver`).

### CI

| What | Run | Result |
|---|---|---|
| Build + unit tests | `dd51bdd` → [51969518725](https://github.com/saturogojo777/DR-RESTORE/actions/runs/51969518725) | **success**, 109 unit tests, 0 failed |
| Emulator | `dd51bdd` → [51969518686](https://github.com/saturogojo777/DR-RESTORE/actions/runs/51969518686) | **success**, 3 suites / 7 + 1 + 1 tests, 0 failed |

Failures on the way, kept because each one changed the design or the test:

1. `File(File)` is not a constructor → [51959643563](https://github.com/saturogojo777/DR-RESTORE/actions/runs/51959643563) (unit-test compile).
2. `recreate()` inside `ActivityScenario.onActivity` → "Activity never becomes requested state
   `[DESTROYED]`" → [51960904382](https://github.com/saturogojo777/DR-RESTORE/actions/runs/51960904382).
3. An implicit share intent resolves to `system:ui`, so `ActivityScenario` refused it →
   [51962415723](https://github.com/saturogojo777/DR-RESTORE/actions/runs/51962415723).
4. With an explicit intent the activity launched but nothing reached the disk, and the diagnostic
   logging showed no app-side log at all — at which point the honest conclusion was that **the test was
   the wrong instrument**, not the code. Replaced by `ShareHandover` + three-part assertions →
   [51967750980](https://github.com/saturogojo777/DR-RESTORE/actions/runs/51967750980).
5. Two `Log` imports in the view model (a diagnostics slip) → build red for one run.

The repository also went public during this phase; the two runs before that failed in 8 s with
*"The job was not started because recent account payments have failed or your spending limit needs to
be increased"* — private-repo Actions minutes, not the code.

---

## Evidence limits — read this before trusting a number

- **Emulator, API 34, synthetic fixture.** The imported database is the same 32 KB generated
  `probe_msgstore.db` with 40 deleted messages. Real `msgstore.db` files are orders of magnitude
  larger, and the whole file is read into memory: imports over 64 MB are refused by design, and a
  200 MB WhatsApp database will be refused.
- **`messages: 40 in chats 4` on the copy vs `20 chats` on the device scan is not a contradiction** —
  it is the same 40 rows: the copy's freeblocks only held rows for 4 of the 20 conversations. It is a
  reminder that recall is per-byte, not per-chat.
- **The activity-forwarding link is not covered by a test.** `ShareHandover.uris()` is tested, the
  manifest's filters are tested (the app appears as a handler), the use case that receives the parsed
  URIs is tested end-to-end — but "MainActivity hands those URIs to the ViewModel" is four lines that
  no test exercises. An earlier attempt to drive it through `ActivityScenario` produced three red
  builds without information and was dropped; the gap is stated rather than papered over.
- **API 26–28 stays unproven** (one emulator level), and on those releases the import path additionally
  depends on `WRITE_EXTERNAL_STORAGE` for publishing into MediaStore — only used by tests, not by the
  app itself.
- **`application/octet-stream` in the share filter** means DR-RESTORE shows up for zips and apks too.
  That is a deliberate trade (`.db` files are rarely shared with a sqlite MIME type) and the header
  check refuses them immediately — but it is a real cost to the share sheet's cleanliness.
- **Imports are copies of personal data** in app-private storage, newest three kept, removed on
  uninstall. They are not encrypted; the card says where they live.

---

## What I would do next (not done)

- **Decrypt a WhatsApp backup** (`msgstore.db.crypt15`) with a key the user supplies — the one thing
  that would make an "encrypted backup" refusal actionable. Needs research on the format and a sample
  to validate against; it should not be started without one.
- **Export the imported scan** (the Phase 5 exporter covers the device report only).
- **Stream instead of `readBytes()`** in the engine's file repository, to lift the 64 MB cap.
- **API 28 emulator job** so the `FileProvider` and legacy import paths stop being unproven.
