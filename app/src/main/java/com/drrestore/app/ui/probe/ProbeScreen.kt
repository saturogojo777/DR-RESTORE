package com.drrestore.app.ui.probe

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.drrestore.app.domain.model.ProbeAnswer
import com.drrestore.app.domain.model.Verdict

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
    Surface(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("DR-RESTORE — Phase 1 probe", style = MaterialTheme.typography.headlineSmall)
            Text(
                "Answers two Phase 0 open questions on this device: (Q1) can a plain file listing " +
                    "see .trashed-* files, and (Q2) are other apps' trashed MediaStore rows readable " +
                    "without All-files access? Read-only: nothing is created, moved or deleted.",
                style = MaterialTheme.typography.bodyMedium,
            )

            Card(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text("Current access", style = MaterialTheme.typography.titleSmall)
                    Text(
                        text = state.access?.summary() ?: "checking…",
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                    )
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        OutlinedButton(onClick = onRefreshAccess) { Text("Refresh") }
                        OutlinedButton(onClick = onRequestMediaPermissions) {
                            Text("Media perms")
                        }
                    }
                    OutlinedButton(
                        onClick = onOpenAllFilesSettings,
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("Open All-files access settings") }
                }
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Button(onClick = onRunProbe, enabled = !state.running) {
                    Text(if (state.running) "Running…" else "Run probe")
                }
                if (state.running) {
                    CircularProgressIndicator(modifier = Modifier.size(20.dp))
                }
            }

            state.error?.let { message ->
                Text(
                    text = "Error: $message",
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                )
            }

            if (state.report != null) {
                HorizontalDivider()
                Text("Answers", style = MaterialTheme.typography.titleMedium)
                state.report.answers.forEach { answer -> AnswerCard(answer) }

                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Button(onClick = onSaveReport) { Text("Save to Downloads") }
                    OutlinedButton(onClick = onShareReport) { Text("Share") }
                }
                state.savedLocation?.let {
                    Text(
                        text = "Saved: $it",
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                    )
                }

                HorizontalDivider()
                Text("Raw report", style = MaterialTheme.typography.titleMedium)
                SelectionContainer {
                    Text(
                        text = state.renderedReport.orEmpty(),
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                    )
                }
            }
        }
    }
}

@Composable
private fun AnswerCard(answer: ProbeAnswer) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = "${answer.questionId} · ${answer.verdict.name}",
                style = MaterialTheme.typography.titleSmall,
                color = when (answer.verdict) {
                    Verdict.YES -> MaterialTheme.colorScheme.primary
                    Verdict.NO -> MaterialTheme.colorScheme.error
                    Verdict.PARTIAL -> MaterialTheme.colorScheme.tertiary
                    Verdict.INCONCLUSIVE -> MaterialTheme.colorScheme.onSurfaceVariant
                },
            )
            Text(answer.headline, style = MaterialTheme.typography.bodyMedium)
            Text(answer.question, style = MaterialTheme.typography.bodySmall)
            answer.evidence.take(12).forEach { line ->
                Text(
                    text = "· $line",
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                )
            }
        }
    }
}
