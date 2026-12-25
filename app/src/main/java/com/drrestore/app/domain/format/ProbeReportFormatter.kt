package com.drrestore.app.domain.format

import com.drrestore.app.domain.model.ProbeReport
import com.drrestore.app.domain.model.Verdict
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Renders a probe run as plain text that can be pasted straight into
 * PHASE1_FINDINGS.md. Deliberately verbose: every number is traceable.
 */
object ProbeReportFormatter {

    fun render(report: ProbeReport): String = buildString {
        val run = report.run
        val iso = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US)
            .apply { timeZone = TimeZone.getTimeZone("UTC") }

        appendLine("DR-RESTORE — Phase 1 trash-visibility probe")
        appendLine("generated_utc: ${iso.format(Date(report.generatedAtEpochMs))}")
        appendLine("app_version: ${report.appVersion}")
        appendLine("device: ${report.deviceLabel}")
        appendLine("run_id: ${run.id}")
        appendLine("duration_ms: ${run.durationMs}")
        appendLine("access: ${run.access.summary()}")
        appendLine()

        appendLine("== ANSWERS ==")
        report.answers.forEach { a ->
            appendLine("[${a.questionId}] ${a.verdict}")
            appendLine("  question: ${a.question}")
            appendLine("  answer:   ${a.headline}")
            appendLine("  evidence:")
            a.evidence.forEach { appendLine("    - $it") }
            appendLine()
        }

        appendLine("== VOLUMES ==")
        run.volumes.forEach { v ->
            appendLine(
                "id=${v.id} mediaStore=${v.mediaStoreVolumeName ?: "-"} primary=${v.isPrimary} " +
                    "removable=${v.isRemovable} state=${v.state} root=${v.rootPath ?: "-"} (${v.description})"
            )
        }
        appendLine()

        appendLine("== Q1: FILE LISTING (.trashed-*) ==")
        if (run.fileListings.isEmpty()) appendLine("(no listing performed)")
        run.fileListings.forEach { l ->
            appendLine(
                "volume=${l.volumeId} root=${l.rootPath ?: "-"} readable=${l.rootReadable} " +
                    "dirs=${l.directoriesVisited} entries=${l.entriesSeen} " +
                    "trashed=${l.trashedHits.size} pending=${l.pendingCount} " +
                    "vendorBins=${l.vendorBinHits.size} deniedDirs=${l.deniedDirectories} " +
                    "budgetExhausted=${l.budgetExhausted} ms=${l.durationMs} error=${l.error ?: "-"}"
            )
            l.trashedHits.take(20).forEach {
                appendLine("  trashed: ${it.path} size=${it.sizeBytes} expires=${it.expiresAtEpochSeconds ?: "?"}")
            }
            l.vendorBinHits.take(10).forEach { appendLine("  vendorBin: $it") }
        }
        appendLine()

        appendLine("== Q2: MEDIASTORE TRASH QUERIES ==")
        if (run.mediaQueries.isEmpty()) appendLine("(no query performed)")
        run.mediaQueries.forEach { q ->
            appendLine(
                "volume=${q.volumeName} collection=${q.collection} mode=${q.matchMode} " +
                    "rows=${q.rowCount} foreign=${q.foreignRowCount} " +
                    "unknownOwner=${q.unknownOwnerRowCount} error=${q.error ?: "-"}"
            )
            q.sampleRows.take(10).forEach {
                appendLine(
                    "  row id=${it.id} name=${it.displayName ?: "-"} owner=${it.ownerPackage ?: "-"} " +
                        "expires=${it.dateExpiresEpochSeconds ?: "?"}"
                )
            }
            q.ownerPackages.take(10).forEach { appendLine("  owner: $it") }
        }
        appendLine()

        if (run.notes.isNotEmpty()) {
            appendLine("== NOTES ==")
            run.notes.forEach { appendLine("- $it") }
            appendLine()
        }

        appendLine("verdicts: " + report.answers.joinToString { "${it.questionId}=${it.verdict.name}" })
        appendLine("legend: YES=observed, NO=observed absent, PARTIAL=mixed, INCONCLUSIVE=not enough evidence")
        if (report.answers.any { it.verdict == Verdict.INCONCLUSIVE }) {
            appendLine("NOTE: at least one answer is INCONCLUSIVE — do not quote it as a result.")
        }
    }
}
