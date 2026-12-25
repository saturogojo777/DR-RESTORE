# PHASE 1 — Findings

**Scope of this phase:** create the Android project (Kotlin, Compose, `minSdk 26`, latest stable
`targetSdk`), lay out clean architecture (`ui` / `domain` / `data`), and answer exactly two of the open
questions from [`RESEARCH.md`](RESEARCH.md) §5:

- **Q1** — With `MANAGE_EXTERNAL_STORAGE`, are `.trashed-*` files visible through a plain `File`-API listing?
- **Q2** — Are *other apps'* trashed MediaStore rows readable with `READ_MEDIA_*` alone, or is
  `MANAGE_EXTERNAL_STORAGE` required?

Two decisions were fixed before this phase: **sideload/APK distribution** (`MANAGE_EXTERNAL_STORAGE` is
used deliberately; Play policy out of scope) and **full SQLite recovery scope** for later phases
(freeblocks + freelist + WAL frames — not Phase 1 code, but the data layer is shaped for it).

---

## 0. TL;DR

| Question | Answer | How it was established |
|---|---|---|
| **Q1** — `.trashed-*` visible via plain file listing? | **YES.** Two trashed photos were found by name, in their original folders, with byte sizes intact. | **Measured** — AOSP 14 (API 34) emulator, All-files access granted |
| **Q1b** — is `MANAGE_EXTERNAL_STORAGE` *strictly* required for that? | **No for media files.** The same listing also returned a `.trashed-*` JPEG with only `READ_MEDIA_*`. All-files access still buys breadth (all file types, hidden folders, `Android/media`). | **Measured** — same emulator, All-files access revoked |
| **Q2** — other apps' trashed rows with `READ_MEDIA_*` only? | **YES — and this corrects my Phase 0 assumption.** A foreign app's trashed row was returned with media permissions only. `MANAGE_EXTERNAL_STORAGE` is **not** required to *see* it. **But** `OWNER_PACKAGE_NAME` comes back `null` for other apps' rows, so you cannot tell *whose* row it is. | **Measured** — second fixture app (`ownerprobe`) as row owner, All-files revoked |

