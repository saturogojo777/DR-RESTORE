package com.drrestore.app.data.sqlite

import java.nio.charset.Charset

/**
 * Read-only view of a SQLite database image (the main file, or the main file with the newest WAL
 * frames already applied).
 */
internal class SqliteImage(private val bytes: ByteArray) {

    val pageSize: Int
    val reservedBytes: Int
    val usableBytes: Int
    val charset: Charset
    val declaredPageCount: Int
    val bytesPerFile: Int
    val freelistHead: Int

    init {
        val raw = bytes.u16be(16)
        pageSize = if (raw == 1) 65536 else if (raw >= 512) raw else 4096
        reservedBytes = bytes.u8(20)
        usableBytes = pageSize - reservedBytes
        charset = when (bytes.u32be(56).toInt()) {
            2 -> Charsets.UTF_16LE
            3 -> Charsets.UTF_16BE
            else -> Charsets.UTF_8
        }
        freelistHead = bytes.u32be(32).toInt()
        val fromHeader = bytes.u32be(28).toInt()
        val fromSize = bytes.size / pageSize
        declaredPageCount = if (fromHeader in 1..fromSize) fromHeader else fromSize
        bytesPerFile = bytes.size
    }

    val isSqlite: Boolean get() = bytes.startsWithBytes(SqliteFormat.SQLITE_MAGIC)

    /** The page, or an empty array when the page number is outside the file. */
    fun page(pageNumber: Int): ByteArray {
        if (pageNumber < 1) return ByteArray(0)
        val start = (pageNumber - 1) * pageSize
        return bytes.sliceOrEmpty(start, pageSize)
    }

    fun copyBytes(): ByteArray = bytes.copyOf()

    fun readCell(page: ByteArray, offset: Int): Long? = companionReadCell(page, offset, usableBytes)
}

/** A table-leaf cell: payload-length varint, rowid varint, then the record payload. */
internal fun companionReadCell(page: ByteArray, offset: Int, usableBytes: Int): Long? {
    val payloadLength = page.readVarint(offset) ?: return null
    val rowid = page.readVarint(offset + payloadLength.bytes) ?: return null
    if (payloadLength.value < 0 || payloadLength.value > 100_000_000) return null
    return rowid.value
}

/**
 * Reads a table-leaf cell and returns (rowid, local payload).
 *
 * Payloads that overflow onto other pages are only partially returned: the local part is still a
 * valid record prefix for the columns that fit, and full overflow-chain following is deliberately
 * out of scope for Phase 2 (documented limitation, it never produces a false claim because the
 * record must still decode strictly).
 */
internal fun readCellPayload(page: ByteArray, offset: Int, usableBytes: Int): Pair<Long, ByteArray>? {
    val payloadLength = page.readVarint(offset) ?: return null
    val rowid = page.readVarint(offset + payloadLength.bytes) ?: return null
    if (payloadLength.value < 0 || payloadLength.value > 100_000_000) return null
    val dataStart = offset + payloadLength.bytes + rowid.bytes
    val maxLocal = usableBytes - 35
    val local = if (payloadLength.value <= maxLocal) payloadLength.value.toInt() else maxLocal
    if (local <= 0 || dataStart + local > page.size) return null
    return rowid.value to page.copyOfRange(dataStart, dataStart + local)
}

/** Result of walking one b-tree. */
internal data class TreeWalk(val pages: List<Pair<Int, Int>>, val rowids: Set<Long>)

