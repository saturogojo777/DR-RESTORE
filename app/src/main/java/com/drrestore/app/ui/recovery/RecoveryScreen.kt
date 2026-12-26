package com.drrestore.app.ui.recovery

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.drrestore.app.domain.export.ExportFormat
import com.drrestore.app.domain.export.ExportResult
import com.drrestore.app.domain.import.ImportedScanResult
import com.drrestore.app.domain.messages.MessageThreads
import com.drrestore.app.domain.model.CarvedImageRef
import com.drrestore.app.domain.model.DatabaseRecovery
import com.drrestore.app.domain.model.FileEvidence
import com.drrestore.app.domain.model.ImageEvidence
import com.drrestore.app.domain.model.RecoveredFile
import com.drrestore.app.domain.model.RecoveryReport
import com.drrestore.app.domain.model.RecoverySource
import com.drrestore.app.ui.format.MessageTime

/**
 * One screen for the Phase 2 and Phase 3 pipelines. Files, carved images, messages and database rows
 * are listed separately, each with the structure it was found in, so the strongest evidence (a journal
 * page image) is never shown as if it were the same thing as a thumbnail cache hit — or as a photo.
 */
@Composable
fun RecoveryScreen(
    state: RecoveryUiState,
    onRefreshAccess: () -> Unit,
    onOpenAllFilesSettings: () -> Unit,
    onRunScan: () -> Unit,
    onExport: (ExportFormat) -> Unit = {},
    onShare: (ExportResult) -> Unit = {},
    onPickDatabase: () -> Unit = {},
    onClearImport: () -> Unit = {},
) {
    Surface(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("Recovery scan", style = MaterialTheme.typography.headlineSmall)
            Text(
                "Read-only. Nothing on the device is moved, modified or deleted.",
                style = MaterialTheme.typography.bodySmall,
            )

            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Access", style = MaterialTheme.typography.titleSmall)
                    Text(state.access.summary(), style = MaterialTheme.typography.bodySmall)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { onRefreshAccess(); onOpenAllFilesSettings() }) {
                            Text("All-files settings")
                        }
                        OutlinedButton(onClick = onRefreshAccess) { Text("Refresh") }
                    }
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Button(onClick = onRunScan, enabled = !state.running) {
                    Text(if (state.report == null) "Run scan" else "Scan again")
                }
                if (state.running) {
                    CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                    Text("walking storage…", style = MaterialTheme.typography.bodySmall)
                }
            }

            state.error?.let { error ->
                Card(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        "Scan failed: $error",
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(12.dp),
                    )
                }
            }

            ImportCard(state = state, onPickDatabase = onPickDatabase, onClearImport = onClearImport)

            state.report?.let { report ->
                ExportCard(state = state, onExport = onExport, onShare = onShare)
                ReportBody(report)
            }
        }
    }
}

/**
 * The opposite direction: a database the user hands over.
 *
 * This exists because the honest answer to "my messages are on a phone I no longer have" is a copy
 * someone made — a `msgstore.db` from a backup, a `.db` pulled with a file manager. The card says what
 * happens to the file (copied into the app, scanned as bytes, newest three kept) before the picker
 * opens, and the result is labelled as a copy so it is never mistaken for this phone's own storage.
 */
@Composable
private fun ImportCard(
    state: RecoveryUiState,
    onPickDatabase: () -> Unit,
    onClearImport: () -> Unit,
) {
    var expanded by remember { mutableStateOf(setOf<String>()) }
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Scan a database copy", style = MaterialTheme.typography.titleSmall)
            Text(
                "Pick a msgstore.db, or a database another backup tool produced, and scan it here. The file " +
                    "is copied into this app and read as bytes; the newest three copies are kept and older " +
                    "ones deleted. Nothing is uploaded and the original is not touched.",
                style = MaterialTheme.typography.bodySmall,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedButton(onClick = onPickDatabase, enabled = !state.importing) {
                    Text("Choose a file…")
                }
                if (state.importing) {
                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                    Text("copying and scanning…", style = MaterialTheme.typography.bodySmall)
                }
                if (state.imported != null || state.importError != null) {
                    OutlinedButton(onClick = onClearImport) { Text("Clear") }
                }
            }
            state.importError?.let { error ->
                Text(
                    "import failed: $error",
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            state.imported?.let { scan ->
                ImportedScanBody(
                    scan = scan,
                    expanded = expanded,
                    onToggle = { key -> expanded = if (key in expanded) expanded - key else expanded + key },
                )
            }
        }
    }
}

