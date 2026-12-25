package com.drrestore.app.data.sqlite

/**
 * Low-level SQLite file structures: varints, b-tree page headers, the freeblock chain and the two
 * checksums used by the WAL and the rollback journal.
 *
 * Everything here is read-only and allocation-light on purpose: recovery runs over files that can be
 * hundreds of megabytes, and it must never write to the evidence.
 */
internal object SqliteFormat {
    const val PAGE_INTERIOR_INDEX = 2
    const val PAGE_INTERIOR_TABLE = 5
    const val PAGE_LEAF_INDEX = 10
    const val PAGE_LEAF_TABLE = 13

    /** 0xD9D505F9 20A163D7 — the rollback journal header magic. */
    val JOURNAL_MAGIC = byteArrayOf(
        0xD9.toByte(), 0xD5.toByte(), 0x05, 0xF9.toByte(),
        0x20, 0xA1.toByte(), 0x63, 0xD7.toByte(),
    )

    val SQLITE_MAGIC = "SQLite format 3\u0000".toByteArray(Charsets.US_ASCII)

    /** WAL header magic without the checksum byte-order flag. */
    const val WAL_MAGIC_BIG_ENDIAN = 0x377F0683L
    const val WAL_MAGIC_LITTLE_ENDIAN = 0x377F0682L
}

internal fun ByteArray.u8(offset: Int): Int = if (offset in indices) this[offset].toInt() and 0xFF else 0

internal fun ByteArray.u16be(offset: Int): Int = (u8(offset) shl 8) or u8(offset + 1)

internal fun ByteArray.u32be(offset: Int): Long {
    var value = 0L
    for (i in 0 until 4) value = (value shl 8) or u8(offset + i).toLong()
    return value
}

internal fun ByteArray.u32le(offset: Int): Long {
    var value = 0L
    for (i in 3 downTo 0) value = (value shl 8) or u8(offset + i).toLong()
    return value
}

internal fun ByteArray.sliceOrEmpty(offset: Int, length: Int): ByteArray {
    if (offset < 0 || length <= 0 || offset >= size) return ByteArray(0)
    val end = minOf(offset + length, size)
    return copyOfRange(offset, end)
}

internal fun ByteArray.startsWithBytes(prefix: ByteArray): Boolean {
    if (size < prefix.size) return false
    for (i in prefix.indices) if (this[i] != prefix[i]) return false
    return true
}

internal data class Varint(val value: Long, val bytes: Int)

/**
 * SQLite variable-length integer: seven bits per byte, high bit means "more", the ninth byte
 * contributes eight bits. Returns null instead of throwing so callers can treat a candidate offset
 * as "not a varint" while carving.
 */
internal fun ByteArray.readVarint(offset: Int): Varint? {
    var value = 0L
    for (i in 0 until 9) {
        val at = offset + i
        if (at < 0 || at >= size) return null
        val b = u8(at)
        if (i == 8) return Varint((value shl 8) or b.toLong(), 9)
        value = (value shl 7) or (b and 0x7F).toLong()
        if (b and 0x80 == 0) return Varint(value, i + 1)
    }
    return null
}

/**
 * One b-tree page header.
 *
 * Leaf pages put the cell pointer array directly after an 8-byte header, interior pages after 12
 * bytes because the right-most child pointer occupies offsets 8..11. Reading both with the same
 * offset silently drops every page hanging off an interior node's cell array — which looks like a
 * recovery engine that "cannot find" rows that are plainly still live.
 */
internal data class PageHeader(
    val pageType: Int,
    val base: Int,
    val freeblockOffset: Int,
    val cellCount: Int,
    val contentStart: Int,
    val fragmentedBytes: Int,
    val rightmostChild: Int,
    val cellPointers: IntArray,
) {
    val isInterior: Boolean get() = pageType == SqliteFormat.PAGE_INTERIOR_TABLE || pageType == SqliteFormat.PAGE_INTERIOR_INDEX
    val isLeaf: Boolean get() = pageType == SqliteFormat.PAGE_LEAF_TABLE || pageType == SqliteFormat.PAGE_LEAF_INDEX
    val isTableLeaf: Boolean get() = pageType == SqliteFormat.PAGE_LEAF_TABLE
    val headerSize: Int get() = if (isInterior) 12 else 8
    val pointerArrayStart: Int get() = base + headerSize
    val pointerArrayEnd: Int get() = pointerArrayStart + 2 * cellPointers.size
}

internal fun btreeHeader(page: ByteArray, pageNumber: Int): PageHeader {
    val base = if (pageNumber == 1) 100 else 0
    if (base >= page.size) {
        return PageHeader(-1, base, 0, 0, 0, 0, 0, IntArray(0))
    }
    val type = page.u8(base)
    val interior = type == SqliteFormat.PAGE_INTERIOR_TABLE || type == SqliteFormat.PAGE_INTERIOR_INDEX
    val headerSize = if (interior) 12 else 8
    val cellCount = page.u16be(base + 3)
    val pointers = IntArray(cellCount) { i ->
        val at = base + headerSize + 2 * i
        if (at + 1 < page.size) page.u16be(at) else 0
    }
    val contentStart = page.u16be(base + 5).let { if (it == 0) 65536 else it }
    return PageHeader(
        pageType = type,
        base = base,
        freeblockOffset = page.u16be(base + 1),
        cellCount = cellCount,
        contentStart = contentStart,
        fragmentedBytes = page.u8(base + 7),
        rightmostChild = if (interior) page.u32be(base + 8).toInt() else 0,
        cellPointers = pointers,
    )
}

/** (offset, size) of every block on the page's freeblock chain. */
internal fun freeblockChain(page: ByteArray, header: PageHeader): List<Pair<Int, Int>> {
    val out = mutableListOf<Pair<Int, Int>>()
    var offset = header.freeblockOffset
    var guard = 0
    while (offset > 0 && offset + 4 <= page.size && guard++ < 4096) {
        val next = page.u16be(offset)
        val size = page.u16be(offset + 2)
        if (size < 4 || offset + size > page.size) break
        out += offset to size
        offset = next
    }
    return out
}

/**
 * WAL checksum: native-endian 32-bit words in pairs, each half folded into the other. The two
 * checksum words are cumulative across frames, so one bad frame invalidates everything after it.
 */
internal fun walChecksum(buf: ByteArray, from: Int, to: Int, bigEndian: Boolean, seed0: Long, seed1: Long): LongArray {
    var s0 = seed0
    var s1 = seed1
    var i = from
    while (i + 8 <= to) {
        val x0 = if (bigEndian) buf.u32be(i) else buf.u32le(i)
        val x1 = if (bigEndian) buf.u32be(i + 4) else buf.u32le(i + 4)
        s0 = (s0 + x0 + s1) and 0xFFFFFFFFL
        s1 = (s1 + x1 + s0) and 0xFFFFFFFFL
        i += 8
    }
    return longArrayOf(s0, s1)
}

/**
 * Rollback journal page checksum: one byte sampled every 200 bytes, counted down from
 * `pageSize - 200`, added to the section's nonce.
 */
internal fun journalChecksum(page: ByteArray, nonce: Long): Long {
    var acc = nonce
    var i = page.size - 200
    while (i > 0) {
        acc = (acc + (page[i].toInt() and 0xFF).toLong()) and 0xFFFFFFFFL
        i -= 200
    }
    return acc
}
