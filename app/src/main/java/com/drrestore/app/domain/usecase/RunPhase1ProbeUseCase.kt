package com.drrestore.app.domain.usecase

import com.drrestore.app.domain.eval.ProbeVerdictEvaluator
import com.drrestore.app.domain.model.ProbeReport
import com.drrestore.app.domain.model.ProbeRun
import com.drrestore.app.domain.repository.PermissionRepository
import com.drrestore.app.domain.repository.TrashProbeRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.UUID

/**
 * Executes both Phase 1 probes against the current permission state and derives the answers.
 * Strictly read-only: nothing here creates, moves or deletes a file.
 */
class RunPhase1ProbeUseCase(
    private val trashProbeRepository: TrashProbeRepository,
    private val permissionRepository: PermissionRepository,
    private val ownPackage: String,
    private val appVersion: String,
    private val deviceLabel: String,
    private val now: () -> Long = System::currentTimeMillis,
) {

    suspend operator fun invoke(): ProbeReport = withContext(Dispatchers.IO) {
        val startedAt = now()
        val access = permissionRepository.currentAccess()
        val notes = mutableListOf<String>()

        if (!access.isAllFilesAccess) {
            notes += "All-files access is NOT granted: the File-API half of the probe only sees " +
                "app-owned directories, so Q1 cannot be answered from this run."
        }
        if (access.sdkInt < 30) {
            notes += "API < 30: MediaStore.QUERY_ARG_MATCH_TRASHED and IS_TRASHED do not exist on " +
                "this device, so Q2 is unanswerable here."
        }

        val volumes = runCatching { trashProbeRepository.listVolumes() }
            .getOrElse {
                notes += "listVolumes() failed: ${it.message}"
                emptyList()
            }

        val listings = runCatching { trashProbeRepository.scanFileSystemTrash() }
            .getOrElse {
                notes += "scanFileSystemTrash() failed: ${it.message}"
                emptyList()
            }

        val mediaQueries = runCatching { trashProbeRepository.queryMediaStoreTrash() }
            .getOrElse {
                notes += "queryMediaStoreTrash() failed: ${it.message}"
                emptyList()
            }

        val run = ProbeRun(
            id = UUID.randomUUID().toString().take(8),
            startedAtEpochMs = startedAt,
            finishedAtEpochMs = now(),
            access = access,
            volumes = volumes,
            fileListings = listings,
            mediaQueries = mediaQueries,
            notes = notes,
        )

        ProbeReport(
            run = run,
            answers = listOf(
                ProbeVerdictEvaluator.evaluateQ1(run),
                ProbeVerdictEvaluator.evaluateQ2(run, ownPackage),
            ),
            generatedAtEpochMs = now(),
            appVersion = appVersion,
            deviceLabel = deviceLabel,
        )
    }
}
