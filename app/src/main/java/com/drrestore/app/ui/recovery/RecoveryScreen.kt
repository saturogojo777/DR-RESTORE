package com.drrestore.app.ui.recovery

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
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
import com.drrestore.app.ui.components.EmptyStateCard
import com.drrestore.app.ui.components.EvidenceChip
import com.drrestore.app.ui.components.HeroCard
import com.drrestore.app.ui.components.MonoText
import com.drrestore.app.ui.components.PillTone
import com.drrestore.app.ui.components.PrimaryGradientButton
import com.drrestore.app.ui.components.ProgressRing
import com.drrestore.app.ui.components.QuietButton
import com.drrestore.app.ui.components.SectionCard
import com.drrestore.app.ui.components.SectionTitle
import com.drrestore.app.ui.components.StaggeredEntrance
import com.drrestore.app.ui.components.StatTile
import com.drrestore.app.ui.components.StatusBanner
import com.drrestore.app.ui.format.MessageTime
import com.drrestore.app.ui.theme.drPalette

/**
 * One screen for the Phase 2, 3 and 7 pipelines.
 *
 * Layout follows one rule: what the user can *do* sits on the gradient hero, what the scan *found*
 * sits in plain cards below it, and every number on the screen is a counted number from the report —
 * never an estimate. Files, carved images, messages and database rows stay separate, each labelled
 * with the structure it was found in, so a journal-page image is never shown as a photo.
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
    val palette = drPalette
    Surface(modifier = Modifier.fillMaxSize(), color = palette.canvas) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .padding(top = 4.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            var index = 0
            fun step(): Int = index++

            StaggeredEntrance(step()) {
                AccessStrip(state, onRefreshAccess, onOpenAllFilesSettings)
            }
            StaggeredEntrance(step()) {
                ScanHero(state = state, onRunScan = onRunScan)
            }
            state.report?.let { report ->
                StaggeredEntrance(step()) { StatGrid(report) }
                StaggeredEntrance(step()) { SummaryDetails(report) }
            }
            state.error?.let { error ->
                StaggeredEntrance(step()) {
                    SectionCard(title = "Scan failed") {
                        Text(
                            error,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                }
            }
            val report = state.report
            if (report == null) {
                StaggeredEntrance(step()) {
                    EmptyStateCard(
                        title = "What a scan reads",
                        hint = "Run a scan to see what is still readable in this phone's own storage: " +
                            "trashed files, carved images, and message rows that are no longer in a live " +
                            "table. Nothing is written or moved — the scan only reads bytes.",
                    )
                }
            } else {
                if (report.images.filesScanned > 0 || report.images.images.isNotEmpty()) {
                    StaggeredEntrance(step()) { ImagesSection(report) }
                }
                if (report.databases.messages.isNotEmpty()) {
                    StaggeredEntrance(step()) { MessagesSection(report) }
                }
                if (report.files.files.isNotEmpty()) {
                    StaggeredEntrance(step()) { FilesSection(report) }
                }
            }
            StaggeredEntrance(step()) {
                ImportCard(state = state, onPickDatabase = onPickDatabase, onClearImport = onClearImport)
            }
            report?.let { scanned ->
                StaggeredEntrance(step()) {
                    ExportCard(state = state, onExport = onExport, onShare = onShare)
                }
                StaggeredEntrance(step()) { DatabasesSection(scanned) }
                StaggeredEntrance(step()) { LimitsSection(scanned) }
            }
            StaggeredEntrance(step()) {
                Text(
                    "read-only · nothing leaves this device unless you export or share it",
                    style = MaterialTheme.typography.labelSmall,
                    color = palette.muted,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
        }
    }
}

/**
 * Access, stated once at the top in the colour of its consequence: mint when the app can read other
 * apps' storage, amber when it is partial, and the same sentence the probe printed, unedited.
 */
