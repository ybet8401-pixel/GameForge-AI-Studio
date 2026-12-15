package com.gameforge.studio.core

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import com.gameforge.studio.data.ProjectFileRecord
import com.gameforge.studio.data.ProjectVersionSnapshot
import com.gameforge.studio.data.ValidationReport
import java.io.File

/**
 * Backward-compatible facade over the unified WorkspaceManager + ProjectHistoryManager.
 * Guarantees zero path divergence between legacy callers, unit tests, PreviewManager, and BuildManager.
 */
class GodotWorkspaceManager(private val context: Context) {
    val workspaceManager: WorkspaceManager = WorkspaceManager(context)
    private val historyManager: ProjectHistoryManager = ProjectHistoryManager(workspaceManager)

    fun getProjectsRoot(): File = workspaceManager.getWorkspaceRoot()

    fun getProjectDir(projectId: String): File = workspaceManager.getProjectDir(projectId)

    fun writeProjectFile(projectId: String, relativePath: String, content: String): ProjectFileRecord =
        workspaceManager.writeFile(projectId, relativePath, content)

    fun listProjectFiles(projectId: String): List<ProjectFileRecord> =
        workspaceManager.listProjectEntries(projectId, includeDirectories = false)

    fun readProjectFile(projectId: String, relativePath: String): String =
        workspaceManager.readFile(projectId, relativePath)

    fun createVersionSnapshot(projectId: String, prompt: String, changedFiles: List<String>): ProjectVersionSnapshot =
        historyManager.createSnapshot(projectId, prompt, changedFiles)

    fun restoreVersion(projectId: String, versionId: String): Boolean =
        historyManager.rollbackToSnapshot(projectId, versionId)

    fun validateProject(projectId: String): ValidationReport =
        workspaceManager.validateProject(projectId)

    fun launchInGodotAndroidRuntime(projectId: String): Result<Unit> {
        val godotProjectFile = workspaceManager.resolveProjectGodotFile(projectId)
            ?: return Result.failure(IllegalStateException("project.godot not found in workspace (${getProjectDir(projectId).absolutePath})."))
        val pm = context.packageManager
        val launchIntent = pm.getLaunchIntentForPackage(GodotManager.GODOT_ANDROID_PACKAGE)
            ?: return Result.failure(IllegalStateException("Godot Android Runtime (${GodotManager.GODOT_ANDROID_PACKAGE}) is not installed on this device yet."))

        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", godotProjectFile)
        launchIntent.action = Intent.ACTION_VIEW
        launchIntent.setDataAndType(uri, "application/octet-stream")
        launchIntent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(launchIntent)
        return Result.success(Unit)
    }

    companion object {
        fun validateGodotDirectory(root: File): ValidationReport =
            WorkspaceManager.validateGodotDirectory(root)
    }
}
