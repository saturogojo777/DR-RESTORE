package com.drrestore.app.domain.usecase

import com.drrestore.app.domain.model.AccessSnapshot
import com.drrestore.app.domain.model.DatabaseRecovery
import com.drrestore.app.domain.model.DatabaseRecoveryReport
import com.drrestore.app.domain.model.DatabaseScanTarget
import com.drrestore.app.domain.model.FileScanResult
import com.drrestore.app.domain.model.FileScanStats
import com.drrestore.app.domain.model.SqliteRecoveryResult
import com.drrestore.app.domain.repository.DatabaseRecoveryRepository
import com.drrestore.app.domain.repository.FileRecoveryRepository
import com.drrestore.app.domain.repository.PermissionRepository
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The report must explain a thin result instead of leaving the user guessing. */
class RunRecoveryScanUseCaseTest {

    private fun access(allFiles: Boolean) = AccessSnapshot(
        sdkInt = 34,
        isAllFilesAccess = allFiles,
        isLegacyReadGranted = false,
        readImagesGranted = true,
        readVideoGranted = false,
        readAudioGranted = false,
    )

    private class FakePermissions(private val snapshot: AccessSnapshot) : PermissionRepository {
        override fun currentAccess(): AccessSnapshot = snapshot
        override fun hasAllFilesAccess(): Boolean = snapshot.isAllFilesAccess
    }

    private class FakeFiles(private val result: FileScanResult) : FileRecoveryRepository {
        override suspend fun scan(): FileScanResult = result
    }

    private class FakeDatabases(private val result: DatabaseRecoveryReport) : DatabaseRecoveryRepository {
        override suspend fun scanAndRecover(): DatabaseRecoveryReport = result
    }

    private fun emptyFiles(denied: Int = 0, exhausted: Boolean = false) = FileScanResult(
        files = emptyList(),
        stats = listOf(
            FileScanStats(
                volumeId = "primary",
                rootPath = "/storage/emulated/0",
                readable = true,
                directoriesVisited = 10,
                entriesSeen = 100,
                deniedDirectories = denied,
                durationMs = 5,
                budgetExhausted = exhausted,
            ),
        ),
    )

    private fun databaseReport(secureDelete: Boolean) = DatabaseRecoveryReport(
        recovered = listOf(
            DatabaseRecovery(
                target = DatabaseScanTarget("/storage/emulated/0/a/msgstore.db", 1024, hasWal = true, hasJournal = false),
                result = SqliteRecoveryResult(
                    records = emptyList(),
                    liveRowCount = 10,
                    acceptedBySource = emptyMap(),
                    tablesFound = listOf("messages"),
                    pageSize = 1024,
                    pageCount = 4,
                    secureDeleteSuspected = secureDelete,
                ),
            ),
        ),
        skipped = emptyList(),
        candidatesSeen = 20,
        durationMs = 3,
    )

    @Test
    fun `missing all-files access is stated as a limitation`() = runBlocking {
        val useCase = RunRecoveryScanUseCase(
            fileRecoveryRepository = FakeFiles(emptyFiles(denied = 3)),
            databaseRecoveryRepository = FakeDatabases(databaseReport(secureDelete = false)),
            permissionRepository = FakePermissions(access(allFiles = false)),
            now = { 0L },
        )
        val report = useCase()
        assertTrue(report.notes.any { it.contains("All-files access is not granted") })
        assertTrue(report.notes.any { it.contains("directories could not be listed") })
        assertEquals(0, report.databaseRowCount)
    }

    @Test
    fun `secure delete and empty database lists are explained`() = runBlocking {
        val useCase = RunRecoveryScanUseCase(
            fileRecoveryRepository = FakeFiles(emptyFiles()),
            databaseRecoveryRepository = FakeDatabases(databaseReport(secureDelete = true)),
            permissionRepository = FakePermissions(access(allFiles = true)),
            now = { 0L },
        )
        val report = useCase()
        assertTrue(report.notes.any { it.contains("secure_delete") })
        assertFalse(report.notes.any { it.contains("No readable SQLite database") })
        assertTrue(report.isEmpty)
    }

    @Test
    fun `an empty device says that no database was readable`() = runBlocking {
        val useCase = RunRecoveryScanUseCase(
            fileRecoveryRepository = FakeFiles(emptyFiles()),
            databaseRecoveryRepository = FakeDatabases(
                DatabaseRecoveryReport(emptyList(), emptyList(), candidatesSeen = 0, durationMs = 1),
            ),
            permissionRepository = FakePermissions(access(allFiles = true)),
            now = { 0L },
        )
        val report = useCase()
        assertTrue(report.notes.any { it.contains("No readable SQLite database") })
        assertTrue(report.isEmpty)
    }
}