The Q2 result **contradicts the `[unverified]` guess in RESEARCH §2.3** ("MediaProvider is deliberate about
who may query trashed items… `MANAGE_EXTERNAL_STORAGE` is the combination the prior art relies on"). On
AOSP 14 the visibility gate is *not* closed — the privacy gate is on *ownership attribution*, not on row
visibility. That finding changed the probe's own verdict logic (see §6).

Both answers come from an **emulator**, not a physical OEM phone. §5 is explicit about what that does and
does not buy us.

---

## 1. What was built

```
app/                  ← the probe app (this phase's only feature)
ownerprobe/           ← fixture: a *different* app that owns trashed media (Q2 experiment)
ci/last-build.log     ← committed build proof, written by CI on every push
ci/emulator-probe.log ← committed raw probe output, written by CI
```

Layering (as required):

| Layer | Contents |
|---|---|
| `ui/` | `ProbeScreen` (Compose), `ProbeViewModel`, `ProbeUiState`, `theme/` |
| `domain/` | `model/` (`AccessSnapshot`, `ProbeRun`, `ProbeAnswer`, `FileListingResult`, `MediaQueryResult`), `repository/` (`TrashProbeRepository`, `PermissionRepository`, `ProbeReportRepository`), `usecase/` (`RunPhase1ProbeUseCase`, `ExportProbeReportUseCase`), `eval/` (`ProbeVerdictEvaluator`), `format/` (`ProbeReportFormatter`) |
| `data/` | `scan/` (`VolumeEnumerator`, `FilesystemTrashScanner`, `MediaStoreTrashQuery`, `TrashProbeRepositoryImpl`), `recovery/` (`ProbeReportStore`), `permission/` (`StorageAccessChecker`) |
| `di/` | `ServiceLocator` — manual DI, no framework yet |

Rules the probe is built on (they carry into Phase 2):

- Verdict logic is **pure Kotlin** and unit-tested on the JVM — "what may we claim" is never entangled with Android APIs.
- Every run is stamped with the **permission snapshot it ran under**, so a report cannot be read out of context.
- `INCONCLUSIVE` is first-class: zero hits means "nothing to observe", not "invisible".
- Everything is **read-only**; the only file written is the report, into `Downloads/DRRestore/`.

| Toolchain | Value |
|---|---|
| Kotlin / AGP / Gradle | 2.1.21 / 8.10.1 / 8.13 (wrapper committed) |
| `compileSdk` / `targetSdk` / `minSdk` | 36 / 36 / 26 |
| Compose | BOM 2025.05.00, Material 3 |
| CI | GitHub Actions, JDK 17 (temurin) |

---

## 2. Build proof

The agent sandbox has no JDK, no Android SDK, and no network route to Gradle/Maven/Google repos, so every
build ran on a GitHub Actions runner and **the proof is committed to this repo**:

**`ci/last-build.log`** (rewritten by CI on every push):

```
# CI build proof (success)

- commit: `e587fe5c2ee394749e0660f7afb327e49492bbbc`
- run: https://github.com/saturogojo777/DR-RESTORE/actions/runs/51766482198
- runner: Linux, JDK 17 (temurin)

> Task :app:assembleDebug
BUILD SUCCESSFUL in 3m 3s
> Task :app:assembleDebugAndroidTest
BUILD SUCCESSFUL in 32s
> Task :app:testDebugUnitTest
BUILD SUCCESSFUL in 23s

-rw-r--r-- 1 runner runner 10368597 app/build/outputs/apk/debug/app-debug.apk
8235f31e0000f1a27c1181b067eb2baa38bac35047e9757a247a7720c52e4763  app-debug.apk
```

`assembleDebug` produces a ~10.4 MB debug APK (uploaded as the `drrestore-debug-apk` artifact), the app is
installed and launched on the emulator in the same pipeline, and instrumentation tests run with
`0 failed`. Local equivalent: `./gradlew assembleDebug` (see `README.md`).

---

## 3. Method (and how to reproduce)

Measurements: **AOSP `google_apis` x86_64 emulator, Android 14 (API 34)**, headless, KVM, booted by CI in
27 s. Raw output: [`ci/emulator-probe.log`](ci/emulator-probe.log) (run
[51763228887](https://github.com/saturogojo777/DR-RESTORE/actions/runs/51763228887)).

Two runs, back to back, on the same device:

1. **Run A — "revoked":** media permissions only (`READ_MEDIA_IMAGES/VIDEO/AUDIO` granted via
   `pm grant`), `MANAGE_EXTERNAL_STORAGE` explicitly denied via
   `adb shell appops set com.drrestore.app MANAGE_EXTERNAL_STORAGE deny`.
2. **Run B — "granted":** same, plus `… MANAGE_EXTERNAL_STORAGE allow`, and this run also seeds a trashed
   photo of its own so Q1/Q2 can be compared on identical data.

Before both runs, the **second app** `com.drrestore.ownerprobe` (different package, different UID) seeded a
photo and trashed it, so a genuinely foreign trashed row exists:

```
I OwnerProbe: inserted content://media/external/images/media/1000000019, trashed rows=1 err=null
```

The probe itself: a `File`-API sweep of every volume root (bounded: 150 k entries / 25 s / depth 12),
plus `MediaStore` queries for `images`, `video`, `audio`, `downloads`, `files` with
`QUERY_ARG_MATCH_TRASHED = MATCH_ONLY` and `MATCH_INCLUDE`, projecting `_ID`, `DISPLAY_NAME`,
`OWNER_PACKAGE_NAME`, `IS_TRASHED`, `DATE_EXPIRES`.

Physical device (≈1 minute): install the APK, grant All-files + media permissions, delete a photo in the
gallery, tap **Run probe**; then revoke All-files access and run again; **Save to Downloads** and paste the
report here.

---

## 4. Answers

### Q1 — `.trashed-*` files via plain file listing: **YES**

From Run B (All-files granted), verbatim:

```
- volume primary root=/storage/emulated/0 readable=true dirs=21 entries=29
  trashed=2 pending=0 vendorBin=0 denied=0 ms=46
- hit: /storage/emulated/0/Pictures/DRRestoreOwnerProbe/.trashed-1800783604-ownerprobe-1798191603166.jpg
  size=760 expires=1800783604
- hit: /storage/emulated/0/Pictures/DRRestoreProbe/.trashed-1800783703-drrestore-probe-1798191703877.jpg
  size=762 expires=1800783703
```

What this establishes:

- **The rename-in-place model from RESEARCH §2.3 is correct on-device.** Trashed files sit in their
  *original* folders (`Pictures/DRRestoreProbe/`, `Pictures/DRRestoreOwnerProbe/`), prefixed
  `.trashed-<expiry>-<original name>`. Both apps' files were found in the same sweep, so this is not a
  per-app view — it is the raw filesystem.
- **The bytes are intact**: `size=760` / `size=762` match the seeded JPEGs. Trashing is a rename + flag.
- **`<expiry>` is a real Unix-seconds stamp**: `1800783604` = `2027-01-24T09:40:04Z`, exactly **30 days**
  after the 2026-12-25 seed — and identical to the row's `DATE_EXPIRES`. The 30-day retention window is now
  confirmed numerically rather than quoted from docs.
- **Fast**: 21 directories / 29 entries in 46 ms on a mostly-empty emulator.

**Q1b (unexpected, and more useful):** from Run A (All-files **revoked**), the same sweep still found a
trashed file —

```
- volume primary root=/storage/emulated/0 readable=true dirs=21 entries=23 trashed=1
- hit: /storage/emulated/0/Pictures/DRRestoreOwnerProbe/.trashed-1800783604-ownerprobe-…jpg size=760
```

So `MANAGE_EXTERNAL_STORAGE` is **not a hard prerequisite** for listing media files on shared storage on
API 34 — `READ_MEDIA_*` was enough for this JPEG, and the `.trashed-` prefix did not hide it from `listFiles()`.
All-files access still matters for *breadth* (non-media files, dot-folders, `Android/media`, other apps'
folders, and everything on API 26–29), so it stays the recommended grant — but it is not the gate I assumed.

Consequence for Phase 2: **trash recovery does not need the MediaStore trash API at all.** A directory walk
plus name parsing finds `.trashed-*`, the expiry is in the name, and restoring is a rename. MediaStore is
*enrichment* (proper names/mime/dates), not the primary detector.

### Q2 — other apps' trashed rows: **visible with `READ_MEDIA_*`; ownership is hidden**

Decisive run = Run A, All-files **denied**, media permissions only, foreign row present:

```
access: sdk=34, all-files=not granted, READ_EXTERNAL_STORAGE=no,
        READ_MEDIA_IMAGES=granted, READ_MEDIA_VIDEO=granted, READ_MEDIA_AUDIO=granted

volume=external_primary collection=images mode=MATCH_ONLY rows=1 foreign=0 unknownOwner=1 error=-
  row id=1000000019 name=ownerprobe-1798191603166.jpg owner=- expires=1800783604
volume=external_primary collection=files  mode=MATCH_ONLY rows=1 foreign=0 unknownOwner=1 error=-
  row id=1000000019 name=ownerprobe-1798191603166.jpg owner=- expires=1800783604
```

`owner=-` means `OWNER_PACKAGE_NAME` is **null**. Compare with Run B, where our own row carries its package:

```
volume=external_primary collection=images mode=MATCH_ONLY rows=2 foreign=0 unknownOwner=1 error=-
  row id=1000000019 name=ownerprobe-1798191603166.jpg        owner=-                  expires=1800783604
  row id=1000000021 name=drrestore-probe-1798191703877.jpg   owner=com.drrestore.app  expires=1800783703
```

So, on AOSP 14 / API 34:

1. **`QUERY_ARG_MATCH_TRASHED = MATCH_ONLY` returns other apps' trashed rows to a normal third-party app.**
   No All-files access, no consent dialog, no `MANAGE_MEDIA`. Trashed rows really are filtered from ordinary
   queries (they showed up only in `MATCH_ONLY`/`MATCH_INCLUDE`), but asking for them is enough to get them.
2. **`MANAGE_EXTERNAL_STORAGE` does not change that** — Run B, with All-files granted, still shows
   `owner=-` for the foreign row. MediaProvider redacts ownership rather than hiding the row.
3. **`OWNER_PACKAGE_NAME` is therefore useless as a "is this mine?" test**, and worse than useless if
   `null` is read as "mine": in Run A the *only* visible row was a foreign one with a null owner.
4. **Directory rows pollute `MATCH_INCLUDE`**: `files` + `MATCH_INCLUDE` returned `rows=20 unknownOwner=19`,
   and those 19 are the media scanner's *folder* rows (`name=emulated`, `name=0`, `name=Music`,
   `name=Podcasts`, …) with null owners. `MATCH_ONLY` is clean (2 rows = the 2 trashed files), so "Recently
   deleted" must use `MATCH_ONLY` and Phase 2 must filter `MEDIA_TYPE`/`MIME_TYPE` when it needs folder rows
   out of the way.

Consequence for Phase 2: a "Deleted / Recently deleted" screen can be built **entirely on media permissions**
(`MATCH_ONLY` across collections), which is a much easier ask than All-files access — and the label
"another app's item" cannot be derived from MediaStore at all. Own-vs-foreign must come from comparing against
rows *we* created, or from the filesystem (a `.trashed-*` file whose row has a null owner is simply
"not ours").

### Other measured behaviour worth keeping

- **An app can trash its own media directly**, no dialog: `direct IS_TRASHED update: rows=1 err=null`.
  Useful for tests and for "restore to trash" flows.
- **AGP uninstalls the app APK after `connectedDebugAndroidTest`** (`run-as: unknown package` when pulling
  the report afterwards). `logcat` is the durable channel; or pass
  `-Pandroid.injected.androidTest.leaveApksInstalledAfterRun=true`. CI does both now.
- **`println` in instrumentation tests does not reach the app's logcat tag** — the harness must use
  `Log.i`, otherwise the report silently vanishes from CI output (cost me a debugging round).

---

## 5. What these answers do NOT cover

1. **No physical phone was available to me.** There is no device and no adb route to hardware in this
   environment, so every number above is **AOSP emulator**. Q1/Q2 on Samsung/Xiaomi/Oppo/Pixel hardware
   remain **open** — the probe answers them in ~1 minute on any device, and its report pastes straight here.
2. **OEM trash implementations differ** (`Android/.Trash`, `.trashBin`, `.globalTrash`,
   `Pictures/.Gallery2/recycle`, `LOST.DIR`). The scanner probes those names; the emulator had none, so that
   path is written but **unmeasured**.
3. **`READ_MEDIA_VISUAL_USER_SELECTED`** (Android 14 "selected photos") was not exercised. With partial photo
   access, `MATCH_ONLY` may legitimately return little; the UI must not read that as "nothing recoverable".
4. **`.pending-*` and hidden/dot-folder media** were absent on the emulator → **unverified**.
5. **`Android/media/com.whatsapp`** (where WhatsApp keeps media) was not testable; whether `READ_MEDIA_*` lets
   a sweep reach it is exactly the kind of thing the next phase must measure on real hardware.
6. **Play policy** for `MANAGE_EXTERNAL_STORAGE` is out of scope (sideload), but remains a distribution
   constraint if distribution ever changes.

---

## 6. The measurements changed the code

Because the instrument must not mis-report, the Q1/Q2 verdict rules were corrected after these runs
(commit `fix(domain): verdicts now match measured behaviour`):

| Before (Phase 0 assumption) | After (measured) |
|---|---|
| Q1 refused to answer without All-files access (`INCONCLUSIVE`) | A hit is a hit: `YES` regardless of grant, with the access state printed in the headline |
| Q2 counted only rows whose `OWNER_PACKAGE_NAME` differed from ours as "foreign" | Rows with a null owner count as readable-but-unattributed → `YES` with an explicit "ownership is hidden" warning |
| Q2 treated own-rows-only as `PARTIAL` | `PARTIAL` now means *only* our own rows and no unattributed rows |

Unit tests pin each new rule (`ProbeVerdictEvaluatorTest`, 9 cases).

### Practical conclusions for Phase 2

| Finding | Design consequence |
|---|---|
| `.trashed-*` is name-visible, byte-intact, expiry in the name | Trash recovery = directory walk + name parse + copy/rename; no MediaStore dependency |
| Listing worked with media permissions only (API 34, media files) | Ask for `READ_MEDIA_*` first; treat All-files access as an upgrade for breadth, not a gate |
| Other apps' trashed rows are visible with `READ_MEDIA_*` | "Recently deleted" screen can ship without All-files access |
| `OWNER_PACKAGE_NAME` is null for foreign rows and for folder rows | Never classify ownership from it; use `MATCH_ONLY` + `MEDIA_TYPE`, and compare against our own ids |
| `MATCH_INCLUDE` returns folder rows | Use `MATCH_ONLY` for the deleted list; filter `MEDIA_TYPE` elsewhere |
| Owner can set `IS_TRASHED` directly | Deterministic restore/trash tests without consent dialogs |
| Emulator-only evidence | Ship the probe as a first-run diagnostic; a user's device report is the second evidence source |

---

## 7. Reproduce / verify everything here

```bash
# build + unit tests (JDK 17, Android SDK 36)
./gradlew assembleDebug assembleDebugAndroidTest testDebugUnitTest

# headless probe on any API 30+ device/emulator
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell pm grant com.drrestore.app android.permission.READ_MEDIA_IMAGES
adb shell appops set com.drrestore.app MANAGE_EXTERNAL_STORAGE allow   # or deny, for run A
./gradlew connectedDebugAndroidTest \
  -Pandroid.testInstrumentationRunnerArguments.class=com.drrestore.app.SeedAndProbeTest
adb logcat -d -s DRRestoreProbe:I

# the Q2 fixture (second app that owns a trashed photo)
./gradlew :ownerprobe:installDebug
adb shell am start -n com.drrestore.ownerprobe/.SeedActivity
adb logcat -d -s OwnerProbe:I
```

CI: `.github/workflows/android-build.yml` (build + unit tests + APK artifact → `ci/last-build.log`) and
`.github/workflows/android-emulator-probe.yml` (boots an AOSP emulator, seeds both apps, runs the probe with
All-files revoked then granted → `ci/emulator-probe.log`).