@Composable
private fun ImportedScanBody(
    scan: ImportedScanResult,
    expanded: Set<String>,
    onToggle: (String) -> Unit,
) {
    val result = scan.result
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        HorizontalDivider()
        Text("copy: ${scan.database.displayName}", style = MaterialTheme.typography.bodySmall)
        Text(
            "${scan.database.bytes} B · sha256 ${scan.database.sha256.take(16)}… · " +
                "imported ${MessageTime.formatDay(scan.database.importedAtEpochMs)}",
            style = MaterialTheme.typography.labelSmall,
            fontFamily = FontFamily.Monospace,
        )
        Text(
            "page_size=${result.pageSize} pages=${result.pageCount} tables=${result.tablesFound.size} " +
                "live_rows=${result.liveRowCount} recovered_rows=${result.records.size} " +
                "wal=${result.walValidFrames}/${result.walFrames} journal=${result.journalValidPages}",
            style = MaterialTheme.typography.bodySmall,
        )
        if (result.acceptedBySource.isNotEmpty()) {
            Text(
                "by source: " + result.acceptedBySource.entries.joinToString(", ") { (source, count) ->
                    "${source.label()}=$count"
                },
                style = MaterialTheme.typography.bodySmall,
            )
        }
        if (scan.messages.isNotEmpty()) {
            val threads = MessageThreads.group(scan.messages)
            Text(
                "${scan.messages.size} message(s) in ${threads.size} chat(s)",
                style = MaterialTheme.typography.titleSmall,
            )
            MessageBrowser(threads = threads, expanded = expanded, onToggle = onToggle)
        }
        scan.notes.forEach { note ->
            Text("· $note", style = MaterialTheme.typography.bodySmall)
        }
    }
}

/**
 * Export is the only action in the app that writes bytes. It is deliberately explicit: a format has
 * to be chosen, the report on screen is what gets written, and the result (or the error) is shown
 * with the path it went to instead of a silent toast.
 */
