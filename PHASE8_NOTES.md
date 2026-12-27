# Phase 8 — the interface: one design system, springs instead of durations

Phase 8 adds no recovery capability. Every engine from Phases 2–7 is untouched, and the 109 unit
tests that pin their behaviour are byte-for-byte the same tests. What changed is everything a user
looks at: a real theme, a shell that shows which build is running, two redesigned screens, and motion
that follows the Material 3 Expressive spring model instead of hand-picked durations.

The rule that shaped the whole phase: **the interface may look better, it may not claim more.** A
number on screen is a number the engine measured, a "recovered" chip still names the structure it
came out of, and a carved JPEG is still shown as a placeholder rather than a photo the app cannot
produce.

## 1. How the design was chosen

Three AI-generated concepts were produced and **the user picked one per screen** (the workflow this
session follows: generate → user chooses → only then implement):

| Screen | Concept the user kept | What it contributes |
|---|---|---|
| Recover dashboard | [`design/01-recover-light.png`](design/01-recover-light.png) (option 1 of 2) | warm paper canvas, wordmark + version, segmented Probe/Recover pill, gradient scan hero with a ring, 2×2 stat tiles, photo chips, chat rows with round avatars, import card |
| Export + database-copy import | [`design/02-export-import-dark.png`](design/02-export-import-dark.png) (option 2 of 2) | charcoal surfaces with hairline borders, amber as the action colour, lime outlined evidence chips, monospace stats (`page_size`, `live_rows`), inset "saved:" panel |
| Probe shell | [`design/03-probe-shell.png`](design/03-probe-shell.png) (option 2 of 2) | app-icon tile + wordmark + device tag, sliding segmented control, "What this phone allows" hero with verdict pills, settled-checks ring, access rows |

They disagree on surface tint — paper, charcoal, lavender — so they were reconciled into **one token
set that keeps all three moods** rather than three skins:

- **Light is warm paper** (`#F7F5F2`) with white cards; **dark is charcoal** (`#0E1116` / `#171C23`).
  The dark export card from concept 2 is honoured by the dark palette, not by a permanently dark
  section: a card that is darker than its neighbours for no reason is decoration, and in this app
  colour carries meaning.
- **One primary**: indigo (`#4B4BE0` light, `#9C9CFF` dark). The hero gradient runs teal → deep indigo
  in light, slate → warm brown in dark, because both ends are already in the palette.
- **Status trio**: mint = granted/yes, amber = partial/attention, lime = evidence label. These three
  are the only colours allowed to mean something, and every one of them is always paired with words.
- **Identifiers are monospace**: hashes, jids, epochs, `page_size=4096`, file sizes. A user comparing
  two reports needs columns that line up.
- Radii: 22 dp cards, 30 dp hero, 16 dp buttons, pills only for status. Type: 30/22/18 semibold
  headings, 15/14/12.5 body, wide-tracked 11.5 labels.

## 2. Research that shaped the implementation

