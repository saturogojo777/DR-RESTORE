# DR-RESTORE — Phase 0 Research

**Status:** research only. No app code, no Gradle project, no dependencies chosen yet.
**Scope:** non-root Android recovery of (a) deleted photos, (b) deleted SMS, (c) deleted WhatsApp messages.
**Target stack for later phases:** Kotlin, Jetpack Compose, `minSdk 26`, clean architecture (`ui / domain / data`).

**How this was gathered:** GitHub metadata was pulled live from the GitHub REST API on **2026-12-25**
(stars, license, last push are a snapshot from that day; they will drift). Format facts were read from the
SQLite file-format spec (sqlite.org), the Android `MediaStore` documentation, and AOSP MediaProvider
behaviour, then written up below in my own words. Every claim I could not verify from a primary source is
flagged **[unverified]** and listed in §5 so Phase 1 can test it instead of trusting it.

---

## 0. The honest baseline (read this first)

Before the repos and the internals: most "recover deleted data on Android" marketing is fiction on a
stock, non-rooted, modern device, and the research below only makes that clearer.

- Internal storage is **file-based encrypted (FBE)**. A deleted file's ciphertext blocks are useless without
  the per-file key, and the key is gone with the file. Even a perfect block-level carver would return noise.
- Flash storage **TRIMs** freed blocks, and the eMMC/UFS controller may erase or remap them at any time,
  independently of the OS. There is no "deleted block" to read.
- Apps cannot read `/data/data/<other app>/` without root, so the SQLite databases that actually hold SMS
  and WhatsApp messages are **not reachable in place**. `adb backup` no longer works for most apps
  (Android 12+ removes it for apps targeting 31+), and `run-as` needs a debuggable app.
- Therefore, a non-root on-device tool can only honestly do these things:
  1. **Surface what still exists but is hidden** — MediaStore trash items (Android 11+), vendor recycle bins,
     `.nomedia`/dot-folders, thumbnail leftovers, orphaned files missing from the media index.
  2. **Parse database/archive files the user supplies** — an exported `msgstore.db`, a `.crypt14/.crypt15`
     backup the user already has the key or password material for, an SMS XML export, a desktop-made `.img`.
  3. **Capture going forward** — a `NotificationListenerService` that stores message text as it appears in
     notifications, which is the only non-root route to "messages that were deleted after I installed this".
  4. **Analyse images the user hands us** by carving (JPEG/EXIF-thumbnail recovery from a dump, a `.thumbdata`
     blob, or an existing image file), not from raw flash.

This framing is the whole reason Phase 0 exists: the deliverable must be a tool that labels *how* each item
was recovered and never claims resurrection of overwritten blocks.

---

## 1. Prior art — 15 open-source repositories

Legend — **Last push** = `pushed_at` (best available proxy for "last updated"); **★** = stars;
**License** = SPDX id from the GitHub API (`—` means no license file, i.e. all rights reserved by default).

### A. On-device Android recovery apps (closest prior art to what we want to build)

