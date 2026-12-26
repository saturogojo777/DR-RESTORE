package com.drrestore.app.di

import android.content.Context
import android.os.Build
import com.drrestore.app.data.carve.ImageRecoveryRepositoryImpl
import com.drrestore.app.data.export.RecoveryExportRepositoryImpl
import com.drrestore.app.data.import.DatabaseImportRepositoryImpl
import com.drrestore.app.data.permission.StorageAccessChecker
import com.drrestore.app.data.recovery.ProbeReportStore
import com.drrestore.app.data.sqlite.DatabaseRecoveryRepositoryImpl
import com.drrestore.app.data.sqlite.FileSqliteRecoveryRepository
import com.drrestore.app.data.scan.FileRecoveryRepositoryImpl
import com.drrestore.app.data.scan.FilesystemTrashScanner
import com.drrestore.app.data.scan.MediaStoreTrashQuery
import com.drrestore.app.data.scan.TrashProbeRepositoryImpl
import com.drrestore.app.data.scan.VolumeEnumerator
import com.drrestore.app.domain.repository.DatabaseImportRepository
import com.drrestore.app.domain.repository.DatabaseRecoveryRepository
import com.drrestore.app.domain.repository.FileRecoveryRepository
import com.drrestore.app.domain.repository.ImageRecoveryRepository
import com.drrestore.app.domain.repository.PermissionRepository
import com.drrestore.app.domain.repository.RecoveryExportRepository
import com.drrestore.app.domain.repository.ProbeReportRepository
import com.drrestore.app.domain.repository.SqliteRecoveryRepository
import com.drrestore.app.domain.repository.TrashProbeRepository
import com.drrestore.app.domain.usecase.ExportProbeReportUseCase
import com.drrestore.app.domain.usecase.RunPhase1ProbeUseCase
import com.drrestore.app.domain.usecase.RunRecoveryScanUseCase
import com.drrestore.app.domain.usecase.ScanImportedDatabaseUseCase

/**
 * Manual DI for Phase 1 (no Hilt yet — one screen, three collaborators).
 * Keeps the ui layer free of construction details without pulling in a DI framework.
 */
object ServiceLocator {

    fun permissionRepository(context: Context): PermissionRepository =
        StorageAccessChecker(context.applicationContext)

    fun trashProbeRepository(context: Context): TrashProbeRepository {
        val appContext = context.applicationContext
        val volumeEnumerator = VolumeEnumerator(appContext)
        return TrashProbeRepositoryImpl(
            volumeEnumerator = volumeEnumerator,
            filesystemTrashScanner = FilesystemTrashScanner(volumeEnumerator),
            mediaStoreTrashQuery = MediaStoreTrashQuery(appContext, appContext.packageName),
        )
    }

    fun probeReportRepository(context: Context): ProbeReportRepository =
        ProbeReportStore(context.applicationContext)

    fun runPhase1ProbeUseCase(context: Context): RunPhase1ProbeUseCase {
        val appContext = context.applicationContext
        return RunPhase1ProbeUseCase(
            trashProbeRepository = trashProbeRepository(appContext),
            permissionRepository = permissionRepository(appContext),
            ownPackage = appContext.packageName,
            appVersion = appVersion(appContext),
            deviceLabel = deviceLabel(),
        )
    }

    fun exportProbeReportUseCase(context: Context): ExportProbeReportUseCase =
        ExportProbeReportUseCase(probeReportRepository(context))

    /** Phase 2: read-only SQLite recovery (freelist, freeblocks, WAL, hot journal). */
    fun sqliteRecoveryRepository(): SqliteRecoveryRepository = FileSqliteRecoveryRepository()

    /** Phase 2: file-level evidence — trash names, OEM bins, thumbnail caches, hidden folders. */
    fun fileRecoveryRepository(context: Context): FileRecoveryRepository {
        val appContext = context.applicationContext
        return FileRecoveryRepositoryImpl(VolumeEnumerator(appContext))
    }

    /** Phase 2: databases found on shared storage, read with the recovery engine. */
    fun databaseRecoveryRepository(context: Context): DatabaseRecoveryRepository {
        val appContext = context.applicationContext
        return DatabaseRecoveryRepositoryImpl(VolumeEnumerator(appContext))
    }

    /** Phase 3: byte carving of images out of the files the file pipeline selected. */
    fun imageRecoveryRepository(): ImageRecoveryRepository = ImageRecoveryRepositoryImpl()

    /** Phase 5: writes the report to Downloads (API 29+) or the app's export directory. */
    fun recoveryExportRepository(context: Context): RecoveryExportRepository =
        RecoveryExportRepositoryImpl(context.applicationContext)

    /** Phase 7: copies a database the user hands over into app storage (the only other write path). */
    fun databaseImportRepository(context: Context): DatabaseImportRepository =
        DatabaseImportRepositoryImpl(context.applicationContext)

    /** Phase 7: the Phase 2 engine, pointed at a copy the user supplied instead of at this phone. */
    fun scanImportedDatabaseUseCase(context: Context): ScanImportedDatabaseUseCase =
        ScanImportedDatabaseUseCase(
            importRepository = databaseImportRepository(context),
            sqliteRecovery = sqliteRecoveryRepository(),
        )

    fun runRecoveryScanUseCase(context: Context): RunRecoveryScanUseCase {
        val appContext = context.applicationContext
        return RunRecoveryScanUseCase(
            fileRecoveryRepository = fileRecoveryRepository(appContext),
            databaseRecoveryRepository = databaseRecoveryRepository(appContext),
            imageRecoveryRepository = imageRecoveryRepository(),
            permissionRepository = permissionRepository(appContext),
        )
    }

    private fun appVersion(context: Context): String = runCatching {
        val info = context.packageManager.getPackageInfo(context.packageName, 0)
        val code = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            info.longVersionCode
        } else {
            @Suppress("DEPRECATION")
            info.versionCode.toLong()
        }
        "${info.versionName} ($code)"
    }.getOrDefault("unknown")

    private fun deviceLabel(): String =
        "${Build.MANUFACTURER} ${Build.MODEL} / Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})"
}
