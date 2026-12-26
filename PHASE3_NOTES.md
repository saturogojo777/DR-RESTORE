# Phase 3 — image carving and message extraction

Phase 3 turns "there are leftover bytes" into the two things a user actually asks for: **photos** and
**messages**. Two new pipelines, plus a precision revision of the Phase 2 engine that the message
fixture forced.

Everything below is measured on fixtures in `app/src/test/resources/sqlite/` and on image streams
built byte by byte in the tests. No physical device, no real photo and no real WhatsApp database was
involved — see [Evidence limits](#evidence-limits) before quoting any number.

## 1. Image carving (`data/carve/ImageCarver.kt`)

The carver takes a byte stream and returns images it can *prove* are complete. Three kinds:

| Kind | Accepted when | Why the check matters |
|---|---|---|
| `JPEG` | `FF D8` … `FF D9` with a consistent marker chain: segment lengths inside the buffer, `SOS` entropy data scanned with `FF 00` stuffing and `FF D0..D7` restart markers | `FF D8 FF` appears in ordinary binary data. Only the full chain makes it a photo. |
| `JPEG_THUMBNAIL` | EXIF APP1 → TIFF header (`II`/`MM`, magic 42) → IFD0 → next-IFD → IFD1 → tags `0x0201` (`JPEGInterchangeFormat`) and `0x0202` (length), offsets relative to the TIFF header | The photo is gone but its preview sits inside a file that survived. This is the single most common real-world "deleted photo" residue. |
| `PNG` | 8-byte signature … chunk walk … `IEND`, with every chunk length inside the buffer | Same reason as JPEG: a signature is not an image. |

Rules that keep the output honest:

- `CarveLimits` — 16 MB per file, 1024 B minimum image, 64 images per file, 500 images per scan.
  A stream is skipped, never truncated into a fake image.
- images are deduplicated by **SHA-256 of the carved bytes**, both inside a file and across files
  (`ImageRecoveryRepositoryImpl`); a `.trashed-*` copy and a thumbnail-cache copy of the same bytes
  are one recovered photo.
- a carved image is reported at the offset of the bytes that produced it; a thumbnail is reported at
  the offset of the *JPEG that carries it*, because that is where a user or a forensic tool looks.
- dimensions are reported only when they were read from the stream (SOF for JPEG, IHDR for PNG);
  otherwise they stay `null` instead of being guessed.

Files are read only when `length <= maxFileBytes`; a 900 MB video is counted as skipped, never loaded
(`files over the size limit are skipped without being read`).

## 2. Message extraction (`domain/messages/MessageExtractor.kt`)

The engine reports raw rows; without a mapping a recovered WhatsApp row is just a list of strings. The
mapping is name-based, because the same data exists in several shapes across app versions:

| Field | Column names accepted |
|---|---|
| body | `data`, `body`, `text`, `message`, `caption`, `content` |
| conversation | `key_remote_jid`, `remote_jid`, `address`, `jid`, `chat`, `sender`, `number` |
| timestamp | `timestamp`, `date`, `date_sent`, `received_timestamp` |

- a row becomes a message **only** if it has a body column — `chat` and `message_media` rows stay
  plain recovered rows, so nothing is relabelled as a chat message by accident;
- SMS stores seconds, WhatsApp stores milliseconds: values in `1e9..1e10` are multiplied by 1000, so
  the UI has one unit;
- a body with more than 10 % non-printable characters is dropped as binary junk;
- identical `(table, conversation, body, timestamp)` triples are reported once, even when the same row
  was carved from a page and from a WAL frame.

The extractor lives in `domain/` because it is pure logic over domain models — the `data/` layer only
supplies rows.

## 3. Engine precision revision (forced by the message fixture)

A WhatsApp-shaped fixture (`msgstore_like.db`: `chat` 20 rows, `message` 100 rows, 14 deleted) exposed
three ways the Phase 2 carver produced *plausible but wrong* rows. All three are fixed, and the
false-claim count stayed at zero throughout:

1. **Page ownership.** A page that belongs to a b-tree may now only produce rows for *that* table.
   Leftover bytes on a `message` page were being read as `chat` rows (3-column schema, fits easily).
2. **One reading per offset.** At a given offset the most intact reading wins (`INTACT` before
   `RESYNC` before `RESYNC_NULL1`), so the same bytes cannot yield both the real row and a shifted
   misreading of it.
3. **Suppression rule.** A byte-carve row is suppressed only when **all** of its text values (≥ 4
   chars) still exist in a live row — not when any one of them does. A deleted message shares its
   `key_remote_jid` with live messages, so the old "any" rule would have suppressed every genuinely
   recovered message.
4. **Printability.** A carved row is accepted only when every text value is fully printable (no
   ISO control characters, ≤ 2048 chars). The previous rule tolerated 10 % control characters and a
   4 KB limit, which let *shifted readings* through: a record read one byte off its start still fits
   the schema, and its strings only differ by a control byte. This one was found by CI, not by the
   prototype, and reproduced exactly by re-running the prototype with the loose rule:
   `msgstore_like.db` 24 rows (14 real + 10 fragments) → **14**, `freelist.db` 70 → **66**.
   Cost: a deleted multi-line row whose body contains a raw newline is not carved. That trade is
   deliberate — a fragment presented as a message is worse than a missing one.

Measured effect on `msgstore_like.db`: extra non-ground-truth rows **95 → 0**, deleted messages
recovered **0/14 → 14/14**. No other fixture changed (still 0 extra rows except the six harmless
`freelist.db` artefacts documented in Phase 2, which are truncated text and are not scored as rows).

## Measured results

`python3 tools/prototype_recover.py` (prototype) and the Kotlin tests in
`SqliteRecoveryEngineTest` / `MessageExtractorTest` / `ImageCarverTest` /
`ImageRecoveryRepositoryImplTest`:

| Fixture | deleted | found | recall | false claims | extra rows |
|---|---|---|---|---|---|
| `freeblocks.db` | 100 | 100 | 100 % | 0 | 0 |
| `freelist.db` | 60 | 60 | 100 % | 0 | 6 (Phase 2, documented) |
| `wal_history.db` | 75 | 75 | 100 % | 0 | 0 |
| `journal_hot.db` | 50 | 35 | 70 % | 0 | 0 |
| `msgstore_like.db` (new) | 14 | 14 | 100 % | 0 | 0 |
| `single_delete.db` | 1 | 1 | 100 % | 0 | 0 |
| `secure_delete.db` | 30 | 0 | 0 % | 0 | 0 |

Carver behaviour, each case a test:

| Case | Result |
|---|---|
| JPEG buried in 200 B of junk | carved, offset 200, 640×480 |
| EXIF `IFD1` thumbnail inside a 4000×3000 JPEG | 2 images: full JPEG + 160×120 thumbnail, byte-identical to the source thumbnail |
| 4096 B of zeros with `FF D8 FF 13` at offset 100 | nothing claimed |
| same JPEG twice in one stream | 1 image (SHA-256 dedup) |
| same JPEG in two different files | 1 image (repository-level dedup) |
| 56 B JPEG with `minImageBytes = 4096` | nothing claimed |
| PNG 320×200 behind junk | carved with dimensions from IHDR |
| 10 distinct JPEGs, `maxImagesPerFile = 3` | 3 images, cap respected |
| 900 MB file with `maxFileBytes = 1 KB` | skipped, `filesScanned = 0`, never read |

## Where this shows up in the app

`Recover` tab (Phase 2b screen, extended):

- summary now also prints `images carved` (SHA-256 deduplicated) and `messages`;
- an **Images** section grouped by evidence: `carved JPEG`, `carved PNG`,
  `EXIF thumbnail (photo itself gone)` — size, offset, source path and the first 12 hex chars of the
  hash of every row;
- a **Messages** section with body, conversation, timestamp, table and the recovery source the row
  came from;
- notes explain *why* a count is zero: no candidate file was carved, N files were skipped, the image
  limit was hit, no message-shaped table was found.

Nothing is merged into a single "recovered N files" number: files, images, messages and database rows
stay four labelled lists.

## Build proof (Phase 3)

- code + engine revision + tests: commit `b13d87c` —
  <https://github.com/saturogojo777/DR-RESTORE/actions/runs/51822413037> (success):
  `assembleDebug` 3m 55s, `assembleDebugAndroidTest` 40s, `testDebugUnitTest` 35s,
  APK 10,499,673 B sha256 `30237461a261fa55fe0fcec236b7adacf4754debd81ffd46882c846be8bc5de1`

```
com.drrestore.app.ProbeVerdictEvaluatorTest: 9 tests, 0 failed
com.drrestore.app.data.carve.ImageCarverTest: 7 tests, 0 failed
com.drrestore.app.data.carve.ImageRecoveryRepositoryImplTest: 6 tests, 0 failed
com.drrestore.app.data.scan.FileRecoveryScannerTest: 6 tests, 0 failed
com.drrestore.app.data.sqlite.DatabaseDiscoveryTest: 6 tests, 0 failed
com.drrestore.app.data.sqlite.SqliteFormatTest: 7 tests, 0 failed
com.drrestore.app.data.sqlite.SqliteRecoveryEngineTest: 7 tests, 0 failed
com.drrestore.app.domain.messages.MessageExtractorTest: 9 tests, 0 failed
com.drrestore.app.domain.usecase.RunRecoveryScanUseCaseTest: 5 tests, 0 failed
unit tests total: 62, failed: 0
```

- device validation + docs: commit `1c30aff` —
  <https://github.com/saturogojo777/DR-RESTORE/actions/runs/51890128822> (success):
  `assembleDebug` 3m 14s, `assembleDebugAndroidTest` 43s, `testDebugUnitTest` 30s,
  62 tests / 0 failed, APK 10,499,896 B sha256
  `ce5ac2260af8f7aa287896e4d4294557cf63db5442773fa2c39aef25b4dc4785`;
  emulator run <https://github.com/saturogojo777/DR-RESTORE/actions/runs/51887711457> (success,
  3 suites, 0 failed)

