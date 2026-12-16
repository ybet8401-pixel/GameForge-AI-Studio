package com.gameforge.studio.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.gameforge.studio.data.StudioTab
import com.gameforge.studio.ui.components.*
import com.gameforge.studio.ui.state.StudioViewModel
import com.gameforge.studio.ui.theme.LocalStudioColors
import com.gameforge.studio.ui.theme.StudioBlue
import com.gameforge.studio.ui.theme.StudioLayoutMetrics

@Composable
fun GamePreviewScreen(
    viewModel: StudioViewModel,
    layout: StudioLayoutMetrics,
    onNavigateTab: (StudioTab) -> Unit
) {
    val ui by viewModel.uiState.collectAsState()
    val session by viewModel.previewSession.collectAsState()
    val godotStatus by viewModel.godotStatus.collectAsState()
    val ext = LocalStudioColors.current

    LaunchedEffect(ui.activeProject?.id) {
        ui.activeProject?.id?.let { viewModel.previewManager.inspectProjectForPreview(it) }
    }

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
                        Text(session.projectName.ifBlank { "Active Project" }, style = MaterialTheme.typography.titleMedium)
                        Text(
                            text = "Runtime: ${session.engineVersion} · Scene: ${session.mainScenePath}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    StatusIndicatorLabel(
                        label = session.status,
                        tone = when (session.status) {
                            "Running", "Ready" -> SemanticTone.SUCCESS
                            "Error" -> SemanticTone.ERROR
                            else -> SemanticTone.INFO
                        }
                    )
                }

                Spacer(Modifier.height(14.dp))
                // Embedded In-App Godot 4.8.0 Viewport Launcher Card
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(if (session.isFullscreen) 320.dp else 190.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(ext.codeBackground)
                        .padding(16.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.SportsEsports,
                            contentDescription = null,
                            tint = if (session.isRunning) ext.success else StudioBlue,
                            modifier = Modifier.size(38.dp)
                        )
                        Text(
                            text = when {
                                session.isRunning -> "Embedded Godot 4.8.0 Runtime Active"
                                session.projectGodotExists -> "Verified Godot 4.8.0 Project Ready In-App"
                                else -> "project.godot Missing in Workspace"
                            },
                            style = MaterialTheme.typography.titleSmall,
                            color = ext.codeForeground
                        )
                        Text(
                            text = "Runs directly inside GAMEFORGE AI STUDIO via embedded libgodot_android.so (org.godotengine:godot:4.8.0.stable) in an isolated preview process — no external app switch required.",
                            style = MaterialTheme.typography.bodySmall,
                            color = ext.codeForeground.copy(alpha = 0.78f)
                        )
                    }
                }

                Spacer(Modifier.height(14.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    PrimaryActionButton(
                        text = if (session.isRunning) "Restart In-App" else "Play Inside GAMEFORGE",
                        icon = if (session.isRunning) Icons.Rounded.Refresh else Icons.Rounded.PlayArrow,
                        containerColor = StudioBlue,
                        enabled = session.projectGodotExists,
                        onClick = {
                            if (session.isRunning) viewModel.restartPreview() else viewModel.launchPreview()
                        },
                        modifier = Modifier.weight(1f)
                    )
                    SecondaryActionButton(
                        text = "Stop",
                        icon = Icons.Rounded.Stop,
                        enabled = session.isRunning,
                        onClick = { viewModel.stopPreview() }
                    )
                    IconButton(onClick = { viewModel.togglePreviewFullscreen() }) {
                        Icon(
                            imageVector = if (session.isFullscreen) Icons.Rounded.FullscreenExit else Icons.Rounded.Fullscreen,
                            contentDescription = "Toggle Fullscreen"
                        )
                    }
                }

                if (!session.projectGodotExists) {
                    Spacer(Modifier.height(10.dp))
                    SecondaryActionButton(
                        text = "Repair Missing project.godot",
                        icon = Icons.Rounded.Refresh,
                        onClick = { viewModel.repairActiveProjectManifest() },
                        modifier = Modifier.fillMaxWidth()
                    )
                } else {
                    Spacer(Modifier.height(10.dp))
                    SecondaryActionButton(
                        text = if (godotStatus.editorPackageInstalled) {
                            "Open in External Godot Editor (${godotStatus.installedPackageVersion})"
                        } else {
                            "Optional: Install External Godot Editor (Engines Tab)"
                        },
                        icon = if (godotStatus.editorPackageInstalled) Icons.Rounded.OpenInNew else Icons.Rounded.Download,
                        onClick = {
                            if (godotStatus.editorPackageInstalled) {
                                viewModel.openExternalGodotEditor()
                            } else {
                                onNavigateTab(StudioTab.ENGINES)
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                session.error?.let { err ->
                    Spacer(Modifier.height(10.dp))
                    Text(err, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
            }
        }

        item {
            SectionHeader(title = "Godot 4.8.0 Validation & Runtime Log", subtitle = "Deep GDScript/TSCN/Manifest preflight")
        }
        items(session.logs) { line ->
            Text(
                text = line,
                style = MaterialTheme.typography.bodySmall,
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
