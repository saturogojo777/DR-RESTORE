package com.drrestore.app.data.sqlite

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** Which files the engine is allowed to try, and why the rest are skipped. */
class DatabaseDiscoveryTest {

    private fun tempRoot(): File = Files.createTempDirectory("drrestore-db").toFile()

    private fun write(root: File, relative: String, bytes: Int): File {
        val file = File(root, relative)
        file.parentFile?.mkdirs()
        file.writeBytes(ByteArray(bytes) { 0x11 })
        return file
    }

    private fun discover(root: File, budget: DiscoveryBudget = DiscoveryBudget()) =
        DatabaseDiscovery(now = { 0L }).discover(listOf("primary" to root.absolutePath), budget)

    @Test
    fun `database files are found with their wal and journal siblings`() {
        val root = tempRoot()
        write(root, "Android/media/com.whatsapp/WhatsApp/Databases/msgstore.db", 512)
        write(root, "Android/media/com.whatsapp/WhatsApp/Databases/msgstore.db-wal", 64)
        write(root, "Android/media/com.whatsapp/WhatsApp/Databases/msgstore.db-journal", 32)
        write(root, "Documents/notes.sqlite", 128)

        val result = discover(root)
        val paths = result.targets.map { File(it.path).name }.toSet()
        assertEquals(setOf("msgstore.db", "notes.sqlite"), paths)

        val msgstore = result.targets.single { it.path.endsWith("msgstore.db") }
        assertTrue(msgstore.hasWal)
        assertTrue(msgstore.hasJournal)
        assertEquals(512L, msgstore.sizeBytes)

        val notes = result.targets.single { it.path.endsWith("notes.sqlite") }
        assertFalse(notes.hasWal)
    }

    @Test
    fun `wal and journal files are never treated as databases`() {
        val root = tempRoot()
        write(root, "a/x.db-wal", 64)
        write(root, "a/x.db-journal", 64)
        write(root, "a/x.db-shm", 32)
        val result = discover(root)
        assertTrue(result.targets.isEmpty())
    }

    @Test
    fun `empty and oversized databases are skipped with a reason`() {
        val root = tempRoot()
        write(root, "a/empty.db", 0)
        write(root, "a/big.db", 4096)
        val result = discover(root, DiscoveryBudget(maxDatabaseBytes = 1024))
        assertTrue(result.targets.isEmpty())
        assertEquals(2, result.skipped.size)
        assertTrue(result.skipped.any { it.reason.contains("larger than") })
        assertTrue(result.skipped.any { it.reason == "empty file" })
    }

    @Test
    fun `android data is not walked`() {
        val root = tempRoot()
        write(root, "Android/data/com.example/databases/app.db", 256)
        write(root, "Android/media/com.example/keep.db", 256)
        val result = discover(root)
        assertEquals(1, result.targets.size)
        assertTrue(result.targets.single().path.endsWith("keep.db"))
    }

    @Test
    fun `the database limit is a limit, not a filter`() {
        val root = tempRoot()
        repeat(4) { index -> write(root, "d$index/db$index.db", 256) }
        val result = discover(root, DiscoveryBudget(maxDatabases = 2))
        assertEquals(2, result.targets.size)
        assertTrue(result.skipped.count { it.reason == "database limit reached" } == 2)
    }

    @Test
    fun `suffix matching is case insensitive and ignores manager sidecars`() {
        assertTrue(DatabaseDiscovery.isDatabaseName("MSGSTORE.DB"))
        assertTrue(DatabaseDiscovery.isDatabaseName("history.sqlite3"))
        assertFalse(DatabaseDiscovery.isDatabaseName("backup.db-wal"))
        assertFalse(DatabaseDiscovery.isDatabaseName("photo.jpg"))
    }
}
