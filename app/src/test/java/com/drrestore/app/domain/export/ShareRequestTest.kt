package com.drrestore.app.domain.export

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The share sheet hands the export to an app the user picks. What that app receives is decided here,
 * so these tests pin the two things that matter: the MIME type must be the export's own type (a CSV
 * should not arrive as "text/plain"), and the visible text must describe the file without pasting
 * recovered content into an intent that every candidate app can read.
 */
class ShareRequestTest {

    private fun result(format: ExportFormat, bytes: Int = 4772) = ExportResult(
        format = format,
        uri = "content://media/external/downloads/1000000030",
        displayPath = "Download/DR-Restore/dr-restore-20261226-063450.${format.extension}",
        bytes = bytes,
        generatedAtEpochMs = 1_700_000_000_000L,
    )

    @Test
    fun `each format shares its own mime type`() {
        assertEquals("text/plain", ShareRequest.of(result(ExportFormat.TEXT)).mimeType)
        assertEquals("application/json", ShareRequest.of(result(ExportFormat.JSON)).mimeType)
        assertEquals("text/csv", ShareRequest.of(result(ExportFormat.CSV)).mimeType)
    }

    @Test
    fun `the request carries the content uri unchanged`() {
        val request = ShareRequest.of(result(ExportFormat.CSV))
        assertEquals("content://media/external/downloads/1000000030", request.uri)
    }

    @Test
    fun `the subject names the app and the format`() {
        assertEquals("DR-RESTORE Text report", ShareRequest.of(result(ExportFormat.TEXT)).subject)
        assertEquals("DR-RESTORE CSV (messages)", ShareRequest.of(result(ExportFormat.CSV)).subject)
    }

    @Test
    fun `the text states the size, the path and the fact that the file is unencrypted`() {
        val request = ShareRequest.of(result(ExportFormat.JSON, bytes = 8226))
        assertTrue("must give the size: ${request.text}", request.text.contains("8226 B"))
        assertTrue(
            "must name the saved path: ${request.text}",
            request.text.contains("Download/DR-Restore/dr-restore-20261226-063450.json"),
        )
        assertTrue("must warn it is unencrypted: ${request.text}", request.text.contains("unencrypted"))
        assertTrue("must name the format: ${request.text}", request.text.contains("JSON"))
    }

    @Test
    fun `the share text never contains recovered content`() {
        val request = ShareRequest.of(result(ExportFormat.TEXT))
        // a recovered body looks like "DRR-0005 yaar kal milte hain" in the fixtures; the intent that
        // any installed app can read must not carry the report itself
        assertFalse(request.text.contains("DRR-"))
        assertFalse(request.text.contains("whatsapp.net"))
        assertTrue("the file itself is shared, the text is only a description", request.text.length < 500)
    }
}
