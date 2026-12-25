package com.drrestore.app.domain.model

enum class Verdict { YES, NO, PARTIAL, INCONCLUSIVE }

/** The answer to one Phase 0 open question, derived from a single [ProbeRun]. */
data class ProbeAnswer(
    val questionId: String,
    val question: String,
    val verdict: Verdict,
    val headline: String,
    val evidence: List<String>,
)

data class ProbeRun(
    val id: String,
    val startedAtEpochMs: Long,
    val finishedAtEpochMs: Long,
    val access: AccessSnapshot,
    val volumes: List<StorageVolumeInfo>,
    val fileListings: List<FileListingResult>,
    val mediaQueries: List<MediaQueryResult>,
    val notes: List<String>,
) {
    val durationMs: Long get() = finishedAtEpochMs - startedAtEpochMs
}

data class ProbeReport(
    val run: ProbeRun,
    val answers: List<ProbeAnswer>,
    val generatedAtEpochMs: Long,
    val appVersion: String,
    val deviceLabel: String,
)
