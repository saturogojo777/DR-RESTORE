package com.drrestore.app.ui.probe

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import com.drrestore.app.domain.model.AccessSnapshot
import com.drrestore.app.domain.model.ProbeAnswer
import com.drrestore.app.domain.model.Verdict
import com.drrestore.app.ui.components.EmptyStateCard
import com.drrestore.app.ui.components.MonoText
import com.drrestore.app.ui.components.PillTone
import com.drrestore.app.ui.components.PrimaryGradientButton
import com.drrestore.app.ui.components.ProgressRing
import com.drrestore.app.ui.components.QuietButton
import com.drrestore.app.ui.components.SectionCard
import com.drrestore.app.ui.components.SectionTitle
import com.drrestore.app.ui.components.StaggeredEntrance
import com.drrestore.app.ui.components.StatusPill
import com.drrestore.app.ui.theme.MonoStyle
import com.drrestore.app.ui.theme.drPalette

/**
 * The probe screen answers "what is possible on this phone *right now*" before anything is scanned.
 *
 * The hero card is deliberately the only gradient surface on this tab: the ring and the button belong
 * together, and everything below is a plain card of facts. Verdicts keep their own colours — mint for
 * "yes", amber for "partial", red for "no" — so a partial answer can never be read as a success.
 */
@Composable
fun ProbeScreen(
    state: ProbeUiState,
    onRefreshAccess: () -> Unit,
    onOpenAllFilesSettings: () -> Unit,
    onRequestMediaPermissions: () -> Unit,
    onRunProbe: () -> Unit,
    onSaveReport: () -> Unit,
    onShareReport: () -> Unit,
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
                ProbeHero(state = state, onRunProbe = onRunProbe)
            }
            StaggeredEntrance(step()) {
                AccessCard(
                    access = state.access,
                    onRefreshAccess = onRefreshAccess,
                    onOpenAllFilesSettings = onOpenAllFilesSettings,
                    onRequestMediaPermissions = onRequestMediaPermissions,
                )
            }
            state.error?.let { message ->
                StaggeredEntrance(step()) {
                    SectionCard(title = "Probe failed") {
                        Text(
                            message,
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
                        title = "No report yet",
                        hint = "Run the probe and this tab lists what the OS actually allowed, with the " +
                            "evidence line for each answer. It reads a few rows and files; it writes nothing.",
                    )
                }
            } else {
                StaggeredEntrance(step()) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        SectionTitle(text = "Answers", trailing = "${report.answers.size} entries")
                        report.answers.forEach { answer -> AnswerCard(answer) }
                    }
                }
                StaggeredEntrance(step()) {
                    ReportCard(
                        state = state,
                        onSaveReport = onSaveReport,
                        onShareReport = onShareReport,
                    )
                }
            }
            StaggeredEntrance(step()) {
                Text(
                    "Read-only: nothing is created, moved or deleted by the probe.",
                    style = MaterialTheme.typography.labelSmall,
                    color = palette.muted,
                )
            }
        }
    }
}

@Composable
private fun ProbeHero(state: ProbeUiState, onRunProbe: () -> Unit) {
    val palette = drPalette
    val answers = state.report?.answers.orEmpty()
    val settled = answers.count { it.verdict != Verdict.INCONCLUSIVE }
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.extraLarge,
        color = palette.surface,
        border = BorderStroke(1.dp, palette.hairline),
        shadowElevation = if (palette.isDark) 0.dp else 2.dp,
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                "What this phone allows",
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.primary,
            )
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (answers.isEmpty()) {
                    StatusPill(
                        text = "no probe has run on this install",
                        tone = PillTone.NEUTRAL,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                answers.take(2).forEach { answer ->
                    StatusPill(
                        text = "${answer.questionId}: ${answer.verdict.name.lowercase()}",
                        tone = answer.verdict.tone(),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                ProgressRing(
                    progress = if (state.running) null else if (answers.isEmpty()) 0f else settled.toFloat() / answers.size,
                    size = 66.dp,
                    strokeWidth = 6.dp,
                    trackColor = palette.inset,
                    ringColor = MaterialTheme.colorScheme.primary,
                    label = if (answers.isEmpty()) "—" else "$settled of ${answers.size}",
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        if (answers.isEmpty()) "not measured" else "$settled of ${answers.size} checks settled",
                        style = MaterialTheme.typography.titleSmall,
                        color = palette.muted,
                    )
                    Text(
                        if (state.running) "running…" else "answers below list their evidence",
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.muted,
                    )
                }
            }
            PrimaryGradientButton(
                text = if (state.running) "Running…" else "run probe",
                onClick = onRunProbe,
                enabled = !state.running,
            )
        }
    }
}

