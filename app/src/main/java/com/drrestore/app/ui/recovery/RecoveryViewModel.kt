package com.drrestore.app.ui.recovery

import android.content.Context
import android.util.Log
import androidx.lifecycle.ViewModel
import android.util.Log
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.drrestore.app.di.ServiceLocator
import com.drrestore.app.domain.export.ExportFormat
import com.drrestore.app.domain.import.ImportedScanOutcome
import com.drrestore.app.domain.repository.RecoveryExportRepository
import com.drrestore.app.domain.repository.PermissionRepository
import com.drrestore.app.domain.usecase.RunRecoveryScanUseCase
import com.drrestore.app.domain.usecase.ScanImportedDatabaseUseCase
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

class RecoveryViewModel(
    private val runRecoveryScan: RunRecoveryScanUseCase,
    private val permissionRepository: PermissionRepository,
    private val exportRepository: RecoveryExportRepository,
    private val scanImportedDatabase: ScanImportedDatabaseUseCase,
) : ViewModel() {

    private val _state = MutableStateFlow(RecoveryUiState(access = permissionRepository.currentAccess()))
    val state: StateFlow<RecoveryUiState> = _state.asStateFlow()

    fun refreshAccess() {
        _state.update { it.copy(access = permissionRepository.currentAccess()) }
    }

    fun runScan() {
        if (_state.value.running) return
        _state.update { it.copy(running = true, error = null) }
        viewModelScope.launch {
            runCatching { runRecoveryScan() }
                .onSuccess { report ->
                    _state.update {
                        it.copy(running = false, report = report, access = permissionRepository.currentAccess())
                    }
                }
                .onFailure { throwable ->
                    _state.update {
                        it.copy(running = false, error = throwable.message ?: throwable.javaClass.simpleName)
                    }
                }
        }
    }

    /**
     * Writes the current report out. The report is re-read from state, so an export always matches
     * what is on screen — there is no second, hidden scan behind an Export button.
     */
    fun export(format: ExportFormat) {
        val report = _state.value.report ?: return
        if (_state.value.exporting != null) return
        _state.update { it.copy(exporting = format, exportError = null) }
        viewModelScope.launch {
            runCatching { exportRepository.export(report, format) }
                .onSuccess { result ->
                    _state.update { it.copy(exporting = null, lastExport = result, exportError = null) }
                }
                .onFailure { throwable ->
                    _state.update {
                        it.copy(
                            exporting = null,
                            exportError = throwable.message ?: throwable.javaClass.simpleName,
                        )
                    }
                }
        }
    }

    /**
     * Scans a database copy the user picked or shared into the app.
     *
     * Kept separate from [state].report on purpose: the copy is somebody's snapshot, and a result
     * derived from it must never be presented as something this phone's storage contains.
     */
    fun importDatabase(uris: List<String>) {
        if (uris.isEmpty() || _state.value.importing) return
        Log.i("DRRestoreImport", "importDatabase($uris)")
        _state.update { it.copy(importing = true, importError = null) }
        viewModelScope.launch {
            when (val outcome = runCatching { scanImportedDatabase(uris) }.getOrElse { throwable ->
                ImportedScanOutcome.Rejected(throwable.message ?: throwable.javaClass.simpleName)
            }) {
                is ImportedScanOutcome.Scanned -> {
                    Log.i("DRRestoreImport", "import scanned: ${outcome.scan.database.localPath} " +
                        "messages=${outcome.scan.messages.size}")
                    _state.update { it.copy(importing = false, imported = outcome.scan, importError = null) }
                }
                is ImportedScanOutcome.Rejected -> {
                    Log.i("DRRestoreImport", "import rejected: ${outcome.reason}")
                    _state.update { it.copy(importing = false, importError = outcome.reason) }
                }
            }
        }
    }

    fun clearImport() {
        _state.update { it.copy(imported = null, importError = null, importing = false) }
    }

    companion object {
        fun factory(context: Context): ViewModelProvider.Factory {
            val appContext = context.applicationContext
            return viewModelFactory {
                initializer {
                    RecoveryViewModel(
                        runRecoveryScan = ServiceLocator.runRecoveryScanUseCase(appContext),
                        permissionRepository = ServiceLocator.permissionRepository(appContext),
                        exportRepository = ServiceLocator.recoveryExportRepository(appContext),
                        scanImportedDatabase = ServiceLocator.scanImportedDatabaseUseCase(appContext),
                    )
                }
            }
        }
    }
}
