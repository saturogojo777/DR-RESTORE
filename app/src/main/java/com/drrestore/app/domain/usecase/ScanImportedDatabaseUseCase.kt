package com.drrestore.app.domain.usecase

import com.drrestore.app.domain.import.ImportOutcome
import com.drrestore.app.domain.import.ImportedScanOutcome
import com.drrestore.app.domain.import.ImportedScanResult
import com.drrestore.app.domain.messages.MessageExtractor
import com.drrestore.app.domain.model.DatabaseScanTarget
import com.drrestore.app.domain.model.SqliteRecoveryResult
import com.drrestore.app.domain.repository.DatabaseImportRepository
import com.drrestore.app.domain.repository.SqliteRecoveryRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Scans a database copy the user supplied — a `msgstore.db`, a `.db` a backup app produced, a file
 * pulled off another phone — instead of walking this phone's storage.
 *
 * The engine is the same one the on-device scan uses, so the evidence rules are identical: a row is
 * only reported when it decodes structurally, matches the table's columns, and is absent from the
 * copy's live b-trees. What differs is the *meaning*: a copy is a snapshot someone took, so the
 * result says what was in those bytes at that moment and nothing about the phone it came from.
 */
class ScanImportedDatabaseUseCase(
    private val importRepository: DatabaseImportRepository,
    private val sqliteRecovery: SqliteRecoveryRepository,
    private val messageExtractor: MessageExtractor = MessageExtractor(),
    private val now: () -> Long = System::currentTimeMillis,
) {

    suspend operator fun invoke(uris: List<String>): ImportedScanOutcome = withContext(Dispatchers.IO) {
        val startedAt = now()
        val imported = importRepository.import(uris)
        val database = when (imported) {
            is ImportOutcome.Rejected -> return@withContext ImportedScanOutcome.Rejected(imported.reason)
            is ImportOutcome.Imported -> imported.database
        }

        val file = File(database.localPath)
        val result = runCatching { sqliteRecovery.recover(file) }.getOrElse { throwable ->
            return@withContext ImportedScanOutcome.Rejected(
                "the copy could not be read: ${throwable.message ?: throwable.javaClass.simpleName}",
            )
        }
        val messages = messageExtractor.extract(result.records)
        ImportedScanOutcome.Scanned(
            ImportedScanResult(
                database = database,
                target = DatabaseScanTarget(
                    path = file.absolutePath,
                    sizeBytes = database.bytes,
                    hasWal = database.siblings.any { it.endsWith("-wal") },
                    hasJournal = database.siblings.any { it.endsWith("-journal") },
                ),
                result = result,
                messages = messages,
                durationMs = now() - startedAt,
                notes = notes(result, messages, database.siblings),
            ),
        )
    }

    private fun notes(
        result: SqliteRecoveryResult,
        messages: List<com.drrestore.app.domain.messages.RecoveredMessage>,
        siblings: List<String>,
    ): List<String> {
        val notes = mutableListOf<String>()
        notes += "This is a copy you supplied, scanned as bytes. It describes that file, not the phone it " +
            "came from: ${result.liveRowCount} row(s) are still present in its b-trees and were not " +
            "counted as recovered."
        if (siblings.isEmpty()) {
            notes += "No -wal or -journal file came with it, so anything that lived only in those was not " +
                "in the copy."
        } else {
            notes += "Scanned together with ${siblings.joinToString(", ")}."
        }
        if (result.records.isEmpty()) {
            notes += "No row outside the live b-trees could be decoded. An empty result means the freed space " +
                "held nothing readable: recent deletes, a checkpoint, VACUUM, or secure_delete all produce this."
        }
        if (result.secureDeleteSuspected) {
            notes += "This database appears to use secure_delete: freed bytes are zeroed, so nothing is " +
                "recoverable from it by any tool."
        }
        if (result.walValidFrames > 0) {
            notes += "${result.walValidFrames} of ${result.walFrames} WAL frame(s) validated" +
                if (result.walHistoricalFrames > 0) {
                    ", ${result.walHistoricalFrames} of them superseded page versions."
                } else {
                    "."
                }
        }
        if (result.journalValidPages > 0) {
            notes += "${result.journalValidPages} journal page image(s) in ${result.journalSections} section(s) " +
                "were valid: those are the strongest evidence in this scan."
        }
        if (messages.isEmpty() && result.records.isNotEmpty()) {
            notes += "The recovered rows have no message-shaped columns (data/body/text, jid/address, " +
                "timestamp), so no chat view is shown for them."
        }
        notes += "The copy stays in this app's private storage; the newest three imports are kept and older " +
            "ones are deleted. Uninstalling the app removes all of them."
        return notes
    }
}
