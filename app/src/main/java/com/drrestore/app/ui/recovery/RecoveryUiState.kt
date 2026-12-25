package com.drrestore.app.ui.recovery

import com.drrestore.app.domain.model.AccessSnapshot
import com.drrestore.app.domain.model.RecoveryReport

data class RecoveryUiState(
    val access: AccessSnapshot,
    val running: Boolean = false,
    val report: RecoveryReport? = null,
    val error: String? = null,
)