@Composable
private fun ExportCard(
    state: RecoveryUiState,
    onExport: (ExportFormat) -> Unit,
    onShare: (ExportResult) -> Unit,
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Export", style = MaterialTheme.typography.titleSmall)
            Text(
                "Writes this report to Download/DR-Restore. Recovered messages are personal data: the " +
                    "file is plain text, so treat it like the phone itself.",
                style = MaterialTheme.typography.bodySmall,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (format in ExportFormat.values()) {
                    OutlinedButton(
                        onClick = { onExport(format) },
                        enabled = state.exporting == null,
                    ) {
                        Text(format.label)
                    }
                }
            }
            state.exporting?.let { format ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                    Text("writing ${format.label}…", style = MaterialTheme.typography.bodySmall)
                }
            }
            state.lastExport?.let { result ->
                Text("saved: ${result.summary}", style = MaterialTheme.typography.bodySmall)
                Text(result.uri, style = MaterialTheme.typography.labelSmall, fontFamily = FontFamily.Monospace)
                OutlinedButton(onClick = { onShare(result) }) {
                    Text("Share…")
                }
                Text(
                    "Hands the file itself to the app you pick; nothing is copied or re-uploaded by us.",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            state.exportError?.let { error ->
                Text(
                    "export failed: $error",
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }
}

@Composable
private fun ReportBody(report: RecoveryReport) {
    val files = report.files
    val databases = report.databases

    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("Summary", style = MaterialTheme.typography.titleSmall)
            Text("files: ${report.recoveredFileCount} (evidence on disk)", style = MaterialTheme.typography.bodySmall)
            Text("images carved: ${report.carvedImageCount} (deduplicated by SHA-256)",
                style = MaterialTheme.typography.bodySmall)
            Text("messages: ${report.messageCount} (rows with a message-shaped schema)",
                style = MaterialTheme.typography.bodySmall)
            Text("database rows: ${report.databaseRowCount} (proved absent from a live b-tree)",
                style = MaterialTheme.typography.bodySmall)
            Text("volumes readable: ${files.readableVolumes}/${files.stats.size}, denied dirs: ${files.deniedDirectories}",
                style = MaterialTheme.typography.bodySmall)
            Text("databases read: ${databases.recovered.size}, skipped: ${databases.skipped.size}",
                style = MaterialTheme.typography.bodySmall)
            Text("took ${report.durationMs} ms", style = MaterialTheme.typography.bodySmall)
        }
    }

    if (report.isEmpty) {
        Card(modifier = Modifier.fillMaxWidth()) {
            Text(
                "Nothing was found. That can mean the device is clean, or that access is missing, or that " +
                    "the databases were already vacuumed / secure-deleted — the notes below say which.",
                modifier = Modifier.padding(12.dp),
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }

    if (files.files.isNotEmpty()) {
        Text("Files (${files.files.size})", style = MaterialTheme.typography.titleMedium)
        for (evidence in FileEvidence.values()) {
            val group = files.files.filter { it.evidence == evidence }
            if (group.isEmpty()) continue
            Text(
                "${evidence.label()} — ${group.size}",
                style = MaterialTheme.typography.titleSmall,
            )
            group.take(MAX_ROWS).forEach { file -> FileRow(file) }
            if (group.size > MAX_ROWS) {
                Text("… ${group.size - MAX_ROWS} more", style = MaterialTheme.typography.bodySmall)
            }
        }
    }

    val carved = report.images
    if (carved.filesScanned > 0 || carved.images.isNotEmpty()) {
        HorizontalDivider()
        Text("Images (${carved.images.size})", style = MaterialTheme.typography.titleMedium)
        val skippedText = if (carved.filesSkipped > 0) ", ${carved.filesSkipped} skipped" else ""
        Text(
            "${carved.filesScanned} file(s) carved, ${carved.bytesScanned} B read$skippedText",
            style = MaterialTheme.typography.bodySmall,
        )
        for (evidence in ImageEvidence.values()) {
            val group = carved.images.filter { it.evidence == evidence }
            if (group.isEmpty()) continue
            Text("${evidence.label()} — ${group.size}", style = MaterialTheme.typography.titleSmall)
            group.take(MAX_ROWS).forEach { image -> ImageRow(image) }
            if (group.size > MAX_ROWS) {
                Text("… ${group.size - MAX_ROWS} more", style = MaterialTheme.typography.bodySmall)
            }
        }
        if (carved.limitReached) {
            Text("carve stopped at its image limit", style = MaterialTheme.typography.labelSmall)
        }
    }

    if (databases.messages.isNotEmpty()) {
        HorizontalDivider()
        val threads = remember(databases.messages) { MessageThreads.group(databases.messages) }
        var expanded by remember { mutableStateOf(emptySet<String>()) }
        Text(
            messagesHeading(databases.messages.size, threads),
            style = MaterialTheme.typography.titleMedium,
        )
        Text(
            "Tap a chat to open it. Grouping comes from the conversation column of each recovered row; " +
                "rows without one are listed as " + MessageThreads.UNKNOWN_CONVERSATION + ".",
            style = MaterialTheme.typography.bodySmall,
        )
        MessageBrowser(
            threads = threads,
            expanded = expanded,
            onToggle = { key -> expanded = if (key in expanded) expanded - key else expanded + key },
        )
    }

    if (databases.recovered.isNotEmpty()) {
        HorizontalDivider()
        Text("Databases (${databases.recovered.size})", style = MaterialTheme.typography.titleMedium)
        databases.recovered.forEach { database -> DatabaseBlock(database) }
    }

    if (databases.skipped.isNotEmpty()) {
        Text("Skipped databases", style = MaterialTheme.typography.titleSmall)
        databases.skipped.take(MAX_ROWS).forEach { skipped ->
            Text("${skipped.path} — ${skipped.reason}", style = MaterialTheme.typography.bodySmall)
        }
    }

    if (report.notes.isNotEmpty()) {
        HorizontalDivider()
        Text("What limits this result", style = MaterialTheme.typography.titleSmall)
        report.notes.forEach { note ->
            Text("• $note", style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun FileRow(file: RecoveredFile) {
    Column(modifier = Modifier.padding(vertical = 2.dp)) {
        Text(file.name, style = MaterialTheme.typography.bodyMedium)
        Text(
            "${file.sizeBytes} B · ${file.path}",
            style = MaterialTheme.typography.bodySmall,
            fontFamily = FontFamily.Monospace,
        )
        file.expiresAtEpochSeconds?.let { expiry ->
            Text("trash expiry epoch: $expiry s", style = MaterialTheme.typography.labelSmall)
        }
    }
}

@Composable
private fun ImageRow(image: CarvedImageRef) {
    Column(modifier = Modifier.padding(vertical = 2.dp)) {
        Text(
            "${image.width ?: "?"}×${image.height ?: "?"} · ${image.lengthBytes} B @ ${image.offset}",
            style = MaterialTheme.typography.bodyMedium,
        )
        Text(
            "${image.sourcePath} · sha256 ${image.sha256.take(12)}…",
            style = MaterialTheme.typography.bodySmall,
            fontFamily = FontFamily.Monospace,
        )
    }
}

@Composable
private fun DatabaseBlock(database: DatabaseRecovery) {
    val result = database.result
    Column(modifier = Modifier.padding(vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(database.target.path, style = MaterialTheme.typography.bodyMedium, fontFamily = FontFamily.Monospace)
        Text(
            "tables=${result.tablesFound} live rows=${result.liveRowCount} recovered=${result.records.size} " +
                "pages=${result.pageCount} wal=${result.walValidFrames}/${result.walFrames} " +
                "journal=${result.journalValidPages} pages",
            style = MaterialTheme.typography.bodySmall,
        )
        if (result.secureDeleteSuspected) {
            Text("secure_delete suspected — freed bytes are zeroed", style = MaterialTheme.typography.labelSmall)
        }
        for (source in RecoverySource.values()) {
            val count = result.acceptedBySource[source] ?: 0
            if (count == 0) continue
            Text("${source.label()} — $count", style = MaterialTheme.typography.labelSmall)
        }
        result.records.take(MAX_ROWS).forEach { record ->
            Text(
                "${record.table}: ${record.summary}  [${record.source.label()}]",
                style = MaterialTheme.typography.bodySmall,
            )
        }
        if (result.records.size > MAX_ROWS) {
            Text("… ${result.records.size - MAX_ROWS} more rows", style = MaterialTheme.typography.bodySmall)
        }
    }
}

private const val MAX_ROWS = 25

