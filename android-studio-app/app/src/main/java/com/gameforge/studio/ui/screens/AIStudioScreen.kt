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
import com.gameforge.studio.data.StudioTab
import com.gameforge.studio.data.TaskExecutionState
import com.gameforge.studio.ui.components.*
import com.gameforge.studio.ui.state.StudioViewModel
import com.gameforge.studio.ui.theme.AgentViolet
import com.gameforge.studio.ui.theme.StudioBlue
import com.gameforge.studio.ui.theme.StudioLayoutMetrics

@Composable
fun AIStudioScreen(
    viewModel: StudioViewModel,
    layout: StudioLayoutMetrics,
    onNavigateTab: (StudioTab) -> Unit,
    onOpenRoute: (String) -> Unit
) {
    val ui by viewModel.uiState.collectAsState()
    val modelState by viewModel.modelState.collectAsState()
    val groq by viewModel.groqConfig.collectAsState()
    val agentMonitor by viewModel.agentMonitor.collectAsState()

    // false = Create Brand-New Isolated Game Workspace, true = Modify Current Project In-Place
    var modifyCurrentProject by remember { mutableStateOf(false) }
    var promptText by remember {
        mutableStateOf(
            "أنشئ لعبة سيارات ثلاثية الأبعاد واقعية بعالم مفتوح، مع سيارات بتفاصيل داخلية وخارجية، ونظام قيادة واقعي، وفيزياء تعليق، ومدن وطرق وإضاءة ديناميكية."
        )
    }
    var editPromptText by remember {
        mutableStateOf("حسّن إضاءة المدينة، وأضف سيارات جديدة، واجعل التحكم والتعليق أكثر واقعية.")
    }

    val activeProject = ui.activeProject
    val hybridActive = groq.enabled && groq.connectionVerified && groq.selectedModelId.isNotBlank()

    LazyColumn(
        modifier = Modifier.fillMaxSize().imePadding(),
        contentPadding = PaddingValues(
            start = layout.screenPadding,
            end = layout.screenPadding,
            top = 12.dp,
            bottom = 28.dp
        ),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Active Workspace & Hybrid AI Engine Header
        item {
            StudioSurfaceCard(padding = layout.cardPadding) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = activeProject?.name ?: "No Project Selected",
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "${activeProject?.fileCount ?: 0} files · Godot ${activeProject?.engineVersion ?: "4.8-stable"} · ${if (hybridActive) "Hybrid Groq + Local" else "Local Qwen2.5-Coder"}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    val badgeLabel = when {
                        hybridActive && modelState.isReady -> "Hybrid AI Ready"
                        hybridActive -> "Groq Cloud Ready"
                        modelState.isReady -> "Local AI Ready"
                        else -> modelState.lifecycleState.label
                    }
                    val badgeTone = when {
                        hybridActive && modelState.isReady -> SemanticTone.SUCCESS
                        hybridActive -> SemanticTone.INFO
                        modelState.isReady -> SemanticTone.SUCCESS
                        else -> SemanticTone.WARNING
                    }
                    StatusIndicatorLabel(
                        label = badgeLabel,
                        tone = badgeTone
                    )
                }

                if (hybridActive) {
                    Spacer(Modifier.height(8.dp))
                    StatusIndicatorLabel(
                        label = "Groq Cloud Active (${groq.selectedModelId})",
                        tone = SemanticTone.INFO
                    )
                }

                if (!modelState.isReady) {
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = if (hybridActive) {
                            "Groq Cloud is active for online builds. Download Qwen2.5-Coder GGUF in Engines if you also want offline on-device generation."
                        } else {
                            "Download & verify the local Qwen2.5-Coder GGUF model in Engines OR verify a Groq API key in Settings before running an autonomous build."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        SecondaryActionButton(
                            text = "Local Model",
                            icon = Icons.Rounded.Download,
                            onClick = { onNavigateTab(StudioTab.ENGINES) },
                            modifier = Modifier.weight(1f)
                        )
                        SecondaryActionButton(
                            text = "Groq Cloud",
                            icon = Icons.Rounded.Cloud,
                            onClick = { onNavigateTab(StudioTab.SETTINGS) },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }

        // Studio Workspace Toolbar
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                SecondaryActionButton(
                    text = "Files",
                    icon = Icons.Rounded.Folder,
                    onClick = { onOpenRoute("project_explorer") },
                    modifier = Modifier.weight(1f)
                )
                SecondaryActionButton(
                    text = "Code",
                    icon = Icons.Rounded.Code,
                    onClick = { onOpenRoute("code_editor") },
                    modifier = Modifier.weight(1f)
                )
                SecondaryActionButton(
                    text = "Monitor",
                    icon = Icons.Rounded.Terminal,
                    onClick = { onOpenRoute("live_monitor") },
                    modifier = Modifier.weight(1f)
                )
            }
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                SecondaryActionButton(
                    text = "Play 4.8",
                    icon = Icons.Rounded.PlayArrow,
                    onClick = { onOpenRoute("game_preview") },
                    modifier = Modifier.weight(1f)
                )
                SecondaryActionButton(
                    text = "History",
                    icon = Icons.Rounded.History,
                    onClick = { onOpenRoute("project_history") },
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

        val checkpoint = ui.activeCheckpoint
        if (checkpoint != null && !checkpoint.isComplete && !agentMonitor.running) {
            item {
                StudioSurfaceCard(padding = layout.cardPadding) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Interrupted Build Checkpoint", style = MaterialTheme.typography.titleSmall)
                        StatusIndicatorLabel(
                            label = "${checkpoint.completedPhases.size}/11 Phases Saved",
                            tone = SemanticTone.WARNING
                        )
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = "Paused or stopped at: ${checkpoint.failedPhase ?: "Pipeline"}",
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace
                    )
                    checkpoint.lastError?.takeIf { it.isNotBlank() }?.let { err ->
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = err,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                    PrimaryActionButton(
                        text = "RESUME INTERRUPTED BUILD",
                        icon = Icons.Rounded.PlayArrow,
                        containerColor = StudioBlue,
                        onClick = {
                            viewModel.resumeAgentBuild()
                            onOpenRoute("live_monitor")
                        },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }

        // Mode Switcher: New Isolated Game Workspace vs Continue / Modify Current Project
        item {
            StudioSurfaceCard(padding = layout.cardPadding) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilterChip(
                        selected = !modifyCurrentProject,
                        onClick = { modifyCurrentProject = false },
                        label = { Text("New Isolated Game", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        leadingIcon = { Icon(Icons.Rounded.AutoAwesome, contentDescription = null, modifier = Modifier.size(16.dp)) },
                        modifier = Modifier.weight(1f)
                    )
                    FilterChip(
                        selected = modifyCurrentProject,
                        onClick = { modifyCurrentProject = true },
                        label = { Text("Modify Current Project", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        leadingIcon = { Icon(Icons.Rounded.Edit, contentDescription = null, modifier = Modifier.size(16.dp)) },
                        modifier = Modifier.weight(1f)
                    )
                }

                Spacer(Modifier.height(6.dp))
                Text(
                    text = if (modifyCurrentProject) {
                        "Edits ONLY '${activeProject?.name ?: "current project"}' in-place, preserving existing scenes, scripts & conversation history."
                    } else {
                        "Creates a brand-new isolated workspace inside GAMEFORGE_PROJECTS/ so previous games are never overwritten."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = if (modifyCurrentProject) editPromptText else promptText,
                    onValueChange = { if (modifyCurrentProject) editPromptText = it else promptText = it },
                    label = {
                        Text(
                            if (modifyCurrentProject) "Describe changes to apply to ${activeProject?.name ?: "current project"}"
                            else "Describe the 3D/2D Godot 4.8 game to build"
                        )
                    },
                    minLines = 4,
                    maxLines = 8,
                    modifier = Modifier.fillMaxWidth()
                )

                if (!modifyCurrentProject) {
                    Spacer(Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        AssistChip(
                            onClick = {
                                promptText = "أنشئ لعبة سيارات ثلاثية الأبعاد واقعية بعالم مفتوح، مع نظام تعليق VehicleWheel3D، نقل وزن، احتكاك إطارات، ناقل حركة، مدن وطرق وإضاءة ديناميكية PBR وكاميرات متعددة."
                            },
                            label = { Text("3D Open-World Racer", maxLines = 1) },
                            leadingIcon = { Icon(Icons.Rounded.DirectionsCar, contentDescription = null, modifier = Modifier.size(16.dp)) }
                        )
                        AssistChip(
                            onClick = {
                                promptText = "Create a 3D third-person tactical action adventure in Godot 4.8 with skeletal character controller, dynamic lighting, reflection probes, enemy AI patrol, inventory HUD, and save/load system."
                            },
                            label = { Text("3D Action RPG", maxLines = 1) },
                            leadingIcon = { Icon(Icons.Rounded.SportsEsports, contentDescription = null, modifier = Modifier.size(16.dp)) }
                        )
                    }
                }

                Spacer(Modifier.height(12.dp))
                PrimaryActionButton(
                    text = if (modifyCurrentProject) "APPLY INCREMENTAL AI EDIT" else "CREATE NEW GAME WORKSPACE & BUILD",
                    icon = if (modifyCurrentProject) Icons.Rounded.Tune else Icons.Rounded.RocketLaunch,
                    enabled = !agentMonitor.running &&
                        (if (modifyCurrentProject) activeProject != null && editPromptText.isNotBlank() else promptText.isNotBlank()),
                    containerColor = if (modifyCurrentProject) StudioBlue else MaterialTheme.colorScheme.primary,
                    onClick = {
                        if (modifyCurrentProject) {
                            viewModel.runAiIncrementalEdit(editPromptText)
                        } else {
                            viewModel.runAiNewGameInFreshWorkspace(promptText)
                        }
                        onOpenRoute("live_monitor")
                    },
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }

        // Per-Project Persisted Conversation History (Google AI Studio Style)
        if (ui.conversationMessages.isNotEmpty()) {
            item {
                SectionHeader(
                    title = "Project Conversation History",
                    subtitle = "Saved in conversation_history.json for ${activeProject?.name ?: "project"}"
                )
            }
            items(ui.conversationMessages.takeLast(8), key = { it.id }) { msg ->
                StudioSurfaceCard(padding = 12.dp) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = if (msg.role == "user") "Developer" else "GAMEFORGE Agent",
                            style = MaterialTheme.typography.labelLarge,
                            color = if (msg.role == "user") MaterialTheme.colorScheme.primary else AgentViolet
                        )
                        Text(
                            text = msg.provider,
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = msg.content,
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 4,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        // 11-Phase Autonomous Pipeline Status (Truthful TaskExecutionState)
        item {
            SectionHeader(
                title = "11-Phase Autonomous Pipeline",
                subtitle = "Real per-phase execution status · 23 sandboxed tools · Checkpoint resume"
            )
        }

        items(agentMonitor.phaseStatuses, key = { it.phase.name }) { phaseRec ->
            val stateColor = when (phaseRec.state) {
                TaskExecutionState.RUNNING -> AgentViolet
                TaskExecutionState.COMPLETED -> MaterialTheme.colorScheme.secondary
                TaskExecutionState.FAILED -> MaterialTheme.colorScheme.error
                TaskExecutionState.BLOCKED -> MaterialTheme.colorScheme.error
                TaskExecutionState.SKIPPED -> MaterialTheme.colorScheme.onSurfaceVariant
                TaskExecutionState.QUEUED -> MaterialTheme.colorScheme.onSurfaceVariant
            }
            StudioSurfaceCard(padding = 12.dp) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(
                            text = phaseRec.phase.index.toString().padStart(2, '0'),
                            style = MaterialTheme.typography.titleSmall,
                            fontFamily = FontFamily.Monospace,
                            color = if (phaseRec.state == TaskExecutionState.RUNNING) AgentViolet else MaterialTheme.colorScheme.primary
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = phaseRec.phase.label,
                                style = MaterialTheme.typography.bodyMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            if (phaseRec.detail.isNotBlank()) {
                                Text(
                                    text = phaseRec.detail,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                    Text(
                        text = phaseRec.state.label,
                        style = MaterialTheme.typography.labelMedium,
                        fontFamily = FontFamily.Monospace,
                        color = stateColor
                    )
                }
            }
        }
    }
}