| # | Repository | License | ★ | Last push | Architecture / approach (short) |
|---|---|---|---|---|---|
| 1 | [eslamfaisal/android-file-recovery](https://github.com/eslamfaisal/android-file-recovery) | MIT | 24 | 2026-09-19 | The most directly comparable project. Single-module Kotlin/Compose app already split as `data/` (`scan`, `recovery`, `permission`, `coil`), `domain/` (`model`, `repository`, `usecase`, `scan`) and `ui/` — i.e. the same clean-architecture shape we plan. Scans trash bins/vendor recycle folders/`.thumbnails`/hidden dirs, classifies each hit by source ("deleted" vs "hidden or cached"), and only ever *copies* files out. |
| 2 | [rmofficial/PhoenixRecover](https://github.com/rmofficial/PhoenixRecover) | MIT | 1 | 2026-11-23 | Compose UI + `engine/` Kotlin facade over a **C++17 native carver** (`app/src/main/cpp`, shipped as a prebuilt `arm64-v8a` `.so`, called via JNI). Deep scans for recycle bins/`LOST.DIR`/hidden media, plus signature carving from a raw `.img` and optional root `dd` imaging. Good reference for a carve-from-image pipeline and for keeping the carver off the UI thread. |
| 3 | [RohitWaghire/File-Recovery-Deep-Scan](https://github.com/RohitWaghire/File-Recovery-Deep-Scan) | MIT | 1 | 2026-06-21 | Small, tidy MVVM Compose app (`data/`, `ui/screens`, `viewmodel/`, Room) that scans caches, thumbnails and temp dirs. Useful as a minimal, readable skeleton — not as a recovery engine. |
| 4 | [jimale/WhatsDeleted](https://github.com/jimale/WhatsDeleted) | Apache-2.0 | 54 | 2026-09-27 | Kotlin app in the `data/`(Room + repository) / `di/`(Hilt) / `services/` / `ui/`(chat list, chat detail) layout. Its "recovery" is a `NotificationListenerService` that stores WhatsApp/Telegram/Signal notification payloads in a local DB so a later deletion can be diffed against what was seen. Closest thing to a real non-root WhatsApp strategy in this list. |
| 5 | [riyadmondol2006/UnsendVault](https://github.com/riyadmondol2006/UnsendVault) | Apache-2.0 | 12 | 2026-12-21 | Much more engineered variant of #4: `capture/` split into `adapter`/`engine`/`filter`/`parser`, Room `data/db`, retention policies, encrypted local storage, backup/restore, reply-from-notification. Shows how far a notification-capture pipeline can be pushed (per-app parsers are the crux). |

### B. Notification-listener apps and reference implementations (the WhatsApp/SMS angle)

| # | Repository | License | ★ | Last push | Architecture / approach (short) |
|---|---|---|---|---|---|
| 6 | [Alfio010/notification-listener-android](https://github.com/Alfio010/notification-listener-android) | **GPL-3.0** | 231 | 2026-10-22 | Mature "save all your notifications" app: `NotificationListenerService` → object store (**ObjectBox**, not Room) → activity/Fragment UI with a partial Compose layer. Great reference for service lifecycle, package filtering, and history/search UX — but GPL-3.0 is a hard constraint if we ever borrow code, so read for design only. |
| 7 | [Wimboro/NotificationListener](https://github.com/Wimboro/NotificationListener) | — (none) | 128 | 2025-10-16 | Compose + Room + Hilt + WorkManager app that captures notifications and can forward them to a **Node.js backend in the same repo** (`backend/`). Shows a clean `service/ → data/repository → ui/viewmodel` flow; no license file means we may not copy anything from it. |
| 8 | [ItsAzni/NotificationForwarder](https://github.com/ItsAzni/NotificationForwarder) | MIT | 43 | 2026-04-26 | Minimal MIT-licensed Compose/Room listener (`service/`, `filter` via settings, `network/` webhook, `worker/` retry queue). Best small, permissively licensed template for the listener plumbing (filtering, batching, retry) we would reuse conceptually. |
| 9 | [Chagall/notification-listener-service-example](https://github.com/Chagall/notification-listener-service-example) | MIT | 301 | 2021-03-20 | The canonical teaching sample (Java, Activity + `NotificationListenerService`, `onNotificationPosted/Removed`, extras unpacking). Old and single-activity, but the clearest explanation of `EXTRA_TITLE/TEXT/TEXT_LINES/BIG_TEXT` and of the `PendingIntent.contentIntent` unwrap used to open the source app. |

### C. SQLite/journal recovery engines (the "deleted SMS / WhatsApp rows" algorithm)

| # | Repository | License | ★ | Last push | Architecture / approach (short) |
|---|---|---|---|---|---|
| 10 | [pawlaszczyk/fqlite](https://github.com/pawlaszczyk/fqlite) | Apache-2.0 | 204 | 2026-12-23 | Java desktop Swing tool, the de-facto benchmark winner for deleted-record recovery. `src/fqlite/` is layered: `importer/`, `parser/` + `base/` (page-level SQLite format), `analyzer/`, `blob/`, `export/`, `headless/`, plus a newer `fqlite-mcp` module. Reads freelist pages, in-page freeblocks, WAL and rollback journals. Best algorithmic reference; too large/heavy to port wholesale to a phone. |
| 11 | [mattboyer/sqbrite](https://github.com/mattboyer/sqbrite) | MIT | 43 | 2022-03-20 | Small Python package (`src/` + `src/magic/`) implementing the format from scratch. Its trick: byte-wise regex "signatures" per known schema (`sqbrite.yaml`) to locate where a record header *would* start inside a freeblock, then decode backwards/forwards. Directly transferable idea for known schemas like `sms`/`message`. |
| 12 | [alitrack/undark](https://github.com/alitrack/undark) | — (NOASSERTION) | 80 | 2026-06-25 (archived) | Single-file C (`undark.c`, `varint.c`) that walks every b-tree page and dumps every record it can decode, deleted or live. Historically important and tiny enough to read in an afternoon, but archived, WAL-blind, UTF-8-only, and benchmarked at ~35% recall on deleted records. Cautionary tale on "scan all pages" shortcuts. |
| 13 | [DataDave-Dev/recoverkit](https://github.com/DataDave-Dev/recoverkit) | Apache-2.0 | 3 | 2026-08-05 | Python toolkit (`src/recoverkit/`) built around a "case bundle": hash-addressed recovered items, a `ledger.db` of every finding, a manifest recording tool versions, and a **provenance label per item**. Small codebase, big idea — the provenance model is exactly what our `domain` layer should encode. |

### D. Host-side / adjacent tools worth reading (not on-device, but reference material)

| # | Repository | License | ★ | Last push | Architecture / approach (short) |
|---|---|---|---|---|---|
| 14 | [andreas-mausch/whatsapp-viewer](https://github.com/andreas-mausch/whatsapp-viewer) | MIT | 1444 | 2023-08-28 | C++ Win32 desktop viewer for Android `msgstore.db` (incl. `crypt12`). Vendored AES/SQLite/rapidjson under `source/Libraries/`, chat UI under `source/Platforms/Win32`. Most useful as **schema documentation**: it reads real `message`, `chat`, `jid`, `message_media` tables, which is what a WhatsApp parser has to map. |
| 15 | [YuvrajRaghuvanshiS/WhatsApp-Key-Database-Extractor](https://github.com/YuvrajRaghuvanshiS/WhatsApp-Key-Database-Extractor) | MIT | 568 | 2023-08-28 | Python + bundled ADB/7zip binaries that used the old `adb backup` + APK-downgrade route to pull `key` and `msgstore.db.crypt12` from an unrooted phone. Effectively **dead on modern Android** (backup transport removed for apps targeting 31+), but it documents the encryption boundary and why the key file, not the `.crypt12`, is the real barrier. |

**Also looked at, excluded from the 15:** `MithranHarsha/Android-Forensic-Analysis-Toolkit` (NOASSERTION,
0★, Python, 2026-11-05 — strong ext4/f2fs + SQLite engine docs, desktop only),
`MrStPL-codes/android-photo-recovery-non-root` (MIT, 9★, 2021-05-01 — archived-style C++ extractor, messy),
`smkhurramkhan/Recover-Deleted-Messages-for-WhatsApp-Facebook` (no license, 14★, 2022-03-26 — notification
scraping, unlicensed), `seta49/android-trashed-media-recovery` (MIT, 0★, 2026-12-01 — adb scripts + notes on
the `.trashed-` naming, useful field notes), `MahmoudMabrok/Recover` (no license, 0★, 2026-12-16 — contains a
signature carver for JPEG/PNG/PDF/ZIP/MP4/WebP/WAV/SQLite; unlicensed).

### What I take from the prior art

1. **Nobody credible recovers overwritten data on a non-rooted device.** Every serious project in this list
   restricts itself to trash/recycle bins, hidden-but-present files, thumbnails, or user-supplied images and
   databases. The honest-scope posture of #1, #4 and #13 should be copied verbatim in spirit.
2. **Notification capture is the only viable non-root "deleted WhatsApp message" feature** (#4, #5, #6, #7, #8).
   The hard part is not the listener, it is per-app parsing and dedupe of notification text vs. the real message.
3. **Deliver recovery results with provenance** (source kind: trash / hidden / thumbnail / parsed-DB / carved),
   and never blend "recovered" with "was still there" (#1, #13).
4. **Never modify originals**: copy out to a separate folder, write via `.part` + rename, verify hash (#1, #5).
5. **Licensing:** #6 is GPL-3.0, #7 and #12 have no usable license → design inspiration only, no code reuse.

---

## 2. Technical summaries (my own words)

### 2.1 Recovering deleted rows from SQLite: freelist, WAL, rollback journal

A SQLite database is a set of fixed-size pages (power of two, 512 B–64 KiB; the size is at byte 16 of the
100-byte header). Deleting a row does **not** clear the bytes; it performs three different kinds of "freeing",
and each leaves a different amount of recoverable evidence.

**(a) In-page freeblocks (the common case for a single `DELETE`).**
A table's rows live as *cells* on b-tree leaf pages. Each page starts with a small header that records the
offset of the first freeblock, the number of cells, and where the cell-content area begins; after the header
comes an array of 2-byte pointers to each cell. `DELETE` removes the pointer from that array and turns the
cell's bytes into a **freeblock**: the first 4 bytes of the freed space are overwritten with a 2-byte pointer
to the next freeblock and a 2-byte size, and freeblocks in a page form a linked list. Everything after those
4 bytes is untouched until reused.
Consequence: the row's payload (all the column values, including the message text) usually survives, but the
**record header is damaged** — a record begins with a varint payload length followed by one varint per column
(its "serial type"), and those leading bytes are exactly what the freeblock header ate. That is why every
serious tool reports two confidence classes: *intact* (cell was never overwritten and can be decoded by
walking from the freeblock start) and *partial* (columns after the first few are readable but the first column
or two are unknown). It also explains SQBrite's approach — you need out-of-band knowledge of what a valid
header looks like for *this* table to find where a record truly begins inside the freeblock.

**(b) Freelist pages (whole pages handed back to the file).**
When a page becomes completely empty, SQLite stops using it as a b-tree page and puts it on the **freelist**:
header bytes 32 and 36 hold the first freelist trunk page number and the total count. A trunk page is a 4-byte
next-trunk pointer, a 4-byte leaf count, then that many 4-byte leaf page numbers; leaf pages hold no user data
by definition, so SQLite never even reads them. Crucially, **the bytes of a page that was retired are left
in place** — an entire leaf page's worth of cells (all of them intact, because page-level retirement touches
only the trunk's pointer array) can sit there for a long time. This is the highest-yield source for deleted
SMS/message rows, and the reason FQLite scores near 100% on benchmarks while naive scanners do not.

**(c) `-wal` frames (the modern Android case).**
Room and most modern apps run in WAL mode, so writes first land in `<db>-wal`: a 32-byte header (magic
`0x377f0682`/`0x377f0683`, format version, page size, checkpoint sequence, two salts, two checksums) followed by
*frames*, each a 24-byte frame header (page number, "database size in pages" on commit frames, salt-1, salt-2,
two cumulative checksums) plus one page image. A frame is valid only if its salts match the header and the
cumulative checksum checks out. Two things follow for recovery: the WAL is effectively a **page-version
history** — a page containing the row before the delete is still there in an earlier frame that was later
superseded for that page — and after a checkpoint+reset the file is reused from the start, so the *oldest*
frames get overwritten first while the newest ones keep the best data. Uncommitted frames past the last commit
marker also hold real content that SQLite itself will ignore.

**(d) `-journal` page images (checksum-guarded, rarely present).**
In rollback-journal mode, before modifying any page SQLite copies the page's *pre-transaction* content into
`<db>-journal`: a 28-byte header (`d9 d5 05 f9 20 a1 63 d7`, page count, checksum nonce, initial DB size,
sector size, page size) then page records of `[4-byte page number][full page][4-byte checksum]`. A journal
record is a byte-exact pre-delete snapshot, so recovery quality is perfect — when it exists. It usually does
not: committing deletes the journal (or truncates it, or zeroes its header) in DELETE/TRUNCATE/PERSIST modes,
so only crash-left "hot" journals, or a journal captured mid-transaction, are useful.

**What destroys recoverability:** `VACUUM` (rebuilds the file, so slack and freelist evidence vanish),
`PRAGMA secure_delete=ON` (zeroes freed content), `auto_vacuum` (moves pages), reuse of the freed space by new
rows, a checkpoint followed by WAL reset, and — at the Android level — the fact that all of this sits in
`/data/data/<pkg>/` behind FBE and app sandboxing.

**Practical implication for us:** the algorithm is well understood and portable to Kotlin, but on a non-rooted
phone it can only ever run over a database file the user supplies (an app's own export/backup, a desktop
acquisition, a dev-device `run-as` pull). The design consequence is that "SMS/WhatsApp SQLite recovery" is a
*file-analysis feature* (pick a file → parse pages → list recovered rows with confidence), not a device scan.
Also: the parser must be strictly read-only and must work on a copy, because opening a live WAL database
normally can checkpoint it and destroy the very frames we want.

### 2.2 JPEG signature carving and EXIF-thumbnail carving

**Signature carving in one sentence:** find byte patterns that can only start a file, work out where each file
ends, and copy that span out — no filesystem metadata needed.

For JPEG the start is trivial and the end is not: every JPEG begins `FF D8 FF` (SOI, then the first marker),
but there is no length field for the image as a whole, and `FF D9` (EOI) can appear inside the entropy-coded
data only in escaped form, so a naive "search for the next `FF D9`" both truncates and over-reads. The robust
route is structural parsing:

1. From `FF D8`, read marker segments: `FF xx`, where every segment except a handful (SOI, EOI, RST0–RST7,
   TEM) is followed by a 2-byte big-endian length that includes the length bytes. Walk them, recording
   `APPn` payloads; `SOF0/SOF1/SOF2` (`FF C0/C1/C2`) give the real width/height and component count.
2. At `SOS` (`FF DA`), stop parsing segments: the rest is entropy-coded data where a literal `FF` is stuffed
   as `FF 00`, restart markers `FF D0–FF D7` may appear, and the first `FF` followed by anything else is the
   real terminator (`FF D9` normally, but treat other `FF xx` as "resync here").
3. Validate before reporting: dimensions from SOF, EOI found, plausible byte length, and (on Android) a
   `BitmapFactory` `inJustDecodeBounds` check. Anything failing one of these is a "fragment", not a photo.

Two JPEG quirks matter for us:

- **Multi-picture / MPO.** Android cameras write depth and HDR gain-map images as *additional* JPEG streams
  concatenated after the first EOI, so a carver should keep going when the bytes after an EOI start with
  another `FF D8`, and report each stream separately rather than merging them.
- **Trailing garbage.** Camera writes and carving from slack often leave junk after the final `FF D9`; trimming
  to EOI (and recording how many bytes were trimmed) is the difference between "opens everywhere" and
  "half-grey image".

**EXIF thumbnail carving** exploits something better than a file signature: photos carry a second, much
smaller JPEG *inside themselves*. The `APP1` segment starts with `Exif\0\0` and a TIFF header (`II*\0`
little-endian or `MM\0*` big-endian), then IFD0 (the main tags) and usually IFD1 (the thumbnail's
directory). IFD1 contains tag **0x0201 `JPEGInterchangeFormat`** (offset of an embedded JPEG, relative to the
TIFF header start) and **0x0202 `JPEGInterchangeFormatLength`** (its length). So: carve JPEGs by signature,
and for each one also extract the ~160×120 thumbnail that is already a complete, self-contained JPEG.

Why this is valuable *and* limited:

- Thumbnails outlive originals because they are written to places the gallery never shows: the legacy
  `Pictures/.thumbnails/` folder, the old `.thumbdata3/.thumbdata4` blobs (concatenated JPEG data that can be
  swept with the same signature scan), and per-app caches (including messaging apps' own thumbnail files).
  A thumbnail proves a photo existed, when, and roughly what it showed — often enough for a user to recognise
  what they lost, even when the full-resolution file is unrecoverable.
- Recovery quality is low by construction: 160 px thumbnails cannot be upscaled back. Our UI must show
  "thumbnail only — low resolution" as a first-class result kind, not as a success.
- Encrypted app-private thumbnails (some messaging apps store `.thumb` files encrypted) and Q+ MediaStore
  thumbnails kept inside `com.android.providers.media`'s private dir are out of reach without root.

**Carving in our non-root context** means: run it over a file the user picks (an `.img`/`.dd` dump made on a
PC, a `.thumbdata` blob, a folder of exports), not over "free space" — an app cannot read unallocated blocks.
Practical hygiene from the prior art: align candidate starts on 512/4096-byte boundaries when scanning a disk
image, cap per-file size and total output, hash results to dedupe overlapping hits, keep the source read-only,
and write outputs to `.part` files that are renamed only on success.

### 2.3 The Android 11+ MediaStore trash API

Android 11 (API 30) added a system-level recycle bin for **media** items. The key insight for a recovery tool:
*trashing does not delete anything* — it renames the file in place and flags the MediaStore row.

**What actually happens on disk.** When a file is trashed, MediaProvider renames it inside its own folder to
`.trashed-<date_expires>-<original_name>`, where `<date_expires>` is a Unix timestamp in **seconds**. The bytes
stay exactly where they were; a dot-file with `IS_TRASHED=1` is simply filtered out of gallery/MTP views
(AOSP's `MediaProvider` `FileUtils` carries the matching `^\.(pending|trashed)-(\d+)-(…)$` pattern).
`MediaColumns.DATE_EXPIRES` is calculated by the system when `IS_TRASHED` flips: **30 days for trash**
(7 days for `IS_PENDING`), after which the platform purges the file, typically at the next idle maintenance
window. Restoring is just the reverse: clear the flag and rename back (the MediaStore `_id` and the favourite
flag survive).

**API surface.**

- `MediaStore.createTrashRequest(resolver, uris, value)` → `PendingIntent` that must be launched with
  `startIntentSenderForResult`; the user sees a system consent dialog and, on `RESULT_OK`, `IS_TRASHED` is set.
  `createDeleteRequest(resolver, uris)` skips the bin and deletes immediately.
  Both only accept `content://media/…` URIs with an `_ID`, and on removable volumes the URI must carry the right
  volume (an `external` URI against an SD-card item silently does nothing).
- `MediaStore.createWriteRequest(resolver, uris)` grants write access to a batch, after which you can update
  `IS_TRASHED`/`IS_FAVORITE` directly.
- **Reads.** Trashed rows are excluded from every query by default. To see them you pass the query argument
  `MediaStore.QUERY_ARG_MATCH_TRASHED` (`"android:query-arg-match-trashed"`) in the `Bundle` of
  `ContentResolver.query`, with one of `ContentResolver.MATCH_INCLUDE` / `MATCH_ONLY` / `MATCH_EXCLUDE` /
  `MATCH_DEFAULT`. `MATCH_ONLY` is what a "Recently deleted" screen uses.
- **Permissions.** Reading trashed media is the same family of permissions as reading live media
  (`READ_MEDIA_IMAGES/VIDEO/AUDIO` on 33+, `READ_EXTERNAL_STORAGE` on 29–32, plus
  `ACCESS_MEDIA_LOCATION` for location). Trashing items you don't own needs user consent per batch, or the
  restricted `MANAGE_MEDIA` role (Android 12+) which a normal app should not count on. `MANAGE_EXTERNAL_STORAGE`
  ("All files access", a Play-policy-restricted permission) is the sledgehammer that also lets you see
  `.trashed-*` files by plain file listing — which is why every serious recovery app in §1 asks for it.

**Limits that shape our feature (and the honesty of its label):**

- The trash only exists for files MediaStore indexed. Anything in a dot-folder, in a folder with a `.nomedia`
  file, or in `Android/data`/`Android/obb` is invisible to it — on a real phone that is a large share of
  messaging-app media, and effectively all of `Android/media/com.whatsapp` internals. **[unverified — measure]**
- Retention is fixed at 30 days and the system ignores an app-supplied `DATE_EXPIRES`, so "keep it longer" is
  not implementable through this API. The countdown is therefore a real UX requirement: "expires in 2 days".
- Visibility of *other* apps' trashed rows to a normal third-party app is the biggest open question.
  MediaProvider is deliberate about who may query trashed items, and behaviour differs across OEMs; the
  documented-API path plus `MANAGE_EXTERNAL_STORAGE` file listing is the combination the prior art relies on.
  Phase 1 must test this on real devices before the UI promises anything. **[unverified]**
- Vendor bins are separate and not covered by the API: Samsung `Android/.Trash`, Xiaomi `.trashBin` /
  `.globalTrash`, Huawei `Pictures/.Gallery2/recycle`, ColorOS recyclers, `LOST.DIR`. A "deleted photos" screen
  needs both the MediaStore trash *and* a filesystem sweep of these names, kept as distinct sources.

---

## 3. What this means for the architecture (notes for Phase 1, not decisions)

- The `data` layer needs at least four clearly separated sources, because they have different guarantees:
  `TrashSource` (MediaStore trash + vendor bins), `FilesystemSource` (hidden dirs, `.nomedia`, orphaned files),
  `ThumbnailSource` (`.thumbnails`, `.thumbdata`, EXIF IFD1 extraction), `FileAnalysisSource` (user-supplied
  SQLite/`.img`/export → page parser + carver), plus `NotificationSource` (listener captures).
- `domain` should model a single `RecoveredItem` with an explicit `provenance` enum and a `confidence`
  (intact / partial / thumbnail-only / carved) — the convergent lesson from FQLite, recoverkit and the
  two best Android apps.
- Every pipeline must be **copy-only and read-only toward the source**, cancellable, and resumable, because
  scans over 50 GB of DCIM are long and users will background the app.
- Nothing about recovery can be Synchronous on the main thread; `WorkManager`/foreground service + Flow
  progress is the shape the prior art converges on.

## 4. Feature reality check (what Phase 1 can promise)

| Claim | Non-root reality |
|---|---|
| "Recover deleted photos" | Yes for MediaStore trash (30-day window) and vendor bins; yes at thumbnail resolution from `.thumbnails`/EXIF. No for erased blocks. |
| "Recover deleted SMS" | Only from a database file the user supplies/exported (or a device they own with `run-as`). Not from a live device. |
| "Recover deleted WhatsApp messages" | Not from `msgstore.db` (private, encrypted, FBE). Yes *going forward* via notification capture, and yes for a user-supplied decrypted backup. |
| "Scan the whole disk for deleted files" | Impossible in-app; only from a user-provided image file. |

## 5. Open questions to resolve in Phase 1 (do not build on assumptions)

1. On which OEMs/API levels can a third-party app actually **read** trashed MediaStore rows it does not own —
   with `READ_MEDIA_*` only, and with `MANAGE_EXTERNAL_STORAGE`? Measure on Samsung/Xiaomi/Pixel/stock AOSP.
2. Does a plain file listing with `MANAGE_EXTERNAL_STORAGE` reliably show `.trashed-*` files, or do we need
   both paths? Does `.pending-*` behave the same?
3. Play Store policy risk of `MANAGE_EXTERNAL_STORAGE` for a recovery app (declaration requirements) vs. a
   sideload/F-Droid distribution model.
4. Notification capture: how much of a deleted WhatsApp message is recoverable from
   `EXTRA_TEXT`/`BIG_TEXT`/`MessagingStyle` history, and how do we dedupe multi-line and edited notifications?
5. SQLite parser scope for Phase 1: freeblocks only, or freelist + WAL frames? (WAL adds real value for
   Android, but the parser must never open the DB with SQLite itself.)
6. Where do our test fixtures come from — synthetic databases with known deletions (deterministic, safe) vs.
   real exports (realistic, privacy-sensitive)? Both are needed; only synthetic can live in CI.

## 6. Sources

- SQLite file format (freelist, b-tree pages/freeblocks, rollback journal, WAL): <https://www.sqlite.org/fileformat2.html>
- Android MediaStore media access guide (trash/delete/write requests): <https://developer.android.com/training/data-storage/shared/media>
- `MediaStore.MediaColumns` (`IS_TRASHED`, `DATE_EXPIRES` semantics): <https://developer.android.com/reference/android/provider/MediaStore.MediaColumns>
- `MediaStore` (`createTrashRequest`, `QUERY_ARG_MATCH_TRASHED`, `restoreFileFromTrash`): <https://developer.android.com/reference/android/provider/MediaStore>
- AOSP MediaProvider `FileUtils` (`.trashed-<expiry>-<name>` pattern, 30-day default retention) — behaviour
  as observed in the wild and corroborated by the projects in §1; treat as **[unverified]** at the source level.
- Repository metadata: GitHub REST API, snapshot 2026-12-25.
