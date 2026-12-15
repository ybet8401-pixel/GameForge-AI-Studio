package com.gameforge.studio.core

import com.gameforge.studio.data.ValidationReport
import java.io.File

data class RecoveryActionResult(
    val recovered: Boolean,
    val message: String,
    val repairedFiles: List<String> = emptyList()
)

/**
 * Diagnoses and recovers from real workspace, manifest, and runtime failures:
 * - Missing or damaged project.godot
 * - Broken res:// main_scene reference
 * - Stale partial download files
 * - Low memory recovery (unloading native llama.cpp context)
 */
class ErrorRecoveryManager(
    private val workspaceManager: WorkspaceManager,
    private val inferenceEngine: LlamaInferenceEngine
) {

    fun repairProjectManifestIfNeeded(projectId: String, projectName: String): RecoveryActionResult {
        val root = workspaceManager.getProjectDir(projectId, createIfMissing = true)
        val godotFile = workspaceManager.resolveProjectGodotFile(projectId)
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
        return if (validation.passed) {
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
    }

    fun releaseNativeMemoryForSafety(): RecoveryActionResult {
        inferenceEngine.unload()
        System.gc()
        return RecoveryActionResult(
            recovered = true,
            message = "Unloaded local llama.cpp context to reclaim RAM."
        )
    }

    fun clearCorruptedPartialDownloads(): RecoveryActionResult {
        var removed = 0
        listOf(workspaceManager.getModelsRoot(), workspaceManager.getEnginesRoot()).forEach { dir ->
            dir.walkTopDown().filter { it.isFile && it.name.endsWith(".part") }.forEach { part ->
                if (part.delete()) removed++
            }
        }
        return RecoveryActionResult(
            recovered = true,
            message = if (removed > 0) "Cleared $removed partial download file(s)." else "No partial download artifacts found."
        )
    }
}
