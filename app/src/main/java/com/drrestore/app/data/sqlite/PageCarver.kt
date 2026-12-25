package com.drrestore.app.data.sqlite

import com.drrestore.app.domain.model.RecoverySource
import java.nio.charset.Charset

/** One candidate row handed to the suppression stage, before it becomes a [com.drrestore.app.domain.model.RecoveredRecord]. */
internal data class RawRecovery(
    val table: String,
    val rowid: Long?,
    val values: List<Any?>,
    /** Null for rows read from a live b-tree: they are context, never candidates. */
    val source: RecoverySource?,
    val page: Int,
)

/**
 * Carving of leftover bytes.
 *
 * A freed cell is not erased, it is unlinked. Depending on where it sat on the page its bytes end up
 * in one of three places, and a recovery engine that only looks at one of them reports "nothing to
 * recover" on databases that are full of intact rows:
 *
 *  - [RecoverySource.FREE_BLOCK]   — block on the page's freeblock chain
 *  - [RecoverySource.PAGE_SLACK]   — the unallocated gap between pointer array and cell content
 *  - [RecoverySource.PAGE_CARVE]   — the cell content area itself, after a page was defragmented
 *
 * Framed scanning trusts the cell framing (length varint, rowid varint); record carving ignores it.
 * Both are needed: defragmentation moves live cells and leaves the old copies behind, so the same
 * page contains overlapping generations.
 */
internal object PageCarver {

    /** Cells still framed well enough to read the payload length and the rowid. */
    fun scanFramed(
        page: ByteArray,
        start: Int,
        end: Int,
        usableBytes: Int,
        tables: List<TableMeta>,
        charset: Charset,
        skipOffsets: Set<Int> = emptySet(),
    ): List<RawRecovery> {
        if (end <= start) return emptyList()
        val out = mutableListOf<RawRecovery>()
        val seen = HashSet<String>()
        for (offset in start until minOf(end, page.size)) {
            if (offset in skipOffsets) continue
            val cellValue = readCellPayload(page, offset, usableBytes) ?: continue
            if (cellValue.first <= 0) continue
            val values = SqliteRecord.decodePayload(cellValue.second, charset, strict = true) ?: continue
            val table = SqliteRecord.matchTable(values, tables) ?: continue
            val key = table.name + "\u0000" + cellValue.first + "\u0000" + SqliteRecord.signature(values)
            if (!seen.add(key)) continue
            out += RawRecovery(table.name, cellValue.first, values, RecoverySource.PAGE_CARVE, -1)
        }
        return out
    }

    /**
     * Record-level carving: the structural validity of the record is the only evidence used. A
     * candidate must match a known table's column count, every declared column type, and every text
     * value must be printable.
     */
    fun carveRecords(
        page: ByteArray,
        start: Int,
        end: Int,
        tables: List<TableMeta>,
        charset: Charset,
        blocked: List<IntRange> = emptyList(),
    ): List<RawRecovery> {
        if (end <= start) return emptyList()
        val out = mutableListOf<RawRecovery>()
        val seen = HashSet<String>()
        for (offset in start until minOf(end, page.size)) {
            if (blocked.any { offset in it }) continue
            for (table in tables) {
                for (candidate in carveCandidates(page, offset, table.columnCount)) {
                    val decoded = SqliteRecord.decodeValues(candidate.types, page, candidate.dataStart, charset) ?: continue
                    val values = decoded.first
                    if (!SqliteRecord.valuesFit(values, table)) continue
                    if (!SqliteRecord.looksLikeRow(values, table)) continue
                    val key = table.name + "\u0000" + SqliteRecord.signature(values)
                    if (!seen.add(key)) continue
                    out += RawRecovery(table.name, null, values, RecoverySource.PAGE_CARVE, -1)
                    // one reading per offset: the most intact one wins, so the same bytes cannot
                    // produce both the real row and a shifted misreading of it
                    break
                }
            }
        }
        return out
    }

    /** Every in-page source, for the pages that belong to a table's b-tree. */
    fun pageRegions(image: SqliteImage, tables: List<TableMeta>): List<RawRecovery> {
        val out = mutableListOf<RawRecovery>()
        for (table in tables) {
            // leftover bytes on this page belong to this table's rows, not to any other schema
            val owner = listOf(table)
            val walk = walkTree(image, table.rootPage)
            for ((pageNumber, pageType) in walk.pages) {
                if (pageType != SqliteFormat.PAGE_LEAF_TABLE) continue
                val page = image.page(pageNumber)
                if (page.isEmpty()) continue
                val header = btreeHeader(page, pageNumber)
                val live = header.cellPointers.toSet()

                for ((offset, size) in freeblockChain(page, header)) {
                    out += scanFramed(page, offset, offset + minOf(size, 128), image.usableBytes,
                        owner, image.charset, live).map { it.copy(source = RecoverySource.FREE_BLOCK, page = pageNumber) }
                }

                val gapStart = header.pointerArrayEnd
                if (header.contentStart > gapStart) {
                    out += scanFramed(page, gapStart, minOf(header.contentStart, gapStart + 1024),
                        image.usableBytes, owner, image.charset, live)
                        .map { it.copy(source = RecoverySource.PAGE_SLACK, page = pageNumber) }
                }

                out += scanFramed(page, header.contentStart, image.usableBytes, image.usableBytes,
                    owner, image.charset, live)
                    .map { it.copy(source = RecoverySource.PAGE_CARVE, page = pageNumber) }
                val blocked = liveCellIntervals(page, image.usableBytes, pageNumber)
                out += carveRecords(page, header.contentStart, image.usableBytes, owner, image.charset, blocked)
                    .map { it.copy(page = pageNumber) }
            }
        }
        return out
    }

