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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.gameforge.studio.data.AgentStage
import com.gameforge.studio.data.StudioTab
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
    val agentMonitor by viewModel.agentMonitor.collectAsState()

    var editMode by remember { mutableStateOf(false) } // false = Full 7-stage Generate, true = Incremental Prompt Edit
    var promptText by remember {
        mutableStateOf(
            "أنشئ لعبة سيارات ثلاثية الأبعاد واقعية بعالم مفتوح، مع سيارات بتفاصيل داخلية وخارجية، ونظام قيادة واقعي، وفيزياء تعليق، ومدن وطرق وإضاءة ديناميكية."
        )
    }
    var editPromptText by remember {
        mutableStateOf("حسّن إضاءة المدينة، وأضف سيارات جديدة، واجعل التحكم والتعليق أكثر واقعية.")
    }

    val activeProject = ui.activeProject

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
        // Active Workspace Header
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
                            text = "${activeProject?.fileCount ?: 0} files · Godot ${activeProject?.engineVersion ?: "4.3-stable"}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    StatusIndicatorLabel(
                        label = if (modelState.isReady) "AI Ready" else "Model Setup Needed",
                        tone = if (modelState.isReady) SemanticTone.SUCCESS else SemanticTone.WARNING
                    )
                }

                if (!modelState.isReady) {
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = "Download and verify the local Qwen2.5-Coder GGUF model in Engines before running real on-device AI generation.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(8.dp))
                    SecondaryActionButton(
                        text = "Open Model & Engine Setup",
                        icon = Icons.Rounded.Download,
                        onClick = { onNavigateTab(StudioTab.ENGINES) },
                        modifier = Modifier.fillMaxWidth()
                    )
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
                    text = "Preview",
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

        // Mode Switcher: Full 7-Stage Game Generation vs Incremental Prompt Editing
        item {
            StudioSurfaceCard(padding = layout.cardPadding) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilterChip(
                        selected = !editMode,
                        onClick = { editMode = false },
                        label = { Text("Generate Game (7 Stages)", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        leadingIcon = { Icon(Icons.Rounded.AutoAwesome, contentDescription = null, modifier = Modifier.size(16.dp)) },
                        modifier = Modifier.weight(1f)
                    )
                    FilterChip(
                        selected = editMode,
                        onClick = { editMode = true },
                        label = { Text("Prompt Edit (Incremental)", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        leadingIcon = { Icon(Icons.Rounded.Edit, contentDescription = null, modifier = Modifier.size(16.dp)) },
                        modifier = Modifier.weight(1f)
                    )
                }

                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    value = if (editMode) editPromptText else promptText,
                    onValueChange = { if (editMode) editPromptText = it else promptText = it },
                    label = {
                        Text(
                            if (editMode) "Describe incremental changes (preserves existing project)"
                            else "Describe the 3D/2D Godot game to build"
                        )
                    },
                    minLines = 4,
                    maxLines = 8,
                    modifier = Modifier.fillMaxWidth()
                )

                Spacer(Modifier.height(10.dp))
                // Blueprint Preset Triggers (functional prompt templates)
                if (!editMode) {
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
                                promptText = "Create a 3D third-person tactical action adventure in Godot 4 with skeletal character controller, dynamic lighting, reflection probes, enemy AI patrol, inventory HUD, and save/load system."
                            },
                            label = { Text("3D Action RPG", maxLines = 1) },
                            leadingIcon = { Icon(Icons.Rounded.SportsEsports, contentDescription = null, modifier = Modifier.size(16.dp)) }
                        )
                    }
                    Spacer(Modifier.height(12.dp))
                }

                PrimaryActionButton(
                    text = if (editMode) "APPLY INCREMENTAL AI EDIT" else "GENERATE GAME IN GODOT 4",
                    icon = if (editMode) Icons.Rounded.Tune else Icons.Rounded.RocketLaunch,
                    enabled = activeProject != null && !agentMonitor.running && (if (editMode) editPromptText.isNotBlank() else promptText.isNotBlank()),
                    containerColor = if (editMode) StudioBlue else MaterialTheme.colorScheme.primary,
                    onClick = {
                        if (editMode) {
                            viewModel.runAiIncrementalEdit(editPromptText)
                        } else {
                            viewModel.runAiGameGeneration(promptText)
                        }
                        onOpenRoute("live_monitor")
                    },
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }

        // 7-Stage Pipeline Blueprint
        item {
            SectionHeader(
                title = "7-Stage Development Pipeline",
                subtitle = "Real file writes, validation, and version snapshots"
            )
        }

        items(AgentStage.entries) { stage ->
            val reached = agentMonitor.completedTasks >= stage.index
            val active = agentMonitor.running && agentMonitor.activeStage == stage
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
                            text = "0${stage.index}",
                            style = MaterialTheme.typography.titleSmall,
                            color = if (active) AgentViolet else MaterialTheme.colorScheme.primary
                        )
                        Text(
                            text = stage.label,
                            style = MaterialTheme.typography.bodyMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Text(
                        text = when {
                            active -> "Active"
                            reached -> "Done"
                            else -> "Queued"
                        },
                        style = MaterialTheme.typography.labelMedium,
                        color = when {
                            active -> AgentViolet
                            reached -> MaterialTheme.colorScheme.secondary
                            else -> MaterialTheme.colorScheme.onSurfaceVariant
                        }
                    )
                }
            }
        }
    }
}
