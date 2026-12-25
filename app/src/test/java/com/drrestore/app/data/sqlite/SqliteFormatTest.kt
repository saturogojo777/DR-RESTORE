package com.drrestore.app.data.sqlite

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pins the file-format primitives the recovery engine builds on. */
class SqliteFormatTest {

    @Test
    fun `varints decode at every width including the ninth byte`() {
        assertEquals(0L, byteArrayOf(0x00).readVarint(0)!!.value)
        assertEquals(1, byteArrayOf(0x00).readVarint(0)!!.bytes)
        assertEquals(127L, byteArrayOf(0x7F).readVarint(0)!!.value)
        assertEquals(128L, byteArrayOf(0x81.toByte(), 0x00).readVarint(0)!!.value)
        assertEquals(2, byteArrayOf(0x81.toByte(), 0x00).readVarint(0)!!.bytes)
        // the nine-byte form contributes eight bits in its last byte
        val nineBytes = ByteArray(9) { 0x80.toByte() }
        nineBytes[8] = 0x7F
        assertEquals(9, nineBytes.readVarint(0)!!.bytes)
        assertNull(ByteArray(0).readVarint(0))
    }

    @Test
    fun `interior page header reads the cell pointer array after the right-most child`() {
        val page = ByteArray(512)
        page[0] = SqliteFormat.PAGE_INTERIOR_TABLE.toByte()
        page[3] = 0
        page[4] = 1 // one cell
        page[5] = 0x01
        page[6] = 0xF0.toByte() // content starts at 496
        // right-most child at 8..11
        page[11] = 7
        // single cell pointer at 12..13
        page[12] = 0x01
        page[13] = 0xD0.toByte() // 464
        val header = btreeHeader(page, 2)
        assertEquals(SqliteFormat.PAGE_INTERIOR_TABLE, header.pageType)
        assertTrue(header.isInterior)
        assertEquals(7, header.rightmostChild)
        assertEquals(listOf(464), header.cellPointers.toList())
        assertEquals(496, header.contentStart)
    }

    @Test
    fun `page one header starts after the hundred byte file header`() {
        val page = ByteArray(1024)
        page[100] = SqliteFormat.PAGE_LEAF_TABLE.toByte()
        page[103] = 0
        page[104] = 2
        page[108] = 0x03
        page[109] = 0x00.toByte()
        val header = btreeHeader(page, 1)
        assertEquals(100, header.base)
        assertEquals(listOf(768), header.cellPointers.toList())
    }

    @Test
    fun `journal checksum samples every two hundred bytes from the end`() {
        val page = ByteArray(1024) { 1 }
        // samples at 824, 624, 424, 224, 24 => five additions
        assertEquals(5L, journalChecksum(page, 0))
        assertEquals(1005L, journalChecksum(page, 1000))
    }

    @Test
    fun `wal checksum folds both halves into each other`() {
        val buf = byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8)
        val checksum = walChecksum(buf, 0, buf.size, bigEndian = true, 0, 0)
        assertEquals(0x01020304L, checksum[0])
        assertEquals(0x06080A0CL, checksum[1])
    }

    @Test
    fun `columns are parsed without the column-level primary key clause`() {
        val columns = parseColumns(
            "CREATE TABLE messages(_id INTEGER PRIMARY KEY, address TEXT NOT NULL, body TEXT, date INTEGER)",
        )!!
        assertEquals(listOf("_id", "address", "body", "date"), columns.map { it.name })
        assertEquals(listOf("INTEGER", "TEXT", "TEXT", "INTEGER"), columns.map { it.declaredType })
    }

    @Test
    fun `declared types reject values that do not fit the column`() {
        val table = TableMeta(
            "t",
            2,
            listOf(ColumnMeta("_id", "INTEGER"), ColumnMeta("body", "TEXT"), ColumnMeta("n", "INTEGER")),
        )
        assertTrue(SqliteRecord.valuesFit(listOf(null, "hello", 5L), table))
        assertFalse(SqliteRecord.valuesFit(listOf(5L, "hello"), table))
        assertFalse(SqliteRecord.valuesFit(listOf(null, 42L, 5L), table))
    }
}
