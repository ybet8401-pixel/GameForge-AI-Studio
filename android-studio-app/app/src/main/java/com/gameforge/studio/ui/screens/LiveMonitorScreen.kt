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
import com.gameforge.studio.data.TaskExecutionState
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
    val ui by viewModel.uiState.collectAsState()
    val groq by viewModel.groqConfig.collectAsState()
    val hybridActive = groq.enabled && groq.connectionVerified && groq.selectedModelId.isNotBlank()
    val canResumeCheckpoint = !monitor.running && (
        monitor.canResumeFromCheckpoint ||
            (ui.activeCheckpoint != null && ui.activeCheckpoint?.isComplete == false)
        )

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
        // Real-time Pipeline Summary Card
        item {
            StudioSurfaceCard(padding = layout.cardPadding) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Phase ${monitor.activePhase.index}/${monitor.totalTasks} · ${monitor.activePhase.label}",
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
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    StatusIndicatorLabel(
                        label = when {
                            hybridActive && modelState.isReady -> "Hybrid AI Ready"
                            hybridActive -> "Groq Cloud Ready"
                            modelState.isReady -> "Local AI Ready"
                            else -> "AI: ${modelState.lifecycleState.label}"
                        },
                        tone = when {
                            hybridActive && modelState.isReady -> SemanticTone.SUCCESS
                            hybridActive -> SemanticTone.INFO
                            modelState.isReady -> SemanticTone.SUCCESS
                            else -> SemanticTone.WARNING
                        }
                    )
                    StatusIndicatorLabel(
                        label = "Godot 4.8.0 Embedded",
                        tone = SemanticTone.SUCCESS
                    )
                }

                Spacer(Modifier.height(6.dp))
                Text(
                    text = "Active AI Engine: ${monitor.activeProviderNote}",
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                monitor.currentFile?.let { file ->
                    Spacer(Modifier.height(6.dp))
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
                        if (canResumeCheckpoint) {
                            PrimaryActionButton(
                                text = "Resume Build",
                                icon = Icons.Rounded.Replay,
                                onClick = { viewModel.resumeAgentBuild() },
                                modifier = Modifier.weight(1f)
                            )
                        }
                        SecondaryActionButton(
                            text = "Inspect Files",
                            icon = Icons.Rounded.Folder,
                            onClick = onOpenExplorer,
                            modifier = Modifier.weight(1f)
                        )
                        SecondaryActionButton(
                            text = "Play 4.8",
                            icon = Icons.Rounded.PlayArrow,
                            onClick = onOpenPreview,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }

        // Honest Per-Phase Status Matrix (QUEUED / RUNNING / COMPLETED / FAILED / SKIPPED / BLOCKED)
        item {
            SectionHeader(
                title = "Phase Execution Matrix",
                subtitle = "Synced live with real tool execution — zero simulated progress"
            )
        }
        items(monitor.phaseStatuses, key = { it.phase.name }) { rec ->
            val tone = when (rec.state) {
                TaskExecutionState.COMPLETED -> SemanticTone.SUCCESS
                TaskExecutionState.RUNNING -> SemanticTone.INFO
                TaskExecutionState.FAILED, TaskExecutionState.BLOCKED -> SemanticTone.ERROR
                TaskExecutionState.QUEUED, TaskExecutionState.SKIPPED -> SemanticTone.WARNING
            }
            StudioSurfaceCard(padding = 10.dp) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "${rec.phase.index.toString().padStart(2, '0')} · ${rec.phase.label}",
                            style = MaterialTheme.typography.bodySmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (rec.detail.isNotBlank()) {
                            Text(
                                text = rec.detail,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    Spacer(Modifier.width(8.dp))
                    val timingLabel = when {
                        rec.elapsedMs >= 1000L -> "${String.format(java.util.Locale.US, "%.1fs", rec.elapsedMs / 1000.0)} · ${rec.state.label}"
                        rec.elapsedMs > 0L -> "${rec.elapsedMs}ms · ${rec.state.label}"
                        else -> rec.state.label
                    }
                    StatusIndicatorLabel(label = timingLabel, tone = tone)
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
                        label = "Godot 4.8 Diagnostics (${monitor.engineIssues.size})",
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
            items(monitor.toolHistory.takeLast(15).reversed()) { rec ->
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

        // ONLY files actively created/modified/verified during THIS run
        item {
            SectionHeader(
                title = "Files Touched in Current Run",
                subtitle = if (monitor.files.isEmpty()) "No files written yet in this run" else "${monitor.files.size} file(s) actively written/verified"
            )
        }
        if (monitor.files.isEmpty()) {
            item {
                StudioSurfaceCard(padding = 12.dp) {
                    Text(
                        text = "Pre-existing workspace files are kept in Project Explorer and are never marked COMPLETED here until a real tool writes or verifies them.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        } else {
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
