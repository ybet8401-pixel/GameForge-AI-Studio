package com.gameforge.studio.data

import kotlinx.serialization.Serializable

enum class StudioThemeMode { SYSTEM, LIGHT, DARK }

enum class StudioTab(val route: String, val label: String) {
    HOME("home", "Home"),
    PROJECTS("projects", "Projects"),
    AI_STUDIO("ai_studio", "AI Studio"),
    ENGINES("engines", "Engines"),
    SETTINGS("settings", "Settings")
}

@Serializable
data class AiModelSpec(
    val id: String = "Qwen/Qwen2.5-Coder-3B-Instruct-GGUF",
    val displayName: String = "Qwen2.5-Coder 3B Instruct (Q4_K_M)",
    val filename: String = "qwen2.5-coder-3b-instruct-q4_k_m.gguf",
    val license: String = "Apache-2.0",
    val downloadUrl: String = "https://huggingface.co/Qwen/Qwen2.5-Coder-3B-Instruct-GGUF/resolve/main/qwen2.5-coder-3b-instruct-q4_k_m.gguf",
    val expectedSizeBytes: Long = 2_099_135_616L,
    val expectedSha256: String = "",
    val minRamMb: Long = 3_200L,
    val recommendedRamMb: Long = 6_144L,
    val runtimeEngine: String = "llama.cpp (Android NDK arm64-v8a JNI)"
)

enum class ModelLifecycleState(val label: String) {
    NOT_DOWNLOADED("Not Downloaded"),
    DOWNLOADING("Downloading"),
    VERIFYING("Verifying SHA-256"),
    READY("Verified On Disk"),
    LOADING("Loading Model"),
    LOADED("Loaded & Ready"),
    ERROR("Error")
}

enum class ModelRuntimeState(val label: String) {
    MODEL_FILE_MISSING("Model File Missing"),
    MODEL_FILE_AVAILABLE("Model File Available"),
    MODEL_LOADING("Loading Model"),
    MODEL_LOADED("Model Loaded"),
    MODEL_UNLOADING("Unloading Model"),
    MODEL_ERROR("Model Error")
}

@Serializable
data class ModelDownloadState(
    val lifecycleState: ModelLifecycleState = ModelLifecycleState.NOT_DOWNLOADED,
    val runtimeState: ModelRuntimeState = ModelRuntimeState.MODEL_FILE_MISSING,
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val progress: Float = 0f,
    val status: String = "Not Downloaded",
    val downloading: Boolean = false,
    val paused: Boolean = false,
    val sha256Verified: Boolean = false,
    val verifiedSha256: String = "",
    val modelFilePath: String = "",
    val inferenceVerified: Boolean = false,
    val inferenceLatencyMs: Long = 0L,
    val inferenceSampleOutput: String = "",
    val memoryWarning: String? = null,
    val error: String? = null
) {
    val isReady: Boolean
        get() = sha256Verified && inferenceVerified && error == null
}

enum class EngineType { GODOT, UNITY, UNREAL }

enum class EngineInstallStatus(val label: String) {
    NOT_INSTALLED("Not Installed"),
    DOWNLOADING("Downloading"),
    VERIFYING("Verifying"),
    APK_READY_TO_INSTALL("APK Ready to Install"),
    READY("Engine Ready"),
    ERROR("Verification Error")
}

@Serializable
data class GameEngineInfo(
    val type: EngineType,
    val name: String,
    val stableVersion: String,
    val releaseDate: String,
    val downloadSizeBytes: Long,
    val androidEditorSupported: Boolean,
    val androidApkExportSupported: Boolean,
    val requirements: String,
    val exportToolsRequired: String,
    val primaryDownloadUrl: String? = null,
    val exportTemplatesUrl: String? = null,
    val exportTemplatesSizeBytes: Long = 0L,
    val installStatus: String = EngineInstallStatus.NOT_INSTALLED.label,
    val honestLimitationNote: String? = null
)

@Serializable
data class GodotEnvironmentStatus(
    val detectedVersion: String = "Not Resolved",
    val editorPackageInstalled: Boolean = false,
    val installedPackageVersion: String? = null,
    val editorApkCachedPath: String? = null,
    val apkPartialBytes: Long = 0L,
    val apkExpectedBytes: Long = 0L,
    val exportTemplatesInstalled: Boolean = false,
    val exportTemplatesPath: String? = null,
    val templatesVerifiedBytes: Long = 0L,
    val templatesPartialBytes: Long = 0L,
    val templatesExpectedBytes: Long = 0L,
    val downloadTarget: String = "",
    val downloadProgress: Float = 0f,
    val downloadStatus: String = "Not Verified",
    val isDownloading: Boolean = false,
    val error: String? = null
) {
    val isEngineReady: Boolean
        get() = editorPackageInstalled && error == null
}

