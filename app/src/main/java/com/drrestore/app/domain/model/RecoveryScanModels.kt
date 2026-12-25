package com.drrestore.app.domain.model

/**
 * What a recovered *file* is evidence of. The order of this enum is also the order the UI uses:
 * the strongest evidence first.
 */
enum class FileEvidence {
    /** Renamed in place by MediaStore's trash: `.trashed-<expiry>-<name>` — the 30-day bin. */
    TRASH_NAME,

    /** MediaStore's pre-trash staging name: `.pending-<expiry>-<name>` — the 7-day window. */
    PENDING_NAME,

    /** A file inside a thumbnail cache directory (`.thumbnails`, `.thumbs`): a preview of an image or video. */
    THUMBNAIL_CACHE,

    /** A file inside a dot-directory on shared storage (`.statuses`, `.Shared`, `.nomedia` style caches). */
    HIDDEN_FOLDER,

    /** A file inside a known OEM/vendor recycle directory (`.Trash`, `LOST.DIR`, `.trashBin`, ...). */
    OEM_TRASH_BIN,
}

/** One file that a recovery pipeline can point at, with the reason it was selected. */
data class RecoveredFile(
    val path: String,
    val name: String,
    val sizeBytes: Long,
    val lastModifiedEpochMs: Long,
    val expiresAtEpochSeconds: Long?,
    val evidence: FileEvidence,
    val volumeId: String,
)

/** What one volume walk actually did — kept so a thin result can be told apart from a failed scan. */
data class FileScanStats(
    val volumeId: String,
    val rootPath: String?,
    val readable: Boolean,
    val directoriesVisited: Int,
    val entriesSeen: Int,
    val deniedDirectories: Int,
    val durationMs: Long,
    val budgetExhausted: Boolean,
    val error: String? = null,
)

data class FileScanResult(
    val files: List<RecoveredFile>,
    val stats: List<FileScanStats>,
) {
    val readableVolumes: Int get() = stats.count { it.readable }
    val deniedDirectories: Int get() = stats.sumOf { it.deniedDirectories }
    val budgetExhausted: Boolean get() = stats.any { it.budgetExhausted }
}

/** A database file the engine will be pointed at, plus why it was skipped when it was. */
data class DatabaseScanTarget(
    val path: String,
    val sizeBytes: Long,
    val hasWal: Boolean,
    val hasJournal: Boolean,
)

data class SkippedDatabase(val path: String, val reason: String)

/** One database that was read, and everything the engine measured on it. */
data class DatabaseRecovery(
    val target: DatabaseScanTarget,
    val result: SqliteRecoveryResult,
)

data class DatabaseRecoveryReport(
    val recovered: List<DatabaseRecovery>,
    val skipped: List<SkippedDatabase>,
    val candidatesSeen: Int,
    val durationMs: Long,
)

/**
 * Everything a scan produced. The UI shows this as one list with its source on every row, so a
 * file hit and a database row are never presented as the same kind of evidence.
 */
data class RecoveryReport(
    val files: FileScanResult,
    val databases: DatabaseRecoveryReport,
    val startedAtEpochMs: Long,
    val durationMs: Long,
    val notes: List<String> = emptyList(),
) {
    val recoveredFileCount: Int get() = files.files.size
    val databaseRowCount: Int get() = databases.recovered.sumOf { it.result.records.size }
    val verifiedRowCount: Int get() = databaseRowCount
    val isEmpty: Boolean get() = recoveredFileCount == 0 && databaseRowCount == 0
}
