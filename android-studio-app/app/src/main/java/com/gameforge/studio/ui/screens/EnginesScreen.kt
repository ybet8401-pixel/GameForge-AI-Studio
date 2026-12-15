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
import androidx.compose.ui.unit.dp
import com.gameforge.studio.data.EngineType
import com.gameforge.studio.ui.components.*
import com.gameforge.studio.ui.state.StudioViewModel
import com.gameforge.studio.ui.theme.AgentViolet
import com.gameforge.studio.ui.theme.StudioBlue
import com.gameforge.studio.ui.theme.StudioLayoutMetrics

@Composable
fun EnginesScreen(
    viewModel: StudioViewModel,
    layout: StudioLayoutMetrics
) {
    val engines by viewModel.engines.collectAsState()
    val enginesLoading by viewModel.enginesLoading.collectAsState()
    val enginesError by viewModel.enginesError.collectAsState()
    val godotStatus by viewModel.godotStatus.collectAsState()
    val modelState by viewModel.modelState.collectAsState()
    val modelSpec by viewModel.modelSpec.collectAsState()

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
        // Section 1: Real Local AI Coding Model (Qwen2.5-Coder GGUF + llama.cpp)
        item {
            SectionHeader(
                title = "Local AI Coding Model",
                subtitle = "On-device GGUF inference via native arm64-v8a llama.cpp"
            )
            Spacer(Modifier.height(8.dp))
            StudioSurfaceCard(padding = layout.cardPadding) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(modelSpec.displayName, style = MaterialTheme.typography.titleMedium)
                        Text(
                            text = "${modelSpec.license} · ${modelSpec.expectedSizeBytes / (1024 * 1024)} MB · ${modelSpec.runtimeEngine}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    StatusIndicatorLabel(
                        label = if (modelState.isReady) "Verified" else "Pending",
                        tone = if (modelState.isReady) SemanticTone.SUCCESS else SemanticTone.WARNING
                    )
                }

                Spacer(Modifier.height(12.dp))
                LinearProgressIndicator(
                    progress = { modelState.progress },
                    modifier = Modifier.fillMaxWidth().height(7.dp),
                    color = AgentViolet
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "${(modelState.progress * 100).toInt()}% · ${modelState.status}",
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace
                )

                if (modelState.isReady) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = "SHA-256 verified · Real inference latency: ${modelState.inferenceLatencyMs} ms",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.secondary
                    )
                }

                modelState.memoryWarning?.let { warn ->
                    Spacer(Modifier.height(8.dp))
                    StatusIndicatorLabel(warn, SemanticTone.WARNING)
                }
                modelState.error?.let { err ->
                    Spacer(Modifier.height(8.dp))
                    Text(err, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }

                Spacer(Modifier.height(14.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    PrimaryActionButton(
                        text = when {
                            modelState.isReady -> "Re-Verify Model"
                            modelState.memoryWarning != null -> "Acknowledge & Download"
                            else -> "Download & Verify Model"
                        },
                        icon = Icons.Rounded.Download,
                        onClick = { viewModel.downloadAiModel(acknowledgeWarning = modelState.memoryWarning != null) },
                        modifier = Modifier.weight(1f)
                    )
                    if (modelState.progress > 0f && !modelState.isReady) {
                        SecondaryActionButton(
                            text = "Pause",
                            icon = Icons.Rounded.Pause,
                            onClick = { viewModel.pauseAiModelDownload() }
                        )
                    }
                }
            }
        }

        // Section 2: Real Godot 4 Engine Integration
        item {
            SectionHeader(
                title = "Godot Engine Runtime (Primary)",
                subtitle = "Verified against installed Android package & official GitHub releases",
                actionLabel = "Refresh",
                onAction = { viewModel.refreshEngines() }
            )
            Spacer(Modifier.height(8.dp))
            StudioSurfaceCard(padding = layout.cardPadding) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Godot Engine ${godotStatus.detectedVersion}",
                            style = MaterialTheme.typography.titleMedium
                        )
                        Text(
                            text = godotStatus.downloadStatus,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    StatusIndicatorLabel(
                        label = if (godotStatus.isEngineReady) "Engine Ready" else "Not Installed",
                        tone = if (godotStatus.isEngineReady) SemanticTone.SUCCESS else SemanticTone.WARNING
                    )
                }

                Spacer(Modifier.height(10.dp))
                Text(
                    text = "Android Editor Package: ${if (godotStatus.editorPackageInstalled) "Installed (${godotStatus.installedPackageVersion})" else "Not Installed (org.godotengine.editor.v4)"}",
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace
                )
                Text(
                    text = "Export Templates (.tpz): ${if (godotStatus.exportTemplatesInstalled) "Verified (${godotStatus.templatesVerifiedBytes / (1024 * 1024)} MB)" else "Not Downloaded"}",
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace
                )

                if (godotStatus.isDownloading) {
                    Spacer(Modifier.height(10.dp))
                    LinearProgressIndicator(
                        progress = { godotStatus.downloadProgress },
                        modifier = Modifier.fillMaxWidth().height(7.dp),
                        color = StudioBlue
                    )
                }

                godotStatus.error?.let { err ->
                    Spacer(Modifier.height(8.dp))
                    Text(err, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }

                Spacer(Modifier.height(14.dp))
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        PrimaryActionButton(
                            text = if (godotStatus.editorApkCachedPath != null) "Install Godot APK" else "Download Godot APK",
                            icon = Icons.Rounded.Download,
                            containerColor = StudioBlue,
                            enabled = !godotStatus.isDownloading && (godotStatus.editorApkCachedPath != null || engines.any { it.type == EngineType.GODOT && it.primaryDownloadUrl != null }),
                            onClick = {
                                if (godotStatus.editorApkCachedPath != null) {
                                    viewModel.installCachedGodotApk()
                                } else {
                                    viewModel.downloadGodotEditor()
                                }
                            },
                            modifier = Modifier.weight(1f)
                        )
                        SecondaryActionButton(
                            text = "Templates",
                            icon = Icons.Rounded.CloudUpload,
                            enabled = !godotStatus.isDownloading && engines.any { it.type == EngineType.GODOT && it.exportTemplatesUrl != null },
                            onClick = { viewModel.downloadGodotTemplates() }
                        )
                    }
                }
            }
        }

        // Section 3: Discovered Official Engine Catalog
        item {
            SectionHeader(
                title = "Supported Engine Registry",
                subtitle = "Live official compatibility and platform notes"
            )
        }

        if (enginesLoading) {
            item {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }
        }
        enginesError?.let { err ->
            item {
                StudioSurfaceCard(padding = 14.dp) {
                    StatusIndicatorLabel("Release feed error", SemanticTone.ERROR)
                    Spacer(Modifier.height(4.dp))
                    Text(err, style = MaterialTheme.typography.bodySmall)
                }
            }
        }

        items(engines, key = { it.type.name }) { engine ->
            StudioSurfaceCard(padding = layout.cardPadding) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("${engine.name} (${engine.stableVersion})", style = MaterialTheme.typography.titleSmall)
                    StatusIndicatorLabel(
                        label = engine.installStatus,
                        tone = if (engine.type == EngineType.GODOT && godotStatus.isEngineReady) SemanticTone.SUCCESS else SemanticTone.INFO
                    )
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "Android Editor: ${if (engine.androidEditorSupported) "Supported Natively" else "Desktop / CI Build Agent Only"}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = "Export Tools: ${engine.exportToolsRequired}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                engine.honestLimitationNote?.let { note ->
                    Spacer(Modifier.height(6.dp))
                    Text(note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}
