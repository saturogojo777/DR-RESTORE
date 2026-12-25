package com.drrestore.app

import com.drrestore.app.domain.eval.ProbeVerdictEvaluator
import com.drrestore.app.domain.format.ProbeReportFormatter
import com.drrestore.app.domain.model.AccessSnapshot
import com.drrestore.app.domain.model.FileListingResult
import com.drrestore.app.domain.model.MediaQueryResult
import com.drrestore.app.domain.model.ProbeReport
import com.drrestore.app.domain.model.ProbeRun
import com.drrestore.app.domain.model.StorageVolumeInfo
import com.drrestore.app.domain.model.TrashedFileHit
import com.drrestore.app.domain.model.Verdict
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The verdict logic decides what the app is allowed to claim, so it is pinned down here
 * with synthetic runs — no device needed.
 */
class ProbeVerdictEvaluatorTest {

    private val ownPackage = "com.drrestore.app"

    private fun accessSnapshot(allFiles: Boolean, media: Boolean = true) = AccessSnapshot(
        sdkInt = 36,
        isAllFilesAccess = allFiles,
        isLegacyReadGranted = false,
        readImagesGranted = media,
        readVideoGranted = media,
        readAudioGranted = media,
    )

    private fun listing(
        volumeId: String = "primary",
        readable: Boolean = true,
        trashed: Int = 0,
        error: String? = null,
    ) = FileListingResult(
        volumeId = volumeId,
        rootPath = "/storage/emulated/0",
        rootReadable = readable,
        error = error,
        directoriesVisited = 100,
        entriesSeen = 5_000,
        trashedHits = (1..trashed).map {
            TrashedFileHit(
                path = "/storage/emulated/0/DCIM/.trashed-1790000000-IMG_00$it.jpg",
                volumeId = volumeId,
                sizeBytes = 1024,
                lastModifiedEpochMs = 0L,
                expiresAtEpochSeconds = 1_790_000_000L,
            )
        },
        pendingCount = 0,
        vendorBinHits = emptyList(),
        deniedDirectories = 0,
        durationMs = 1_200,
        budgetExhausted = false,
    )

    private fun media(
        foreign: Int = 0,
        own: Int = 0,
        unknown: Int = 0,
        error: String? = null,
        mode: String = ProbeVerdictEvaluator.MATCH_ONLY,
    ) = MediaQueryResult(
        collection = "images",
        volumeName = "external_primary",
        matchMode = mode,
        rowCount = foreign + own + unknown,
        ownRowCount = own,
        foreignRowCount = foreign,
        unknownOwnerRowCount = unknown,
        ownerPackages = if (foreign > 0) listOf("com.android.gallery3d") else emptyList(),
        error = error,
        sampleRows = emptyList(),
    )

    private fun run(
        access: AccessSnapshot = accessSnapshot(allFiles = true),
        listings: List<FileListingResult> = listOf(listing()),
        queries: List<MediaQueryResult> = listOf(media()),
    ) = ProbeRun(
        id = "test0001",
        startedAtEpochMs = 1_000L,
        finishedAtEpochMs = 3_500L,
        access = access,
        volumes = listOf(
            StorageVolumeInfo(
                id = "primary",
                mediaStoreVolumeName = "external_primary",
                description = "Internal storage",
                rootPath = "/storage/emulated/0",
                isPrimary = true,
                isRemovable = false,
                state = "mounted",
            )
        ),
        fileListings = listings,
        mediaQueries = queries,
        notes = emptyList(),
    )

    @Test
    fun `q1 is YES when trashed files are visible with all-files access`() {
        val answer = ProbeVerdictEvaluator.evaluateQ1(run(listings = listOf(listing(trashed = 2))))
        assertEquals(Verdict.YES, answer.verdict)
        assertTrue(answer.headline.contains("2"))
    }

    @Test
    fun `q1 stays INCONCLUSIVE when no trashed file exists to observe`() {
        val answer = ProbeVerdictEvaluator.evaluateQ1(run(listings = listOf(listing(trashed = 0))))
        assertEquals(Verdict.INCONCLUSIVE, answer.verdict)
        assertTrue(answer.headline.contains("not proof"))
    }

    @Test
    fun `q1 is still YES without all-files access when a trashed file is found`() {
        // Measured on API 34: the listing works for media files even without MANAGE_EXTERNAL_STORAGE.
        val answer = ProbeVerdictEvaluator.evaluateQ1(
            run(access = accessSnapshot(allFiles = false), listings = listOf(listing(trashed = 1)))
        )
        assertEquals(Verdict.YES, answer.verdict)
        assertTrue(answer.headline.contains("not granted"))
    }

    @Test
    fun `q1 is INCONCLUSIVE with zero hits and no all-files access`() {
        val answer = ProbeVerdictEvaluator.evaluateQ1(
            run(access = accessSnapshot(allFiles = false), listings = listOf(listing(trashed = 0)))
        )
        assertEquals(Verdict.INCONCLUSIVE, answer.verdict)
        assertTrue(answer.headline.contains("Grant MANAGE_EXTERNAL_STORAGE"))
    }

    @Test
    fun `q2 is YES when foreign trashed rows are readable without all-files access`() {
        val answer = ProbeVerdictEvaluator.evaluateQ2(
            run(access = accessSnapshot(allFiles = false), queries = listOf(media(foreign = 3))),
            ownPackage,
        )
        assertEquals(Verdict.YES, answer.verdict)
    }

    @Test
    fun `q2 is YES when a trashed row with a null owner is visible`() {
        // Measured on API 34: another app's trashed row comes back with OWNER_PACKAGE_NAME = null.
        val answer = ProbeVerdictEvaluator.evaluateQ2(
            run(
                access = accessSnapshot(allFiles = false, media = true),
                queries = listOf(media(own = 1, unknown = 1)),
            ),
            ownPackage,
        )
        assertEquals(Verdict.YES, answer.verdict)
        assertTrue(answer.headline.contains("null OWNER_PACKAGE_NAME"))
    }

    @Test
    fun `q2 is PARTIAL when only our own trashed rows are visible`() {
        val answer = ProbeVerdictEvaluator.evaluateQ2(
            run(access = accessSnapshot(allFiles = false), queries = listOf(media(own = 2))),
            ownPackage,
        )
        assertEquals(Verdict.PARTIAL, answer.verdict)
    }

    @Test
    fun `q2 is INCONCLUSIVE when nothing is visible`() {
        val answer = ProbeVerdictEvaluator.evaluateQ2(
            run(queries = listOf(media())),
            ownPackage,
        )
        assertEquals(Verdict.INCONCLUSIVE, answer.verdict)
    }

    @Test
    fun `report formatter carries the access snapshot and every verdict`() {
        val probeRun = run(listings = listOf(listing(trashed = 1)), queries = listOf(media(foreign = 1)))
        val report = ProbeReport(
            run = probeRun,
            answers = listOf(
                ProbeVerdictEvaluator.evaluateQ1(probeRun),
                ProbeVerdictEvaluator.evaluateQ2(probeRun, ownPackage),
            ),
            generatedAtEpochMs = 10_000L,
            appVersion = "0.1.0-phase1 (1)",
            deviceLabel = "test device",
        )
        val text = ProbeReportFormatter.render(report)
        assertTrue(text.contains("access: sdk=36"))
        assertTrue(text.contains("[Q1] YES"))
        assertTrue(text.contains("[Q2]"))
        assertTrue(text.contains("verdicts: Q1=YES"))
    }
}
