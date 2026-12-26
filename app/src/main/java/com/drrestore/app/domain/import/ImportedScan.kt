package com.drrestore.app.domain.import

import com.drrestore.app.domain.messages.RecoveredMessage
import com.drrestore.app.domain.model.DatabaseScanTarget
import com.drrestore.app.domain.model.SqliteRecoveryResult

/**
 * A database copy the user handed to the app, after it was copied into app-private storage.
 *
 * Two things are recorded on purpose: the [sha256] of the bytes that were actually scanned — so a
 * report can be tied to one exact copy — and the [displayName] the user saw in the picker, which is
 * usually the only clue about where the file came from.
 */
data class ImportedDatabase(
    val displayName: String,
    val localPath: String,
    val bytes: Long,
    val sha256: String,
    val importedAtEpochMs: Long,
    /** Names of the `-wal` / `-journal` copies that came with the database, if any. */
    val siblings: List<String> = emptyList(),
)

sealed interface ImportOutcome {
    data class Imported(val database: ImportedDatabase) : ImportOutcome

    /** Refused before anything was scanned, with a reason a user can act on. */
    data class Rejected(val reason: String) : ImportOutcome
}

/**
 * What one imported copy contained.
 *
 * The [result] belongs to the copy, not to the phone: `liveRowCount` counts the rows still in the
 * copy's b-trees at the moment it was made, and [messages] are derived from the recovered rows the
 * same way the on-device pipeline derives them.
 */
data class ImportedScanResult(
    val database: ImportedDatabase,
    val target: DatabaseScanTarget,
    val result: SqliteRecoveryResult,
    val messages: List<RecoveredMessage>,
    val durationMs: Long,
    val notes: List<String> = emptyList(),
)

sealed interface ImportedScanOutcome {
    data class Scanned(val scan: ImportedScanResult) : ImportedScanOutcome

    data class Rejected(val reason: String) : ImportedScanOutcome
}
