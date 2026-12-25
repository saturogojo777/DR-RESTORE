package com.drrestore.app.data.sqlite

import com.drrestore.app.domain.model.SqliteRecoveryResult
import com.drrestore.app.domain.repository.SqliteRecoveryRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Reads a database file and its `-wal` / `-journal` siblings into memory and hands them to the
 * engine on the IO dispatcher. Nothing is opened through SQLite itself: opening the database would
 * let SQLite checkpoint the WAL or roll back a hot journal, destroying exactly the evidence the
 * engine needs.
 */
class FileSqliteRecoveryRepository(
    private val engine: SqliteRecoveryEngine = SqliteRecoveryEngine(),
) : SqliteRecoveryRepository {

    override suspend fun recover(databaseFile: File): SqliteRecoveryResult = withContext(Dispatchers.IO) {
        val database = databaseFile.readBytes()
        val wal = File(databaseFile.parentFile, databaseFile.name + "-wal").takeIf { it.isFile }?.readBytes()
        val journal = File(databaseFile.parentFile, databaseFile.name + "-journal").takeIf { it.isFile }?.readBytes()
        engine.recover(database, wal, journal)
    }
}
