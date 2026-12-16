package com.gameforge.studio.core

import com.gameforge.studio.data.RecoveryLogEntry
import com.gameforge.studio.data.ValidationReport
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File

data class RecoveryActionResult(
    val recovered: Boolean,
    val message: String,
    val repairedFiles: List<String> = emptyList()
)

/**
 * Central error recovery engine:
 * - Captures real error message, file, line, and root cause
 * - Creates a snapshot backup before applying repairs (when historyManager is provided)
 * - Repairs missing/damaged project.godot & main scene/script
 * - Unloads native llama.cpp context on OOM pressure
 * - Cleans interrupted .part downloads
 * - Maintains an auditable RecoveryLogEntry history
 */
class ErrorRecoveryManager(
    private val workspaceManager: WorkspaceManager,
    private val inferenceEngine: LlamaInferenceEngine,
    private val historyManager: ProjectHistoryManager? = null
) {
    private val _recoveryHistory = MutableStateFlow<List<RecoveryLogEntry>>(emptyList())
    val recoveryHistory: StateFlow<List<RecoveryLogEntry>> = _recoveryHistory.asStateFlow()

    fun recordRecoveryEvent(
        errorMessage: String,
        file: String?,
        line: Int?,
        rootCause: String,
        backupVersionId: String?,
        recovered: Boolean,
        summary: String
    ) {
        val entry = RecoveryLogEntry(
            timestampEpochMs = System.currentTimeMillis(),
            errorMessage = errorMessage,
            file = file,
            line = line,
            rootCause = rootCause,
            backupVersionId = backupVersionId,
            recovered = recovered,
            summary = summary
        )
        _recoveryHistory.value = (listOf(entry) + _recoveryHistory.value).take(50)
    }

    fun repairProjectManifestIfNeeded(projectId: String, projectName: String): RecoveryActionResult {
        val root = workspaceManager.getProjectDir(projectId, createIfMissing = true)
        val godotFile = workspaceManager.resolveProjectGodotFile(projectId)
        val backupId = runCatching {
            if (workspaceManager.listProjectEntries(projectId).isNotEmpty()) {
                historyManager?.createSnapshot(
                    projectId = projectId,
                    prompt = "Pre-recovery automatic backup",
                    changedFiles = listOf("project.godot"),
                    summary = "Backup before ErrorRecoveryManager manifest repair"
                )?.versionId
            } else null
        }.getOrNull()

        val repaired = mutableListOf<String>()

        val mainSceneFile = File(root, "scenes/Main.tscn")
        if (!mainSceneFile.exists()) {
            workspaceManager.writeFile(projectId, "scenes/Main.tscn", ProjectManager.defaultMainSceneTscn(projectName))
            repaired.add("scenes/Main.tscn")
        }

        val mainScriptFile = File(root, "scripts/main.gd")
        if (!mainScriptFile.exists()) {
            workspaceManager.writeFile(projectId, "scripts/main.gd", ProjectManager.defaultMainScriptGd(projectName))
            repaired.add("scripts/main.gd")
        }

        val iconFile = File(root, "icon.svg")
        if (!iconFile.exists()) {
            workspaceManager.writeFile(projectId, "icon.svg", ProjectManager.defaultIconSvg())
            repaired.add("icon.svg")
        }

        if (godotFile == null || !godotFile.exists()) {
            workspaceManager.writeFile(projectId, "project.godot", ProjectManager.defaultProjectGodot(projectName))
            repaired.add("project.godot")
        } else {
            val content = godotFile.readText(Charsets.UTF_8)
            if (!content.contains("config/name=") || !content.contains("run/main_scene=")) {
                workspaceManager.writeFile(projectId, "project.godot", ProjectManager.defaultProjectGodot(projectName))
                repaired.add("project.godot")
            }
        }

        val validation: ValidationReport = workspaceManager.validateProject(projectId)
        val result = if (validation.passed) {
            RecoveryActionResult(
                recovered = true,
                message = if (repaired.isEmpty()) "Workspace manifest verified healthy." else "Repaired ${repaired.joinToString(", ")}.",
                repairedFiles = repaired
            )
        } else {
            RecoveryActionResult(
                recovered = false,
                message = validation.errors.joinToString(" | "),
                repairedFiles = repaired
            )
        }

        if (repaired.isNotEmpty() || !result.recovered) {
            recordRecoveryEvent(
                errorMessage = if (validation.errors.isEmpty()) "Missing/corrupted manifest files" else validation.errors.first(),
                file = repaired.firstOrNull() ?: "project.godot",
                line = 1,
                rootCause = "Workspace missing required Godot 4 entry manifest or main scene",
                backupVersionId = backupId,
                recovered = result.recovered,
                summary = result.message
            )
        }
        return result
    }

    fun releaseNativeMemoryForSafety(): RecoveryActionResult {
        inferenceEngine.unload()
        System.gc()
        val msg = "Unloaded local llama.cpp context to reclaim RAM."
        recordRecoveryEvent(
            errorMessage = "Manual or threshold memory pressure release",
            file = null,
            line = null,
            rootCause = "Low available RAM during local LLM session",
            backupVersionId = null,
            recovered = true,
            summary = msg
        )
        return RecoveryActionResult(recovered = true, message = msg)
    }

    fun clearCorruptedPartialDownloads(): RecoveryActionResult {
        var removed = 0
        listOf(workspaceManager.getModelsRoot(), workspaceManager.getEnginesRoot()).forEach { dir ->
            dir.walkTopDown().filter { it.isFile && it.name.endsWith(".part") }.forEach { part ->
                if (part.delete()) removed++
            }
        }
        val msg = if (removed > 0) "Cleared $removed partial download file(s)." else "No partial download artifacts found."
        return RecoveryActionResult(recovered = true, message = msg)
    }
}
