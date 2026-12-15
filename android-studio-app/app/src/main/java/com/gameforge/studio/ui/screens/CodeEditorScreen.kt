package com.gameforge.studio.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gameforge.studio.ui.components.*
import com.gameforge.studio.ui.state.StudioViewModel
import com.gameforge.studio.ui.theme.LocalStudioColors
import com.gameforge.studio.ui.theme.StudioLayoutMetrics

@Composable
fun CodeEditorScreen(
    viewModel: StudioViewModel,
    layout: StudioLayoutMetrics,
    onOpenExplorer: () -> Unit
) {
    val ui by viewModel.uiState.collectAsState()
    val ext = LocalStudioColors.current

    LaunchedEffect(ui.activeProject?.id) {
        if (ui.selectedEditorPath.isBlank()) {
            val firstFile = ui.activeFiles.firstOrNull { !it.isDirectory }
            if (firstFile != null) {
                viewModel.openFileInEditor(firstFile.relativePath)
            }
        }
    }

    val lineCount = remember(ui.editorContent) {
        if (ui.editorContent.isEmpty()) 1 else ui.editorContent.count { it == '\n' } + 1
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .imePadding()
            .padding(horizontal = layout.screenPadding, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        StudioSurfaceCard(padding = 12.dp) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = ui.selectedEditorPath.ifBlank { "No file selected" },
                        style = MaterialTheme.typography.titleSmall,
                        fontFamily = FontFamily.Monospace,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "$lineCount lines · ${ui.editorContent.length} chars · ${if (ui.editorDirty) "Unsaved changes" else "Saved on disk"}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    IconButton(onClick = onOpenExplorer) {
                        Icon(Icons.Rounded.Folder, contentDescription = "Switch File")
                    }
                    IconButton(
                        onClick = { viewModel.openFileInEditor(ui.selectedEditorPath) },
                        enabled = ui.selectedEditorPath.isNotBlank() && ui.editorDirty
                    ) {
                        Icon(Icons.Rounded.Undo, contentDescription = "Revert")
                    }
                    Button(
                        onClick = { viewModel.saveEditorFile() },
                        enabled = ui.selectedEditorPath.isNotBlank() && ui.editorDirty,
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
                    ) {
                        Icon(Icons.Rounded.Save, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Save")
                    }
                }
            }
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .clip(RoundedCornerShape(14.dp))
                .background(ext.codeBackground)
                .padding(14.dp)
                .verticalScroll(rememberScrollState())
        ) {
            if (ui.selectedEditorPath.isBlank()) {
                Text(
                    text = "Select a file from Project Explorer to inspect or edit GDScript, C#, scenes (.tscn), shaders, or project.godot.",
                    color = ext.codeForeground.copy(alpha = 0.7f),
                    fontFamily = FontFamily.Monospace,
                    fontSize = 13.sp
                )
            } else {
                BasicTextField(
                    value = ui.editorContent,
                    onValueChange = { viewModel.updateEditorContent(it) },
                    textStyle = TextStyle(
                        color = ext.codeForeground,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 13.sp,
                        lineHeight = 20.sp
                    ),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    modifier = Modifier.fillMaxSize()
                )
            }
        }
    }
}
