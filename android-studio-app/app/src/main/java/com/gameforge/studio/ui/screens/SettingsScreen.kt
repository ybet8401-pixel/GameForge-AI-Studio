package com.gameforge.studio.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.gameforge.studio.core.LlamaNativeBridge
import com.gameforge.studio.data.StudioThemeMode
import com.gameforge.studio.ui.components.*
import com.gameforge.studio.ui.state.StudioViewModel
import com.gameforge.studio.ui.theme.AgentViolet
import com.gameforge.studio.ui.theme.StudioLayoutMetrics

@Composable
fun SettingsScreen(
    viewModel: StudioViewModel,
    layout: StudioLayoutMetrics
) {
    val ui by viewModel.uiState.collectAsState()
    val groq by viewModel.groqConfig.collectAsState()
    val modelState by viewModel.modelState.collectAsState()
    val health = ui.deviceHealth
    val nativeReady = remember { LlamaNativeBridge.isLibraryAvailable() }

    var groqKeyInput by remember { mutableStateOf("") }
    var showGroqKey by remember { mutableStateOf(false) }

    var ghOwner by remember(ui.gitHubConfig) { mutableStateOf(ui.gitHubConfig.owner) }
    var ghRepo by remember(ui.gitHubConfig) { mutableStateOf(ui.gitHubConfig.repo) }
    var ghBranch by remember(ui.gitHubConfig) { mutableStateOf(ui.gitHubConfig.branch) }
    var ghWorkflow by remember(ui.gitHubConfig) { mutableStateOf(ui.gitHubConfig.workflowFile) }
    var ghToken by remember { mutableStateOf("") }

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
        // 1. Groq AI Cloud Engine (Hybrid Architecture: Groq Planning/Analysis + Local Execution)
        item {
            SectionHeader(
                title = "Groq AI Cloud Engine (Hybrid Mode)",
                subtitle = "Encrypted in Android Keystore · Dynamic live models via api.groq.com"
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
                            text = if (groq.enabled && groq.connectionVerified) "Hybrid Cloud + Local Active"
                            else if (groq.connectionVerified) "Groq Verified (Disabled)"
                            else if (groq.apiKeyConfigured) "Key Saved — Verify Connection"
                            else "Local Qwen2.5-Coder Only",
                            style = MaterialTheme.typography.titleSmall
                        )
                        Text(
                            text = "Groq accelerates prompt analysis, planning & error diagnosis while local Qwen2.5-Coder writes project files.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    StatusIndicatorLabel(
                        label = when {
                            groq.connectionVerified && groq.enabled -> "Connected"
                            groq.connectionVerified -> "Verified"
                            groq.apiKeyConfigured -> "Unverified"
                            else -> "Optional"
                        },
                        tone = when {
                            groq.connectionVerified && groq.enabled -> SemanticTone.SUCCESS
                            groq.connectionVerified -> SemanticTone.INFO
                            groq.apiKeyConfigured -> SemanticTone.WARNING
                            else -> SemanticTone.INFO
                        }
                    )
                }

                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    value = groqKeyInput,
                    onValueChange = { groqKeyInput = it },
                    label = {
                        Text(
                            if (groq.apiKeyConfigured) "Groq API Key (Encrypted in Keystore — enter to replace)"
                            else "Groq API Key (gsk_...)"
                        )
                    },
                    singleLine = true,
                    visualTransformation = if (showGroqKey) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        IconButton(onClick = { showGroqKey = !showGroqKey }) {
                            Icon(
                                imageVector = if (showGroqKey) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                contentDescription = if (showGroqKey) "Hide API Key" else "Show API Key"
                            )
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                )

                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    PrimaryActionButton(
                        text = if (ui.groqTesting) "Testing..." else "Test Connection",
                        icon = Icons.Rounded.CloudDone,
                        containerColor = AgentViolet,
                        enabled = !ui.groqTesting && (groqKeyInput.isNotBlank() || groq.apiKeyConfigured),
                        onClick = {
                            val candidate = groqKeyInput.trim().takeIf { it.isNotEmpty() }
                            viewModel.testGroqConnection(overrideApiKey = candidate)
                            if (candidate != null) groqKeyInput = ""
                        },
                        modifier = Modifier.weight(1f)
                    )
                    SecondaryActionButton(
                        text = "Save Key",
                        icon = Icons.Rounded.Key,
                        enabled = groqKeyInput.isNotBlank(),
                        onClick = {
                            viewModel.saveGroqApiKey(groqKeyInput)
                            groqKeyInput = ""
                        }
                    )
                }

                if (groq.apiKeyConfigured) {
                    Spacer(Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Enable Hybrid Groq Mode", style = MaterialTheme.typography.bodyMedium)
                            Text(
                                text = if (groq.selectedModelId.isNotBlank()) "Selected: ${groq.selectedModelId}" else "Test connection to load live models",
                                style = MaterialTheme.typography.bodySmall,
                                fontFamily = FontFamily.Monospace,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Switch(
                            checked = groq.enabled,
                            onCheckedChange = { viewModel.setGroqEnabled(it) }
                        )
                    }
                }

                if (groq.availableModels.isNotEmpty()) {
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = "Live Discovered Groq Models (${groq.availableModels.size}):",
                        style = MaterialTheme.typography.labelLarge
                    )
                    Spacer(Modifier.height(6.dp))
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        groq.availableModels.take(8).forEach { model ->
                            val selected = groq.selectedModelId == model.id
                            FilterChip(
                                selected = selected,
                                onClick = { viewModel.selectGroqModel(model.id) },
                                label = {
                                    Column {
                                        Text(
                                            text = model.id,
                                            style = MaterialTheme.typography.bodySmall,
                                            fontFamily = FontFamily.Monospace,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = buildString {
                                                append("ctx ${model.contextWindow / 1024}k")
                                                if (model.supportsTools) append(" · Tools")
                                                if (model.supportsReasoning) append(" · Reasoning")
                                                if (model.supportsVision) append(" · Vision")
                                            },
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                },
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }
                }

                groq.lastError?.let { err ->
                    Spacer(Modifier.height(8.dp))
                    Text(err, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }

                if (groq.apiKeyConfigured) {
                    Spacer(Modifier.height(10.dp))
                    SecondaryActionButton(
                        text = "Delete Saved Groq API Key",
                        icon = Icons.Rounded.Delete,
                        onClick = { viewModel.deleteGroqApiKey() },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }

        // 2. Appearance (Light / Dark / System)
        item {
            SectionHeader(title = "Appearance", subtitle = "Supports light and dark studio environments")
            Spacer(Modifier.height(8.dp))
            StudioSurfaceCard(padding = layout.cardPadding) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    StudioThemeMode.entries.forEach { mode ->
                        FilterChip(
                            selected = ui.themeMode == mode,
                            onClick = { viewModel.setThemeMode(mode) },
                            label = { Text(mode.name.lowercase().replaceFirstChar { it.uppercase() }) },
                            leadingIcon = {
                                Icon(
                                    imageVector = when (mode) {
                                        StudioThemeMode.DARK -> Icons.Rounded.DarkMode
                                        StudioThemeMode.LIGHT -> Icons.Rounded.LightMode
                                        StudioThemeMode.SYSTEM -> Icons.Rounded.Tune
                                    },
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                            },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }

        // 3. Device Compatibility, Local Model Storage & Performance Management
        item {
            SectionHeader(
                title = "Device Health & Local Model Storage",
                subtitle = "Real Android hardware inspection & persistent storage controls",
                actionLabel = "Refresh",
                onAction = { viewModel.refreshDeviceAndStorage() }
            )
            Spacer(Modifier.height(8.dp))
            StudioSurfaceCard(padding = layout.cardPadding) {
                StatusIndicatorLabel(
                    label = "Memory Pressure: ${health?.memoryPressure ?: "Inspecting"}",
                    tone = when (health?.memoryPressure) {
                        "Healthy" -> SemanticTone.SUCCESS
                        "Moderate" -> SemanticTone.WARNING
                        else -> SemanticTone.ERROR
                    }
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = "RAM: ${health?.availableRamMb ?: 0} MB free / ${health?.totalRamMb ?: 0} MB total",
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace
                )
                Text(
                    text = "Storage: ${health?.freeStorageMb ?: 0} MB free · Workspace used: ${ui.usedStorageMb} MB",
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace
                )
                Text(
                    text = "CPU: ${health?.cpuCores ?: 0} cores · Primary ABI: ${health?.primaryAbi ?: "unknown"}",
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace
                )
                Text(
                    text = "GPU: ${health?.glesVersion ?: "Inspecting"} · 3D Tier: ${health?.recommendedQualityTier ?: "Medium"}",
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace
                )
                Text(
                    text = "Native llama.cpp JNI: ${if (nativeReady) "Compiled & Loaded (arm64-v8a)" else "Not Bundled"}",
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace
                )
                Text(
                    text = "Local GGUF Lifecycle: ${modelState.lifecycleState.label} (${modelState.downloadedBytes / (1024 * 1024)} MB)",
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace
                )
                health?.recommendation?.let { rec ->
                    Spacer(Modifier.height(8.dp))
                    Text(rec, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }

                Spacer(Modifier.height(12.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    SecondaryActionButton(
                        text = "Free LLM RAM",
                        icon = Icons.Rounded.Memory,
                        onClick = { viewModel.releaseNativeMemory() },
                        modifier = Modifier.weight(1f)
                    )
                    SecondaryActionButton(
                        text = "Repair Manifest",
                        icon = Icons.Rounded.Refresh,
                        onClick = { viewModel.repairActiveProjectManifest() },
                        modifier = Modifier.weight(1f)
                    )
                }
                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    SecondaryActionButton(
                        text = "Clear Partials",
                        icon = Icons.Rounded.CleaningServices,
                        onClick = { viewModel.clearPartialDownloads() },
                        modifier = Modifier.weight(1f)
                    )
                    SecondaryActionButton(
                        text = "Delete Local Model",
                        icon = Icons.Rounded.Delete,
                        enabled = modelState.downloadedBytes > 0L || modelState.modelFilePath.isNotBlank(),
                        onClick = { viewModel.deleteLocalAiModel() },
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }

        // 4. GitHub Actions Remote APK Build Configuration
        item {
            SectionHeader(
                title = "GitHub Actions APK Builder",
                subtitle = "Real cloud Android SDK/NDK/Gradle pipeline when building APKs from mobile"
            )
            Spacer(Modifier.height(8.dp))
            StudioSurfaceCard(padding = layout.cardPadding) {
                OutlinedTextField(
                    value = ghOwner,
                    onValueChange = { ghOwner = it },
                    label = { Text("GitHub Owner / Organization") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = ghRepo,
                    onValueChange = { ghRepo = it },
                    label = { Text("Repository Name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = ghBranch,
                        onValueChange = { ghBranch = it },
                        label = { Text("Branch") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = ghWorkflow,
                        onValueChange = { ghWorkflow = it },
                        label = { Text("Workflow File") },
                        singleLine = true,
                        modifier = Modifier.weight(1.4f)
                    )
                }
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = ghToken,
                    onValueChange = { ghToken = it },
                    label = { Text(if (ui.gitHubConfig.tokenConfigured) "Personal Access Token (Saved — enter to update)" else "GitHub Personal Access Token (actions:write)") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(12.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    PrimaryActionButton(
                        text = "Save CI Config",
                        icon = Icons.Rounded.Save,
                        onClick = {
                            viewModel.saveGitHubConfig(
                                owner = ghOwner,
                                repo = ghRepo,
                                branch = ghBranch,
                                workflowFile = ghWorkflow,
                                token = ghToken.takeIf { it.isNotBlank() }
                            )
                            ghToken = ""
                        },
                        modifier = Modifier.weight(1f)
                    )
                    SecondaryActionButton(
                        text = "Check Run",
                        icon = Icons.Rounded.Visibility,
                        onClick = { viewModel.checkLatestCiRun() }
                    )
                }

                ui.latestWorkflowRun?.let { run ->
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = "Latest Run #${run.runId}: ${run.status} (${run.conclusion ?: "in progress"})\n${run.htmlUrl}",
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace
                    )
                }
            }
        }
    }
}
