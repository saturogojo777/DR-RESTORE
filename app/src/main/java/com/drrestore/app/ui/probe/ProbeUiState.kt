package com.drrestore.app.ui.probe

import com.drrestore.app.domain.model.AccessSnapshot
import com.drrestore.app.domain.model.ProbeReport

data class ProbeUiState(
    val access: AccessSnapshot? = null,
    val running: Boolean = false,
    val report: ProbeReport? = null,
    val renderedReport: String? = null,
    val savedLocation: String? = null,
    val error: String? = null,
)
