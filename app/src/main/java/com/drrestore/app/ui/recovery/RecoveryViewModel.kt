package com.drrestore.app.ui.recovery

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.drrestore.app.di.ServiceLocator
import com.drrestore.app.domain.repository.PermissionRepository
import com.drrestore.app.domain.usecase.RunRecoveryScanUseCase
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

class RecoveryViewModel(
    private val runRecoveryScan: RunRecoveryScanUseCase,
    private val permissionRepository: PermissionRepository,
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

    companion object {
        fun factory(context: Context): ViewModelProvider.Factory {
            val appContext = context.applicationContext
            return viewModelFactory {
                initializer {
                    RecoveryViewModel(
                        runRecoveryScan = ServiceLocator.runRecoveryScanUseCase(appContext),
                        permissionRepository = ServiceLocator.permissionRepository(appContext),
                    )
                }
            }
        }
    }
}
