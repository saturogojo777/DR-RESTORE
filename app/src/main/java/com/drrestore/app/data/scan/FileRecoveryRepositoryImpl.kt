package com.drrestore.app.data.scan

import com.drrestore.app.domain.model.FileScanResult
import com.drrestore.app.domain.repository.FileRecoveryRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Walks every shared-storage volume the app can read and classifies what it finds. */
class FileRecoveryRepositoryImpl(
    private val volumeEnumerator: VolumeEnumerator,
    private val scanner: FileRecoveryScanner = FileRecoveryScanner(),
) : FileRecoveryRepository {

    override suspend fun scan(): FileScanResult = withContext(Dispatchers.IO) {
        val roots = volumeEnumerator.listVolumes().map { ScanRoot(it.id, it.rootPath) }
        scanner.scan(roots)
    }
}
