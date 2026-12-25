package com.drrestore.app.domain.repository

import com.drrestore.app.domain.model.DatabaseRecoveryReport
import com.drrestore.app.domain.model.FileScanResult
import com.drrestore.app.domain.model.ImageCarveResult

/**
 * Read-only recovery pipelines. The file pipeline walks shared storage for the places deleted media
 * survives; the database pipeline reads SQLite files and their `-wal` / `-journal` siblings.
 * Implementations must never write to, move or delete anything they find.
 */
interface FileRecoveryRepository {
    suspend fun scan(): FileScanResult
}

interface DatabaseRecoveryRepository {
    suspend fun scanAndRecover(): DatabaseRecoveryReport
}

/**
 * Phase 3 image pipeline: reads the files the file scan pointed at and carves images out of their
 * bytes. Read-only, like everything else here.
 */
interface ImageRecoveryRepository {
    suspend fun carve(paths: List<String>): ImageCarveResult
}
