package com.drrestore.app.domain.model

/** Where a recovered row was found. Every value maps to a concrete structure in the SQLite file. */
enum class RecoverySource {
    /** Block on a page's freeblock chain: a freed cell that could not be coalesced. */
    FREE_BLOCK,

    /** Unallocated gap between the cell pointer array and the cell content area. */
    PAGE_SLACK,

    /** Cell content area of a live page, carved byte by byte. */
    PAGE_CARVE,

    /** Whole-file sweep, including pages that no longer belong to any table. */
    FILE_CARVE,

    /** Page handed to the freelist: still holds its rows, unlinked from every b-tree. */
    FREELIST_PAGE,

    /** Superseded WAL frame: a page version that a later commit replaced. */
    WAL_FRAME,

    /** Rollback journal page image: byte-exact state before the transaction. */
    JOURNAL_PAGE,
}

/** One field of a recovered row, already rendered for display. */
data class RecoveredField(val column: String, val value: String?)

/**
 * A row the engine is willing to present as deleted data. Nothing reaches this type unless it
 * decoded structurally, matched a declared table, and is absent from the live b-tree.
 */
data class RecoveredRecord(
    val table: String,
    val rowid: Long?,
    val fields: List<RecoveredField>,
    val source: RecoverySource,
    val pageNumber: Int,
) {
    /** The most useful single value to show in a list: the longest non-empty text field. */
    val summary: String
        get() = fields.mapNotNull { it.value }.maxByOrNull { it.length } ?: "(no text)"
}

/**
 * Everything the engine measured while reading one database. Kept alongside the rows so the UI can
 * tell the difference between "nothing was deleted", "everything was overwritten" and "the engine
 * was not allowed to look".
 */
data class SqliteRecoveryResult(
    val records: List<RecoveredRecord>,
    val liveRowCount: Int,
    val acceptedBySource: Map<RecoverySource, Int>,
    val tablesFound: List<String>,
    val pageSize: Int,
    val pageCount: Int,
    val walFrames: Int = 0,
    val walValidFrames: Int = 0,
    val walHistoricalFrames: Int = 0,
    val journalCandidatePages: Int = 0,
    val journalValidPages: Int = 0,
    val journalSections: Int = 0,
    val journalHeaderMagic: String = "absent",
    val freedZeroRatio: Double = 0.0,
    val secureDeleteSuspected: Boolean = false,
    val note: String? = null,
)
