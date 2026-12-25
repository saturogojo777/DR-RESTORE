package com.drrestore.app.domain.repository

import com.drrestore.app.domain.model.SqliteRecoveryResult
import java.io.File

/**
 * Runs the SQLite recovery engine over one database and its sibling `-wal` / `-journal` files.
 * The files are only ever read; the engine works on byte arrays.
 */
interface SqliteRecoveryRepository {
    suspend fun recover(databaseFile: File): SqliteRecoveryResult
}
