package com.drrestore.app.domain.usecase

import com.drrestore.app.domain.format.ProbeReportFormatter
import com.drrestore.app.domain.model.ProbeReport
import com.drrestore.app.domain.repository.ProbeReportRepository
import com.drrestore.app.domain.repository.SavedReport

class ExportProbeReportUseCase(
    private val probeReportRepository: ProbeReportRepository,
) {
    /** Rendered text is returned alongside the saved location so the UI can share it immediately. */
    suspend operator fun invoke(report: ProbeReport): SavedReport {
        val rendered = ProbeReportFormatter.render(report)
        return probeReportRepository.save(report, rendered)
    }
}
