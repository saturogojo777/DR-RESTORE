package com.drrestore.app.data.sqlite

import com.drrestore.app.domain.model.RecoveredField
import com.drrestore.app.domain.model.RecoveredRecord
import com.drrestore.app.domain.model.RecoverySource
import com.drrestore.app.domain.model.SqliteRecoveryResult

/**
 * The Phase 2 recovery engine: reads a SQLite database (plus its `-wal` and `-journal` siblings when
 * they exist) and reports rows that are provably no longer in the live b-trees.
 *
 * Design rules that the measurements depend on:
 *  - the file is never modified; everything is done on byte arrays;
 *  - a row is only reported when it decodes structurally *and* is absent from the live b-tree,
 *    because a row that is still live is not evidence of deletion;
 *  - every layer is measured separately, so a low-recall source cannot hide behind a high one.
 */
class SqliteRecoveryEngine {

    fun recover(
        database: ByteArray,
        wal: ByteArray? = null,
        journal: ByteArray? = null,
    ): SqliteRecoveryResult {
        val base = SqliteImage(database)
        if (!base.isSqlite) {
            return SqliteRecoveryResult(
                records = emptyList(),
                liveRowCount = 0,
                acceptedBySource = emptyMap(),
                tablesFound = emptyList(),
                pageSize = base.pageSize,
                pageCount = 0,
                note = "Not a SQLite database (magic header missing).",
            )
        }

        val walResult = readWalFrames(wal, base.pageSize)
        val image = SqliteImage(mergedImage(database, walResult.frames, walResult.pageSize))
        val tables = parseSchema(image)

        val live = readLiveRows(image, tables)
        val recovered = mutableListOf<RawRecovery>()
        recovered += PageCarver.pageRegions(image, tables)
        recovered += PageCarver.freelist(image, tables)
        recovered += PageCarver.wholeFile(image, tables)

        val latestFrame = newestFrameIndex(walResult.frames)
        var historicalFrames = 0
        for (frame in walResult.frames) {
            if (latestFrame[frame.pageNo] == frame.index) continue
            historicalFrames++
            val header = btreeHeader(frame.page, frame.pageNo)
            if (!header.isTableLeaf) continue
            for (cell in header.cellPointers) {
                val cellValue = readCellPayload(frame.page, cell, image.usableBytes) ?: continue
                val values = SqliteRecord.decodePayload(cellValue.second, image.charset, strict = true) ?: continue
                val table = SqliteRecord.matchTable(values, tables) ?: continue
                recovered += RawRecovery(table.name, cellValue.first, values, RecoverySource.WAL_FRAME, frame.pageNo)
            }
        }

        val journalResult = readJournal(journal, image, tables)
        recovered += journalResult.rows

        val accepted = suppressLiveRows(recovered, live)
        val zeroRatio = PageCarver.zeroedRegionRatio(image, tables)
        val secureDeleteSuspected = zeroRatio > 0.9

        val byTable = tables.associateBy { it.name }
        val records = accepted.map { row ->
            val columns = byTable[row.table]?.columns
            RecoveredRecord(
                table = row.table,
                rowid = row.rowid,
                fields = row.values.mapIndexed { index, value ->
                    val column = columns?.getOrNull(index)?.name ?: "col$index"
                    RecoveredField(column, if (value is ByteArray) "${value.size} B blob" else value?.toString())
                },
                source = row.source ?: RecoverySource.PAGE_CARVE,
                pageNumber = row.page,
            )
        }

        val counts = accepted.mapNotNull { row -> row.source?.let { it to row } }
            .groupingBy { it.first }
            .eachCount()
        val note = when {
            records.isEmpty() && secureDeleteSuspected ->
                "Freed regions are zeroed: this database looks like it uses secure_delete, so there is nothing left to recover."
            records.isEmpty() && tables.isEmpty() -> "No table schema could be read from this file."
            records.isEmpty() -> "Freed regions were readable but no row passed validation."
            secureDeleteSuspected -> "Some freed regions are already zeroed (secure_delete is at least partly on)."
            else -> null
        }

        return SqliteRecoveryResult(
            records = records,
            liveRowCount = live.size,
            acceptedBySource = counts,
            tablesFound = tables.map { it.name },
            pageSize = image.pageSize,
            pageCount = image.declaredPageCount,
            walFrames = walResult.totalFrames,
            walValidFrames = walResult.validFrames,
            walHistoricalFrames = historicalFrames,
            journalCandidatePages = journalResult.candidatePages,
            journalValidPages = journalResult.validPages,
            journalSections = journalResult.sections,
            journalHeaderMagic = journalResult.headerMagic,
            freedZeroRatio = zeroRatio,
            secureDeleteSuspected = secureDeleteSuspected,
            note = note,
        )
    }

