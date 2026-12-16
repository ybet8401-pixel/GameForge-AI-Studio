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
    val modelState by viewModel.modelState.collectAsState()
    val godotStatus by viewModel.godotStatus.collectAsState()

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
                            text = "Phase ${monitor.activePhase.index}/11 · ${monitor.activePhase.label}",
                            style = MaterialTheme.typography.titleMedium
                        )
                        Text(
                            text = "Completed phases: ${monitor.completedTasks} / ${monitor.totalTasks} · Tools run: ${monitor.toolHistory.size}",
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

                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    StatusIndicatorLabel(
                        label = if (modelState.isReady) "AI Model Ready" else "AI: ${modelState.status}",
                        tone = if (modelState.isReady) SemanticTone.SUCCESS else SemanticTone.WARNING
                    )
                    StatusIndicatorLabel(
                        label = if (godotStatus.isEngineReady) "Godot ${godotStatus.installedPackageVersion}" else "Godot: ${godotStatus.downloadStatus}",
                        tone = if (godotStatus.isEngineReady) SemanticTone.SUCCESS else SemanticTone.INFO
                    )
                }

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

        monitor.designPlan?.let { plan ->
            item {
                StudioSurfaceCard(padding = 14.dp) {
                    SectionHeader(title = "Game Design Plan", subtitle = "${plan.title} · ${plan.genre}")
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = "Camera: ${plan.cameraMode}\nWorld: ${plan.worldSetting}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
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

        if (monitor.engineIssues.isNotEmpty()) {
            item {
                StudioSurfaceCard(padding = 14.dp) {
                    StatusIndicatorLabel(
                        label = "Godot Engine Diagnostics (${monitor.engineIssues.size})",
                        tone = if (monitor.engineIssues.any { it.severity == "ERROR" }) SemanticTone.ERROR else SemanticTone.WARNING
                    )
                    monitor.engineIssues.take(8).forEach { issue ->
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = "${issue.file}:${issue.line} [${issue.severity}] ${issue.message}",
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = FontFamily.Monospace,
                            color = if (issue.severity == "ERROR") MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }

        if (monitor.toolHistory.isNotEmpty()) {
            item {
                SectionHeader(title = "Autonomous Agent Tool Calls", subtitle = "${monitor.toolHistory.size} sandboxed tool execution(s)")
            }
            items(monitor.toolHistory.takeLast(12).reversed()) { rec ->
                StudioSurfaceCard(padding = 10.dp) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "${rec.tool}()",
                            style = MaterialTheme.typography.labelLarge,
                            fontFamily = FontFamily.Monospace,
                            color = AgentViolet
                        )
                        StatusIndicatorLabel(
                            label = if (rec.success) "OK" else "FAIL",
                            tone = if (rec.success) SemanticTone.SUCCESS else SemanticTone.ERROR
                        )
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = rec.summary,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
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
            SectionHeader(title = "Execution & Godot Log", subtitle = "Real-time pipeline events")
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
