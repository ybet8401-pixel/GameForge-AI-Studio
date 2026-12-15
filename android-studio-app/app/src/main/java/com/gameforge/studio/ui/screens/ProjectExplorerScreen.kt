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
import com.gameforge.studio.ui.components.*
import com.gameforge.studio.ui.state.StudioViewModel
import com.gameforge.studio.ui.theme.StudioLayoutMetrics

@Composable
fun ProjectExplorerScreen(
    viewModel: StudioViewModel,
    layout: StudioLayoutMetrics,
    onOpenCodeEditor: () -> Unit
) {
    val ui by viewModel.uiState.collectAsState()
    val agentMonitor by viewModel.agentMonitor.collectAsState()

    var searchQuery by remember { mutableStateOf("") }
    var showNewFolderDialog by remember { mutableStateOf(false) }
    var showNewFileDialog by remember { mutableStateOf(false) }
    var renameTarget by remember { mutableStateOf<String?>(null) }

    val statusByPath = remember(agentMonitor.files) {
        agentMonitor.files.associateBy { it.relativePath }
    }

    val mergedFiles = remember(ui.activeFiles, statusByPath, searchQuery) {
        ui.activeFiles.map { entry ->
            statusByPath[entry.relativePath] ?: entry
        }.filter { entry ->
            searchQuery.isBlank() || entry.relativePath.contains(searchQuery, ignoreCase = true)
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
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            SectionHeader(
                title = "Smart Project Explorer",
                subtitle = ui.activeProject?.let { "GAMEFORGE_PROJECTS/${it.id}/" } ?: "No active project"
            )
            Spacer(Modifier.height(10.dp))
            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                placeholder = { Text("Search scenes, scripts, shaders, assets...") },
                leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                SecondaryActionButton(
                    text = "New Folder",
                    icon = Icons.Rounded.CreateNewFolder,
                    onClick = { showNewFolderDialog = true },
                    modifier = Modifier.weight(1f)
                )
                SecondaryActionButton(
                    text = "New File",
                    icon = Icons.Rounded.Add,
                    onClick = { showNewFileDialog = true },
                    modifier = Modifier.weight(1f)
                )
            }
        }

        // Validation Errors Banner if any
        ui.activeValidation?.takeIf { !it.passed }?.let { report ->
            item {
                StudioSurfaceCard(padding = 14.dp) {
                    StatusIndicatorLabel("${report.errors.size} project error(s) detected", SemanticTone.ERROR)
                    Spacer(Modifier.height(6.dp))
                    report.errors.forEach { err ->
                        Text(err, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                    }
                    Spacer(Modifier.height(8.dp))
                    SecondaryActionButton(
                        text = "Repair project.godot & Main Scene",
                        icon = Icons.Rounded.Refresh,
                        onClick = { viewModel.repairActiveProjectManifest() }
                    )
                }
            }
        }

        items(mergedFiles, key = { it.relativePath + it.isDirectory }) { entry ->
            StudioSurfaceCard(
                onClick = if (!entry.isDirectory) {
                    {
                        viewModel.openFileInEditor(entry.relativePath)
                        onOpenCodeEditor()
                    }
                } else null,
                padding = 12.dp
            ) {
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
                        Icon(
                            imageVector = if (entry.isDirectory) Icons.Rounded.Folder else Icons.Rounded.Description,
                            contentDescription = null,
                            tint = if (entry.isDirectory) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.secondary,
                            modifier = Modifier.size(20.dp)
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = entry.relativePath,
                                style = MaterialTheme.typography.bodyMedium,
                                fontFamily = FontFamily.Monospace,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            if (!entry.isDirectory) {
                                Text(
                                    text = "${entry.sizeBytes} bytes",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        if (!entry.isDirectory) {
                            FileStatusText(entry.lifecycleStatus)
                        }
                        if (entry.relativePath != "project.godot") {
                            IconButton(onClick = { renameTarget = entry.relativePath }) {
                                Icon(
                                    Icons.Rounded.DriveFileRenameOutline,
                                    contentDescription = "Rename",
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (showNewFolderDialog) {
        var folderName by remember { mutableStateOf("assets/vehicles") }
        AlertDialog(
            onDismissRequest = { showNewFolderDialog = false },
            title = { Text("Create Folder") },
            text = {
                OutlinedTextField(
                    value = folderName,
                    onValueChange = { folderName = it },
                    label = { Text("Relative Folder Path") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(onClick = {
                    viewModel.createFolderInActiveProject(folderName)
                    showNewFolderDialog = false
                }) { Text("Create") }
            },
            dismissButton = {
                TextButton(onClick = { showNewFolderDialog = false }) { Text("Cancel") }
            }
        )
    }

    if (showNewFileDialog) {
        var fileName by remember { mutableStateOf("scripts/vehicle_controller.gd") }
        AlertDialog(
            onDismissRequest = { showNewFileDialog = false },
            title = { Text("Create File") },
            text = {
                OutlinedTextField(
                    value = fileName,
                    onValueChange = { fileName = it },
                    label = { Text("Relative File Path") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(onClick = {
                    viewModel.createFileInActiveProject(fileName, "extends Node3D\n\nfunc _ready() -> void:\n\tpass\n")
                    showNewFileDialog = false
                    onOpenCodeEditor()
                }) { Text("Create & Edit") }
            },
            dismissButton = {
                TextButton(onClick = { showNewFileDialog = false }) { Text("Cancel") }
            }
        )
    }

    renameTarget?.let { oldPath ->
        var newPath by remember(oldPath) { mutableStateOf(oldPath) }
        AlertDialog(
            onDismissRequest = { renameTarget = null },
            title = { Text("Rename Entry") },
            text = {
                OutlinedTextField(
                    value = newPath,
                    onValueChange = { newPath = it },
                    label = { Text("New Relative Path") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(onClick = {
                    viewModel.renameEntryInActiveProject(oldPath, newPath)
                    renameTarget = null
                }) { Text("Rename") }
            },
            dismissButton = {
                TextButton(onClick = { renameTarget = null }) { Text("Cancel") }
            }
        )
    }
}
