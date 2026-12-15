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
import com.gameforge.studio.ui.components.*
import com.gameforge.studio.ui.state.StudioViewModel
import com.gameforge.studio.ui.theme.StudioLayoutMetrics

@Composable
fun ProjectsScreen(
    viewModel: StudioViewModel,
    layout: StudioLayoutMetrics,
    onNavigateTab: (StudioTab) -> Unit,
    onOpenRoute: (String) -> Unit,
    onCreateProjectClick: () -> Unit
) {
    val ui by viewModel.uiState.collectAsState()
    var searchQuery by remember { mutableStateOf("") }

    val filteredProjects = remember(ui.projects, searchQuery) {
        if (searchQuery.isBlank()) ui.projects
        else ui.projects.filter {
            it.name.contains(searchQuery, ignoreCase = true) ||
                it.genre.contains(searchQuery, ignoreCase = true) ||
                it.id.contains(searchQuery, ignoreCase = true)
        }
    }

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
        item {
            SectionHeader(
                title = "Game Projects",
                subtitle = "Canonical workspace: ${viewModel.workspaceManager.getWorkspaceRoot().name}/",
                actionLabel = "+ New Game",
                onAction = onCreateProjectClick
            )
        }

        item {
            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                placeholder = { Text("Search projects by name or genre") },
                leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
        }

        if (filteredProjects.isEmpty()) {
            item {
                StudioSurfaceCard(padding = layout.cardPadding) {
                    Text("No matching projects found.", style = MaterialTheme.typography.titleSmall)
                    Spacer(Modifier.height(8.dp))
                    PrimaryActionButton(
                        text = "Create New Game Project",
                        icon = Icons.Rounded.Add,
                        onClick = onCreateProjectClick
                    )
                }
            }
        } else {
            items(filteredProjects, key = { it.id }) { project ->
                val isActive = project.id == ui.activeProject?.id
                StudioSurfaceCard(padding = layout.cardPadding) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.Top
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = project.name,
                                style = MaterialTheme.typography.titleMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = "${project.genre} · Godot ${project.engineVersion} · ${project.fileCount} files",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = "GAMEFORGE_PROJECTS/${project.id}/project.godot",
                                style = MaterialTheme.typography.bodySmall,
                                fontFamily = FontFamily.Monospace,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        if (isActive) {
                            StatusIndicatorLabel("Active", SemanticTone.INFO)
                        }
                    }

                    Spacer(Modifier.height(8.dp))
                    StatusIndicatorLabel(
                        label = if (project.isValid) "Valid Godot 4 project (${project.mainScene})" else "Missing/invalid project.godot — tap Repair",
                        tone = if (project.isValid) SemanticTone.SUCCESS else SemanticTone.WARNING
                    )

                    Spacer(Modifier.height(12.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        PrimaryActionButton(
                            text = "Open Studio",
                            icon = Icons.Rounded.AutoAwesome,
                            onClick = {
                                viewModel.selectProject(project.id)
                                onNavigateTab(StudioTab.AI_STUDIO)
                            },
                            modifier = Modifier.weight(1f)
                        )
                        SecondaryActionButton(
                            text = "Explorer",
                            icon = Icons.Rounded.Folder,
                            onClick = {
                                viewModel.selectProject(project.id)
                                onOpenRoute("project_explorer")
                            },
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
                            onClick = {
                                viewModel.selectProject(project.id)
                                onOpenRoute("game_preview")
                            },
                            modifier = Modifier.weight(1f)
                        )
                        SecondaryActionButton(
                            text = "Build APK",
                            icon = Icons.Rounded.Build,
                            onClick = {
                                viewModel.selectProject(project.id)
                                onOpenRoute("build_console")
                            },
                            modifier = Modifier.weight(1f)
                        )
                        IconButton(
                            onClick = {
                                viewModel.selectProject(project.id)
                                onOpenRoute("project_history")
                            }
                        ) {
                            Icon(Icons.Rounded.History, contentDescription = "Version History")
                        }
                        if (!project.isValid) {
                            IconButton(
                                onClick = {
                                    viewModel.selectProject(project.id)
                                    viewModel.repairActiveProjectManifest()
                                }
                            ) {
                                Icon(Icons.Rounded.Refresh, contentDescription = "Repair Manifest")
                            }
                        }
                        if (ui.projects.size > 1) {
                            IconButton(onClick = { viewModel.deleteProject(project.id) }) {
                                Icon(
                                    Icons.Rounded.Delete,
                                    contentDescription = "Delete Project",
                                    tint = MaterialTheme.colorScheme.error
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun CreateProjectDialog(
    onDismiss: () -> Unit,
    onConfirm: (name: String, genre: String, description: String) -> Unit
) {
    var name by remember { mutableStateOf("ApexCityRacer") }
    var genre by remember { mutableStateOf("3D Open-World Driving") }
    var description by remember {
        mutableStateOf("Realistic 3D open-world city driving with suspension physics, dynamic sun lighting, and PBR materials.")
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Create New Godot 4 Game") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Project Name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = genre,
                    onValueChange = { genre = it },
                    label = { Text("Genre") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = description,
                    onValueChange = { description = it },
                    label = { Text("Brief Concept") },
                    minLines = 2,
                    maxLines = 4,
                    modifier = Modifier.fillMaxWidth()
                )
                Text(
                    text = "Creates GAMEFORGE_PROJECTS/<name>/ with verified project.godot, Main.tscn, main.gd, icon.svg, and arm64-v8a export_presets.cfg.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    onConfirm(name, genre, description)
                    onDismiss()
                },
                enabled = name.isNotBlank()
            ) {
                Text("Create Project")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}
