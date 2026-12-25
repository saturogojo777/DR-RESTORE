package com.drrestore.app.data.sqlite

import com.drrestore.app.domain.model.RecoverySource

internal data class JournalResult(
    val rows: List<RawRecovery>,
    val candidatePages: Int,
    val validPages: Int,
    val sections: Int,
    val headerMagic: String,
)

/**
 * Rollback journal reader.
 *
 * A journal page record is a byte-exact image of a page *before* the transaction touched it, which
 * makes it the strongest evidence the recovery engine can present. Two details decide whether
 * anything is found at all:
 *
 *  - a journal captured mid-transaction has a **zeroed magic header** (the magic is written when the
 *    transaction becomes durable), so the header must not be trusted as a precondition;
 *  - SQLite may restart the journal, which produces **several sections**, each with its own 28-byte
 *    header and its own nonce. Validating records against only the first nonce accepts one record
 *    per file and silently drops the rest.
 *
 * Records are therefore located by validating their checksum against every plausible section nonce.
 */
internal fun readJournal(
    journal: ByteArray?,
    image: SqliteImage,
    tables: List<TableMeta>,
): JournalResult {
    if (journal == null || journal.size < 64) {
        return JournalResult(emptyList(), 0, 0, 0, "absent")
    }
    val headerMagic = if (journal.startsWithBytes(SqliteFormat.JOURNAL_MAGIC)) "valid" else "zeroed/uncommitted"
    val pageSize = journal.u32be(24).toInt().let { if (it >= 512) it else image.pageSize }
    val sector = maxOf(512L, journal.u32be(20)).toInt()
    val nonces = journalNonces(journal, sector, pageSize)
    val seenPages = HashSet<Int>()
    val rows = mutableListOf<RawRecovery>()
    var candidates = 0
    var valid = 0
    var offset = sector
    val recordSize = 4 + pageSize + 4
    while (offset + recordSize <= journal.size) {
        val pageNo = journal.u32be(offset).toInt()
        if (pageNo >= 1 && pageNo <= image.declaredPageCount + 1024) {
            val page = journal.copyOfRange(offset + 4, offset + 4 + pageSize)
            val stored = journal.u32be(offset + 4 + pageSize)
            candidates++
            if (nonces.any { journalChecksum(page, it) == stored }) {
                valid++
                if (seenPages.add(pageNo)) {
                    val header = btreeHeader(page, pageNo)
                    if (header.isTableLeaf) {
                        for (cell in header.cellPointers) {
                            val cellValue = readCellPayload(page, cell, image.usableBytes) ?: continue
                            val values = SqliteRecord.decodePayload(cellValue.second, image.charset, strict = true) ?: continue
                            val table = SqliteRecord.matchTable(values, tables) ?: continue
                            rows += RawRecovery(table.name, cellValue.first, values, RecoverySource.JOURNAL_PAGE, pageNo)
                        }
                    }
                }
            }
        }
        offset += 4
    }
    return JournalResult(rows, candidates, valid, nonces.size, headerMagic)
}

/**
 * Every journal section starts with its own 28-byte header carrying a fresh nonce. A header is
 * believed only when its magic is correct, or — for a hot journal — when its page-size field agrees
 * with the database, which keeps random page data from contributing bogus nonces.
 */
internal fun journalNonces(journal: ByteArray, sector: Int, pageSize: Int): Set<Long> {
    val nonces = mutableSetOf<Long>()
    var i = 0
    while (i + 28 <= journal.size) {
        val nonce = journal.u32be(i + 12)
        val declared = journal.u32be(i + 24).toInt()
        val magicOk = journal.copyOfRange(i, i + 8).startsWithBytes(SqliteFormat.JOURNAL_MAGIC)
        if (nonce != 0L && (magicOk || declared == pageSize)) nonces += nonce
        i += sector
    }
    return nonces
}
