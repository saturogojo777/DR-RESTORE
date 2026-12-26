package com.drrestore.app.domain.repository

import com.drrestore.app.domain.export.ExportFormat
import com.drrestore.app.domain.export.ExportResult
import com.drrestore.app.domain.model.DatabaseRecoveryReport
import com.drrestore.app.domain.model.FileScanResult
import com.drrestore.app.domain.model.ImageCarveResult
import com.drrestore.app.domain.model.RecoveryReport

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

/**
 * Phase 5: writes a report out of the app, in a format the user chose.
 *
 * Writing is the only operation in this project that puts bytes *on* the device, and it only ever
 * creates a new file with a name this app generated — it never modifies anything the scan found.
 */
interface RecoveryExportRepository {
    suspend fun export(report: RecoveryReport, format: ExportFormat): ExportResult
}