- Material 3's motion model replaced durations with springs: spatial tokens move position, size and
  corners and are allowed to overshoot; **effect** tokens change colour and opacity and are critically
  damped, because an overshooting colour flashes a visibly wrong shade mid-animation
  ([m3.material.io — how motion works](https://m3.material.io/styles/motion/overview/how-it-works)).
- The published Expressive spring parameters (fast 0.6/800, default 0.8/380, slow 0.8/200; standard
  0.9/1400·700·300) and the guidance to prefer `MaterialTheme.motionScheme` over deprecated
  `LocalMotionScheme` ([spring table](https://www.materialpalette.com/motion),
  [M3E guide](https://www.setproduct.com/blog/material-3-expressive-guide)). This app pins its
  Compose BOM at 2025.05.00 (animation 1.8.x, material3 1.3.x), where `MotionScheme` /
  `MaterialExpressiveTheme` are not available, so the two spring families are expressed directly with
  the documented damping/stiffness numbers in `ui/theme/Motion.kt` instead of copying a newer API
  surface into the build.
- Compose animation guidance used here: `graphicsLayer {}` lambda modifiers so entrance animations run
  in the draw phase, `AnimatedVisibility` with `expandVertically`/`shrinkVertically`, `Crossfade` for
  tab changes ([Compose animation release notes](https://developer.android.com/jetpack/androidx/releases/compose-animation),
  [animation quick guide](https://developer.android.com/develop/ui/compose/animation/quick-guide)).
- Shared-element transitions (stable in Compose 1.10, above this BOM) were deliberately **not** used:
  the same card does not exist on both tabs, so a shared element would only double-animate the hero.
- Reduced motion is a first-class path, not an afterthought: when
  `Settings.Global.ANIMATOR_DURATION_SCALE` is 0, `rememberReduceMotion()` collapses every spring to a
  snap and the section stagger is skipped.

## 3. What is in the app now

### Shell (`ui/shell/AppShell.kt`)
Wordmark, gradient app tile, **the build tag printed from `BuildConfig.VERSION_NAME`**, and a device
tag (`Android 14 · API 34`). One segmented control with an animated fill and a 0.97 scale on the
selected tab; content crossfades (240 ms, or a snap under reduced motion). This replaces the raw
`TabRow` with "Probe (Phase 1)" / "Recover (Phase 2)" labels — the phase numbers belong in the notes,
not in the product.

### Recover (`ui/recovery/RecoveryScreen.kt`, `MessageBrowser.kt`)
1. **Access banner** — a short verdict ("All-files access granted" / "All-files granted, media
   missing" / "All-files access missing") in a mint/amber banner, with the unedited
   `AccessSnapshot.summary()` printed underneath in monospace, a ✓/! glyph, and the settings and
   refresh buttons.
2. **Scan hero** — gradient card, progress ring (spins while scanning, otherwise shows the file count),
   "Scan again"/"Run scan", the duration in ms, and "read-only · nothing moved".
3. **2×2 stat tiles** — files still on disk, images carved, message rows, freed db rows. Each number
   counts up once to the measured value and stops there; the value is `report.*Count`, typed, so a
   tile cannot drift from the report.
4. **Summary** — volumes readable / denied dirs / databases read / skipped, monospace; the "nothing
   was found" paragraph is preserved verbatim.
5. **Images** — two-column grid. Each tile is a *drawn* placeholder with the measured dimensions, the
   evidence chip (`carved JPEG` / `carved PNG` / `EXIF thumbnail`), the byte count and offset, and the
   first 12 hex characters of the SHA-256. The app never kept the carved bytes, so showing a thumbnail
   would be a lie about what it recovered.
6. **Messages** — `Messages (N) · WhatsApp X chats`, then one row per chat (round avatar, monospace
   jid, "newest …" meta, chevron that rotates 90° on open). Rows open with
   `expandVertically` + fade; each message keeps `timestamp · table [source]` so the evidence label
   survives the redesign. Grouping and the "… N more in this chat" cap are unchanged from Phase 4.
7. **Files** — grouped by evidence, name + `size · path` + trash expiry, as inset rows.
8. **Import card** — "Scan a database copy" with the copy/sha256/page-size block, lime evidence chips
   for `PAGE_CARVE`/`FILE_CARVE` counts, and the copy's message browser.
9. **Export card** — format chips (amber when chosen), a spinning ring while writing, then the
   `saved: <format>: <bytes> B → <path>` panel with the path in monospace and the Share… button.
10. **Databases + "What limits this result"** — unchanged content, inset rows and bullet dots.

### Probe (`ui/probe/ProbeScreen.kt`)
"What this phone allows" hero: verdict pills for the first two answers, a ring showing
`settled of total` checks, and the `run probe` button. Access card with one row per grant
(`MANAGE_EXTERNAL_STORAGE`, `READ_MEDIA_IMAGES`, `READ_MEDIA_VIDEO`) — a dot plus the words
"granted"/"not granted". Answers as cards with a verdict pill per answer; the raw report stays
selectable plain text in an inset panel, with Save/Share underneath.

## 4. Motion, concretely

| Token | Value | Used for |
|---|---|---|
| `DrMotion.spatial()` | spring, damping 0.8, `StiffnessMediumLow` | hero/stat entrance rise, ring progress, expanding a chat |
| `DrMotion.spatialFast()` | spring, damping 0.6, stiffness 900 | chevron rotation, tab scale |
| `DrMotion.effects()` | 220 ms fast-out-slow-in | colour of pills/tabs/text, button alpha |
| `DrMotion.effectsShort()` | 140 ms | message-row fade |
| Stagger | 55 ms per section, 260 ms entrance | sections appear in order |
| Crossfade | 240 ms | tab content |

Staggered entrance composes its content from the **first frame** and animates only `alpha` and a
18 dp `translationY` in `graphicsLayer`. That choice is both an accessibility and a test decision:
gating composition on an animation means a screen can exist in which a section is absent, which is
worse for TalkBack and for the Compose tests than an earlier layout pass. With reduced motion the
content is simply there.

## 5. Proof

| What | Where | Result |
|---|---|---|
| Unit tests | build run [52060214675](https://github.com/saturogojo777/DR-RESTORE/actions/runs/52060214675) on `3e57cb0` | **109 tests, 0 failed** |
| APK + androidTest APK | same run | `assembleDebug` and `assembleDebugAndroidTest` green, release published |
| Device tests | emulator run [52060219911](https://github.com/saturogojo777/DR-RESTORE/actions/runs/52060219911) on `3e57cb0` | **10 tests, 0 failed** (1 + 1 + 7 + 1 across the four classes) |
| Released APK | [`v0.9.0-phase8-ui`](https://github.com/saturogojo777/DR-RESTORE/releases/tag/v0.9.0-phase8-ui) | `app-debug.apk` 10,698,853 B · sha256 `ff01eb6003d7e364405557de67b2d83545ab173d16848095590860feb0fa11df` |

The numbers the screenshots below show are the measured ones: `files still on disk: 7`,
`images carved: 1`, `message rows: 40`, `freed db rows: 82`, `Images (1)` from
`7 file(s) carved, 112594 B read`, `Messages (40) · WhatsApp 4 chats`, and
`saved: Text report: 5029 B → Download/DR-Restore/dr-restore-….txt`. Those fixtures are the ones
Phase 3 pinned, so a redesign that changed a number would have been visible immediately.

New on-device test: `ShellUiTest` asserts the wordmark, the build tag it prints, both tab labels, the
probe hero, and that switching to Recover really renders the Recover screen ("All-files settings" +
"Run scan"). The existing `RecoverScanInstrumentedTest` gained two assertions for the redesigned
report ("files still on disk", "images carved") on top of its Phase 2–7 checks, which still pass
unchanged: chat rows stay collapsed until tapped, `· message [` appears only after the tap, the
export file is really in `Download/DR-Restore` and listed by MediaStore, and the share intent carries
that exact file.

Screenshots taken **on the emulator, by the app itself** (`captureToImage` in `UiScreenshots.kt`),
pulled out of the sandbox by the emulator job and committed so the redesign is visible in the repo:

| File | State |
|---|---|
| [`docs/ui/ui-probe.png`](docs/ui/ui-probe.png) | shell + Probe tab: wordmark, build tag, device tag, access rows, "What this phone allows" |
| [`docs/ui/ui-recover.png`](docs/ui/ui-recover.png) | shell + Recover tab before any scan: access banner, hero, empty state |
| [`docs/ui/ui-stats.png`](docs/ui/ui-stats.png) | a real scan: hero, 2×2 stat tiles (7 / 1 / 40 / 82), summary, image tile with evidence chip and hash |
| [`docs/ui/ui-report.png`](docs/ui/ui-report.png) | the same scan further down: chat rows, `Files (7)` grouped by evidence |
| [`docs/ui/ui-export.png`](docs/ui/ui-export.png) | the export card after a real `Text report` export, with the copy card above it |

## 6. What the first screenshots caught

The screenshots were not a formality. The first device pass compiled, kept all 109 unit tests green
and passed every behaviour assertion — and still showed three layout defects, because the tests check
text and behaviour, not geometry:

1. the access sentence was drawn inside a `CircleShape` pill, so a four-line summary had its first and
   last characters clipped ("`sdk=34`" lost its `s`). Fixed by replacing it with a `StatusBanner`
   (verdict + monospace snapshot in a rounded rectangle) and by making `StatusPill` fall back to a
   rounded rectangle for labels longer than 22 characters;
2. the export format chips were centred at different heights once `CSV (messages)` wrapped onto a
   second line. The row now measures at `IntrinsicSize.Min` and each chip fills it;
3. the empty state repeated the hero's heading ("Nothing scanned yet"), and the probe's access
   snapshot read as body copy rather than as an identifier. The card now says "What a scan reads", and
   the snapshot is monospace.

All three are in commit `66ae73a`, and the screenshots below are from the run after that fix.

## 7. What this phase does not prove

- **No pixel-parity with the mockups.** The screenshots are the shipped layout on API 34; there is no
  golden-image test, so "looks like the concept" is a review judgement, not a measurement.
- **No frame/jank measurement.** Springs are used with published parameters, but nothing here measures
  dropped frames; that needs Macrobenchmark, which is not in this build.
- **Dark mode is not exercised on the device.** The emulator runs light; the dark palette is covered by
  the code path being a token swap, not by a screenshot. Treat dark as implemented, not as verified.
- **One device, one API level.** API 34 (`pixel_5` AVD, swiftshader). No foldable/large-screen layout
  pass, and no right-to-left run.
- **The animated counters are presentation only.** `StatTile` animates to the measured number; if the
  animation were wrong the number would still be `report.*Count`, which is why the tests read the
  report, not the pixels.
- **Accessibility has no automated gate.** Contrast was chosen by hand (ink on paper, white on the
  gradient's darker half), text alternatives exist for every coloured chip, and reduced motion is
  honoured — but there is no TalkBack test in CI.
