package com.drrestore.app.domain.repository

import com.drrestore.app.domain.model.ProbeReport

data class SavedReport(val location: String, val shareableText: String)

interface ProbeReportRepository {
    /** Persists the rendered report somewhere the user can retrieve it (Downloads). */
    suspend fun save(report: ProbeReport, rendered: String): SavedReport
}
