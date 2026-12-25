package com.drrestore.app.domain.eval

import com.drrestore.app.domain.model.ProbeAnswer
import com.drrestore.app.domain.model.ProbeRun
import com.drrestore.app.domain.model.Verdict

/**
 * Turns raw measurements into answers for the two Phase 0 open questions.
 *
 * Pure Kotlin on purpose: this is the part that decides what we are allowed to claim,
 * so it is unit-tested on the JVM without a device.
 */
object ProbeVerdictEvaluator {

    const val Q1_ID = "Q1"
    const val Q2_ID = "Q2"

    const val Q1 = "With MANAGE_EXTERNAL_STORAGE, are .trashed-* files visible via a plain " +
        "File-API listing?"

    const val Q2 = "Are other apps' trashed MediaStore rows readable with READ_MEDIA_* alone, " +
        "or is MANAGE_EXTERNAL_STORAGE required?"

    fun evaluateQ1(run: ProbeRun): ProbeAnswer {
        val listings = run.fileListings
        val readable = listings.filter { it.rootReadable }
        val totalTrashed = listings.sumOf { it.trashedHits.size }
        val totalPending = listings.sumOf { it.pendingCount }
        val denied = listings.sumOf { it.deniedDirectories }

        val baseEvidence = buildList {
            add("all-files access: ${if (run.access.isAllFilesAccess) "granted" else "NOT granted"}")
            add("volumes probed: ${listings.size} (readable roots: ${readable.size})")
            listings.forEach { l ->
                add(
                    "volume ${l.volumeId} root=${l.rootPath ?: "-"} readable=${l.rootReadable} " +
                        "dirs=${l.directoriesVisited} entries=${l.entriesSeen} " +
                        "trashed=${l.trashedHits.size} pending=${l.pendingCount} " +
                        "vendorBin=${l.vendorBinHits.size} denied=${l.deniedDirectories} " +
                        "ms=${l.durationMs}" + (l.error?.let { " error=$it" } ?: "")
                )
            }
            if (totalPending > 0) add(".pending-* entries seen: $totalPending")
            if (denied > 0) add("directories that threw SecurityException: $denied")
            listings.flatMap { it.trashedHits }.take(10).forEach { add("hit: ${it.path}") }
        }

        return when {
            readable.isEmpty() -> ProbeAnswer(
                questionId = Q1_ID, question = Q1, verdict = Verdict.NO,
                headline = "No volume root was listable, so no file-based recovery is possible from this app.",
                evidence = baseEvidence,
            )

            totalTrashed > 0 -> ProbeAnswer(
                questionId = Q1_ID, question = Q1, verdict = Verdict.YES,
                headline = "YES — $totalTrashed .trashed-* file(s) came back from a plain File listing " +
                    "on ${readable.size} volume(s) (all-files access: " +
                    (if (run.access.isAllFilesAccess) "granted" else "not granted") + ").",
                evidence = baseEvidence,
            )

            !run.access.isAllFilesAccess -> ProbeAnswer(
                questionId = Q1_ID, question = Q1, verdict = Verdict.INCONCLUSIVE,
                headline = "No .trashed-* hits while All-files access is not granted; the listing may be " +
                    "filtered. Grant MANAGE_EXTERNAL_STORAGE and re-run.",
                evidence = baseEvidence,
            )

            else -> ProbeAnswer(
                questionId = Q1_ID, question = Q1, verdict = Verdict.INCONCLUSIVE,
                headline = "Listing worked (${readable.size} volume(s), " +
                    "${listings.sumOf { it.entriesSeen }} entries) but no .trashed-* file was present. " +
                    "Absence of hits is not proof of invisibility: trash one photo and re-run.",
                evidence = baseEvidence,
            )
        }
    }

    fun evaluateQ2(run: ProbeRun, ownPackage: String): ProbeAnswer {
        val only = run.mediaQueries.filter { it.matchMode == MATCH_ONLY }
        val ownRows = only.sumOf { it.ownRowCount }
        val foreign = only.sumOf { it.foreignRowCount }
        val unknown = only.sumOf { it.unknownOwnerRowCount }
        val total = only.sumOf { it.rowCount }
        val errors = only.filter { it.error != null }
        val foreignOwners = only.flatMap { it.ownerPackages }.filter { it != ownPackage }.distinct()

        val baseEvidence = buildList {
            add("access at run time: ${run.access.summary()}")
            only.groupBy { it.volumeName }.forEach { (vol, rows) ->
                add(
                    "volume $vol: rows=${rows.sumOf { it.rowCount }} " +
                        "foreign=${rows.sumOf { it.foreignRowCount }} " +
                        "own=${rows.sumOf { it.ownRowCount }} " +
                        "unknownOwner=${rows.sumOf { it.unknownOwnerRowCount }}"
                )
            }
            foreignOwners.take(10).forEach { add("foreign owner package seen: $it") }
            errors.take(6).forEach { add("error (${it.collection}/${it.volumeName}): ${it.error}") }
            if (only.isEmpty()) add("no MATCH_ONLY query could be executed (needs API 30+)")
        }

        return when {
            only.isEmpty() -> ProbeAnswer(
                questionId = Q2_ID, question = Q2, verdict = Verdict.INCONCLUSIVE,
                headline = "QUERY_ARG_MATCH_TRASHED needs API 30+; the probe could not run.",
                evidence = baseEvidence,
            )

            total == 0 -> ProbeAnswer(
                questionId = Q2_ID, question = Q2, verdict = Verdict.INCONCLUSIVE,
                headline = "Zero trashed rows visible to this app. Either nothing is in the trash, " +
                    "or the platform hides it. Trash one photo of your own, then re-run.",
                evidence = baseEvidence,
            )

            foreign > 0 || unknown > 0 -> ProbeAnswer(
                questionId = Q2_ID, question = Q2, verdict = Verdict.YES,
                headline = "YES — trashed rows we do not own were readable " +
                    "($foreign explicitly foreign, $unknown with a null OWNER_PACKAGE_NAME) with " +
                    "all-files access " + (if (run.access.isAllFilesAccess) "granted" else "NOT granted") +
                    ". Other apps' trashed media is therefore visible; ownership is hidden, " +
                    "so never treat owner=null as 'mine'.",
                evidence = baseEvidence,
            )

            ownRows > 0 -> ProbeAnswer(
                questionId = Q2_ID, question = Q2, verdict = Verdict.PARTIAL,
                headline = "Only our own trashed rows were visible ($ownRows). Other apps' rows were " +
                    "not exposed by this run.",
                evidence = baseEvidence,
            )

            else -> ProbeAnswer(
                questionId = Q2_ID, question = Q2, verdict = Verdict.INCONCLUSIVE,
                headline = "$total trashed row(s) visible but ownership is unknown " +
                    "($unknown rows without OWNER_PACKAGE_NAME).",
                evidence = baseEvidence,
            )
        }
    }

    const val MATCH_ONLY = "MATCH_ONLY"
}