@Composable
private fun AccessCard(
    access: AccessSnapshot?,
    onRefreshAccess: () -> Unit,
    onOpenAllFilesSettings: () -> Unit,
    onRequestMediaPermissions: () -> Unit,
) {
    val palette = drPalette
    SectionCard(title = "Access") {
        MonoText(text = access?.summary() ?: "checking…", maxLines = 5)
        AccessRow(
            label = "MANAGE_EXTERNAL_STORAGE",
            granted = access?.isAllFilesAccess == true,
            modifier = Modifier.fillMaxWidth(),
        )
        AccessRow(
            label = "READ_MEDIA_IMAGES",
            granted = access?.readImagesGranted == true,
            modifier = Modifier.fillMaxWidth(),
        )
        AccessRow(
            label = "READ_MEDIA_VIDEO",
            granted = access?.readVideoGranted == true,
            modifier = Modifier.fillMaxWidth(),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            QuietButton(
                text = "Refresh",
                onClick = onRefreshAccess,
                modifier = Modifier.weight(1f),
            )
            QuietButton(
                text = "Media perms",
                onClick = onRequestMediaPermissions,
                modifier = Modifier.weight(1f),
            )
        }
        QuietButton(
            text = "Open All-files access settings",
            onClick = onOpenAllFilesSettings,
            modifier = Modifier.fillMaxWidth(),
        )
        Text(
            "These grants decide what the Recover tab can see; the probe re-reads them every time you " +
                "return to the app.",
            style = MaterialTheme.typography.bodySmall,
            color = palette.muted,
        )
    }
}

@Composable
private fun AccessRow(label: String, granted: Boolean, modifier: Modifier = Modifier) {
    val palette = drPalette
    Surface(
        modifier = modifier,
        shape = MaterialTheme.shapes.small,
        color = palette.inset,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(if (granted) palette.onMint else palette.amber),
            )
            Text(
                text = label,
                style = MonoStyle,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = if (granted) "granted" else "not granted",
                style = MaterialTheme.typography.labelSmall,
                color = palette.muted,
            )
        }
    }
}

@Composable
private fun AnswerCard(answer: ProbeAnswer) {
    val palette = drPalette
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = palette.surface,
        border = BorderStroke(1.dp, palette.hairline),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = answer.questionId,
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f),
                )
                StatusPill(text = answer.verdict.name, tone = answer.verdict.tone())
            }
            Text(answer.headline, style = MaterialTheme.typography.bodyMedium)
            Text(
                answer.question,
                style = MaterialTheme.typography.bodySmall,
                color = palette.muted,
            )
            answer.evidence.take(12).forEach { line ->
                MonoText(text = "· $line", maxLines = 2)
            }
        }
    }
}

@Composable
private fun ReportCard(
    state: ProbeUiState,
    onSaveReport: () -> Unit,
    onShareReport: () -> Unit,
) {
    val palette = drPalette
    SectionCard(title = "Latest report", subtitle = "Plain text, exactly what is on screen.") {
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = MaterialTheme.shapes.medium,
            color = palette.inset,
        ) {
            SelectionContainer {
                Text(
                    text = state.renderedReport.orEmpty(),
                    style = MonoStyle,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.padding(12.dp),
                )
            }
        }
        state.savedLocation?.let { location ->
            MonoText(text = "Saved: $location", maxLines = 3)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            QuietButton(
                text = "Save to Downloads",
                onClick = onSaveReport,
                modifier = Modifier.weight(1f),
            )
            QuietButton(
                text = "Share",
                onClick = onShareReport,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

/** Verdict → chip tone. Only "yes" is mint; a partial answer keeps the warning colour. */
private fun Verdict.tone(): PillTone = when (this) {
    Verdict.YES -> PillTone.MINT
    Verdict.PARTIAL -> PillTone.AMBER
    Verdict.NO -> PillTone.DANGER
    Verdict.INCONCLUSIVE -> PillTone.NEUTRAL
}
