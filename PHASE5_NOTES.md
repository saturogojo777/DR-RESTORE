# Phase 5 — getting the report out of the app

Phase 4 made the recovered data readable *inside* the app. That is useless the moment the user wants
to keep it, mail it to themselves, or hand it to someone who is helping them. Phase 5 adds the export:
**TEXT / JSON / CSV**, written where the user can find it with a file manager, with the destination and
the byte count shown on screen afterwards.

Everything below was measured on the emulator run quoted at the end. Nothing is asserted from
inspection alone.

---

## What changed, file by file

| File | Change |
|---|---|
| `domain/export/RecoveryExporter.kt` | **new.** `ExportFormat` (extension, MIME type, button label) and `render(report, format, zone)`. Hand-rolled text, JSON and CSV writers. Deterministic: the same report produces the same bytes. |
| `domain/export/ExportModels.kt` | **new.** `ExportResult(format, uri, displayPath, bytes, generatedAtEpochMs)` and its one-line `summary` (`Text report: 4772 B → Download/DR-Restore/dr-restore-….txt`). |
| `domain/repository/RecoveryRepositories.kt` | `RecoveryExportRepository` — one suspend `export(report, format)`. |
| `data/export/RecoveryExportRepositoryImpl.kt` | **new.** The only place in the app that writes. API 29+: `MediaStore.Downloads` under `Download/DR-Restore`, `IS_PENDING` 1→0, pending row deleted if the write fails. API 26–28: `getExternalFilesDir()/exports` plus a `FileProvider`. |
| `res/xml/export_paths.xml`, `AndroidManifest.xml` | `<provider>` `${applicationId}.exports`, `exported="false"`, `grantUriPermissions="true"`, one `<external-files-path>` — nothing else is shared. |
| `ui/recovery/RecoveryUiState.kt` | `exporting: ExportFormat?`, `lastExport: ExportResult?`, `exportError: String?`. (No Phase 4 field was removed; the diff is purely additive.) |
| `ui/recovery/RecoveryViewModel.kt` | `export(format)`: ignored while another export runs, re-reads `state.report` so the file matches what is on screen, surfaces the failure message instead of swallowing it. |
| `ui/recovery/RecoveryScreen.kt` | Export card above the report body: three buttons, a spinner with "writing …", then `saved: <format>: <bytes> B → <path>` plus the URI in monospace, or `export failed: …`. |
| `MainActivity.kt` | wires `onExport = viewModel::export`. |
| `domain/export/RecoveryExporterTest.kt` | **new.** 8 unit tests (below). |
| `RecoverScanInstrumentedTest.kt` | two new device checks (below); the Compose test now also taps the export button. |
| `android-emulator-probe.yml` | pulls `files/export-report.txt` and prints it in the run summary. |

`versionName` is now `0.6.0-phase5`.

---

## Format contract

| Format | Extension / MIME | Contains | Time |
|---|---|---|---|
| Text | `.txt` / `text/plain` | totals, images (sha256, offset, dimensions, source path), chats with every message, databases (page size, pages, WAL frames, journal pages, rows per source, `secure_delete` suspicion), skipped files **with reasons**, and a LIMITS section | device zone, labelled |
| JSON | `.json` / `application/json` | `scan`, `totals`, `images[]`, `threads[].messages[]`, `databases[]`, `skipped[]`, `notes[]` | `timestamp_utc` **and** raw `timestamp_ms` |
| CSV | `.csv` / `text/csv` | header `platform,conversation,timestamp_iso,timestamp_ms,body,table,source`, one row per message | UTC ISO + raw epoch ms |

Three decisions worth stating:

1. **CSV is the messages table, not the whole report.** It is named `CSV (messages)` on the button so
   nobody expects the database rows or the limits section in it; those live in the text and JSON
   exports.
