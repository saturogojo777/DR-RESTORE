# Phase 4 — browsing recovered messages as conversations

Phase 3 could say "40 messages". A user cannot read 40 rows in a flat list, and the list hid the most
important fact about them: they belong to 20 different chats, from two different apps. Phase 4 turns
rows into a chat list.

Nothing here invents a contact: a conversation is named by the value of the conversation column of the
recovered row, nothing more. No address book is read, no number is resolved to a name.

## What changed

| File | What it does |
|---|---|
| `domain/messages/MessageThreads.kt` | Groups rows by **platform** (from the table name) and **conversation**; orders rows newest-first, threads by platform then recency |
| `ui/format/MessageTime.kt` | Renders a timestamp in the user's zone, and labels an impossible one as *unusable* |
| `ui/recovery/MessageBrowser.kt` | Collapsed-by-default chat list: count + newest day per chat, tap to open the rows |
| `ui/recovery/Labels.kt` | The single place where enums become human text |
| `ui/recovery/RecoveryScreen.kt` | Flat 25-row dump replaced by the browser; heading is now `Messages (40) · WhatsApp 20 chats` |

### Platform is inferred, and says which schema it came from

`MessagePlatform.of(table)`:

| Table name contains | Platform |
|---|---|
| `sms`, `mms` | `SMS_MMS` |
| `message`, `msg`, `whatsapp` | `WHATSAPP` |
| anything else | `OTHER` |

That is the only evidence available: the row is bytes, and the table it was carved out of is what
makes it an SMS or a WhatsApp message. The UI never claims WhatsApp for a row it cannot attribute.

### Rows that cannot be attributed are kept, not dropped

A recovered row without a conversation column lands in one bucket per platform labelled
`(no chat column)`. It is shown last, and the count is visible. Silently dropping it would make the
message total disagree with the database section on the same screen.

### Timestamps are evidence, not truth

A carved row can carry an integer that decodes fine and is centuries away from any message. Anything
outside 2001-09-09 … 2286-11-20 renders as `unusable timestamp (…)` instead of being formatted into a
plausible-looking date. The row stays visible — it is still recovered data — but nothing on screen
pretends to know when it was sent. Rows with no timestamp render `no timestamp` and are counted as
`N undated` in the chat header.

## Measured

Unit tests (`MessageThreadsTest` 9, `MessageTimeTest` 5), all passing in CI:

| Case | Asserted |
|---|---|
| two chats, two schemas | 3 threads, WhatsApp before SMS/MMS, newest chat first inside a platform |
| rows without a conversation column | one labelled bucket, all 3 rows kept |
| undated row | sorts last, `undatedCount = 1`, newest timestamp still reported |
| a thread with nothing dated | `latestTimestampMs = null` (not `0`, not now) |
| table → platform | `sms`, `mms`, `sms_mms` → SMS/MMS; `message`, `message_view`, `wa_msg` → WhatsApp; `notes` → Other |
| summary line | `WhatsApp 2 chats · SMS/MMS 1 chat`, `WhatsApp 1 chat`, `no chats` |
| per-thread limit | 3 of 10 rows kept, newest three, in order |
| timestamp | `1_700_000_000_000` → `2023-11-14 22:13` UTC / `2023-11-15 03:13` Karachi |
| impossible timestamp | `0`, `-1`, `Long.MAX_VALUE` → `unusable timestamp (…)`; `null` → `no timestamp` |

Device (emulator, API 34, same seeded database as Phase 3):

| Check | Result |
|---|---|
| seed | 200 messages, 40 deleted, `secure_delete` off, pageSize 4096 |
| recovered / false claims | **40/40 (100 %)**, **0/160** live rows claimed |
| `Messages (40) · WhatsApp 20 chats` rendered | asserted via Compose semantics |
| browser rows before tapping a chat | **0** (collapsed by default) |
| after tapping `…@s.whatsapp.net` | a browser row (timestamp · table · source) and a body row are displayed |

The failure that forced the last assertion is worth keeping: `DRR-` appeared **25** times before any
tap, because the raw row list in the Databases section also shows bodies. Counting the browser's own
row format (`· message [source]`) is what actually proves the chat opened.

## Build proof (Phase 4)

- code + tests: commit `f9ab38d` —
  <https://github.com/saturogojo777/DR-RESTORE/actions/runs/51895402215> (success):
  `assembleDebug` 3m 20s, `assembleDebugAndroidTest` 42s, `testDebugUnitTest` 30s,
  **76 unit tests / 0 failed**
- device run: <https://github.com/saturogojo777/DR-RESTORE/actions/runs/51899475774> (success,
  commit `f53ee0d`): 3 instrumented suites, **0 failed**, `RecoverScanInstrumentedTest` 2 tests 0 failed
- fixed on the way: the heading assertion used the old exact string (the count of chats is now part of
  it), and the "collapsed" assertion counted bodies instead of browser rows.

## Evidence limits

- Same as Phase 3: no physical device, no real `msgstore.db`, emulator sdcard nearly empty.
- Conversations are identified by whatever the row's conversation column holds. A real WhatsApp
  `msgstore.db` uses jid-like values; a real `sms` table uses phone numbers. Neither is resolved to a
  contact name, by design.
- The SMS/MMS path is **schema-only**: the telephony databases live in `/data/data` and stay
  unreachable without root, so an `SMS / MMS` header can only appear for a database that was readable
  on shared storage. On most phones it will not appear at all, and the notes on screen say why.
- Chat order inside a thread uses the timestamp; a thread whose rows are all undated is ordered by
  body length, which is a stable tie-break, not a chronology.
- `MAX_THREAD_ROWS = 40` rows per chat and 25 raw rows per database block: the counters state the
  totals, so a truncated view is never mistaken for the whole result.