Five earlier red runs (compile: TIFF offsets typed as `Long`; test helper vararg ordering; then three
test-only failures) are what produced points 3 and 4 above — the engine changed because CI measured
something the prototype had hidden, not because the tests were relaxed.

## Device validation (emulator, API 34)

`app/src/androidTest/.../RecoverScanInstrumentedTest.kt` seeds a deleted WhatsApp-shaped database and
a photo renamed into MediaStore's trash, then runs the **production** use case over shared storage.
Emulator run <https://github.com/saturogojo777/DR-RESTORE/actions/runs/51887711457> (success,
commit `11f7397`), device `sdk_gphone64_x86_64 / Android 14 (API 34)`:

| What | Measured on the emulator |
|---|---|
| Database written by Android's own SQLite | **pageSize 4096**, 8 pages, tables `[android_metadata, chat, message]` |
| Deleted messages (200 rows, 40 deleted, `secure_delete` off) | **40/40 recovered — 100 %** |
| Live messages reported as recovered | **0/160** |
| Rows by source | `PAGE_CARVE=39`, `FILE_CARVE=2` |
| Seeded JPEG in `.trashed-*`, also copied into `.thumbnails` | **1** carved image, 320×240, sha256 `a229a27d54b2…`, 55,482 B |
| Files carved / skipped / bytes read | 7 / 0 / 112,594 B |
| Scan duration | 1,337 ms |

