package com.drrestore.app

import android.Manifest
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.drrestore.app.ui.probe.ProbeScreen
import com.drrestore.app.ui.probe.ProbeViewModel
import com.drrestore.app.ui.theme.DrRestoreTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            DrRestoreTheme {
                ProbeRoute()
            }
        }
    }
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
