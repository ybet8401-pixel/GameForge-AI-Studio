package com.gameforge.studio.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.gameforge.studio.ui.components.*
import com.gameforge.studio.ui.state.StudioViewModel
import com.gameforge.studio.ui.theme.AgentViolet
import com.gameforge.studio.ui.theme.StudioLayoutMetrics

@Composable
fun LiveMonitorScreen(
    viewModel: StudioViewModel,
    layout: StudioLayoutMetrics,
    onOpenExplorer: () -> Unit,
    onOpenPreview: () -> Unit
) {
    val monitor by viewModel.agentMonitor.collectAsState()

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = layout.screenPadding,
            end = layout.screenPadding,
            top = 12.dp,
            bottom = 28.dp
        ),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            StudioSurfaceCard(padding = layout.cardPadding) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Stage ${monitor.activeStage.index}/7 · ${monitor.activeStage.label}",
                            style = MaterialTheme.typography.titleMedium
                        )
                        Text(
                            text = "Tasks completed: ${monitor.completedTasks} / ${monitor.totalTasks}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Text(
                        text = "${monitor.progressPercent}%",
                        style = MaterialTheme.typography.titleLarge,
                        fontFamily = FontFamily.Monospace,
                        color = AgentViolet
                    )
                }

                Spacer(Modifier.height(10.dp))
                LinearProgressIndicator(
                    progress = { monitor.progressPercent / 100f },
                    modifier = Modifier.fillMaxWidth().height(8.dp),
                    color = AgentViolet
                )

                monitor.currentFile?.let { file ->
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = "Active file: $file",
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.secondary
                    )
                }

                Spacer(Modifier.height(12.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (monitor.running) {
                        SecondaryActionButton(
                            text = if (monitor.paused) "Resume" else "Pause",
                            icon = if (monitor.paused) Icons.Rounded.PlayArrow else Icons.Rounded.Pause,
                            onClick = { if (monitor.paused) viewModel.resumeAgent() else viewModel.pauseAgent() },
                            modifier = Modifier.weight(1f)
                        )
                        SecondaryActionButton(
                            text = "Stop",
                            icon = Icons.Rounded.Stop,
                            onClick = { viewModel.cancelAgent() },
                            modifier = Modifier.weight(1f)
                        )
                    } else {
                        PrimaryActionButton(
                            text = "Inspect Files",
                            icon = Icons.Rounded.Folder,
                            onClick = onOpenExplorer,
                            modifier = Modifier.weight(1f)
                        )
                        SecondaryActionButton(
                            text = "Open Preview",
                            icon = Icons.Rounded.PlayArrow,
                            onClick = onOpenPreview,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }

        monitor.error?.let { err ->
            item {
                StudioSurfaceCard(padding = 14.dp) {
                    StatusIndicatorLabel("Execution Error", SemanticTone.ERROR)
                    Spacer(Modifier.height(6.dp))
                    Text(err, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
            }
        }

        monitor.validation?.let { report ->
            item {
                StudioSurfaceCard(padding = 14.dp) {
                    StatusIndicatorLabel(
                        label = if (report.passed) "Validation Passed (${report.checkedFiles} files)" else "Validation Found ${report.errors.size} Error(s)",
                        tone = if (report.passed) SemanticTone.SUCCESS else SemanticTone.ERROR
                    )
                    report.errors.forEach { err ->
                        Spacer(Modifier.height(4.dp))
                        Text(err, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                    }
                    report.warnings.forEach { warn ->
                        Spacer(Modifier.height(4.dp))
                        Text(warn, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }

        if (monitor.files.isNotEmpty()) {
            item {
                SectionHeader(title = "Tracked Project Files", subtitle = "${monitor.files.size} file(s)")
            }
            items(monitor.files, key = { it.relativePath }) { file ->
                StudioSurfaceCard(padding = 10.dp) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = file.relativePath,
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = FontFamily.Monospace,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Spacer(Modifier.width(8.dp))
                        FileStatusText(file.lifecycleStatus)
                    }
                }
            }
        }

        item {
            SectionHeader(title = "Execution Log", subtitle = "Real-time pipeline events")
        }
        items(monitor.logs) { line ->
            Text(
                text = line,
                style = MaterialTheme.typography.bodySmall,
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
