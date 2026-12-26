package com.drrestore.app.domain.export

import com.drrestore.app.domain.messages.RecoveredMessage
import com.drrestore.app.domain.model.CarvedImageRef
import com.drrestore.app.domain.model.DatabaseRecovery
import com.drrestore.app.domain.model.DatabaseRecoveryReport
import com.drrestore.app.domain.model.DatabaseScanTarget
import com.drrestore.app.domain.model.FileScanResult
import com.drrestore.app.domain.model.FileScanStats
import com.drrestore.app.domain.model.ImageCarveResult
import com.drrestore.app.domain.model.ImageEvidence
import com.drrestore.app.domain.model.RecoveryReport
import com.drrestore.app.domain.model.RecoverySource
import com.drrestore.app.domain.model.SkippedDatabase
import com.drrestore.app.domain.model.SqliteRecoveryResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The export is the part of this app a user keeps and shows to someone else, so the tests are about
 * fidelity rather than looks: arbitrary recovered text must survive CSV and JSON unchanged, nothing
 * may be invented, and the same report must always render the same bytes.
 */
class RecoveryExporterTest {

    private fun message(
        body: String,
        conversation: String = "a@s.whatsapp.net",
        table: String = "message",
        timestamp: Long? = 1_700_000_000_000L,
    ) = RecoveredMessage(
        conversation = conversation,
        timestampMs = timestamp,
        body = body,
        table = table,
        source = RecoverySource.PAGE_CARVE,
    )

    private fun report(
        messages: List<RecoveredMessage> = listOf(message("hello"), message("dusra", timestamp = 1_700_000_060_000L)),
        notes: List<String> = listOf("All-files access is not granted."),
        images: List<CarvedImageRef> = listOf(
            CarvedImageRef(
                sourcePath = "/sdcard/.trashed-99-a.jpg",
                evidence = ImageEvidence.CARVED_JPEG,
                offset = 128,
                lengthBytes = 55482,
                width = 320,
                height = 240,
                sha256 = "a229a27d54b2c0ffee",
            ),
        ),
    ): RecoveryReport = RecoveryReport(
        files = FileScanResult(
            files = emptyList(),
            stats = listOf(
                FileScanStats(
                    volumeId = "primary",
                    rootPath = "/storage/emulated/0",
                    readable = true,
                    directoriesVisited = 12,
                    entriesSeen = 300,
                    deniedDirectories = 2,
                    durationMs = 900,
                    budgetExhausted = false,
                ),
            ),
        ),
        databases = DatabaseRecoveryReport(
            recovered = listOf(
                DatabaseRecovery(
                    target = DatabaseScanTarget("/sdcard/Documents/msgstore.db", 32768, hasWal = false, hasJournal = false),
                    result = SqliteRecoveryResult(
                        records = emptyList(),
                        liveRowCount = 181,
                        acceptedBySource = mapOf(RecoverySource.PAGE_CARVE to 39, RecoverySource.FILE_CARVE to 2),
                        tablesFound = listOf("chat", "message"),
                        pageSize = 4096,
                        pageCount = 8,
                        secureDeleteSuspected = false,
                    ),
                ),
            ),
            skipped = listOf(SkippedDatabase("/sdcard/huge.db", "larger than 32 MB")),
            candidatesSeen = 4,
            durationMs = 1200,
            messages = messages,
        ),
        startedAtEpochMs = 1_700_000_100_000L,
        durationMs = 1337,
        notes = notes,
        images = ImageCarveResult(
            images = images,
            filesScanned = 7,
            filesSkipped = 1,
            bytesScanned = 112_594,
            limitReached = false,
            durationMs = 40,
        ),
    )

    @Test
    fun `csv quotes commas quotes and newlines so one message stays one row`() {
        assertEquals("plain", RecoveryExporter.csvField("plain"))
        assertEquals("\"a,b\"", RecoveryExporter.csvField("a,b"))
        assertEquals("\"say \"\"hi\"\"\"", RecoveryExporter.csvField("say \"hi\""))
        assertEquals("\"line one\nline two\"", RecoveryExporter.csvField("line one\nline two"))
        assertEquals("\"cr\rhere\"", RecoveryExporter.csvField("cr\rhere"))
    }

    @Test
    fun `csv has a header and exactly one row per message`() {
        val messages = listOf(
            message("hello, world"),
            message("quote \" and\nnewline", conversation = "+923001234567", table = "sms"),
        )
        val csv = RecoveryExporter.render(report(messages = messages), ExportFormat.CSV)
        assertTrue(csv.startsWith("platform,conversation,timestamp_iso,timestamp_ms,body,table,source\n"))
        assertTrue(csv.contains("WHATSAPP,a@s.whatsapp.net,2023-11-14T22:13:20Z,1700000000000,\"hello, world\""))
        assertTrue(csv.contains("SMS_MMS,+923001234567,"))
        // RFC 4180: a newline inside a quoted field is data, so the row is counted by its prefix and
        // the embedded newline must not start a new line of its own
        val rowStarts = Regex("(?m)^(WHATSAPP|SMS_MMS),").findAll(csv).count()
        assertEquals("one row per message", 2, rowStarts)
        assertTrue(csv.contains("\"quote \"\" and\nnewline\""))
    }