The Recover screen itself is asserted through Compose semantics: the screen is rendered with the
report that the device produced, and `performScrollTo()` + `assertIsDisplayed()` confirm the
`Images (1)` and `Messages (40)` sections, one carved-image row (matching the seeded SHA-256) and one
message row are reachable and visible.

This closes the 4096-byte-page question left open in Phase 2: the engine parses the page size from the
header and recovers from pages Android wrote, not only from generated 1024-byte fixtures.

Two failures on the way, both fixed rather than papered over: UiAutomator text search never saw the
below-the-fold sections (replaced with Compose semantics), and the emulator workflow swallowed
instrumented failures (`gradle | tail || true`), so a red test still produced a green job. `capture()`
now records `There was N failure(s)` and `BUILD FAILED`, the log is committed first, and the job then
exits 1.

## Evidence limits

- Databases: generated fixtures (`tools/make_fixtures.py`, 1024-byte pages) **plus** one database
  written by Android's SQLite on an emulator (4096-byte pages). Images: byte-built test streams plus
  one real `Bitmap`-compressed JPEG on the emulator.
- **No physical device and no real `msgstore.db`.** The emulator has a nearly empty sdcard, so the
  scan budgets (150k entries / 25 s / 6 databases) were never stressed; a real phone with 30k photos
  is a different test.
- The seeded photo was never actually deleted through MediaStore — it was renamed to the trash-name
  pattern, which is the state a trashed photo is in. What MediaStore does to the bytes afterwards
  (ext4/f2fs allocation, block discard) is not modelled by an emulator file on the sdcard.
- WhatsApp's real schema is wider than the fixture (`message_media`, `messages_quotes`,
  `message_add_on`, …). Rows from those tables are recovered as rows, but only name-mapped into
  messages when they carry one of the body columns above.
- EXIF is read by hand, so only the common case is covered: TIFF header present, `IFD0 → IFD1`, tags
  `0x0201`/`0x0202` inline. Maker-notes and multi-IFD chains are not interpreted.
- Carving reports bytes, not intent: an intact JPEG found in a thumbnail cache may be a *cache* of a
  live photo. The evidence label says where it came from; the app does not claim it was deleted.

## Reproduce

```bash
python3 tools/make_fixtures.py       # 7 fixtures + ground truth, incl. msgstore_like.db
python3 tools/prototype_recover.py   # recall table above
./gradlew testDebugUnitTest          # Kotlin parity: same numbers asserted
```
