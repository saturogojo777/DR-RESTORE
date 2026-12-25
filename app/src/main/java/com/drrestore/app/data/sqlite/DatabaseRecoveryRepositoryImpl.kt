package com.drrestore.app.data.sqlite

import com.drrestore.app.data.scan.VolumeEnumerator
import com.drrestore.app.domain.messages.MessageExtractor
import com.drrestore.app.domain.model.DatabaseRecovery
import com.drrestore.app.domain.model.DatabaseRecoveryReport
import com.drrestore.app.domain.model.SkippedDatabase
import com.drrestore.app.domain.repository.DatabaseRecoveryRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Finds SQLite databases on shared storage and runs the recovery engine over each one, together
 * with its `-wal` / `-journal` siblings.
 *
 * The files are read with plain `File.readBytes()` rather than opened through SQLite: opening a
 * database lets SQLite checkpoint the WAL or roll back a hot journal, which destroys the very
 * evidence a recovery is looking for.
 */
class DatabaseRecoveryRepositoryImpl(
    private val volumeEnumerator: VolumeEnumerator,
    private val discovery: DatabaseDiscovery = DatabaseDiscovery(),
    private val engine: SqliteRecoveryEngine = SqliteRecoveryEngine(),
    private val maxDatabaseBytes: Long = 32L * 1024 * 1024,
    private val messageExtractor: MessageExtractor = MessageExtractor(),
) : DatabaseRecoveryRepository {

    override suspend fun scanAndRecover(): DatabaseRecoveryReport = withContext(Dispatchers.IO) {
        val startedAt = System.currentTimeMillis()
        val roots = volumeEnumerator.listVolumes().map { it.id to it.rootPath }
        val found = discovery.discover(roots)
        val recovered = mutableListOf<DatabaseRecovery>()
        val skipped = found.skipped.toMutableList()

        for (target in found.targets) {
            val file = File(target.path)
            val database = runCatching { file.readBytes() }.getOrNull()
            if (database == null) {
                skipped += SkippedDatabase(target.path, "could not be read")
                continue
            }
            if (database.size > maxDatabaseBytes) {
                skipped += SkippedDatabase(target.path, "larger than ${maxDatabaseBytes / (1024 * 1024)} MB")
                continue
            }
            val wal = sibling(target.path, "-wal")
            val journal = sibling(target.path, "-journal")
            recovered += DatabaseRecovery(target, engine.recover(database, wal, journal))
        }

        // messages are derived from the recovered rows, so they inherit their evidence labels
        val messages = messageExtractor.extract(recovered.flatMap { it.result.records })

        DatabaseRecoveryReport(
            recovered = recovered,
            skipped = skipped,
            candidatesSeen = found.entriesSeen,
            durationMs = System.currentTimeMillis() - startedAt,
            messages = messages,
        )
    }

    private fun sibling(path: String, suffix: String): ByteArray? {
        val file = File(path + suffix)
        if (!file.isFile) return null
        return runCatching { file.readBytes() }.getOrNull()
    }
}
