package com.drrestore.app

import android.Manifest
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.util.Log
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.compose.runtime.LaunchedEffect
import com.drrestore.app.domain.export.ExportResult
import com.drrestore.app.domain.export.ShareRequest
import com.drrestore.app.ui.export.ExportShare
import com.drrestore.app.ui.probe.ProbeScreen
import com.drrestore.app.ui.probe.ProbeViewModel
import com.drrestore.app.ui.recovery.RecoveryScreen
import com.drrestore.app.ui.recovery.RecoveryViewModel
import com.drrestore.app.ui.theme.DrRestoreTheme
import kotlinx.coroutines.flow.MutableStateFlow

class MainActivity : ComponentActivity() {

    /** Files handed over by another app, waiting for the Recover screen to pick them up. */
    private val pendingImports = MutableStateFlow<List<String>>(emptyList())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        pendingImports.value = sharedUris(intent)
        Log.i(TAG, "onCreate intent=${intent?.action} shared=${pendingImports.value}")
        setContent {
            DrRestoreTheme {
                AppRoot(pendingImports = pendingImports, onImportsConsumed = { pendingImports.value = emptyList() })
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        // a second share while the app is open: same path as the first one
        val shared = sharedUris(intent)
        Log.i(TAG, "onNewIntent intent=${intent.action} shared=$shared")
        shared.takeIf { it.isNotEmpty() }?.let { pendingImports.value = it }
    }

    /** `ACTION_SEND`, `ACTION_SEND_MULTIPLE` and `ACTION_VIEW` all end up as a list of URIs. */
    @Suppress("DEPRECATION")
    private fun sharedUris(intent: Intent?): List<String> {
        if (intent == null) return emptyList()
        val uris: List<Uri> = when (intent.action) {
            Intent.ACTION_SEND -> listOfNotNull(intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM))
            Intent.ACTION_SEND_MULTIPLE ->
                intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM).orEmpty()
            Intent.ACTION_VIEW -> listOfNotNull(intent.data)
            else -> emptyList()
        }
        return uris.map { it.toString() }
    }

    private companion object {
        const val TAG = "DRRestoreImport"
    }
}

@Composable
private fun AppRoot(
    pendingImports: MutableStateFlow<List<String>>,
    onImportsConsumed: () -> Unit,
) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    val incoming by pendingImports.collectAsStateWithLifecycle()

    // a shared database must not land on the Probe tab where nobody would see the result
    LaunchedEffect(incoming) {
        if (incoming.isNotEmpty()) tab = 1
    }

    Column(modifier = Modifier.fillMaxSize()) {
        TabRow(selectedTabIndex = tab) {
            Tab(selected = tab == 0, onClick = { tab = 0 }, text = { Text("Probe (Phase 1)") })
            Tab(selected = tab == 1, onClick = { tab = 1 }, text = { Text("Recover (Phase 2)") })
        }
        when (tab) {
            0 -> ProbeRoute()
            else -> RecoveryRoute(incoming = incoming, onImportsConsumed = onImportsConsumed)
        }
    }
}

@Composable
private fun RecoveryRoute(
    incoming: List<String>,
    onImportsConsumed: () -> Unit,
) {
    val context = LocalContext.current
    val viewModel: RecoveryViewModel = viewModel(factory = RecoveryViewModel.factory(context))
    val state by viewModel.state.collectAsStateWithLifecycle()

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { viewModel.refreshAccess() }

    val pickDatabase = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris ->
        if (uris.isNotEmpty()) viewModel.importDatabase(uris.map { it.toString() })
    }

    // consume the hand-over exactly once, so a recomposition cannot import the same file twice
    LaunchedEffect(incoming) {
        if (incoming.isNotEmpty()) {
            Log.i("DRRestoreImport", "recover route consuming $incoming")
            onImportsConsumed()
            viewModel.importDatabase(incoming)
        }
    }

    RecoveryScreen(
        state = state,
        onRefreshAccess = viewModel::refreshAccess,
        onOpenAllFilesSettings = { openAllFilesSettings(context) },
        onRunScan = viewModel::runScan,
        onExport = viewModel::export,
        onShare = { result -> shareExportFile(context, result) },
        onPickDatabase = { pickDatabase.launch(arrayOf("*/*")) },
        onClearImport = viewModel::clearImport,
    )
}

@Composable
private fun ProbeRoute() {
    val context = LocalContext.current
    val viewModel: ProbeViewModel = viewModel(factory = ProbeViewModel.factory(context))
    val state by viewModel.state.collectAsStateWithLifecycle()

    val mediaPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions(),
    ) { viewModel.refreshAccess() }

    // Coming back from the All-files settings screen must refresh the snapshot,
    // otherwise a report could be stamped with a stale access level.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { viewModel.refreshAccess() }

    ProbeScreen(
        state = state,
        onRefreshAccess = viewModel::refreshAccess,
        onOpenAllFilesSettings = { openAllFilesSettings(context) },
        onRequestMediaPermissions = { mediaPermissionLauncher.launch(mediaPermissions()) },
        onRunProbe = {
            viewModel.refreshAccess()
            viewModel.runProbe()
        },
        onSaveReport = viewModel::saveReport,
        onShareReport = { shareReport(context, state.renderedReport) },
    )
}

private fun mediaPermissions(): Array<String> =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        arrayOf(
            "android.permission.READ_MEDIA_IMAGES",
            "android.permission.READ_MEDIA_VIDEO",
            "android.permission.READ_MEDIA_AUDIO",
        )
    } else {
        arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
    }

private fun openAllFilesSettings(context: Context) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
    val appSpecific = Intent(
        Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
        Uri.fromParts("package", context.packageName, null),
    )
    runCatching { context.startActivity(appSpecific) }
        .onFailure {
            runCatching {
                context.startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
            }
        }
}

private fun shareExportFile(context: Context, result: ExportResult) {
    val chooser = ExportShare.chooser(
        request = ShareRequest.of(result),
        title = context.getString(R.string.share_export_chooser),
    )
    runCatching { context.startActivity(chooser) }
        .onFailure { throwable ->
            // A phone with no app that accepts this type would otherwise fail silently.
            Toast.makeText(
                context,
                context.getString(R.string.share_export_failed, throwable.javaClass.simpleName),
                Toast.LENGTH_LONG,
            ).show()
        }
}

private fun shareReport(context: Context, text: String?) {
    if (text.isNullOrBlank()) return
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_SUBJECT, "DR-RESTORE Phase 1 probe report")
        putExtra(Intent.EXTRA_TEXT, text)
    }
    runCatching {
        context.startActivity(Intent.createChooser(intent, "Share probe report"))
    }
}
