package com.gameforge.studio.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.gameforge.studio.core.LlamaNativeBridge
import com.gameforge.studio.data.GameProjectMetadata
import com.gameforge.studio.data.StudioTab
import com.gameforge.studio.ui.components.*
import com.gameforge.studio.ui.state.StudioViewModel
import com.gameforge.studio.ui.theme.*

@Composable
fun DashboardScreen(
    viewModel: StudioViewModel,
    layout: StudioLayoutMetrics,
    onNavigateTab: (StudioTab) -> Unit,
    onOpenRoute: (String) -> Unit,
    onCreateProjectClick: () -> Unit
) {
    val ui by viewModel.uiState.collectAsState()
    val modelState by viewModel.modelState.collectAsState()
    val godotStatus by viewModel.godotStatus.collectAsState()
    val agentMonitor by viewModel.agentMonitor.collectAsState()

    val groq by viewModel.groqConfig.collectAsState()
    val jniReady = remember { LlamaNativeBridge.isLibraryAvailable() }
    val devEnvReady = modelState.isReady && jniReady

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = layout.screenPadding,
            end = layout.screenPadding,
            top = 12.dp,
            bottom = 28.dp
        ),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // Brand & Primary CTA Hero Card
        item {
            StudioSurfaceCard(padding = layout.cardPadding) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    GameForgeBrandMark(
                        compact = layout.windowSize == StudioWindowSize.COMPACT,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(onClick = { onNavigateTab(StudioTab.SETTINGS) }) {
                        Icon(
                            imageVector = Icons.Rounded.Settings,
                            contentDescription = "Settings",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                Spacer(Modifier.height(14.dp))
                Text(
                    text = "Build, inspect, preview in-app with Godot 4.8.0, and export real games powered by persistent on-device llama.cpp + optional Groq hybrid AI.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(16.dp))
                if (layout.windowSize == StudioWindowSize.COMPACT) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        PrimaryActionButton(
                            text = "Create New Game",
                            icon = Icons.Rounded.Add,
                            onClick = onCreateProjectClick,
                            modifier = Modifier.fillMaxWidth()
                        )
                        if (ui.activeProject != null) {
                            SecondaryActionButton(
                                text = "Continue Working: ${ui.activeProject?.name}",
                                icon = Icons.Rounded.PlayArrow,
                                onClick = { onNavigateTab(StudioTab.AI_STUDIO) },
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }
                } else {
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        PrimaryActionButton(
                            text = "Create New Game",
                            icon = Icons.Rounded.Add,
                            onClick = onCreateProjectClick
                        )
                        if (ui.activeProject != null) {
                            SecondaryActionButton(
                                text = "Continue: ${ui.activeProject?.name}",
                                icon = Icons.Rounded.PlayArrow,
                                onClick = { onNavigateTab(StudioTab.AI_STUDIO) }
                            )
                        }
                    }
                }
            }
        }

        // Responsive Status Grid (Engine, AI Model, Storage, Dev Environment)
        item {
            val metrics = listOf(
                Triple(
                    "Game Engine",
                    "Godot 4.8.0",
                    if (godotStatus.editorPackageInstalled) "Embedded + External (${godotStatus.installedPackageVersion})" else "Embedded In-App Runtime Ready"
                ) to Pair(Icons.Rounded.SportsEsports, StudioBlue),
                Triple(
                    "AI Engine",
                    if (modelState.isReady && groq.enabled && groq.connectionVerified) "Hybrid Ready"
                    else modelState.lifecycleState.label,
                    if (modelState.isReady) "Local ${modelState.inferenceLatencyMs} ms${if (groq.enabled && groq.connectionVerified) " + Groq" else ""}" else modelState.status
                ) to Pair(Icons.Rounded.Memory, AgentViolet),
                Triple(
                    "Workspace Storage",
                    "${ui.usedStorageMb} MB",
                    "${ui.deviceHealth?.freeStorageMb ?: 0} MB free on device"
                ) to Pair(Icons.Rounded.Storage, ForgeOrange),
                Triple(
                    "Dev Environment",
                    if (devEnvReady) "Ready" else if (jniReady) "JNI Ready" else "Check Setup",
                    "RAM ${ui.deviceHealth?.availableRamMb ?: 0}/${ui.deviceHealth?.totalRamMb ?: 0} MB · ${ui.deviceHealth?.primaryAbi ?: "arm64"}"
                ) to Pair(Icons.Rounded.DeveloperBoard, LocalStudioColors.current.success)
            )

            val columns = if (layout.windowSize == StudioWindowSize.EXPANDED) 4 else 2
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                metrics.chunked(columns).forEach { rowItems ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        rowItems.forEach { (textTriple, iconAndColor) ->
                            MetricTile(
                                title = textTriple.first,
                                value = textTriple.second,
                                detail = textTriple.third,
                                icon = iconAndColor.first,
                                accent = iconAndColor.second,
                                modifier = Modifier.weight(1f)
                            )
                        }
                        if (rowItems.size < columns) {
                            repeat(columns - rowItems.size) {
                                Spacer(Modifier.weight(1f))
                            }
                        }
                    }
                }
            }
        }

        // Active Pipeline Banner if Agent is Running
        if (agentMonitor.running) {
            item {
                StudioSurfaceCard(
                    onClick = { onOpenRoute("live_monitor") },
                    padding = layout.cardPadding
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Active AI Build · ${agentMonitor.activeStage.label}",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.tertiary
                        )
                        Text(
                            text = "${agentMonitor.progressPercent}%",
                            fontFamily = FontFamily.Monospace,
                            style = MaterialTheme.typography.labelLarge
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    LinearProgressIndicator(
                        progress = { agentMonitor.progressPercent / 100f },
                        modifier = Modifier.fillMaxWidth().height(6.dp),
                        color = MaterialTheme.colorScheme.tertiary
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = agentMonitor.currentFile?.let { "Working on $it" } ?: "Tap to open Live Development Monitor",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        // Projects Section
        item {
            SectionHeader(
                title = "Recent Projects",
                subtitle = "Stored in unified GAMEFORGE_PROJECTS workspace",
                actionLabel = "All Projects",
                onAction = { onNavigateTab(StudioTab.PROJECTS) }
            )
        }

        items(ui.projects.take(4), key = { it.id }) { project ->
            DashboardProjectRow(
                project = project,
                isActive = project.id == ui.activeProject?.id,
                onOpen = {
                    viewModel.selectProject(project.id)
                    onNavigateTab(StudioTab.AI_STUDIO)
                },
                onPreview = {
                    viewModel.selectProject(project.id)
                    onOpenRoute("game_preview")
                }
            )
        }

        // Quick Tools Row
        item {
            SectionHeader(title = "Studio Tools", subtitle = "Direct access to workspace modules")
            Spacer(Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                SecondaryActionButton(
                    text = "Explorer",
                    icon = Icons.Rounded.Folder,
                    onClick = { onOpenRoute("project_explorer") },
                    modifier = Modifier.weight(1f)
                )
                SecondaryActionButton(
                    text = "Preview",
                    icon = Icons.Rounded.PlayArrow,
                    onClick = { onOpenRoute("game_preview") },
                    modifier = Modifier.weight(1f)
                )
                SecondaryActionButton(
                    text = "Build APK",
                    icon = Icons.Rounded.Build,
                    onClick = { onOpenRoute("build_console") },
                    modifier = Modifier.weight(1f)
                )
            }
        }

        // Recent Operations Feed
        item {
            SectionHeader(
                title = "Recent Operations",
                subtitle = "Live log of verified workspace actions"
            )
        }

        if (ui.activities.isEmpty()) {
            item {
                StudioSurfaceCard(padding = 14.dp) {
                    Text(
                        text = "Workspace initialized. Create a game or run the AI agent to track operations here.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        } else {
            items(ui.activities.take(6), key = { it.id }) { item ->
                StudioSurfaceCard(padding = 12.dp) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = item.title,
                                style = MaterialTheme.typography.titleSmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = item.detail,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = item.category,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.secondary
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DashboardProjectRow(
    project: GameProjectMetadata,
    isActive: Boolean,
    onOpen: () -> Unit,
    onPreview: () -> Unit
) {
    StudioSurfaceCard(onClick = onOpen, padding = 14.dp) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = project.name,
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (isActive) {
                        Text(
                            text = "Active",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "${project.genre} · Godot ${project.engineVersion} · ${project.fileCount} files",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(4.dp))
                StatusIndicatorLabel(
                    label = if (project.isValid) "project.godot verified" else "Manifest needs repair",
                    tone = if (project.isValid) SemanticTone.SUCCESS else SemanticTone.WARNING
                )
            }
            IconButton(onClick = onPreview) {
                Icon(
                    imageVector = Icons.Rounded.PlayArrow,
                    contentDescription = "Preview Game",
                    tint = MaterialTheme.colorScheme.secondary
                )
            }
        }
    }
}