enum class FileLifecycleStatus(val label: String) {
    CREATING("CREATING"),
    WRITING("WRITING"),
    MODIFYING("MODIFYING"),
    COMPLETED("COMPLETED"),
    ERROR("ERROR")
}

enum class AgentStage(val index: Int, val label: String) {
    PROMPT_ANALYSIS(1, "Prompt Analysis"),
    PROJECT_PLANNING(2, "Architecture & GDD"),
    WORLD_CREATION(3, "3D World & Lighting"),
    VEHICLES_CHARACTERS(4, "Vehicles, Characters & PBR"),
    CODE_GENERATION(5, "GDScript & Systems"),
    PROJECT_INTEGRATION(6, "Scene & Resource Integration"),
    TESTING(7, "Validation & Auto-Fix")
}

@Serializable
data class GameDesignPlan(
    val title: String = "",
    val genre: String = "3D Action / Driving",
    val gameplayLoop: String = "",
    val cameraMode: String = "Multi-Camera (Chase / Hood / Orbit)",
    val worldSetting: String = "",
    val vehicles: List<String> = emptyList(),
    val characters: List<String> = emptyList(),
    val physicsSystems: List<String> = emptyList(),
    val renderingFeatures: List<String> = emptyList(),
    val audioDesign: List<String> = emptyList(),
    val uiSystems: List<String> = emptyList(),
    val plannedFiles: List<String> = emptyList(),
    val performanceTarget: String = "Android Vulkan/GL3 30-60 FPS, LOD & compressed PBR"
)

@Serializable
data class GameProjectMetadata(
    val id: String,
    val name: String,
    val engineType: EngineType = EngineType.GODOT,
    val engineVersion: String = "4.8-stable",
    val genre: String = "3D Game",
    val description: String = "",
    val rootPath: String = "",
    val mainScene: String = "res://scenes/Main.tscn",
    val createdAtEpochMs: Long = 0L,
    val updatedAtEpochMs: Long = 0L,
    val fileCount: Int = 0,
    val isValid: Boolean = false
)

@Serializable
data class ProjectFileRecord(
    val relativePath: String,
    val status: String, // FileLifecycleStatus.name or legacy "done"
    val sizeBytes: Long,
    val updatedAtEpochMs: Long,
    val isDirectory: Boolean = false,
    val errorMessage: String? = null
) {
    val lifecycleStatus: FileLifecycleStatus
        get() = when (status.uppercase()) {
            "CREATING" -> FileLifecycleStatus.CREATING
            "WRITING" -> FileLifecycleStatus.WRITING
            "MODIFYING" -> FileLifecycleStatus.MODIFYING
            "ERROR" -> FileLifecycleStatus.ERROR
            else -> FileLifecycleStatus.COMPLETED
        }
}

@Serializable
data class ProjectVersionSnapshot(
    val versionId: String,
    val timestampEpochMs: Long,
    val prompt: String,
    val changedFiles: List<String>,
    val summary: String = ""
)

@Serializable
data class ValidationReport(
    val passed: Boolean,
    val checkedFiles: Int,
    val errors: List<String>,
    val warnings: List<String>
)

@Serializable
data class DeviceHealthReport(
    val totalRamMb: Long,
    val availableRamMb: Long,
    val freeStorageMb: Long,
    val totalStorageMb: Long,
    val cpuCores: Int,
    val primaryAbi: String,
    val supportsArm64: Boolean,
    val memoryPressure: String, // "Healthy" | "Moderate" | "Critical"
    val canRunLocalLlm: Boolean,
    val recommendation: String,
    val glesVersion: String = "Unknown",
    val recommendedQualityTier: String = "Medium"
)

@Serializable
data class PreviewSessionState(
    val projectId: String = "",
    val projectName: String = "",
    val engineVersion: String = "Not Installed",
    val status: String = "Idle", // "Idle" | "Validating" | "Running" | "Stopped" | "Error"
    val isRunning: Boolean = false,
    val isFullscreen: Boolean = false,
    val projectGodotExists: Boolean = false,
    val mainScenePath: String = "",
    val godotInstalled: Boolean = false,
    val logs: List<String> = emptyList(),
    val error: String? = null
)

@Serializable
data class ApkBuildArtifact(
    val gameName: String,
    val versionName: String,
    val apkPath: String?,
    val sizeBytes: Long,
    val builtAtIso: String,
    val targetAbis: List<String>,
    val buildMode: String, // "LOCAL_GODOT_ANDROID" | "GITHUB_ACTIONS_EXPORT"
    val statusMessage: String,
    val workflowRunUrl: String? = null
)

@Serializable
data class GitHubActionsConfig(
    val owner: String = "",
    val repo: String = "",
    val branch: String = "main",
    val workflowFile: String = "build-android-apk.yml",
    val tokenConfigured: Boolean = false
)

