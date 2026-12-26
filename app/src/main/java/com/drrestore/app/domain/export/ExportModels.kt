package com.drrestore.app.domain.export

/** Where one export went, and how big it is. Shown to the user so a silent write cannot happen. */
data class ExportResult(
    val format: ExportFormat,
    val uri: String,
    val displayPath: String,
    val bytes: Int,
    val generatedAtEpochMs: Long,
) {
    val summary: String get() = "${format.label}: $bytes B → $displayPath"
}