2. **Escaping is written by hand because the input is arbitrary.** A recovered body can contain a
   comma, a quote, a newline and a control character — all four are produced by real apps. JSON escapes
   `"` `\` `\n` `\r` `\t` and everything below `0x20` as `\uXXXX`; CSV follows RFC 4180 (quote the field,
   double the quotes). Undated rows carry an empty timestamp in CSV and `null` in JSON — never `0`.
3. **No serialization library.** The report is a handful of fields; a hand-written writer keeps the
   dependency list and the apk unchanged and makes "what exactly is written" reviewable in one file.

---

## Where the file goes

```
Android 10+   MediaStore.Downloads        Download/DR-Restore/dr-restore-yyyyMMdd-HHmmss.<ext>
                                    uri  content://media/external/downloads/<id>
Android 8-9   getExternalFilesDir()/exports   …/Android/data/com.drrestore.app/files/exports/…
                                    uri  content://com.drrestore.app.exports/exports/…
```

- The name is a UTC timestamp, so two scans never overwrite each other and the user can tell which
  export came from which scan.
- On API 29+ the row is inserted with `IS_PENDING = 1`, written through the content resolver, then
  published with `IS_PENDING = 0`. If the write throws, the pending row is deleted, so a half-written
  file does not appear in Downloads.
- The card shows the path **and** the content URI: the path is what the user looks for in a file
  manager, the URI is what a future share sheet will need.

---

## What the tests prove

### Unit (`RecoveryExporterTest`, 8 tests)

| Test | What it pins down |
|---|---|
| csv quotes commas quotes and newlines | `a,b` → `"a,b"`, `say "hi"` → `"say ""hi"""`, `\n` and `\r` quoted |
| csv has a header and exactly one row per message | header verbatim; two messages → two row starts even when a body contains a newline |
| json escapes quotes backslashes newlines and control characters | `"`→`\"`, `\`→`\\`, `\n`→`\n`, `\t`→`\t`, `\u0007`→`\u0007` |
| json carries the counts, images and messages | totals, sha256, offset, page size, skip reason, UTC timestamp; braces and brackets balance |
| text report states the totals, the evidence and the limits | every section present, skipped file lists its reason, page size and sha256 visible |
| an empty report renders in every format without inventing anything | `(none)`, `"message_count": 0`, empty `images[]`, CSV = header only, no "WhatsApp" |
| the same report always renders the same bytes | renders twice, byte-identical, all formats |
| a message without a timestamp keeps an empty timestamp in csv | `…,jid,,,no time,message,PAGE_CARVE` — empty, not `0` |

Unit total after Phase 5: **84 tests, 0 failed** (76 from Phases 1–4 + 8 new).

### Device (emulator, API 34, one seeded database with 40 deleted messages)

`files/export-report.txt` from the run:

```
TEXT: 4772 B -> Download/DR-Restore/dr-restore-20261226-063450.txt (content://media/external/downloads/1000000030)
JSON: 8226 B -> Download/DR-Restore/dr-restore-20261226-063450.json (content://media/external/downloads/1000000031)
CSV: 4447 B -> Download/DR-Restore/dr-restore-20261226-063450.csv (content://media/external/downloads/1000000032)
TEXT read back: 4772 B, 87 lines
JSON read back: 8226 B, 94 lines
CSV read back: 4447 B, 41 lines
csv rows: 40
json braces balanced: 47 pairs
MediaStore reports dr-restore-20261226-063450.csv = 4447 B
```

- **Every format wrote bytes, and only bytes it can read back.** Each file was reopened through the
  same `content://` URI the UI shows and decoded as UTF-8; the byte count from `readBytes()` equals the
  byte count in the on-screen summary, for all three.
- **The CSV has exactly the messages the report claimed.** 41 lines = 1 header + 40 rows, and the same
  scan reports `Messages (40) · WhatsApp 20 chats`; the bodies (`DRR-…`) and the source table are
  present, and the seeded database path appears in the text and JSON exports (where it is written) but
  not in the CSV (where it is not — by design).
