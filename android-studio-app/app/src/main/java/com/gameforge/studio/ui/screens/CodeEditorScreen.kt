package com.gameforge.studio.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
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
    val monitor by viewModel.agentMonitor.collectAsState()
    val ext = LocalStudioColors.current

    var showSearch by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }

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

    val matchCount = remember(ui.editorContent, searchQuery) {
        if (searchQuery.isBlank()) 0
        else Regex(Regex.escape(searchQuery), RegexOption.IGNORE_CASE).findAll(ui.editorContent).count()
    }

    val fileErrors = remember(ui.selectedEditorPath, ui.activeValidation, monitor.engineIssues) {
        val path = ui.selectedEditorPath
        if (path.isBlank()) emptyList()
        else buildList {
            ui.activeValidation?.errors?.filter { it.contains(path, ignoreCase = true) }?.forEach { add(it) }
            monitor.engineIssues.filter { it.file == path && it.severity == "ERROR" }.forEach {
                add("Line ${it.line}: ${it.message}")
            }
        }.distinct()
    }

    val languageLabel = remember(ui.selectedEditorPath) {
        when (ui.selectedEditorPath.substringAfterLast('.', "").lowercase()) {
            "gd" -> "GDScript"
            "cs" -> "C#"
            "gdshader" -> "Godot Shader"
            "tscn", "tres" -> "Godot Resource"
            "json" -> "JSON"
            "godot", "cfg", "ini" -> "INI / Config"
            else -> "Text"
        }
    }

    val syntaxTransformation = remember(ui.selectedEditorPath, searchQuery) {
        StudioSyntaxVisualTransformation(
            extension = ui.selectedEditorPath.substringAfterLast('.', "").lowercase(),
            searchQuery = searchQuery
        )
    }

    val verticalScrollState = rememberScrollState()
    val horizontalScrollState = rememberScrollState()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .imePadding()
            .padding(horizontal = layout.screenPadding, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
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
                        text = "$languageLabel · $lineCount lines · ${if (ui.editorDirty) "Unsaved" else "Saved"}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    IconButton(onClick = onOpenExplorer) {
                        Icon(Icons.Rounded.Folder, contentDescription = "File Explorer")
                    }
                    IconButton(onClick = { showSearch = !showSearch }) {
                        Icon(Icons.Rounded.Search, contentDescription = "Search in File")
                    }
                    IconButton(
                        onClick = { viewModel.undoEditor() },
                        enabled = ui.editorCanUndo
                    ) {
                        Icon(Icons.Rounded.Undo, contentDescription = "Undo")
                    }
                    IconButton(
                        onClick = { viewModel.redoEditor() },
                        enabled = ui.editorCanRedo
                    ) {
                        Icon(Icons.Rounded.Refresh, contentDescription = "Redo")
                    }
                    Button(
                        onClick = { viewModel.saveEditorFile() },
                        enabled = ui.selectedEditorPath.isNotBlank() && ui.editorDirty,
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
                    ) {
                        Icon(Icons.Rounded.Save, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Save")
                    }
                }
            }

            if (showSearch) {
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    placeholder = { Text("Search in ${ui.selectedEditorPath.ifBlank { "file" }}...") },
                    trailingIcon = {
                        if (searchQuery.isNotBlank()) {
                            Text(
                                text = "$matchCount",
                                style = MaterialTheme.typography.labelMedium,
                                fontFamily = FontFamily.Monospace,
                                modifier = Modifier.padding(end = 10.dp)
                            )
                        }
                    },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }

        if (fileErrors.isNotEmpty()) {
            StudioSurfaceCard(padding = 10.dp) {
                StatusIndicatorLabel("${fileErrors.size} Diagnostic Issue(s) in File", SemanticTone.ERROR)
                fileErrors.take(3).forEach { err ->
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = err,
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .clip(RoundedCornerShape(14.dp))
                .background(ext.codeBackground)
                .padding(12.dp)
        ) {
            if (ui.selectedEditorPath.isBlank()) {
                Text(
                    text = "Select a file from Project Explorer to edit GDScript, C#, Godot scenes (.tscn), shaders (.gdshader), JSON, or project.godot.",
                    color = ext.codeForeground.copy(alpha = 0.72f),
                    fontFamily = FontFamily.Monospace,
                    fontSize = 13.sp
                )
            } else {
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(verticalScrollState)
                ) {
                    // Synchronized Line Numbers Gutter
                    Column(
                        modifier = Modifier
                            .widthIn(min = 34.dp)
                            .padding(end = 10.dp),
                        horizontalAlignment = Alignment.End
                    ) {
                        for (ln in 1..lineCount) {
                            Text(
                                text = ln.toString(),
                                color = ext.codeForeground.copy(alpha = 0.42f),
                                fontFamily = FontFamily.Monospace,
                                fontSize = 13.sp,
                                lineHeight = 20.sp
                            )
                        }
                    }

                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .horizontalScroll(horizontalScrollState)
                    ) {
                        BasicTextField(
                            value = ui.editorContent,
                            onValueChange = { viewModel.updateEditorContent(it) },
                            textStyle = TextStyle(
                                color = ext.codeForeground,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 13.sp,
                                lineHeight = 20.sp
                            ),
                            visualTransformation = syntaxTransformation,
                            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                            modifier = Modifier.widthIn(min = 320.dp)
                        )
                    }
                }
            }
        }
    }
}