@Composable
private fun AccessStrip(
    state: RecoveryUiState,
    onRefreshAccess: () -> Unit,
    onOpenAllFilesSettings: () -> Unit,
) {
    val summary = state.access.summary()
    val allFiles = state.access.isAllFilesAccess
    val media = state.access.readImagesGranted
    val granted = allFiles && media
    val label = when {
        granted -> "All-files access granted"
        allFiles -> "All-files granted, media missing"
        else -> "All-files access missing"
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        StatusBanner(
            label = label,
            detail = summary,
            tone = if (granted) PillTone.MINT else PillTone.AMBER,
            trailingGlyph = if (granted) "✓" else "!",
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            QuietButton(
                text = "All-files settings",
                onClick = { onRefreshAccess(); onOpenAllFilesSettings() },
                modifier = Modifier.weight(1f),
            )
            QuietButton(
                text = "Refresh",
                onClick = onRefreshAccess,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun ScanHero(state: RecoveryUiState, onRunScan: () -> Unit) {
    HeroCard {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            ProgressRing(
                progress = if (state.running) null else 1f,
                size = 64.dp,
                label = when {
                    state.running -> "…"
                    state.report == null -> "0"
                    else -> state.report.files.files.size.toString()
                },
            )
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = when {
                        state.running -> "Scanning this phone"
                        state.report == null -> "Nothing scanned yet"
                        else -> "Last scan"
                    },
                    style = MaterialTheme.typography.headlineSmall,
                    color = Color.White,
                )
                Text(
                    text = when {
                        state.running -> "walking storage…"
                        state.report == null -> "read-only · nothing moved"
                        else -> "took ${state.report.durationMs} ms · read-only"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = Color.White.copy(alpha = 0.86f),
                )
            }
        }
        PrimaryGradientButton(
            text = if (state.report == null) "Run scan" else "Scan again",
            onClick = onRunScan,
            enabled = !state.running,
            onHero = true,
        )
        Text(
            text = "Read-only. Nothing on the device is moved, modified or deleted.",
            style = MaterialTheme.typography.bodySmall,
            color = Color.White.copy(alpha = 0.78f),
        )
    }
}

/** The four numbers a user actually asks for, each one a count the engine proved. */
@Composable
private fun StatGrid(report: RecoveryReport) {
    val palette = drPalette
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            StatTile(
                value = report.recoveredFileCount,
                label = "files still on disk",
                accent = palette.heroStart,
                modifier = Modifier.weight(1f),
            )
            StatTile(
                value = report.carvedImageCount,
                label = "images carved",
                accent = palette.heroEnd,
                modifier = Modifier.weight(1f),
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            StatTile(
                value = report.messageCount,
                label = "message rows",
                accent = palette.heroEnd,
                modifier = Modifier.weight(1f),
            )
            StatTile(
                value = report.databaseRowCount,
                label = "freed db rows",
                accent = palette.heroStart,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun SummaryDetails(report: RecoveryReport) {
    val palette = drPalette
    val files = report.files
    val databases = report.databases
    SectionCard(title = "Summary") {
        MonoText(
            text = "volumes readable: ${files.readableVolumes}/${files.stats.size} · denied dirs: " +
                "${files.deniedDirectories} · databases read: ${databases.recovered.size} · " +
                "skipped: ${databases.skipped.size}",
            maxLines = 4,
        )
        if (report.isEmpty) {
            Text(
                "Nothing was found. That can mean the device is clean, or that access is missing, or that " +
                    "the databases were already vacuumed / secure-deleted — the notes below say which.",
                style = MaterialTheme.typography.bodySmall,
                color = palette.muted,
            )
        }
    }
}

/**
 * Carved images, as a two-column grid of placeholders.
 *
 * The app does not keep the carved bytes — the scan reports where they are, not a decoded photo — so
 * the tile shows a drawn placeholder, the size it measured, and the hash prefix a user can compare
 * against a file manager. Pretending to show a thumbnail would be a lie about what was recovered.
 */
@Composable
private fun ImagesSection(report: RecoveryReport) {
    val palette = drPalette
    val carved = report.images
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SectionTitle(
            text = "Images (${carved.images.size})",
            trailing = if (carved.images.isEmpty()) null else "${carved.filesScanned} scanned",
        )
        val skipped = if (carved.filesSkipped > 0) ", ${carved.filesSkipped} skipped" else ""
        MonoText(text = "${carved.filesScanned} file(s) carved, ${carved.bytesScanned} B read$skipped")
        for (evidence in ImageEvidence.values()) {
            val group = carved.images.filter { it.evidence == evidence }
            if (group.isEmpty()) continue
            Text(
                "${evidence.label()} — ${group.size}",
                style = MaterialTheme.typography.titleSmall,
            )
            for (pair in group.take(MAX_ROWS).chunked(2)) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    pair.forEach { image ->
                        ImageTile(image = image, accent = palette.heroStart, modifier = Modifier.weight(1f))
                    }
                    if (pair.size == 1) Spacer(modifier = Modifier.weight(1f))
                }
            }
            if (group.size > MAX_ROWS) {
                Text(
                    "… ${group.size - MAX_ROWS} more",
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.muted,
                )
            }
        }
        if (carved.limitReached) {
            Text(
                "carve stopped at its image limit",
                style = MaterialTheme.typography.labelSmall,
                color = palette.muted,
            )
        }
    }
}

@Composable
private fun ImageTile(image: CarvedImageRef, accent: Color, modifier: Modifier = Modifier) {
    val palette = drPalette
    Surface(
        modifier = modifier,
        shape = MaterialTheme.shapes.medium,
        color = palette.surface,
        border = BorderStroke(1.dp, palette.hairline),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(1.25f)
                    .background(
                        Brush.linearGradient(
                            listOf(accent.copy(alpha = 0.26f), palette.inset),
                        ),
                    )
                    .padding(8.dp),
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        "${image.width ?: "?"}×${image.height ?: "?"}",
                        style = MaterialTheme.typography.titleMedium,
                        color = palette.muted,
                    )
                    // The carver reports where the bytes are; it never kept them, so there is no
                    // thumbnail to show and the tile says so instead of drawing a fake one.
                    Text(
                        "no preview · bytes not kept",
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.muted,
                    )
                }
            }
            Column(
                modifier = Modifier.padding(start = 10.dp, end = 10.dp, bottom = 10.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                EvidenceChip(text = image.evidence.label())
                MonoText(text = "${image.lengthBytes} B @ ${image.offset}", maxLines = 1)
                MonoText(text = "sha256 ${image.sha256.take(12)}…", maxLines = 1)
            }
        }
    }
}

