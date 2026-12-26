package com.drrestore.app.domain.messages

/**
 * Which schema a message was carved out of. Decided from the table name, because that is the only
 * evidence a recovered row carries: a carved `sms` row and a carved `message` row are both just
 * values, but they mean different things to a user.
 */
enum class MessagePlatform {
    WHATSAPP,
    SMS_MMS,
    OTHER;

    companion object {
        /** `sms`, `mms`, `sms_mms` … WhatsApp keeps `message`, `message_view`, `messages`. */
        fun of(table: String): MessagePlatform {
            val name = table.lowercase()
            return when {
                name.contains("sms") || name.contains("mms") -> SMS_MMS
                name.contains("message") || name.contains("msg") || name.contains("whatsapp") -> WHATSAPP
                else -> OTHER
            }
        }
    }
}

/**
 * One conversation, as reconstructed from recovered rows.
 *
 * The timestamps are *not* repaired: a carved row can carry a nonsense timestamp that still decodes,
 * so [latestTimestampMs] is the newest plausible value and [messages] keeps the order a user reads.
 */
data class MessageThread(
    val platform: MessagePlatform,
    val conversation: String,
    val messages: List<RecoveredMessage>,
) {
    val key: String get() = "${platform.name}|$conversation"

    val count: Int get() = messages.size

    /** Newest first; rows whose timestamp did not decode are kept but sorted last. */
    val latestTimestampMs: Long? get() = messages.firstNotNullOfOrNull { it.timestampMs }

    val undatedCount: Int get() = messages.count { it.timestampMs == null }
}

/**
 * Groups recovered messages into conversations.
 *
 * Deliberately conservative: a message without a conversation column cannot be attributed to a chat,
 * so all of those land in one clearly-labelled bucket per platform instead of being dropped or
 * guessed into a chat.
 */
object MessageThreads {

    const val UNKNOWN_CONVERSATION = "(no chat column)"

    fun group(messages: List<RecoveredMessage>, perThreadLimit: Int = 300): List<MessageThread> {
        if (messages.isEmpty()) return emptyList()
        val buckets = LinkedHashMap<String, MutableList<RecoveredMessage>>()
        val meta = HashMap<String, Pair<MessagePlatform, String>>()
        for (message in messages) {
            val platform = MessagePlatform.of(message.table)
            val conversation = message.conversation?.takeIf { it.isNotBlank() } ?: UNKNOWN_CONVERSATION
            val key = "${platform.name}|$conversation"
            meta[key] = platform to conversation
            buckets.getOrPut(key) { mutableListOf() } += message
        }
        return buckets.map { (key, rows) ->
            val (platform, conversation) = meta.getValue(key)
            MessageThread(
                platform = platform,
                conversation = conversation,
                messages = rows
                    .sortedWith(compareByDescending<RecoveredMessage> { it.timestampMs ?: Long.MIN_VALUE }
                        .thenByDescending { it.body.length })
                    .take(perThreadLimit),
            )
        }.sortedWith(
            compareBy<MessageThread> { it.platform.ordinal }
                .thenByDescending { it.latestTimestampMs ?: Long.MIN_VALUE }
                .thenBy { it.conversation },
        )
    }

    /** Counts shown in the summary line: "WhatsApp 2 chats / SMS 1 chat". */
    fun describe(threads: List<MessageThread>): String {
        if (threads.isEmpty()) return "no chats"
        return MessagePlatform.entries.mapNotNull { platform ->
            val count = threads.count { it.platform == platform }
            if (count == 0) null else "${platform.singular} $count chat" + if (count == 1) "" else "s"
        }.joinToString(" · ")
    }
}

/** Short label for the platform headers in the browser. */
val MessagePlatform.singular: String
    get() = when (this) {
        MessagePlatform.WHATSAPP -> "WhatsApp"
        MessagePlatform.SMS_MMS -> "SMS/MMS"
        MessagePlatform.OTHER -> "Other"
    }