private class StudioSyntaxVisualTransformation(
    private val extension: String,
    private val searchQuery: String
) : VisualTransformation {
    override fun filter(text: AnnotatedString): TransformedText {
        val raw = text.text
        val highlighted = buildAnnotatedString {
            append(raw)

            val keywordStyle = SpanStyle(color = Color(0xFF93C5FD), fontWeight = FontWeight.SemiBold)
            val annotationStyle = SpanStyle(color = Color(0xFFFDBA74), fontWeight = FontWeight.Medium)
            val stringStyle = SpanStyle(color = Color(0xFF86EFAC))
            val commentStyle = SpanStyle(color = Color(0xFF94A3B8))
            val sectionStyle = SpanStyle(color = Color(0xFFC4B5FD), fontWeight = FontWeight.SemiBold)
            val searchStyle = SpanStyle(background = Color(0xFFEA580C), color = Color.White, fontWeight = FontWeight.Bold)

            val keywords = when (extension) {
                "gd" -> listOf("extends", "func", "var", "const", "if", "elif", "else", "for", "while", "return", "class_name", "signal", "void", "true", "false", "null")
                "cs" -> listOf("using", "namespace", "public", "private", "class", "override", "void", "var", "if", "else", "return", "new", "float", "int", "bool", "string")
                "gdshader" -> listOf("shader_type", "uniform", "void", "vertex", "fragment", "vec2", "vec3", "vec4", "float", "if", "else", "return")
                else -> emptyList()
            }

            if (keywords.isNotEmpty()) {
                val kwRegex = Regex("""\b(${keywords.joinToString("|")})\b""")
                kwRegex.findAll(raw).forEach { m ->
                    addStyle(keywordStyle, m.range.first, m.range.last + 1)
                }
            }

            // @export, @onready annotations
            Regex("""@[A-Za-z_][A-Za-z0-9_]*""").findAll(raw).forEach { m ->
                addStyle(annotationStyle, m.range.first, m.range.last + 1)
            }

            // [section] headers in .tscn / project.godot / .cfg
            Regex("""(?m)^\[[^\]]+\]""").findAll(raw).forEach { m ->
                addStyle(sectionStyle, m.range.first, m.range.last + 1)
            }

            // Quoted strings
            Regex(""""[^"\n]*"""").findAll(raw).forEach { m ->
                addStyle(stringStyle, m.range.first, m.range.last + 1)
            }

            // Line comments (# or // or ;)
            val commentRegex = when (extension) {
                "cs", "gdshader" -> Regex("""(?m)//.*$""")
                "godot", "cfg", "ini" -> Regex("""(?m);.*$""")
                else -> Regex("""(?m)#.*$""")
            }
            commentRegex.findAll(raw).forEach { m ->
                addStyle(commentStyle, m.range.first, m.range.last + 1)
            }

            if (searchQuery.isNotBlank()) {
                Regex(Regex.escape(searchQuery), RegexOption.IGNORE_CASE).findAll(raw).forEach { m ->
                    addStyle(searchStyle, m.range.first, m.range.last + 1)
                }
            }
        }
        return TransformedText(highlighted, OffsetMapping.Identity)
    }
}