@Composable
private fun MessagesSection(report: RecoveryReport) {
    val palette = drPalette
    val messages = report.databases.messages
    val threads = remember(messages) { MessageThreads.group(messages) }
    var expanded by remember { mutableStateOf(emptySet<String>()) }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SectionTitle(text = messagesHeading(messages.size, threads))
        Text(
            "Tap a chat to open it. Grouping comes from the conversation column of each recovered row; " +
                "rows without one are listed as " + MessageThreads.UNKNOWN_CONVERSATION + ".",
            style = MaterialTheme.typography.bodySmall,
            color = palette.muted,
        )
        MessageBrowser(
            threads = threads,
            expanded = expanded,
            onToggle = { key -> expanded = if (key in expanded) expanded - key else expanded + key },
        )
    }
}

@Composable
private fun FilesSection(report: RecoveryReport) {
    val palette = drPalette
    val files = report.files.files
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SectionTitle(text = "Files (${files.size})", trailing = "on disk")
        for (evidence in FileEvidence.values()) {
            val group = files.filter { it.evidence == evidence }
            if (group.isEmpty()) continue
            Text("${evidence.label()} — ${group.size}", style = MaterialTheme.typography.titleSmall)
            group.take(MAX_ROWS).forEach { file -> FileRow(file) }
            if (group.size > MAX_ROWS) {
                Text(
                    "… ${group.size - MAX_ROWS} more",
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.muted,
                )
            }
        }
    }
}

@Composable
private fun FileRow(file: RecoveredFile) {
    val palette = drPalette
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.small,
        color = palette.surface,
        border = BorderStroke(1.dp, palette.hairline),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(file.name, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            MonoText(text = "${file.sizeBytes} B · ${file.path}", maxLines = 2)
            file.expiresAtEpochSeconds?.let { expiry ->
                MonoText(text = "trash expiry epoch: $expiry s", maxLines = 1)
            }
        }
    }
}

