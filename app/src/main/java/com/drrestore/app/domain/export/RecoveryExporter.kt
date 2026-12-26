package com.drrestore.app.domain.export

import com.drrestore.app.domain.messages.MessageThreads
import com.drrestore.app.domain.model.CarvedImageRef
import com.drrestore.app.domain.model.RecoveryReport
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** The formats a report can be exported in. */
enum class ExportFormat(
    val extension: String,
    val mimeType: String,
    val label: String,
) {
    TEXT("txt", "text/plain", "Text report"),
    JSON("json", "application/json", "JSON"),
    CSV("csv", "text/csv", "CSV (messages)"),
}

/**
 * Turns one [RecoveryReport] into bytes a user can keep.
 *
 * Three properties matter more than the layout:
 *
 *  - **nothing is invented**: every line comes from the report, and a value the engine could not
 *    decode stays empty / labelled instead of being filled in;
 *  - **it is deterministic**: the same report renders the same bytes, so a diff between two exports
 *    only shows what actually changed between two scans;
 *  - **it is machine-readable where it claims to be**: JSON is escaped by hand (no reflection, no
 *    serialization library) and CSV quotes commas, quotes and newlines, because a recovered WhatsApp
 *    body is arbitrary text and will contain all three.
 */
object RecoveryExporter {