/** Walks the b-tree rooted at [rootPage], returning every page and the rowids on its leaves. */
internal fun walkTree(image: SqliteImage, rootPage: Int): TreeWalk {
    val pages = mutableListOf<Pair<Int, Int>>()
    val rowids = mutableSetOf<Long>()
    val stack = ArrayDeque<Int>()
    val seen = mutableSetOf<Int>()
    stack.addLast(rootPage)
    while (stack.isNotEmpty()) {
        val pageNumber = stack.removeLast()
        if (pageNumber < 1 || pageNumber > image.declaredPageCount || !seen.add(pageNumber)) continue
        val page = image.page(pageNumber)
        if (page.isEmpty()) continue
        val header = btreeHeader(page, pageNumber)
        if (header.pageType != SqliteFormat.PAGE_INTERIOR_TABLE &&
            header.pageType != SqliteFormat.PAGE_INTERIOR_INDEX &&
            header.pageType != SqliteFormat.PAGE_LEAF_TABLE &&
            header.pageType != SqliteFormat.PAGE_LEAF_INDEX
        ) {
            continue
        }
        pages += pageNumber to header.pageType
        if (header.isInterior) {
            for (cell in header.cellPointers) stack.addLast(page.u32be(cell).toInt())
            if (header.rightmostChild > 0) stack.addLast(header.rightmostChild)
        }
        if (header.isTableLeaf) {
            for (cell in header.cellPointers) {
                val rowid = companionReadCell(page, cell, image.usableBytes)
                if (rowid != null) rowids += rowid
            }
        }
    }
    return TreeWalk(pages, rowids)
}

/** Parses `sqlite_master` into the table list used to recognise records. */
internal fun parseSchema(image: SqliteImage): List<TableMeta> {
    val tables = mutableListOf<TableMeta>()
    val stack = ArrayDeque<Int>()
    val seen = mutableSetOf<Int>()
    stack.addLast(1)
    while (stack.isNotEmpty()) {
        val pageNumber = stack.removeLast()
        if (pageNumber < 1 || pageNumber > image.declaredPageCount || !seen.add(pageNumber)) continue
        val page = image.page(pageNumber)
        if (page.isEmpty()) continue
        val header = btreeHeader(page, pageNumber)
        when {
            header.isInterior -> {
                for (cell in header.cellPointers) stack.addLast(page.u32be(cell).toInt())
                if (header.rightmostChild > 0) stack.addLast(header.rightmostChild)
            }
            header.isTableLeaf -> {
                for (cell in header.cellPointers) {
                    val cellValue = readCellPayload(page, cell, image.usableBytes) ?: continue
                    val values = SqliteRecord.decodePayload(cellValue.second, image.charset, strict = false) ?: continue
                    if (values.size < 5) continue
                    if (values[0] != "table") continue
                    val name = values[1] as? String ?: continue
                    val root = values[3] as? Long ?: continue
                    val sql = values[4] as? String ?: continue
                    val columns = parseColumns(sql) ?: continue
                    if (columns.isEmpty()) continue
                    tables += TableMeta(name, root.toInt(), columns)
                }
            }
        }
    }
    return tables
}

/**
 * Extracts the declared columns from a CREATE TABLE statement. Column-level constraints
 * (`PRIMARY KEY`, `UNIQUE`, ...) are skipped so the column order matches the record layout.
 */
internal fun parseColumns(sql: String): List<ColumnMeta>? {
    val open = sql.indexOf('(')
    val close = sql.lastIndexOf(')')
    if (open < 0 || close <= open) return null
    val body = sql.substring(open + 1, close)
    val parts = splitTopLevel(body)
    val columns = mutableListOf<ColumnMeta>()
    for (part in parts) {
        val trimmed = part.trim()
        if (trimmed.isEmpty()) continue
        val upper = trimmed.uppercase()
        if (upper.startsWith("PRIMARY KEY") || upper.startsWith("UNIQUE") ||
            upper.startsWith("FOREIGN") || upper.startsWith("CHECK") || upper.startsWith("CONSTRAINT")
        ) {
            continue
        }
        val words = trimmed.split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (words.isEmpty()) continue
        val name = words[0].trim('"', '`', '[', ']')
        val declaredType = if (words.size > 1) words[1].uppercase() else ""
        columns += ColumnMeta(name, declaredType)
    }
    return columns
}

/** Splits on commas that are not inside parentheses (so `DECIMAL(10,2)` stays intact). */
internal fun splitTopLevel(text: String): List<String> {
    val parts = mutableListOf<String>()
    var depth = 0
    val current = StringBuilder()
    for (ch in text) {
        when (ch) {
            '(' -> {
                depth++
                current.append(ch)
            }
            ')' -> {
                depth--
                current.append(ch)
            }
            ',' -> if (depth == 0) {
                parts += current.toString()
                current.clear()
            } else {
                current.append(ch)
            }
            else -> current.append(ch)
        }
    }
    if (current.isNotEmpty()) parts += current.toString()
    return parts
}
