package com.drrestore.app.domain.usecase

import com.drrestore.app.domain.model.AccessSnapshot
import com.drrestore.app.domain.model.RecoveryReport
import com.drrestore.app.domain.repository.DatabaseRecoveryRepository
import com.drrestore.app.domain.repository.FileRecoveryRepository
import com.drrestore.app.domain.repository.ImageRecoveryRepository
import com.drrestore.app.domain.repository.PermissionRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Runs the Phase 2 and Phase 3 pipelines and returns one report: the file-level evidence (trashed names, OEM
 * bins, thumbnail caches, hidden folders) and the rows that the SQLite engine could prove are gone
 * from a live database.
 *
 * The two are kept as separate lists with their own source labels — a file in a trash bin and a row
 * carved out of a freeblock are not the same kind of evidence and must never be merged into one
 * anonymous "recovered" count.
 */
class RunRecoveryScanUseCase(
    private val fileRecoveryRepository: FileRecoveryRepository,
    private val databaseRecoveryRepository: DatabaseRecoveryRepository,
    private val imageRecoveryRepository: ImageRecoveryRepository,
    private val permissionRepository: PermissionRepository,
    private val maxImageSources: Int = 120,
    private val now: () -> Long = System::currentTimeMillis,
) {

    suspend operator fun invoke(): RecoveryReport = withContext(Dispatchers.IO) {
        val startedAt = now()
        val access: AccessSnapshot = permissionRepository.currentAccess()

        val files = fileRecoveryRepository.scan()
        val databases = databaseRecoveryRepository.scanAndRecover()
        // carve the files the file scan already pointed at: those are the places deleted photos hide
        val images = runCatching {
            imageRecoveryRepository.carve(files.files.map { it.path }.take(maxImageSources))
        }.getOrElse { com.drrestore.app.domain.model.ImageCarveResult() }

        val notes = buildNotes(access, files, databases, images)
        RecoveryReport(
            files = files,
            databases = databases,
            startedAtEpochMs = startedAt,
            durationMs = now() - startedAt,
            notes = notes,
            images = images,
        )
    }

    private fun buildNotes(
        access: AccessSnapshot,
        files: com.drrestore.app.domain.model.FileScanResult,
        databases: com.drrestore.app.domain.model.DatabaseRecoveryReport,
        images: com.drrestore.app.domain.model.ImageCarveResult,
    ): List<String> {
        val notes = mutableListOf<String>()
        if (!access.isAllFilesAccess) {
            notes += "All-files access is not granted: shared storage is mostly unreadable, so these counts understate what is on the device."
        }
        if (files.deniedDirectories > 0) {
            notes += "${files.deniedDirectories} directories could not be listed; Android/data and Android/obb are never readable without root."
        }
        if (files.budgetExhausted) {
            notes += "The file walk hit its time or entry budget, so later directories were not visited."
        }
        if (databases.recovered.isEmpty()) {
            notes += "No readable SQLite database was found on shared storage. SMS/MMS databases live in /data/data and are unreachable without root."
        }
        val secureDelete = databases.recovered.count { it.result.secureDeleteSuspected }
        if (secureDelete > 0) {
            notes += "$secureDelete database(s) appear to use secure_delete: their freed bytes are zeroed, so nothing was recoverable from them."
        }
        val emptyJournal = databases.recovered.count { it.result.journalValidPages > 0 }
        if (emptyJournal > 0) {
            notes += "$emptyJournal database(s) came with a usable rollback journal; those page images are the strongest evidence in this report."
        }
        if (images.images.isEmpty()) {
            notes += "No image could be carved out of the candidate files. The carver only accepts a complete " +
                "JPEG marker chain or PNG chunk chain, so fragmented or partially overwritten photos are dropped."
        } else {
            val thumbnails = images.images.count { it.evidence == com.drrestore.app.domain.model.ImageEvidence.EXIF_THUMBNAIL }
            if (thumbnails > 0) {
                notes += "$thumbnails of ${images.images.size} image(s) are EXIF thumbnails: the full-size photo is " +
                    "gone, only the preview inside a surviving file remains."
            }
        }
        if (images.filesSkipped > 0) {
            notes += "${images.filesSkipped} candidate file(s) were skipped by the carver: unreadable, empty, or " +
                "over the per-file size limit."
        }
        if (images.limitReached) {
            notes += "The image carve stopped at its limit; more candidates were left unread."
        }
        if (databases.recovered.isNotEmpty() && databases.messages.isEmpty()) {
            notes += "No message-shaped table was found in the readable databases, so no message view is shown."
        }
        return notes
    }
}
