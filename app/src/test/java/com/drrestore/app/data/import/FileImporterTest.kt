package com.drrestore.app.data.import

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream

/**
 * The copy step decides what the engine will later scan, so the tests are about exactness: the bytes
 * written are the bytes read, the sha256 is of those bytes, and a failed or oversized copy leaves
 * nothing behind for a later scan to mistake for a database.
 */
class FileImporterTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val importer = FileImporter(chunkSize = 8)

    private fun open(bytes: ByteArray) = { ByteArrayInputStream(bytes) }

    @Test
    fun `copies the bytes and hashes exactly what was written`() {
        val source = "hello, database".toByteArray()
        val target = File(folder.newFolder("import"), "copy.db")

        val copy = importer.copy(open(source), target, maxBytes = 1024)

        assertArrayEquals(source, target.readBytes())
        assertEquals(source.size.toLong(), copy.bytes)
        assertEquals(FileImporter.sha256Hex(source), copy.sha256)
        assertFalse("the partial file must be gone", File(target.path + ".part").exists())
    }

    @Test
    fun `sha256 matches the published vectors`() {
        assertEquals(
            "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855",
            FileImporter.sha256Hex(ByteArray(0)),
        )
        assertEquals(
            "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
            FileImporter.sha256Hex("abc".toByteArray()),
        )
    }

    @Test
    fun `a file over the cap is refused and leaves nothing behind`() {
        val target = File(folder.newFolder("big"), "copy.db")
        val thrown = runCatching {
            importer.copy(open(ByteArray(64) { 7 }), target, maxBytes = 16)
        }.exceptionOrNull()
        assertTrue("expected TooLarge, got $thrown", thrown is FileImporter.TooLarge)
        assertFalse("target must not exist", target.exists())
        assertFalse("partial must not exist", File(target.path + ".part").exists())
    }

    @Test
    fun `a stream that fails halfway does not leave a half database`() {
        val target = File(folder.newFolder("broken"), "copy.db")
        val failing = object : InputStream() {
            override fun read(): Int = throw IOException("read error")
        }
        val thrown = runCatching { importer.copy(open = { failing }, target = target, maxBytes = 1024) }
            .exceptionOrNull()
        assertEquals("read error", thrown?.message)
        assertFalse(target.exists())
        assertFalse(File(target.path + ".part").exists())
    }

    @Test
    fun `the target directory is created if the caller did not make it`() {
        val target = File(File(folder.newFolder("fresh"), "nested/again/copy.db"))
        val copy = importer.copy(open("x".toByteArray()), target, maxBytes = 16)
        assertTrue(copy.file.isFile)
    }

    @Test
    fun `only the SQLite magic counts as a database header`() {
        assertTrue(FileImporter.looksLikeSqlite("SQLite format 3\u0000".toByteArray(Charsets.US_ASCII)))
        assertTrue(
            FileImporter.looksLikeSqlite("SQLite format 3\u0000extra bytes".toByteArray(Charsets.US_ASCII)),
        )
        assertFalse(FileImporter.looksLikeSqlite("SQLite format 3 ".toByteArray(Charsets.US_ASCII)))
        assertFalse(FileImporter.looksLikeSqlite("PK\u0003\u0004".toByteArray(Charsets.US_ASCII)))
        assertFalse(FileImporter.looksLikeSqlite(ByteArray(0)))
        // a truncated read must never be mistaken for a valid header
        assertFalse(FileImporter.looksLikeSqlite("SQLite format".toByteArray(Charsets.US_ASCII)))
    }
}
