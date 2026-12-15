package com.gameforge.studio.data

import kotlinx.serialization.Serializable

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
    val runtimeEngine: String = "llama.cpp (Android NDK JNI)"
)

@Serializable
data class ModelDownloadState(
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val progress: Float = 0f,
    val status: String = "Idle",
    val sha256Verified: Boolean = false,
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
    val installStatus: String = "Not Installed",
    val honestLimitationNote: String? = null
)

enum class AgentStage(val label: String) {
    PROMPT_ANALYSIS("Prompt Analysis"),
    PROJECT_PLANNING("Project Planning"),
    ASSET_PLANNING("Asset Planning"),
    CODE_GENERATION("Code Generation"),
    PROJECT_INTEGRATION("Project Integration"),
    TESTING("Testing"),
    FINAL_BUILD("Final Build")
}

@Serializable
data class ProjectFileRecord(
    val relativePath: String,
    val status: String, // "creating" | "done" | "modified" | "error"
    val sizeBytes: Long,
    val updatedAtEpochMs: Long
)

@Serializable
data class ProjectVersionSnapshot(
    val versionId: String,
    val timestampEpochMs: Long,
    val prompt: String,
    val changedFiles: List<String>
)

@Serializable
data class ValidationReport(
    val passed: Boolean,
    val checkedFiles: Int,
    val errors: List<String>,
    val warnings: List<String>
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
    val statusMessage: String
)
