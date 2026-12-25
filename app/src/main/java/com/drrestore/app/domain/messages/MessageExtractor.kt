package com.drrestore.app.domain.messages

import com.drrestore.app.domain.model.RecoveredRecord
import com.drrestore.app.domain.model.RecoverySource

/** One message-shaped row lifted out of a recovered database page. */
data class RecoveredMessage(
    val conversation: String?,
    val timestampMs: Long?,
    val body: String,
    val table: String,
    val source: RecoverySource,
)

/**
 * Turns recovered rows into messages, using the column names the two relevant schemas actually use.
 *
 * The engine reports raw rows; without this step a recovered WhatsApp row is just a list of strings.
 * The mapping is deliberately name-based rather than schema-hardcoded, because the same databases
 * exist in several shapes (`message`, `message_view`, `sms`, `mms`) across app versions:
 *
 *  - body: `data`, `body`, `text`, `message`, `caption`, `content`
 *  - conversation: `key_remote_jid`, `remote_jid`, `address`, `jid`, `chat`, `sender`
 *  - timestamp: `timestamp`, `date`, `date_sent`, `received_timestamp`
 *
 * A row is only treated as a message when it has a body column; everything else stays a plain
 * recovered row, so nothing is relabelled as a chat message by accident.
 */
class MessageExtractor {

    fun extract(records: List<RecoveredRecord>): List<RecoveredMessage> = records.mapNotNull { record ->
        val byName = record.fields.associate { it.column.lowercase() to it.value }
        val body = firstNonBlank(byName, BODY_COLUMNS) ?: return@mapNotNull null
        if (body.length < 2) return@mapNotNull null
        if (looksBinary(body)) return@mapNotNull null
        RecoveredMessage(
            conversation = firstNonBlank(byName, CONVERSATION_COLUMNS),
            timestampMs = firstNonBlank(byName, TIMESTAMP_COLUMNS)?.toLongOrNull()?.let { normalise(it) },
            body = body,
            table = record.table,
            source = record.source,
        )
    }.distinctBy { Triple(it.table, it.conversation, it.body + (it.timestampMs ?: 0L)) }

    /** WhatsApp stores milliseconds, SMS stores seconds; the UI needs one unit. */
    private fun normalise(value: Long): Long = if (value in 1_000_000_000L..9_999_999_999L) value * 1000 else value

    private fun looksBinary(text: String): Boolean {
        var weird = 0
        for (ch in text) if (ch.code < 0x20 && ch != '\n' && ch != '\t' && ch != '\r') weird++
        return weird * 10 > text.length
    }

    private fun firstNonBlank(map: Map<String, String?>, candidates: List<String>): String? {
        for (name in candidates) {
            val value = map[name]
            if (!value.isNullOrBlank()) return value
        }
        return null
    }

    private companion object {
        val BODY_COLUMNS = listOf("data", "body", "text", "message", "caption", "content")
        val CONVERSATION_COLUMNS = listOf(
            "key_remote_jid", "remote_jid", "address", "jid", "chat", "sender", "number",
        )
        val TIMESTAMP_COLUMNS = listOf("timestamp", "date", "date_sent", "received_timestamp")
    }
}