    private val isoFormatter: DateTimeFormatter =
        DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).withZone(ZoneId.of("UTC"))

    fun render(report: RecoveryReport, format: ExportFormat, zone: ZoneId = ZoneId.systemDefault()): String =
        when (format) {
            ExportFormat.TEXT -> text(report, zone)
            ExportFormat.JSON -> json(report)
            ExportFormat.CSV -> csv(report)
        }

    fun isoUtc(epochMs: Long): String = isoFormatter.format(Instant.ofEpochMilli(epochMs))

    // ------------------------------------------------------------------ text

    private fun text(report: RecoveryReport, zone: ZoneId): String = buildString {
        appendLine("DR-RESTORE recovery report")
        appendLine("generated_utc: ${isoUtc(report.startedAtEpochMs + report.durationMs)}")
        appendLine("scan_started_utc: ${isoUtc(report.startedAtEpochMs)}")
        appendLine("scan_duration_ms: ${report.durationMs}")
        appendLine()
        appendLine("== TOTALS ==")
        appendLine("files (evidence on disk): ${report.recoveredFileCount}")
        appendLine("database rows (absent from a live b-tree): ${report.databaseRowCount}")
        appendLine("images carved (sha256-deduplicated): ${report.carvedImageCount}")
        appendLine("messages: ${report.messageCount}")
        appendLine("volumes readable: ${report.files.readableVolumes}/${report.files.stats.size}")
        appendLine("directories denied: ${report.files.deniedDirectories}")
        appendLine()

        appendLine("== ACCESS ==")
        appendLine(report.files.stats.joinToString("\n") { stat ->
            "${stat.volumeId} root=${stat.rootPath} readable=${stat.readable} entries=${stat.entriesSeen} " +
                "denied=${stat.deniedDirectories} exhausted=${stat.budgetExhausted}" +
                (stat.error?.let { " error=$it" } ?: "")
        }.ifEmpty { "(no volume was walked)" })
        appendLine()

        appendLine("== FILES ==")
        if (report.files.files.isEmpty()) appendLine("(none)")
        for (evidence in com.drrestore.app.domain.model.FileEvidence.values()) {
            val group = report.files.files.filter { it.evidence == evidence }
            if (group.isEmpty()) continue
            appendLine("-- $evidence (${group.size})")
            group.forEach { file ->
                appendLine("   ${file.sizeBytes}B ${file.path}")
            }
        }
        appendLine()

        appendLine("== IMAGES ==")
        val images = report.images
        appendLine(
            "carved=${images.images.size} files_scanned=${images.filesScanned} " +
                "files_skipped=${images.filesSkipped} bytes_read=${images.bytesScanned} " +
                "limit_reached=${images.limitReached}",
        )
        for (image in images.images) appendLine("   ${imageLine(image)}")
        if (images.images.isEmpty()) appendLine("(none)")
        appendLine()

        appendLine("== MESSAGES ==")
        val threads = MessageThreads.group(report.databases.messages)
        if (threads.isEmpty()) {
            appendLine("(none)")
        } else {
            appendLine("${report.messageCount} messages in ${threads.size} chats")
            for (thread in threads) {
                appendLine("-- [${thread.platform}] ${thread.conversation} (${thread.count})")
                for (message in thread.messages) {
                    appendLine(
                        "   ${message.timestampMs ?: "-"} | ${message.body} | ${message.table} | ${message.source}",
                    )
                }
            }
        }
        appendLine()

        appendLine("== DATABASES ==")
        for (database in report.databases.recovered) {
            val result = database.result
            appendLine(
                "-- ${database.target.path} tables=${result.tablesFound} live_rows=${result.liveRowCount} " +
                    "recovered_rows=${result.records.size} page_size=${result.pageSize} pages=${result.pageCount} " +
                    "wal=${result.walValidFrames}/${result.walFrames} journal_pages=${result.journalValidPages} " +
                    "secure_delete_suspected=${result.secureDeleteSuspected}",
            )
            result.acceptedBySource.forEach { (source, count) -> appendLine("   $source=$count") }
            result.note?.let { appendLine("   note: $it") }
        }
        for (skipped in report.databases.skipped) {
            appendLine("-- SKIPPED ${skipped.path}: ${skipped.reason}")
        }
        if (report.databases.recovered.isEmpty() && report.databases.skipped.isEmpty()) appendLine("(none)")
        appendLine()

        appendLine("== LIMITS ==")
        if (report.notes.isEmpty()) appendLine("(none reported)") else report.notes.forEach { appendLine("- $it") }
        appendLine()
        appendLine("Timestamps are rendered by the device in $zone; raw epoch milliseconds are in the CSV/JSON export.")
    }

    private fun imageLine(image: CarvedImageRef): String =
        "${image.evidence} ${image.width ?: "?"}x${image.height ?: "?"} ${image.lengthBytes}B " +
            "offset=${image.offset} sha256=${image.sha256} from=${image.sourcePath}"

    // ------------------------------------------------------------------ csv

    private fun csv(report: RecoveryReport): String = buildString {
        appendLine("platform,conversation,timestamp_iso,timestamp_ms,body,table,source")
        for (thread in MessageThreads.group(report.databases.messages)) {
            for (message in thread.messages) {
                appendLine(
                    listOf(
                        thread.platform.name,
                        thread.conversation,
                        message.timestampMs?.let { isoUtc(it) } ?: "",
                        message.timestampMs?.toString() ?: "",
                        message.body,
                        message.table,
                        message.source.name,
                    ).joinToString(",") { csvField(it) },
                )
            }
        }
    }

    /**
     * RFC 4180 quoting. A recovered body is arbitrary text: a comma would shift the columns, a quote
     * would break the parse, and a newline would silently turn one message into two rows.
     */
    internal fun csvField(value: String): String {
        val needsQuotes = value.any { it == ',' || it == '"' || it == '\n' || it == '\r' }
        if (!needsQuotes) return value
        return buildString {
            append('"')
            for (ch in value) {
                if (ch == '"') append("\"\"") else append(ch)
            }
            append('"')
        }
    }

    // ------------------------------------------------------------------ json

    private fun json(report: RecoveryReport): String = buildString {
        appendLine("{")
        field("generated_utc", isoUtc(report.startedAtEpochMs + report.durationMs), last = false)
        field("scan_started_utc", isoUtc(report.startedAtEpochMs), last = false)
        number("scan_duration_ms", report.durationMs, last = false)
        number("files", report.recoveredFileCount, last = false)
        number("database_rows", report.databaseRowCount, last = false)
        number("image_count", report.carvedImageCount, last = false)
        number("message_count", report.messageCount, last = false)
        number("directories_denied", report.files.deniedDirectories, last = false)
        appendLine("  \"images\": [")
        report.images.images.forEachIndexed { index, image ->
            appendLine(
                "    {" +
                    "\"kind\": ${jsonString(image.evidence.name)}, " +
                    "\"source_path\": ${jsonString(image.sourcePath)}, " +
                    "\"offset\": ${image.offset}, " +
                    "\"length_bytes\": ${image.lengthBytes}, " +
                    "\"width\": ${image.width ?: "null"}, " +
                    "\"height\": ${image.height ?: "null"}, " +
                    "\"sha256\": ${jsonString(image.sha256)}" +
                    "}" + if (index == report.images.images.lastIndex) "" else ",",
            )
        }
        appendLine("  ],")
        appendLine("  \"threads\": [")
        val threads = MessageThreads.group(report.databases.messages)
        threads.forEachIndexed { threadIndex, thread ->
            appendLine("    {")
            appendLine("      \"platform\": ${jsonString(thread.platform.name)},")
            appendLine("      \"conversation\": ${jsonString(thread.conversation)},")
            appendLine("      \"count\": ${thread.count},")
            appendLine("      \"latest_timestamp_ms\": ${thread.latestTimestampMs ?: "null"},")
            appendLine("      \"messages\": [")
            thread.messages.forEachIndexed { messageIndex, message ->
                appendLine(
                    "        {" +
                        "\"timestamp_ms\": ${message.timestampMs ?: "null"}, " +
                        "\"timestamp_utc\": ${message.timestampMs?.let { jsonString(isoUtc(it)) } ?: "null"}, " +
                        "\"body\": ${jsonString(message.body)}, " +
                        "\"table\": ${jsonString(message.table)}, " +
                        "\"source\": ${jsonString(message.source.name)}" +
                        "}" + if (messageIndex == thread.messages.lastIndex) "" else ",",
                )
            }
            appendLine("      ]")
            appendLine("    }" + if (threadIndex == threads.lastIndex) "" else ",")
        }
        appendLine("  ],")
        appendLine("  \"databases\": [")
        report.databases.recovered.forEachIndexed { index, database ->
            val result = database.result
            appendLine(
                "    {" +
                    "\"path\": ${jsonString(database.target.path)}, " +
                    "\"size_bytes\": ${database.target.sizeBytes}, " +
                    "\"page_size\": ${result.pageSize}, " +
                    "\"page_count\": ${result.pageCount}, " +
                    "\"live_rows\": ${result.liveRowCount}, " +
                    "\"recovered_rows\": ${result.records.size}, " +
                    "\"wal_frames\": ${result.walFrames}, " +
                    "\"wal_valid_frames\": ${result.walValidFrames}, " +
                    "\"journal_valid_pages\": ${result.journalValidPages}, " +
                    "\"secure_delete_suspected\": ${result.secureDeleteSuspected}" +
                    "}" + if (index == report.databases.recovered.lastIndex) "" else ",",
            )
        }
        appendLine("  ],")
        appendLine("  \"skipped_databases\": [")
        report.databases.skipped.forEachIndexed { index, skipped ->
            appendLine(
                "    {\"path\": ${jsonString(skipped.path)}, \"reason\": ${jsonString(skipped.reason)}}" +
                    if (index == report.databases.skipped.lastIndex) "" else ",",
            )
        }
        appendLine("  ],")
        appendLine("  \"notes\": [")
        report.notes.forEachIndexed { index, note ->
            appendLine("    ${jsonString(note)}" + if (index == report.notes.lastIndex) "" else ",")
        }
        appendLine("  ]")
        appendLine("}")
    }

    private fun StringBuilder.field(name: String, value: String, last: Boolean) {
        appendLine("  \"$name\": ${jsonString(value)}" + if (last) "" else ",")
    }

    private fun StringBuilder.number(name: String, value: Long, last: Boolean) {
        appendLine("  \"$name\": $value" + if (last) "" else ",")
    }

    private fun StringBuilder.number(name: String, value: Int, last: Boolean) = number(name, value.toLong(), last)

    /** JSON string escaping: quotes, backslashes and every control character. */
    internal fun jsonString(value: String): String = buildString {
        append('"')
        for (ch in value) {
            when {
                ch == '"' -> append("\\\"")
                ch == '\\' -> append("\\\\")
                ch == '\n' -> append("\\n")
                ch == '\r' -> append("\\r")
                ch == '\t' -> append("\\t")
                ch < ' ' -> append("\\u%04x".format(ch.code))
                else -> append(ch)
            }
        }
        append('"')
    }
}