- **MediaStore agrees about the size.** Querying `MediaStore.Downloads` for the export's display name
  returns a row whose `SIZE` column equals the reported byte count (4447 = 4447). The file is not just
  in our own bookkeeping.
- **The UI path works, not only the repository.** The Compose test taps the real *Text report* button
  on the real card and waits for the `saved:` line:

```
ui export: Text report: 4772 B → Download/DR-Restore/dr-restore-20261226-063435.txt
```

  It then asserts the card shows the format, the byte count and `Download/DR-Restore/dr-restore-…`, and
  that MediaStore lists that exact name. The UI-written file and the API-written file are the same size
  (4772 B both) with the same scan, which is what "the export is the report on screen" means.
- **Nothing else regressed.** `RecoverScanInstrumentedTest` still reports on the same seeded database:
  page size 4096, 8 pages, tables `android_metadata, chat, message`, live 181 / recovered 41
  (`PAGE_CARVE=39`, `FILE_CARVE=2`), **deleted 40/40 (100 %)**, **live claimed 0/160**.

### CI

| What | Run | Result |
|---|---|---|
| Build + unit tests | `9bc1b05` → [51906861956](https://github.com/saturogojo777/DR-RESTORE/actions/runs/51906861956) | **success**, 84 unit tests, 0 failed |
| Emulator | `9bc1b05` → [51907442841](https://github.com/saturogojo777/DR-RESTORE/actions/runs/51907442841) | **success**, 3 suites, 0 failed |

Two builds failed on the way here and both are worth recording, because they are the sort of thing a
review would have caught instantly and a compiler caught instead:

1. `RecoveryExporter` is an `object`; `RecoveryExporter()` is not a constructor call.
   `e: …RecoveryExportRepositoryImpl.kt:36:46 Unresolved reference 'RecoveryExporter'` → [51902939787](https://github.com/saturogojo777/DR-RESTORE/actions/runs/51902939787).
2. The device test called the suspend `export()` from a plain thread
   (`Suspend function 'export' can only be called from a coroutine`) → fixed with `runBlocking` inside
   the thread → [51906240108](https://github.com/saturogojo777/DR-RESTORE/actions/runs/51906240108).

---

## Evidence limits — read this before trusting a number

- **Emulator, not a phone.** API 34 (Android 14) emulator with a synthetic seeded database. API 26–28
  (the `FileProvider` branch) is **compiled but never executed**: the emulator workflow runs one API
  level. The branch is small and the code path is unit-adjacent, but it is untested on a device and
  should be treated as such.
- **The seeded database is written by the test**, on external storage, with `secure_delete=OFF` and
  `journal_mode=DELETE`. Real WhatsApp stores are thousands of pages, often on `Android/data` (still
  unreachable without root) and frequently with `secure_delete` on. 40/40 on this fixture is a
  measurement of the *engine*, not a promise about a real phone.
- **A 100 % recall on 40 rows is a small sample.** It says the pipeline loses nothing it should on this
  shape of data; it does not put a confidence interval on real devices.
- **The export writes personal data in plain text.** The card says so, in the app, before the first tap.
  There is no encryption in Phase 5 and none is implied.
- **Exported files are not cleaned up.** They stay in `Download/DR-Restore` until the user deletes them;
  the test leaves three files behind on the emulator, and uninstalling the app does **not** remove
  them on API 29+ (MediaStore owns them).

---

## What I would do next (not done)

- **Share sheet** (`ACTION_SEND` with the `FileProvider`/MediaStore URI) so the file can be mailed
  without a file manager; the URI is already carried in `ExportResult` for exactly this.
- **Legacy-branch test on API 28** — one more emulator matrix entry; the code exists but is unproven.
- **Encrypted export** (password → `EncryptedFile`) if a user asks for it; it changes the format contract
  and should not be bolted on silently.
