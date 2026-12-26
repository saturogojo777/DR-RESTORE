package com.drrestore.app.ui.recovery

import com.drrestore.app.domain.export.ExportFormat
import com.drrestore.app.domain.export.ExportResult
import com.drrestore.app.domain.import.ImportedScanResult
import com.drrestore.app.domain.model.AccessSnapshot
import com.drrestore.app.domain.model.RecoveryReport

data class RecoveryUiState(
    val access: AccessSnapshot,
    val running: Boolean = false,
    val report: RecoveryReport? = null,
    val error: String? = null,
    /** Non-null while an export is being written; the buttons are disabled during that time. */
    val exporting: ExportFormat? = null,
    val lastExport: ExportResult? = null,
    val exportError: String? = null,
    /** Non-null while a database copy is being imported and scanned. */
    val importing: Boolean = false,
    /** The last database copy the user supplied, with what the engine found in it. */
    val imported: ImportedScanResult? = null,
    val importError: String? = null,
)
