# DR-RESTORE

Android data-recovery tool for **non-rooted** devices — photos, SMS, deleted WhatsApp messages.
Kotlin · Jetpack Compose · `minSdk 26` · clean architecture (`ui` / `domain` / `data`).

Distribution: **sideload/APK**. `MANAGE_EXTERNAL_STORAGE` is used deliberately; Play Store policy is
out of scope for now (decided before Phase 1).

## Status

| Phase | Scope | State |
|---|---|---|
| 0 | Research: prior art, SQLite/WAL/journal recovery, JPEG + EXIF-thumbnail carving, MediaStore trash | done — [`RESEARCH.md`](RESEARCH.md) |
| 1 | Project skeleton + clean-arch layers + on-device probe for RESEARCH §5 Q1/Q2 | this branch — [`PHASE1_FINDINGS.md`](PHASE1_FINDINGS.md) |
| 2 | Recovery pipelines (trash scan, hidden/thumbs, SQLite freeblocks+freelist+WAL, carving) | not started |

## Build

Requires JDK 17 and Android SDK platform 36 (`compileSdk = targetSdk = 36`).

```bash
./gradlew assembleDebug          # app/build/outputs/apk/debug/app-debug.apk
./gradlew testDebugUnitTest      # verdict + report-formatting logic (pure JVM)
./gradlew assembleDebugAndroidTest
```

Install and run on a device:

```bash
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell appops set com.drrestore.app MANAGE_EXTERNAL_STORAGE allow   # or use the in-app button
adb shell am start -n com.drrestore.app/.MainActivity
```

## What the Phase 1 app does

One screen, one job: answer two open questions from RESEARCH §5 **on the device it runs on**, read-only.

- **Q1** — with All-files access granted, does a plain `File`-API listing see MediaStore's trashed files
  (`.trashed-<expiry>-<name>`)? Implemented by `data/scan/FilesystemTrashScanner`.
- **Q2** — are *other apps'* trashed MediaStore rows readable with `READ_MEDIA_*` alone, or is
  All-files access required? Implemented by `data/scan/MediaStoreTrashQuery`
  (`QUERY_ARG_MATCH_TRASHED` + `MATCH_ONLY` / `MATCH_INCLUDE`, recording `OWNER_PACKAGE_NAME` per row).

Every run is stamped with the permission snapshot it ran under, the report is written to
`Downloads/DRRestore/drrestore-phase1-probe-<id>.txt`, and can be shared as text directly.

### Layout

```
app/src/main/java/com/drrestore/app/
├── MainActivity.kt              # Compose host, permission + settings intents
├── DrRestoreApplication.kt
├── di/ServiceLocator.kt         # manual DI (one screen, three collaborators)
├── domain/
│   ├── model/                   # AccessSnapshot, ProbeRun, ProbeAnswer, scan results
│   ├── repository/              # TrashProbeRepository, PermissionRepository, ProbeReportRepository
│   ├── usecase/                 # RunPhase1ProbeUseCase, ExportProbeReportUseCase
│   ├── eval/                    # ProbeVerdictEvaluator — pure, unit-tested verdict logic
│   └── format/                  # ProbeReportFormatter — plain-text report
├── data/
│   ├── scan/                    # VolumeEnumerator, FilesystemTrashScanner, MediaStoreTrashQuery
│   ├── recovery/                # ProbeReportStore (Downloads export)
│   └── permission/              # StorageAccessChecker
└── ui/probe/                    # ProbeScreen, ProbeViewModel, ProbeUiState (+ ui/theme)
```

## Verifying answers on a device

1. Install the APK, open it, grant **All-files access** (button in-app) and **media** permissions.
2. Delete one photo in your gallery (so it sits in the system trash for ~30 days).
3. Tap **Run probe** → read Q1/Q2 cards → **Save to Downloads** → paste into `PHASE1_FINDINGS.md`.
4. Q2 needs two runs to be conclusive: once with All-files access granted, once with it revoked
   (the evaluator labels a run that had both grants as `PARTIAL`, on purpose).

Headless variant (device or emulator, debuggable build):

```bash
adb shell appops set com.drrestore.app MANAGE_EXTERNAL_STORAGE allow
./gradlew connectedDebugAndroidTest \
  -Pandroid.testInstrumentationRunnerArguments.class=com.drrestore.app.SeedAndProbeTest
adb exec-out run-as com.drrestore.app cat files/probe-report.txt
```

## CI

- `.github/workflows/android-build.yml` — `assembleDebug` + `assembleDebugAndroidTest` +
  `testDebugUnitTest` on JDK 17; writes the proof to [`ci/last-build.log`](ci/last-build.log).
- `.github/workflows/android-emulator-probe.yml` — boots an AOSP emulator, seeds a trashed photo,
  runs the probe, and commits the raw output to [`ci/emulator-probe.log`](ci/emulator-probe.log).

## Honest scope

File-based encryption plus TRIM means erased blocks cannot be undeleted without root. This app only
reports data that still exists but is hidden: MediaStore trash, vendor recycle bins, thumbnails,
orphaned files, plus (later phases) databases and images the user supplies. See RESEARCH §0.
