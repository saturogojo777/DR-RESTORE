package com.drrestore.app.domain.messages

import com.drrestore.app.domain.model.RecoveredField
import com.drrestore.app.domain.model.RecoveredRecord
import com.drrestore.app.domain.model.RecoverySource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The extractor is the step that turns a decoded row into something a human recognises as a message.
 * These tests pin the three things that can silently go wrong there: picking the wrong column,
 * comparing seconds to milliseconds, and presenting binary junk as a chat message.
 */
class MessageExtractorTest {

    private val extractor = MessageExtractor()

    private fun record(
        table: String = "message",
        source: RecoverySource = RecoverySource.PAGE_CARVE,
        vararg fields: Pair<String, String?>,
    ) = RecoveredRecord(
        table = table,
        rowid = null,
        fields = fields.map { RecoveredField(it.first, it.second) },
        source = source,
        pageNumber = 2,
    )

    @Test
    fun `whatsapp shaped row maps to conversation body and timestamp`() {
        val messages = extractor.extract(
            listOf(
                record(
                    "_id" to "42",
                    "key_remote_jid" to "923001234567@s.whatsapp.net",
                    "data" to "yaar kal milte hain",
                    "timestamp" to "1700000420000",
                    "from_me" to "1",
                ),
            ),
        )
        assertEquals(1, messages.size)
        val message = messages.single()
        assertEquals("923001234567@s.whatsapp.net", message.conversation)
        assertEquals("yaar kal milte hain", message.body)
        assertEquals(1700000420000L, message.timestampMs)
        assertEquals("message", message.table)
        assertEquals(RecoverySource.PAGE_CARVE, message.source)
    }

    @Test
    fun `sms date in seconds is normalised to milliseconds`() {
        val messages = extractor.extract(
            listOf(
                record(
                    table = "sms",
                    "address" to "+923001234567",
                    "body" to "testing 123",
                    "date" to "1700000000",
                ),
            ),
        )
        assertEquals(1_700_000_000_000L, messages.single().timestampMs)
    }

    @Test
    fun `milliseconds are left untouched and missing timestamps stay null`() {
        val withMs = extractor.extract(
            listOf(record("_id" to "1", "body" to "hello there", "timestamp" to "1700000000000")),
        )
        assertEquals(1_700_000_000_000L, withMs.single().timestampMs)

        val noTime = extractor.extract(listOf(record("_id" to "1", "body" to "hello there")))
        assertNull(noTime.single().timestampMs)
        assertNull(noTime.single().conversation)
    }

    @Test
    fun `rows without a body column are not relabelled as messages`() {
        val messages = extractor.extract(
            listOf(
                record("chat", "jid" to "923001234567@s.whatsapp.net", "subject" to "Family"),
                record("message_media", "file_path" to "/sdcard/WhatsApp/Media/x.jpg", "mime_type" to "image/jpeg"),
            ),
        )
        assertTrue("expected no messages, got $messages", messages.isEmpty())
    }

    @Test
    fun `binary body is rejected`() {
        val binary = "\u0001\u0002\u0003\u0004\u0005\u0006\u0007\u0008" + "x".repeat(4) + "\u000B\u000C\u000E"
        val messages = extractor.extract(listOf(record("blob_store", "content" to binary)))
        assertTrue("expected binary body to be dropped, got $messages", messages.isEmpty())
    }

    @Test
    fun `newlines and tabs are not treated as binary`() {
        val messages = extractor.extract(
            listOf(record("sms", "body" to "line one\nline two\tindented", "address" to "12345")),
        )
        assertEquals("line one\nline two\tindented", messages.single().body)
    }

    @Test
    fun `the same message carved from two sources is reported once`() {
        val duplicate = arrayOf("key_remote_jid" to "923@ s.whatsapp.net", "data" to "same text", "timestamp" to "1700000000000")
        val messages = extractor.extract(
            listOf(
                record(table = "message", source = RecoverySource.PAGE_CARVE, fields = *duplicate),
                record(table = "message", source = RecoverySource.WAL_FRAME, fields = *duplicate),
            ),
        )
        assertEquals(1, messages.size)
        assertEquals("same text", messages.single().body)
    }

    @Test
    fun `column lookup ignores case`() {
        val messages = extractor.extract(
            listOf(record("SMS", "ADDRESS" to "12345", "BODY" to "shouting", "DATE" to "1700000000")),
        )
        assertEquals("shouting", messages.single().body)
        assertEquals("12345", messages.single().conversation)
        assertEquals(1_700_000_000_000L, messages.single().timestampMs)
    }

    @Test
    fun `body column priority follows the documented schema list`() {
        val messages = extractor.extract(
            listOf(record("message", "data" to "primary body", "text" to "secondary body", "content" to "third")),
        )
        assertEquals("primary body", messages.single().body)
    }
}