    /** Pages on the freelist still hold the rows they held when they were unlinked. */
    fun freelist(image: SqliteImage, tables: List<TableMeta>): List<RawRecovery> {
        val out = mutableListOf<RawRecovery>()
        var trunk = image.freelistHead
        val guard = 200_000
        var steps = 0
        while (trunk in 1..image.declaredPageCount && steps++ < guard) {
            val page = image.page(trunk)
            if (page.size < 8) break
            val leaves = page.u32be(4).toInt()
            val maxLeaves = (image.pageSize - 8) / 4
            for (i in 0 until minOf(leaves, maxLeaves)) {
                val pageNumber = page.u32be(8 + 4 * i).toInt()
                if (pageNumber < 1 || pageNumber > image.declaredPageCount) continue
                val leafPage = image.page(pageNumber)
                val header = btreeHeader(leafPage, pageNumber)
                if (!header.isTableLeaf) continue
                for (cell in header.cellPointers) {
                    val cellValue = readCellPayload(leafPage, cell, image.usableBytes) ?: continue
                    val values = SqliteRecord.decodePayload(cellValue.second, image.charset, strict = false) ?: continue
                    val table = SqliteRecord.matchTable(values, tables) ?: continue
                    out += RawRecovery(table.name, cellValue.first, values, RecoverySource.FREELIST_PAGE, pageNumber)
                }
            }
            trunk = page.u32be(0).toInt()
        }
        return out
    }

    /** Last resort: sweep every byte of every page, skipping the live cells of table leaves. */
    fun wholeFile(image: SqliteImage, tables: List<TableMeta>): List<RawRecovery> {
        val out = mutableListOf<RawRecovery>()
        val owner = HashMap<Int, TableMeta>()
        for (table in tables) {
            for ((pageNumber, _) in walkTree(image, table.rootPage).pages) {
                owner.putIfAbsent(pageNumber, table)
            }
        }
        for (pageNumber in 1..image.declaredPageCount) {
            val page = image.page(pageNumber)
            if (page.size < 8) continue
            val header = btreeHeader(page, pageNumber)
            val skip = if (header.isTableLeaf) header.cellPointers.toSet() else emptySet()
            val blocked = if (header.isTableLeaf) liveCellIntervals(page, image.usableBytes, pageNumber) else emptyList()
            val candidates = owner[pageNumber]?.let { listOf(it) } ?: tables
            val carved = carveRecords(page, header.base, image.usableBytes, candidates, image.charset, blocked)
            for (row in carved) {
                if (row.values.isEmpty()) continue
                out += row.copy(source = RecoverySource.FILE_CARVE, page = pageNumber)
            }
        }
        return out
    }

    /**
     * Byte ranges occupied by live cells. A record carved from *inside* a live cell belongs to an
     * older generation of the page, so those offsets are skipped instead of being reported.
     */
    fun liveCellIntervals(page: ByteArray, usableBytes: Int, pageNumber: Int): List<IntRange> {
        val header = btreeHeader(page, pageNumber)
        if (!header.isLeaf) return emptyList()
        val maxLocal = usableBytes - 35
        val out = mutableListOf<IntRange>()
        for (cell in header.cellPointers) {
            val payloadLength = page.readVarint(cell) ?: continue
            val rowid = page.readVarint(cell + payloadLength.bytes) ?: continue
            val local = if (payloadLength.value <= maxLocal) payloadLength.value.toInt() else maxLocal
            val end = cell + payloadLength.bytes + rowid.bytes + local
            // [cell+1, end-1]: a record carved from inside a live cell is an older generation
            if (end > cell + 1) out.add((cell + 1) until end)
        }
        return out
    }

    /** Share of the freed regions that is all zero bytes: high means secure_delete was enabled. */
    fun zeroedRegionRatio(image: SqliteImage, tables: List<TableMeta>): Double {
        var total = 0L
        var zeros = 0L
        for (table in tables) {
            val walk = walkTree(image, table.rootPage)
            for ((pageNumber, pageType) in walk.pages) {
                if (pageType != SqliteFormat.PAGE_LEAF_TABLE) continue
                val page = image.page(pageNumber)
                if (page.isEmpty()) continue
                val header = btreeHeader(page, pageNumber)
                for ((offset, size) in freeblockChain(page, header)) {
                    val end = minOf(offset + size, page.size)
                    for (i in offset until end) {
                        total++
                        if (page[i] == 0.toByte()) zeros++
                    }
                }
            }
        }
        return if (total == 0L) 0.0 else zeros.toDouble() / total
    }
}