    /** Every row currently reachable from a table's b-tree. */
    private fun readLiveRows(image: SqliteImage, tables: List<TableMeta>): List<RawRecovery> {
        val live = mutableListOf<RawRecovery>()
        for (table in tables) {
            val walk = walkTree(image, table.rootPage)
            for ((pageNumber, pageType) in walk.pages) {
                if (pageType != SqliteFormat.PAGE_LEAF_TABLE) continue
                val page = image.page(pageNumber)
                if (page.isEmpty()) continue
                for (cell in btreeHeader(page, pageNumber).cellPointers) {
                    val cellValue = readCellPayload(page, cell, image.usableBytes) ?: continue
                    val values = SqliteRecord.decodePayload(cellValue.second, image.charset, strict = true) ?: continue
                    live += RawRecovery(table.name, cellValue.first, values, null, pageNumber)
                }
            }
        }
        return live
    }

    /**
     * Drops every candidate that is still present in the live b-tree, then removes duplicates.
     *
     * The three checks answer three different questions: is this exact row still live, is its rowid
     * still occupied, and — for carves without a rowid — is any of its text fields still visible in
     * a live row anywhere. Without the last check a damaged remnant of a live row is easy to mistake
     * for a deleted one, and a wrong "recovered" claim is worse than a miss.
     */
    private fun suppressLiveRows(recovered: List<RawRecovery>, live: List<RawRecovery>): List<RawRecovery> {
        val liveSigs = HashSet<String>(live.size * 2)
        val liveKeys = HashSet<Pair<String, Long>>(live.size * 2)
        val liveText = HashSet<String>()
        for (row in live) {
            liveSigs += liveSignature(row)
            if (row.rowid != null) liveKeys += row.table to row.rowid
            for (text in SqliteRecord.textsOf(row.values)) {
                if (text.length >= 4) liveText += text
            }
        }
        val out = LinkedHashMap<String, RawRecovery>()
        for (row in recovered) {
            if (liveSignature(row) in liveSigs) continue
            if (row.rowid != null && (row.table to row.rowid) in liveKeys) continue
            if (row.source in BYTE_CARVE_SOURCES) {
                val texts = SqliteRecord.textsOf(row.values).filter { it.length >= 4 }
                if (texts.isNotEmpty() && texts.all { it in liveText }) continue
            }
            val key = liveSignature(row) + "\u0002" + (row.rowid ?: -1L)
            if (!out.containsKey(key)) out[key] = row
        }
        return out.values.toList()
    }

    private companion object {
        /** Sources whose evidence is raw leftover bytes rather than a whole page image. */
        val BYTE_CARVE_SOURCES = setOf(
            RecoverySource.FREE_BLOCK,
            RecoverySource.PAGE_SLACK,
            RecoverySource.PAGE_CARVE,
            RecoverySource.FILE_CARVE,
        )
    }

    private fun liveSignature(row: RawRecovery): String = row.table + "\u0001" + SqliteRecord.signature(row.values)
}
