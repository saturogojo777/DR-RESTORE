package com.drrestore.app.ui.probe

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.drrestore.app.di.ServiceLocator
import com.drrestore.app.domain.format.ProbeReportFormatter
import com.drrestore.app.domain.repository.PermissionRepository
import com.drrestore.app.domain.usecase.ExportProbeReportUseCase
import com.drrestore.app.domain.usecase.RunPhase1ProbeUseCase
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

class ProbeViewModel(
    private val runPhase1Probe: RunPhase1ProbeUseCase,
    private val exportProbeReport: ExportProbeReportUseCase,
    private val permissionRepository: PermissionRepository,
) : ViewModel() {

    private val _state = MutableStateFlow(
        ProbeUiState(access = permissionRepository.currentAccess()),
    )
    val state: StateFlow<ProbeUiState> = _state.asStateFlow()

    fun refreshAccess() {
        _state.update { it.copy(access = permissionRepository.currentAccess()) }
    }

    fun runProbe() {
        if (_state.value.running) return
        _state.update { it.copy(running = true, error = null, savedLocation = null) }
        viewModelScope.launch {
            runCatching { runPhase1Probe() }
                .onSuccess { report ->
                    _state.update {
                        it.copy(
                            running = false,
                            report = report,
                            renderedReport = ProbeReportFormatter.render(report),
                            access = report.run.access,
                        )
                    }
                }
                .onFailure { throwable ->
                    _state.update {
                        it.copy(
                            running = false,
                            error = throwable.message ?: throwable.javaClass.simpleName,
                        )
                    }
                }
        }
    }

    fun saveReport() {
        val report = _state.value.report ?: return
        viewModelScope.launch {
            runCatching { exportProbeReport(report) }
                .onSuccess { saved ->
                    _state.update {
                        it.copy(savedLocation = saved.location, renderedReport = saved.shareableText)
                    }
                }
                .onFailure { throwable ->
                    _state.update {
                        it.copy(error = throwable.message ?: "could not save the report")
                    }
                }
        }
    }

    companion object {
        fun factory(context: Context): ViewModelProvider.Factory = viewModelFactory {
            initializer {
                ProbeViewModel(
                    runPhase1Probe = ServiceLocator.runPhase1ProbeUseCase(context),
                    exportProbeReport = ServiceLocator.exportProbeReportUseCase(context),
                    permissionRepository = ServiceLocator.permissionRepository(context),
                )
            }
        }
    }
}