@Serializable
data class RecentActivityItem(
    val id: String,
    val title: String,
    val detail: String,
    val timestampEpochMs: Long,
    val category: String // "Project" | "AI" | "Engine" | "Build" | "System"
)

enum class GameCreationPhase(val index: Int, val label: String) {
    DEEP_PROMPT_ANALYSIS(1, "Deep Prompt Analysis"),
    GAME_DESIGN_DOCUMENT(2, "Game Design Document"),
    PROJECT_CREATION(3, "Project Creation"),
    WORLD_CREATION(4, "World Creation"),
    ASSET_CREATION(5, "Asset Creation"),
    PROGRAMMING(6, "Programming"),
    INTEGRATION(7, "Integration"),
    ENGINE_VALIDATION(8, "Engine Validation"),
    ERROR_CORRECTION(9, "Error Correction"),
    EXECUTION(10, "Execution"),
    APK_EXPORT(11, "APK Export")
}

@Serializable
data class AgentToolCall(
    val tool: String,
    val arguments: Map<String, String> = emptyMap()
)

@Serializable
data class AgentToolExecutionRecord(
    val tool: String,
    val success: Boolean,
    val summary: String,
    val output: String,
    val timestampEpochMs: Long
)

@Serializable
data class AssetMetadataRecord(
    val relativePath: String,
    val format: String,
    val category: String,
    val sizeBytes: Long,
    val sha256: String,
    val license: String,
    val verified: Boolean,
    val importedAtEpochMs: Long
)

@Serializable
data class GodotDiagnosticIssue(
    val file: String,
    val line: Int,
    val severity: String, // "ERROR" | "WARNING"
    val message: String
)

@Serializable
data class GodotExecutionResult(
    val executedLocally: Boolean,
    val mode: String, // "ANDROID_GODOT_EDITOR_HANDOFF" | "HEADLESS_GODOT_CLI" | "STATIC_ENGINE_VERIFIER"
    val passed: Boolean,
    val exitCode: Int,
    val logs: List<String>,
    val issues: List<GodotDiagnosticIssue> = emptyList()
)

@Serializable
data class RecoveryLogEntry(
    val timestampEpochMs: Long,
    val errorMessage: String,
    val file: String?,
    val line: Int?,
    val rootCause: String,
    val backupVersionId: String?,
    val recovered: Boolean,
    val summary: String
)

enum class TaskExecutionState(val label: String) {
    QUEUED("QUEUED"),
    RUNNING("RUNNING"),
    COMPLETED("COMPLETED"),
    FAILED("FAILED"),
    SKIPPED("SKIPPED"),
    BLOCKED("BLOCKED")
}

@Serializable
data class PhaseStatusRecord(
    val phase: GameCreationPhase,
    val state: TaskExecutionState = TaskExecutionState.QUEUED,
    val detail: String = "",
    val startedAtEpochMs: Long = 0L,
    val endedAtEpochMs: Long = 0L,
    val attempts: Int = 0
) {
    val elapsedMs: Long
        get() = if (startedAtEpochMs > 0L && endedAtEpochMs >= startedAtEpochMs) {
            endedAtEpochMs - startedAtEpochMs
        } else 0L
}

@Serializable
data class PhaseCheckpointRecord(
    val phase: String,
    val state: String,
    val detail: String = "",
    val startedAtEpochMs: Long = 0L,
    val endedAtEpochMs: Long = 0L,
    val attempts: Int = 0,
    val error: String? = null
)

@Serializable
data class TaskCheckpointState(
    val projectId: String,
    val originalPrompt: String,
    val mode: String = "NEW_GAME", // "NEW_GAME" | "INCREMENTAL_EDIT"
    val completedPhases: List<String> = emptyList(),
    val failedPhase: String? = null,
    val lastError: String? = null,
    val generatedFiles: List<String> = emptyList(),
    val phaseRecords: List<PhaseCheckpointRecord> = emptyList(),
    val isComplete: Boolean = false,
    val updatedAtEpochMs: Long = 0L
)

@Serializable
data class ConversationMessage(
    val id: String,
    val role: String, // "user" | "assistant" | "system" | "tool"
    val content: String,
    val timestampEpochMs: Long,
    val provider: String = "Local Qwen2.5-Coder"
)

@Serializable
data class GroqModelInfo(
    val id: String,
    val ownedBy: String = "",
    val contextWindow: Int = 8192,
    val supportsTools: Boolean = false,
    val supportsVision: Boolean = false,
    val supportsReasoning: Boolean = false
)

@Serializable
data class GroqConfig(
    val enabled: Boolean = false,
    val apiKeyConfigured: Boolean = false,
    val connectionVerified: Boolean = false,
    val selectedModelId: String = "",
    val availableModels: List<GroqModelInfo> = emptyList(),
    val lastVerifiedEpochMs: Long = 0L,
    val lastError: String? = null
)