/**
 * The opposite direction: a database the user hands over.
 *
 * The honest answer to "my messages are on a phone I no longer have" is a copy someone made. The card
 * says what happens to the file before the picker opens and labels the result as a copy, so it can
 * never read as this phone's own storage.
 */
@Composable
private fun ImportCard(
    state: RecoveryUiState,
    onPickDatabase: () -> Unit,
    onClearImport: () -> Unit,
) {
    val palette = drPalette
    var expanded by remember { mutableStateOf(setOf<String>()) }
    SectionCard(
        title = "Scan a database copy",
        subtitle = "Choose a database copy to import and scan. The source remains unchanged; results " +
            "are read-only.",
    ) {
        Text(
            "Pick a msgstore.db, or a database another backup tool produced. The file is copied into " +
                "this app and read as bytes; the newest three copies are kept and older ones deleted. " +
                "Nothing is uploaded and the original is not touched.",
            style = MaterialTheme.typography.bodySmall,
            color = palette.muted,
        )
        Row(
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            QuietButton(
                text = "Choose a file…",
                onClick = onPickDatabase,
                enabled = !state.importing,
                modifier = Modifier.weight(1f),
            )
            if (state.imported != null || state.importError != null) {
                QuietButton(text = "Clear", onClick = onClearImport)
            }
        }
        if (state.importing) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ProgressRing(progress = null, size = 22.dp, strokeWidth = 2.5.dp)
                Text("copying and scanning…", style = MaterialTheme.typography.bodySmall)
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

@Composable
private fun ImportedScanBody(
    scan: ImportedScanResult,
    expanded: Set<String>,
    onToggle: (String) -> Unit,
) {
    val palette = drPalette
    val result = scan.result
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = MaterialTheme.shapes.medium,
            color = palette.inset,
        ) {
            Column(
                modifier = Modifier.padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Text("copy: ${scan.database.displayName}", style = MaterialTheme.typography.titleSmall)
                MonoText(
                    text = "${scan.database.bytes} B · sha256 ${scan.database.sha256.take(16)}… · " +
                        "imported ${MessageTime.formatDay(scan.database.importedAtEpochMs)}",
                    maxLines = 3,
                )
                MonoText(
                    text = "page_size=${result.pageSize} pages=${result.pageCount} " +
                        "live_rows=${result.liveRowCount} recovered_rows=${result.records.size}",
                    maxLines = 3,
                )
                MonoText(
                    text = "tables=${result.tablesFound.size} wal=${result.walValidFrames}/" +
                        "${result.walFrames} journal=${result.journalValidPages}",
                    maxLines = 3,
                )
                if (result.acceptedBySource.isNotEmpty()) {
                    FlowRowOfChips(
                        result.acceptedBySource.entries.map { (source, count) ->
                            "${source.label()} $count"
                        },
                    )
                }
            }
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
            Text("· $note", style = MaterialTheme.typography.bodySmall, color = palette.muted)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FlowRowOfChips(labels: List<String>) {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        labels.forEach { label -> EvidenceChip(text = label) }
    }
}

/**
 * Export is the only action in the app that writes bytes. It is deliberately explicit: a format has to
 * be chosen, the report on screen is what gets written, and the result (or the error) is shown with
 * the path it went to instead of a silent toast.
 */
@Composable
private fun ExportCard(
    state: RecoveryUiState,
    onExport: (ExportFormat) -> Unit,
    onShare: (ExportResult) -> Unit,
) {
    val palette = drPalette
    SectionCard(
        title = "Export",
        subtitle = "Export a read-only copy of recovered data.",
    ) {
        Text(
            "Writes this report to Download/DR-Restore. Recovered messages are personal data: the file " +
                "is plain text, so treat it like the phone itself.",
            style = MaterialTheme.typography.bodySmall,
            color = palette.muted,
        )
        Row(
            modifier = Modifier.height(IntrinsicSize.Min),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            for (format in ExportFormat.values()) {
                FormatChip(
                    label = format.label,
                    selected = state.exporting == format,
                    enabled = state.exporting == null,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight(),
                    onClick = { onExport(format) },
                )
            }
        }
        state.exporting?.let { format ->
            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ProgressRing(progress = null, size = 20.dp, strokeWidth = 2.5.dp)
                Text("writing ${format.label}…", style = MaterialTheme.typography.bodySmall)
            }
        }
        state.lastExport?.let { result ->
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.medium,
                color = palette.inset,
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        "saved: ${result.summary}",
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.onMint,
                    )
                    MonoText(text = result.uri, maxLines = 3)
                    QuietButton(
                        text = "Share…",
                        onClick = { onShare(result) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text(
                        "Hands the file itself to the app you pick; nothing is copied or re-uploaded by us.",
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.muted,
                    )
                }
            }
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

@Composable
private fun FormatChip(
    label: String,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = drPalette
    Surface(
        modifier = modifier.clickable(enabled = enabled, onClick = onClick),
        shape = MaterialTheme.shapes.small,
        color = if (selected) palette.amber else palette.inset,
        border = BorderStroke(1.dp, if (selected) palette.amber else palette.hairline),
    ) {
        Box(
            modifier = Modifier
                .fillMaxHeight()
                .padding(horizontal = 10.dp, vertical = 12.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                color = if (selected) palette.onAmber else MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
            )
        }
    }
}

@Composable
private fun DatabasesSection(report: RecoveryReport) {
    val palette = drPalette
    val databases = report.databases
    if (databases.recovered.isEmpty() && databases.skipped.isEmpty()) return
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (databases.recovered.isNotEmpty()) {
            SectionTitle(text = "Databases (${databases.recovered.size})", trailing = "byte-scan")
            databases.recovered.forEach { database -> DatabaseBlock(database) }
        }
        if (databases.skipped.isNotEmpty()) {
            SectionTitle(text = "Skipped databases")
            databases.skipped.take(MAX_ROWS).forEach { skipped ->
                MonoText(text = "${skipped.path} — ${skipped.reason}", maxLines = 2)
            }
        }
        Text(
            "Recovered rows are those proved absent from a live b-tree; live rows are what a normal " +
                "query would return today.",
            style = MaterialTheme.typography.bodySmall,
            color = palette.muted,
        )
    }
}

@Composable
private fun DatabaseBlock(database: DatabaseRecovery) {
    val palette = drPalette
    val result = database.result
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = palette.surface,
        border = BorderStroke(1.dp, palette.hairline),
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            MonoText(text = database.target.path, color = MaterialTheme.colorScheme.onSurface, maxLines = 2)
            MonoText(
                text = "tables=${result.tablesFound} live rows=${result.liveRowCount} " +
                    "recovered=${result.records.size} pages=${result.pageCount} " +
                    "wal=${result.walValidFrames}/${result.walFrames} " +
                    "journal=${result.journalValidPages} pages",
                maxLines = 4,
            )
            if (result.secureDeleteSuspected) {
                Text(
                    "secure_delete suspected — freed bytes are zeroed",
                    style = MaterialTheme.typography.labelSmall,
                    color = palette.danger,
                )
            }
            FlowRowOfChips(
                RecoverySource.values().mapNotNull { source ->
                    val count = result.acceptedBySource[source] ?: 0
                    if (count == 0) null else "${source.label()} $count"
                },
            )
            result.records.take(MAX_ROWS).forEach { record ->
                Text(
                    "${record.table}: ${record.summary}  [${record.source.label()}]",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            if (result.records.size > MAX_ROWS) {
                Text(
                    "… ${result.records.size - MAX_ROWS} more rows",
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.muted,
                )
            }
        }
    }
}

@Composable
private fun LimitsSection(report: RecoveryReport) {
    val palette = drPalette
    SectionCard(title = "What limits this result") {
        if (report.notes.isEmpty()) {
            Text(
                "No caveats were recorded for this scan.",
                style = MaterialTheme.typography.bodySmall,
                color = palette.muted,
            )
        }
        report.notes.forEach { note ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(
                    modifier = Modifier
                        .padding(top = 7.dp)
                        .size(5.dp)
                        .clip(CircleShape)
                        .background(palette.muted),
                )
                Text("$note", style = MaterialTheme.typography.bodySmall, color = palette.muted)
            }
        }
    }
}

private const val MAX_ROWS = 25
