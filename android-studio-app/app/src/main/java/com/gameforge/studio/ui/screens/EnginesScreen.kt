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
import com.gameforge.studio.data.EngineType
import com.gameforge.studio.data.ModelLifecycleState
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

    val modelBadgeTone = when (modelState.lifecycleState) {
        ModelLifecycleState.LOADED -> SemanticTone.SUCCESS
        ModelLifecycleState.READY -> SemanticTone.INFO
        ModelLifecycleState.DOWNLOADING, ModelLifecycleState.VERIFYING, ModelLifecycleState.LOADING -> SemanticTone.WARNING
        ModelLifecycleState.ERROR -> SemanticTone.ERROR
        ModelLifecycleState.NOT_DOWNLOADED -> SemanticTone.WARNING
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
        // Section 1: Persistent Local AI Coding Model (Qwen2.5-Coder GGUF + llama.cpp)
        item {
            SectionHeader(
                title = "Local AI Coding Model",
                subtitle = "Persistent filesDir/models/ storage · Verified once & restored offline across restarts"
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
                        label = modelState.lifecycleState.label,
                        tone = modelBadgeTone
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

                if (modelState.sha256Verified) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = buildString {
                            append("Permanent GGUF verified (${modelState.downloadedBytes / (1024 * 1024)} MB)")
                            if (modelState.verifiedSha256.isNotBlank()) {
                                append(" · SHA-256: ${modelState.verifiedSha256.take(16)}…")
                            }
                            if (modelState.inferenceVerified) {
                                append(" · Latency: ${modelState.inferenceLatencyMs} ms")
                            }
                        },
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.secondary
                    )
                }

                if (modelState.modelFilePath.isNotBlank()) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "Storage: ${modelState.modelFilePath}",
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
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
                        text = when (modelState.lifecycleState) {
                            ModelLifecycleState.LOADED -> "Loaded & Ready (Reload)"
                            ModelLifecycleState.READY -> "Load Model into RAM"
                            ModelLifecycleState.DOWNLOADING -> "Downloading..."
                            ModelLifecycleState.VERIFYING -> "Verifying..."
                            ModelLifecycleState.LOADING -> "Loading..."
                            else -> when {
                                modelState.downloadedBytes > 0L && !modelState.sha256Verified ->
                                    "Resume (${modelState.downloadedBytes / (1024L * 1024L)} MB)"
                                modelState.memoryWarning != null -> "Acknowledge & Download"
                                else -> "Download & Verify Model"
                            }
                        },
                        icon = when (modelState.lifecycleState) {
                            ModelLifecycleState.LOADED, ModelLifecycleState.READY -> Icons.Rounded.Memory
                            else -> Icons.Rounded.Download
                        },
                        enabled = !modelState.downloading &&
                            modelState.lifecycleState != ModelLifecycleState.VERIFYING &&
                            modelState.lifecycleState != ModelLifecycleState.LOADING,
                        onClick = { viewModel.downloadAiModel(acknowledgeWarning = modelState.memoryWarning != null) },
                        modifier = Modifier.weight(1f)
                    )
                    if (modelState.downloading) {
                        SecondaryActionButton(
                            text = "Pause",
                            icon = Icons.Rounded.Pause,
                            onClick = { viewModel.pauseAiModelDownload() }
                        )
                    } else if (modelState.downloadedBytes > 0L || modelState.modelFilePath.isNotBlank()) {
                        SecondaryActionButton(
                            text = "Delete",
                            icon = Icons.Rounded.Delete,
                            onClick = { viewModel.deleteLocalAiModel() }
                        )
                    }
                }
            }
        }

        // Section 2: Embedded Godot 4.8.0 In-App Runtime + External Editor/Export Tools
        item {
            SectionHeader(
                title = "Godot 4.8.0 Engine Runtime (Embedded + External)",
                subtitle = "In-app libgodot_android.so preview bundled · Resumable HTTP Range downloads",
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
                            text = "Godot Engine 4.8.0-stable (Embedded)",
                            style = MaterialTheme.typography.titleMedium
                        )
                        Text(
                            text = "In-app runtime runs games directly inside GAMEFORGE AI STUDIO without leaving the app.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    StatusIndicatorLabel(
                        label = "In-App Ready",
                        tone = SemanticTone.SUCCESS
                    )
                }

                Spacer(Modifier.height(10.dp))
                Text(
                    text = "Embedded Preview Library: org.godotengine:godot:4.8.0.stable (arm64-v8a)",
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace
                )
                Text(
                    text = "External Editor APK: ${
                        when {
                            godotStatus.editorPackageInstalled -> "Installed (${godotStatus.installedPackageVersion})"
                            godotStatus.editorApkCachedPath != null -> "Cached & Verified (Tap Install)"
                            godotStatus.apkPartialBytes > 0L -> "Partial Saved (${godotStatus.apkPartialBytes / (1024L * 1024L)} MB · Resumable)"
                            else -> "Optional (org.godotengine.editor.v4)"
                        }
                    }",
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace
                )
                Text(
                    text = "Export Templates (.tpz): ${
                        when {
                            godotStatus.exportTemplatesInstalled -> "Verified (${godotStatus.templatesVerifiedBytes / (1024L * 1024L)} MB)"
                            godotStatus.templatesPartialBytes > 0L -> "Partial Saved (${godotStatus.templatesPartialBytes / (1024L * 1024L)} MB · Resumable)"
                            else -> "Not Downloaded"
                        }
                    }",
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace
                )

                if (godotStatus.isDownloading || godotStatus.templatesPartialBytes > 0L || godotStatus.apkPartialBytes > 0L) {
                    Spacer(Modifier.height(10.dp))
                    LinearProgressIndicator(
                        progress = { godotStatus.downloadProgress },
                        modifier = Modifier.fillMaxWidth().height(7.dp),
                        color = StudioBlue
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "${(godotStatus.downloadProgress * 100).toInt()}% · ${godotStatus.downloadStatus}",
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                godotStatus.error?.let { err ->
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
                            godotStatus.editorApkCachedPath != null -> "Install Editor APK"
                            godotStatus.apkPartialBytes > 0L -> "Resume APK (${godotStatus.apkPartialBytes / (1024L * 1024L)} MB)"
                            godotStatus.error != null && godotStatus.downloadTarget == "EDITOR_APK" -> "Retry Editor APK"
                            else -> "External Godot APK"
                        },
                        icon = Icons.Rounded.Download,
                        containerColor = StudioBlue,
                        enabled = !godotStatus.isDownloading,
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
                        text = when {
                            godotStatus.exportTemplatesInstalled -> "Re-verify"
                            godotStatus.templatesPartialBytes > 0L -> "Resume (${godotStatus.templatesPartialBytes / (1024L * 1024L)} MB)"
                            godotStatus.error != null && godotStatus.downloadTarget == "EXPORT_TEMPLATES" -> "Retry"
                            else -> "Templates"
                        },
                        icon = Icons.Rounded.CloudUpload,
                        enabled = !godotStatus.isDownloading,
                        onClick = { viewModel.downloadGodotTemplates() }
                    )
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
                    Spacer(Modifier.height(8.dp))
                    SecondaryActionButton(
                        text = "Retry Feed",
                        icon = Icons.Rounded.Refresh,
                        onClick = { viewModel.refreshEngines() }
                    )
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
                        label = if (engine.type == EngineType.GODOT) "Embedded 4.8.0" else engine.installStatus,
                        tone = if (engine.type == EngineType.GODOT) SemanticTone.SUCCESS else SemanticTone.INFO
                    )
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "Android Runtime: ${if (engine.androidEditorSupported) "Embedded In-App + Native APK" else "Desktop / CI Build Agent Only"}",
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
