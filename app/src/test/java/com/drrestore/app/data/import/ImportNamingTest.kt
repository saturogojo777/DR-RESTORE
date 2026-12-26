package com.drrestore.app.data.import

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A display name comes from another app, so it is treated as hostile input: it must never become a
 * path, never escape the import directory, and still keep the suffix that tells the engine which file
 * is the WAL and which is the database.
 */
class ImportNamingTest {

    @Test
    fun `a path is reduced to its last segment`() {
        assertEquals("passwd", ImportNaming.sanitize("../../etc/passwd"))
        assertEquals("msgstore.db", ImportNaming.sanitize("/sdcard/WhatsApp/Databases/msgstore.db"))
        assertEquals("msgstore.db", ImportNaming.sanitize("C:\\Users\\me\\msgstore.db"))
    }

    @Test
    fun `anything that is not a safe character becomes an underscore`() {
        assertEquals("a_b.db", ImportNaming.sanitize("a\u0000b.db"))
        assertEquals("my_db.db", ImportNaming.sanitize("my db.db"))
        // letters outside ASCII are kept: a file name in Urdu or Pashto is still a file name
        assertEquals("na\u00efve_name.db", ImportNaming.sanitize("na\u00efve name.db"))
        assertEquals("x_.._y.db", ImportNaming.sanitize("x .. y.db"))
    }

    @Test
    fun `a name that is only dots or empty falls back instead of becoming a path`() {
        assertEquals("imported.db", ImportNaming.sanitize(null))
        assertEquals("imported.db", ImportNaming.sanitize(""))
        assertEquals("imported.db", ImportNaming.sanitize("..."))
        assertEquals("imported.db", ImportNaming.sanitize("/"))
    }

    @Test
    fun `a long name keeps its tail so the extension survives`() {
        val long = "x".repeat(300) + ".db"
        val name = ImportNaming.sanitize(long)
        assertTrue("length was ${name.length}", name.length <= 80)
        assertTrue("extension lost: $name", name.endsWith(".db"))
    }

    @Test
    fun `sibling suffixes are recognised on both the database and its companions`() {
        assertEquals("-wal", ImportNaming.siblingSuffix("msgstore.db-wal"))
        assertEquals("-journal", ImportNaming.siblingSuffix("msgstore.db-journal"))
        assertEquals("-shm", ImportNaming.siblingSuffix("msgstore.db-shm"))
        assertNull(ImportNaming.siblingSuffix("msgstore.db"))
        assertFalse(ImportNaming.isSibling("msgstore.db"))
        assertTrue(ImportNaming.isSibling("msgstore.db-wal"))
    }

    @Test
    fun `base names pair a sibling with the database it belongs to`() {
        assertEquals("msgstore.db", ImportNaming.baseName("msgstore.db-wal"))
        assertEquals("msgstore.db", ImportNaming.baseName("msgstore.db-journal"))
        assertEquals("msgstore.db", ImportNaming.baseName("msgstore.db"))
        // a name that is nothing but a suffix still needs a base to sit next to
        assertEquals("imported.db", ImportNaming.baseName("-wal"))
    }

    @Test
    fun `the shared-memory index is recognised because it is deliberately not kept`() {
        assertTrue(ImportNaming.isSharedMemoryIndex("msgstore.db-shm"))
        assertFalse(ImportNaming.isSharedMemoryIndex("msgstore.db-wal"))
    }
}
