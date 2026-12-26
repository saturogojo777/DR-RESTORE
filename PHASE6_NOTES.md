# Phase 6 — the share sheet

Phase 5 left a file in `Download/DR-Restore`. Getting it *off the phone* still meant finding a file
manager, and on many phones the Downloads folder is a maze. Phase 6 adds the obvious thing: **Share**
hands the exported file itself to any app the user picks — mail, Drive, a messenger, Bluetooth.

It is deliberately not a re-upload: the app never copies the report anywhere, and the intent it builds
carries a reference to the file the OS already owns.

---

## What changed, file by file

| File | Change |
|---|---|
| `domain/export/ShareRequest.kt` | **new.** Plain data: `uri`, `mimeType`, `subject`, `text`, built from an `ExportResult`. The only part of sharing that is worth testing on the JVM, and the only part that decides what another app gets to read. |
| `ui/export/ExportShare.kt` | **new.** The single place an export becomes an `Intent`: `ACTION_SEND`, the export's own MIME type, `EXTRA_STREAM` **and** `clipData` both carrying the URI, `FLAG_GRANT_READ_URI_PERMISSION`, plus a `chooser()` wrapper. |
| `ui/recovery/RecoveryScreen.kt` | `onShare: (ExportResult) -> Unit` parameter; the export card grows a `Share…` button and the line "Hands the file itself to the app you pick; nothing is copied or re-uploaded by us." |
| `MainActivity.kt` | `shareExportFile()`: builds the chooser from the activity and toasts the failure class if the platform refuses, instead of failing silently. |
| `res/values/strings.xml` | `share_export_chooser`, `share_export_failed` (`No app could receive the file (%1$s)`). |
| `ShareRequestTest.kt` | **new.** 5 unit tests (below). |
| `RecoverScanInstrumentedTest.kt` | share assertions for all three formats + a test that opens the real chooser. |
| `android-emulator-probe.yml` | publishes `files/share-report.txt`. |

`versionName` is now `0.7.0-phase6`.

---

## What is actually shared

```
ACTION_SEND
  type        text/plain | application/json | text/csv   ← the export's own type
  EXTRA_STREAM   content://media/external/downloads/<id>   (API 29+)
                 content://com.drrestore.app.exports/exports/<name>   (API 26–28)
  clipData       same URI, labelled with the subject        ← the grant follows the clip on older releases
  flags          FLAG_GRANT_READ_URI_PERMISSION             ← read-only, read-once-style grant, no write
  EXTRA_SUBJECT  "DR-RESTORE Text report"
  EXTRA_TEXT     "DR-RESTORE Text report, 4771 B. Saved as Download/DR-Restore/…txt. This file is an
                  unencrypted export of recovered personal data. Handle it like the phone it came from."
```

Two decisions:

1. **The message text describes the file; it does not contain the report.** `EXTRA_TEXT` is readable by
   every app the chooser offers, so it carries the size, the path and the warning — never a recovered
   body or a phone number. A unit test enforces this (`the share text never contains recovered content`).
2. **The MIME type is the export's own.** A CSV offered as `text/plain` opens in a notepad and the user
   sees commas; as `text/csv` it opens in a spreadsheet. On the emulator that difference is visible in
   who is offered: `text/plain` resolved to 3 activities, `text/csv` and `application/json` to 1.

---

## Proof

### Unit (`ShareRequestTest`, 5 tests)

| Test | What it pins down |
|---|---|
| each format shares its own mime type | `text/plain`, `application/json`, `text/csv` |
| the request carries the content uri unchanged | no rewriting, no copying |
| the subject names the app and the format | `DR-RESTORE CSV (messages)` |
| the text states the size, the path and the fact that the file is unencrypted | size, `Download/DR-Restore/…json`, the word "unencrypted" |
| the share text never contains recovered content | no `DRR-`, no `whatsapp.net`, under 500 chars |

Unit total after Phase 6: **89 tests, 0 failed** (84 + 5).

### Device (emulator, API 34)

```
share TEXT: type=text/plain        targets=3 [com.google.android.bluetooth, com.google.android.gms,
                                              com.google.android.marvin.talkback]
share JSON: type=application/json  targets=1 [com.google.android.gms]
share CSV:  type=text/csv          targets=1 [com.google.android.gms]

chooser resolver: com.android.intentresolver/com.android.intentresolver.ChooserActivity
share sheet in front: com.android.intentresolver
uri: content://media/external/downloads/1000000030
bytes still readable: 4771
```

- For every format the built intent was checked on device: action `ACTION_SEND`, the format's MIME type,
  `EXTRA_STREAM` equal to the exported URI, the read-grant flag set, and exactly one clip-data item with
  the same URI. The names above are the activities the platform reported for that intent.
- **The chooser really opens.** The test brings the app to the front, starts the chooser from that
  activity the same way the Share button does, and waits for a non-app package to be in front: it sees
  `com.android.intentresolver`. Afterwards the shared URI still resolves and still has the exported byte
  count — the grant did not move or truncate the file.
- The Compose test taps the actual `Share…` button and asserts it hands over **the same `ExportResult`
  the card names** (`ui share: text/plain -> content://…/1000000029`), so the button cannot drift from
  the file on screen.
- Nothing regressed: the same run still reports export sizes matching MediaStore, CSV 40 rows, and
  **deleted 40/40 recovered, live 0/160 claimed**.

### CI

| What | Run | Result |
|---|---|---|
| Build + unit tests | `c4dd291` → [51918912299](https://github.com/saturogojo777/DR-RESTORE/actions/runs/51918912299) | **success**, 89 unit tests, 0 failed |
| Emulator | `267fb5e` → [51919493278](https://github.com/saturogojo777/DR-RESTORE/actions/runs/51919493278) | **success**, 4 tests / 0 failed |

One failure on the way, kept because it is a real platform constraint: `Instrumentation.startActivitySync`
threw `Could not launch activity` for the platform chooser — a background instrumentation process may not
launch it on API 34 ([51916526158](https://github.com/saturogojo777/DR-RESTORE/actions/runs/51916526158)).
The test now starts the chooser from a foreground activity.

---

## Evidence limits

- **Emulator, API 34 only.** The `FileProvider` branch for API 26–28 is still compiled and never
  executed; sharing on those releases additionally depends on that provider, so treat it as unproven.
- **"Share sheet opens" is proven, "the file arrives intact in Gmail" is not.** The test proves the
  platform chooser comes to the front, the intent carries the right URI/type/grant, and the URI stays
  readable after the chooser is shown. It does not prove a particular receiving app read the bytes —
  no mail account or Drive is signed in on the emulator.
- **Only three target apps exist on this image** (Bluetooth, GMS, TalkBack). A real phone offers more,
  and some of them accept `text/csv` poorly. The MIME type is honest, not curated.
- **The grant is read-only and per-launch.** Nothing is added to the other app's storage by us; if the
  user sends the file, *that* app keeps its own copy — outside our control and outside our claims.
- **A CSV/JSON with no app that accepts the type** shows the platform's "no apps can perform this
  action" chooser rather than a crash (which is why `MainActivity` also toasts on a hard failure).

---

## What I would do next (not done)

- **Send several exports at once** (`ACTION_SEND_MULTIPLE`) — small, but nobody asked yet.
- **A share target *for* the app** (`ACTION_SEND` of a `.db` file into DR-RESTORE, so a user can scan a
  copy they already pulled off another phone) — this is the natural bridge into Phase 7 territory.
- **API 28 emulator job** so the `FileProvider` path stops being unproven.