    @Test
    fun `json escapes quotes backslashes newlines and control characters`() {
        assertEquals("\"say \\\"hi\\\"\"", RecoveryExporter.jsonString("say \"hi\""))
        assertEquals("\"back\\\\slash\"", RecoveryExporter.jsonString("back\\slash"))
        assertEquals("\"line\\nbreak\"", RecoveryExporter.jsonString("line\nbreak"))
        assertEquals("\"tab\\there\"", RecoveryExporter.jsonString("tab\there"))
        assertEquals("\"bell\\u0007\"", RecoveryExporter.jsonString("bell\u0007"))
    }

    @Test
    fun `json carries the counts, images and messages`() {
        val json = RecoveryExporter.render(report(), ExportFormat.JSON)
        assertTrue(json.trimStart().startsWith("{"))
        assertTrue(json.trimEnd().endsWith("}"))
        assertTrue(json.contains("\"message_count\": 2"))
        assertTrue(json.contains("\"image_count\": 1"))
        assertTrue(json.contains("\"sha256\": \"a229a27d54b2c0ffee\""))
        assertTrue(json.contains("\"offset\": 128"))
        assertTrue(json.contains("\"page_size\": 4096"))
        assertTrue(json.contains("\"secure_delete_suspected\": false"))
        assertTrue(json.contains("\"reason\": \"larger than 32 MB\""))
        assertTrue(json.contains("\"timestamp_utc\": \"2023-11-14T22:13:20Z\""))
        assertEquals("braces must balance", json.count { it == '{' }, json.count { it == '}' })
        assertEquals("brackets must balance", json.count { it == '[' }, json.count { it == ']' })
    }

    @Test
    fun `text report states the totals, the evidence and the limits`() {
        val text = RecoveryExporter.render(report(), ExportFormat.TEXT)
        assertTrue(text.contains("messages: 2"))
        assertTrue(text.contains("images carved (sha256-deduplicated): 1"))
        assertTrue(text.contains("database rows (absent from a live b-tree): 0"))
        assertTrue(text.contains("-- [WHATSAPP] a@s.whatsapp.net (2)"))
        assertTrue(text.contains("1_700_000_000_000") || text.contains("1700000000000 | hello"))
        assertTrue(text.contains("SKIPPED /sdcard/huge.db: larger than 32 MB"))
        assertTrue(text.contains("- All-files access is not granted."))
        assertTrue(text.contains("page_size=4096"))
        assertTrue(text.contains("sha256=a229a27d54b2c0ffee"))
    }

    @Test
    fun `an empty report renders in every format without inventing anything`() {
        val empty = RecoveryReport(
            files = FileScanResult(emptyList(), emptyList()),
            databases = DatabaseRecoveryReport(emptyList(), emptyList(), candidatesSeen = 0, durationMs = 0),
            startedAtEpochMs = 1_700_000_000_000L,
            durationMs = 0,
        )
        val text = RecoveryExporter.render(empty, ExportFormat.TEXT)
        assertTrue(text.contains("(none)"))
        assertFalse(text.contains("WhatsApp"))
        val json = RecoveryExporter.render(empty, ExportFormat.JSON)
        assertTrue(json.contains("\"message_count\": 0"))
        assertTrue(json.contains("\"images\": [\n  ],"))
        assertEquals(0, RecoveryExporter.render(empty, ExportFormat.CSV).trimEnd().lines().size - 1)
    }

    @Test
    fun `the same report always renders the same bytes`() {
        val first = RecoveryExporter.render(report(), ExportFormat.JSON)
        val second = RecoveryExporter.render(report(), ExportFormat.JSON)
        assertEquals(first, second)
        assertEquals(
            RecoveryExporter.render(report(), ExportFormat.CSV),
            RecoveryExporter.render(report(), ExportFormat.CSV),
        )
    }

    @Test
    fun `a message without a timestamp keeps an empty timestamp in csv`() {
        val csv = RecoveryExporter.render(
            report(messages = listOf(message("no time", timestamp = null))),
            ExportFormat.CSV,
        )
        val row = csv.trimEnd().lines()[1]
        assertEquals("WHATSAPP,a@s.whatsapp.net,,,no time,message,PAGE_CARVE", row)
    }
}
