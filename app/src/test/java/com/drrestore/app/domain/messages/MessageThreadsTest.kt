package com.drrestore.app.domain.messages

import com.drrestore.app.domain.model.RecoverySource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Grouping is the step that turns 40 anonymous rows into "20 chats". Everything it decides is visible
 * to a user, so it is tested against the shapes real recovered rows take: messages from two schemas,
 * rows without a conversation column, and rows whose timestamp did not decode.
 */
class MessageThreadsTest {

    private fun message(
        conversation: String?,
        body: String,
        timestamp: Long? = 1_700_000_000_000L,
        table: String = "message",
    ) = RecoveredMessage(
        conversation = conversation,
        timestampMs = timestamp,
        body = body,
        table = table,
        source = RecoverySource.PAGE_CARVE,
    )

    @Test
    fun `messages are grouped by conversation and platform`() {
        val threads = MessageThreads.group(
            listOf(
                message("a@s.whatsapp.net", "one", timestamp = 1_700_000_000_000L),
                message("a@s.whatsapp.net", "two", timestamp = 1_700_000_060_000L),
                message("b@s.whatsapp.net", "three", timestamp = 1_700_000_120_000L),
                message("+923001234567", "sms one", timestamp = 1_700_000_180_000L, table = "sms"),
            ),
        )
        assertEquals(3, threads.size)
        val whatsapp = threads.filter { it.platform == MessagePlatform.WHATSAPP }
        assertEquals(2, whatsapp.size)
        // newest conversation first inside a platform
        assertEquals("b@s.whatsapp.net", whatsapp.first().conversation)
        val chatA = whatsapp.single { it.conversation == "a@s.whatsapp.net" }
        assertEquals(2, chatA.count)
        assertEquals(listOf("two", "one"), chatA.messages.map { it.body })
        assertEquals(MessagePlatform.SMS_MMS, threads.last().platform)
    }

    @Test
    fun `rows without a conversation column go into one labelled bucket and are never dropped`() {
        val threads = MessageThreads.group(
            listOf(
                message(null, "no chat one"),
                message(null, "no chat two"),
                message("   ", "blank chat"),
            ),
        )
        assertEquals(1, threads.size)
        assertEquals(MessageThreads.UNKNOWN_CONVERSATION, threads.single().conversation)
        assertEquals(3, threads.single().count)
    }

    @Test
    fun `undated rows stay visible but sort last`() {
        val threads = MessageThreads.group(
            listOf(
                message("chat", "undated", timestamp = null),
                message("chat", "older", timestamp = 1_700_000_000_000L),
                message("chat", "newer", timestamp = 1_700_000_500_000L),
            ),
        )
        val thread = threads.single()
        assertEquals(listOf("newer", "older", "undated"), thread.messages.map { it.body })
        assertEquals(1, thread.undatedCount)
        assertEquals(1_700_000_500_000L, thread.latestTimestampMs)
    }

    @Test
    fun `a thread with no timestamps at all has no newest timestamp`() {
        val threads = MessageThreads.group(listOf(message("chat", "body", timestamp = null)))
        assertNull(threads.single().latestTimestampMs)
    }

    @Test
    fun `platform is inferred from the table name`() {
        assertEquals(MessagePlatform.SMS_MMS, MessagePlatform.of("sms"))
        assertEquals(MessagePlatform.SMS_MMS, MessagePlatform.of("mms"))
        assertEquals(MessagePlatform.SMS_MMS, MessagePlatform.of("sms_mms"))
        assertEquals(MessagePlatform.WHATSAPP, MessagePlatform.of("message"))
        assertEquals(MessagePlatform.WHATSAPP, MessagePlatform.of("message_view"))
        assertEquals(MessagePlatform.WHATSAPP, MessagePlatform.of("wa_msg"))
        assertEquals(MessagePlatform.OTHER, MessagePlatform.of("notes"))
    }

    @Test
    fun `whatsapp sorts before sms and the summary counts chats`() {
        val threads = MessageThreads.group(
            listOf(
                message("+92300", "sms", table = "sms"),
                message("a@s.whatsapp.net", "wa one"),
                message("b@s.whatsapp.net", "wa two"),
            ),
        )
        assertEquals(listOf(MessagePlatform.WHATSAPP, MessagePlatform.WHATSAPP, MessagePlatform.SMS_MMS),
            threads.map { it.platform })
        assertEquals("WhatsApp 2 chats · SMS/MMS 1 chat", MessageThreads.describe(threads))
    }

    @Test
    fun `describe says so when nothing was recovered and uses singular for one`() {
        assertEquals("no chats", MessageThreads.describe(emptyList()))
        assertEquals("WhatsApp 1 chat", MessageThreads.describe(MessageThreads.group(listOf(message("a", "b")))))
    }

    @Test
    fun `per-thread limit truncates but keeps the newest rows`() {
        val rows = (1..10).map { index ->
            message("chat", "body $index", timestamp = 1_700_000_000_000L + index * 1000)
        }
        val thread = MessageThreads.group(rows, perThreadLimit = 3).single()
        assertEquals(3, thread.count)
        assertEquals(listOf("body 10", "body 9", "body 8"), thread.messages.map { it.body })
    }

    @Test
    fun `an empty input produces no threads`() {
        assertTrue(MessageThreads.group(emptyList()).isEmpty())
    }
}
