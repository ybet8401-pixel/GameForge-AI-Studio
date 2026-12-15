package com.gameforge.studio.core

import com.gameforge.studio.data.ProjectVersionSnapshot
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.util.UUID

/**
 * Manages real on-disk version snapshots and one-tap rollback inside `<project>/.history/`.
 */
class ProjectHistoryManager(private val workspaceManager: WorkspaceManager) {
    private val json = Json { prettyPrint = true; ignoreUnknownKeys = true }

    fun createSnapshot(
        projectId: String,
        prompt: String,
        changedFiles: List<String>,
        summary: String = ""
    ): ProjectVersionSnapshot {
        val root = workspaceManager.getProjectDir(projectId)
        val versionId = "v_${System.currentTimeMillis()}_${UUID.randomUUID().toString().take(6)}"
        val snapshotDir = File(root, "${WorkspaceManager.HISTORY_DIR_NAME}/$versionId").apply { mkdirs() }

        workspaceManager.listProjectEntries(projectId, includeDirectories = false).forEach { record ->
            val src = File(root, record.relativePath)
            if (src.exists() && src.isFile) {
                val dst = File(snapshotDir, record.relativePath)
                dst.parentFile?.mkdirs()
                src.copyTo(dst, overwrite = true)
            }
        }

        val snapshot = ProjectVersionSnapshot(
            versionId = versionId,
            timestampEpochMs = System.currentTimeMillis(),
            prompt = prompt,
            changedFiles = changedFiles,
            summary = summary.ifBlank { "${changedFiles.size} file(s) updated" }
        )

        val historyIndex = File(root, "${WorkspaceManager.HISTORY_DIR_NAME}/index.json")
        val existing = listSnapshots(projectId)
        historyIndex.parentFile?.mkdirs()
        historyIndex.writeText(json.encodeToString(listOf(snapshot) + existing), Charsets.UTF_8)
        return snapshot
    }

    fun listSnapshots(projectId: String): List<ProjectVersionSnapshot> {
        val root = workspaceManager.getProjectDir(projectId, createIfMissing = false)
        val historyIndex = File(root, "${WorkspaceManager.HISTORY_DIR_NAME}/index.json")
        if (!historyIndex.exists()) return emptyList()
        return runCatching {
            json.decodeFromString<List<ProjectVersionSnapshot>>(historyIndex.readText(Charsets.UTF_8))
        }.getOrDefault(emptyList())
    }

    fun rollbackToSnapshot(projectId: String, versionId: String): Boolean {
        val root = workspaceManager.getProjectDir(projectId, createIfMissing = false)
        val snapshotDir = File(root, "${WorkspaceManager.HISTORY_DIR_NAME}/$versionId")
        if (!snapshotDir.exists() || !snapshotDir.isDirectory) return false

        // Preserve .history while restoring all project files cleanly
        root.listFiles()
            ?.filter { it.name != WorkspaceManager.HISTORY_DIR_NAME }
            ?.forEach { it.deleteRecursively() }

        snapshotDir.walkTopDown().filter { it.isFile }.forEach { src ->
            val rel = src.relativeTo(snapshotDir).path
            val dst = File(root, rel)
            dst.parentFile?.mkdirs()
            src.copyTo(dst, overwrite = true)
        }
        return true
    }
}
