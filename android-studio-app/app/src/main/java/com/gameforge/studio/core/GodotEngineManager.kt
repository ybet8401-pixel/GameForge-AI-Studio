package com.gameforge.studio.core

import com.gameforge.studio.data.GameEngineInfo
import com.gameforge.studio.data.GodotEnvironmentStatus
import com.gameforge.studio.data.GodotExecutionResult
import kotlinx.coroutines.flow.StateFlow
import java.io.File

/**
 * High-level coordinator combining official Godot release discovery, APK/Export Templates download,
 * real installation verification, and GodotExecutionBridge diagnostics/execution.
 */
class GodotEngineManager(
    val godotManager: GodotManager,
    val executionBridge: GodotExecutionBridge,
    private val workspaceManager: WorkspaceManager
) {
    val status: StateFlow<GodotEnvironmentStatus> = godotManager.status
    val engineLogs: StateFlow<List<String>> = executionBridge.engineLogs

    fun inspectStatus(latestVersion: String? = null): GodotEnvironmentStatus =
        godotManager.refreshLocalInstallationStatus(latestVersion)

    suspend fun downloadEditor(info: GameEngineInfo): Result<File> =
        godotManager.downloadGodotAndroidEditor(info)

    suspend fun downloadTemplates(info: GameEngineInfo): Result<File> =
        godotManager.downloadExportTemplates(info)

    fun installCachedEditorApk(apkFile: File): Result<Unit> =
        godotManager.launchGodotApkInstaller(apkFile)

    fun validateProject(projectId: String): GodotExecutionResult {
        val godotFile = workspaceManager.resolveProjectGodotFile(projectId)
        val root = godotFile?.parentFile ?: workspaceManager.getProjectDir(projectId, createIfMissing = false)
        return executionBridge.validateProjectDeep(root)
    }

    fun runProject(projectId: String): GodotExecutionResult =
        executionBridge.launchProjectInGodotAndroid(projectId)

    fun readLogs(maxLines: Int = 50): List<String> =
        executionBridge.readRecentLogs(maxLines)
}
