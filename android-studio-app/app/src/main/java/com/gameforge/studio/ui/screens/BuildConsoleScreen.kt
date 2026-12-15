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
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.gameforge.studio.data.StudioTab
import com.gameforge.studio.ui.components.*
import com.gameforge.studio.ui.state.StudioViewModel
import com.gameforge.studio.ui.theme.StudioLayoutMetrics

@Composable
fun BuildConsoleScreen(
    viewModel: StudioViewModel,
    layout: StudioLayoutMetrics,
    onNavigateTab: (StudioTab) -> Unit
) {
    val ui by viewModel.uiState.collectAsState()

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
                SectionHeader(
                    title = "APK Build & Export Pipeline",
                    subtitle = "Project: ${ui.activeProject?.name ?: "None"} · Target ABI: arm64-v8a"
                )
                Spacer(Modifier.height(12.dp))
                PrimaryActionButton(
                    text = if (ui.buildRunning) "Running Build Verification..." else "BUILD APK (VERIFIED PIPELINE)",
                    icon = Icons.Rounded.Build,
                    enabled = ui.activeProject != null && !ui.buildRunning,
                    onClick = { viewModel.runApkBuild() },
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(8.dp))
                SecondaryActionButton(
                    text = "Configure GitHub Actions CI in Settings",
                    icon = Icons.Rounded.Settings,
                    onClick = { onNavigateTab(StudioTab.SETTINGS) },
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }

        ui.buildArtifact?.let { artifact ->
            item {
                StudioSurfaceCard(padding = layout.cardPadding) {
                    StatusIndicatorLabel(
                        label = if (artifact.apkPath != null) "Verified APK Ready" else "Pre-Flight & CI Export Ready",
                        tone = if (artifact.apkPath != null) SemanticTone.SUCCESS else SemanticTone.INFO
                    )
                    Spacer(Modifier.height(8.dp))
                    Text("Game: ${artifact.gameName} v${artifact.versionName}", style = MaterialTheme.typography.titleSmall)
                    Text("ABIs: ${artifact.targetAbis.joinToString(", ")}", style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
                    Text("Mode: ${artifact.buildMode}", style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
                    Spacer(Modifier.height(6.dp))
                    Text(artifact.statusMessage, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    artifact.workflowRunUrl?.let { url ->
                        Spacer(Modifier.height(6.dp))
                        Text("GitHub Actions: $url", style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
                    }
                    if (artifact.apkPath != null) {
                        Spacer(Modifier.height(12.dp))
                        PrimaryActionButton(
                            text = "Install Verified APK (${artifact.sizeBytes / (1024 * 1024)} MB)",
                            icon = Icons.Rounded.Download,
                            onClick = { viewModel.installBuiltApk() },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }
        }

        item {
            SectionHeader(title = "Build Logs", subtitle = "Real-time preflight, export & CI diagnostics")
        }
        items(ui.buildLogs) { line ->
            Text(
                text = line,
                style = MaterialTheme.typography.bodySmall,
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
