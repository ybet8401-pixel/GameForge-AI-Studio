package com.gameforge.studio.core

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import com.gameforge.studio.data.PreviewSessionState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File

/**
 * Unified real Godot Preview Manager sharing WorkspaceManager paths with ProjectManager and BuildManager.
 * Never shows "Running" unless project.godot exists, validates cleanly, and Godot Android Runtime launch succeeds.
 */
class PreviewManager(
    private val context: Context,
    private val workspaceManager: WorkspaceManager,
    private val projectManager: ProjectManager,
    private val godotManager: GodotManager
) {
    private val _session = MutableStateFlow(PreviewSessionState())
    val session: StateFlow<PreviewSessionState> = _session.asStateFlow()

    fun inspectProjectForPreview(projectId: String): PreviewSessionState {
        val meta = projectManager.loadProjectMetadata(projectId)
        val godotFile = workspaceManager.resolveProjectGodotFile(projectId)
        val godotStatus = godotManager.refreshLocalInstallationStatus()
        val validation = workspaceManager.validateProject(projectId)

        val logs = mutableListOf<String>()
        logs.add("[Workspace] Root: ${workspaceManager.getProjectDir(projectId, createIfMissing = false).absolutePath}")
        if (godotFile != null) {
            logs.add("[Manifest] Verified project.godot at ${godotFile.absolutePath}")
        } else {
            logs.add("[Error] project.godot not found in workspace. Use 'Repair Manifest' or create a project first.")
        }
        logs.add(
            if (godotStatus.editorPackageInstalled)
                "[Runtime] Godot Android Editor detected (${godotStatus.installedPackageVersion})."
            else
                "[Runtime] Godot Android Editor (${GodotManager.GODOT_ANDROID_PACKAGE}) not installed on device."
        )
        if (!validation.passed) {
            validation.errors.forEach { logs.add("[Validation Error] $it") }
        }

        val state = PreviewSessionState(
            projectId = projectId,
            projectName = meta?.name ?: projectId,
            engineVersion = godotStatus.installedPackageVersion ?: godotStatus.detectedVersion,
            status = if (godotFile != null && validation.passed) "Ready" else "Error",
            isRunning = false,
            isFullscreen = _session.value.isFullscreen,
            projectGodotExists = godotFile != null,
            mainScenePath = meta?.mainScene ?: "res://scenes/Main.tscn",
            godotInstalled = godotStatus.editorPackageInstalled,
            logs = logs,
            error = when {
                godotFile == null -> "project.godot not found in workspace."
                !validation.passed -> validation.errors.firstOrNull()
                !godotStatus.editorPackageInstalled -> "Install Godot Android Editor from the Engines tab to run real 3D preview."
                else -> null
            }
        )
        _session.value = state
        return state
    }

    fun startPreview(projectId: String): Result<Unit> {
        val preflight = inspectProjectForPreview(projectId)
        val godotFile: File = workspaceManager.resolveProjectGodotFile(projectId)
            ?: return failPreview("project.godot not found in workspace (${workspaceManager.getProjectDir(projectId).absolutePath}).")

        val validation = workspaceManager.validateProject(projectId)
        if (!validation.passed) {
            return failPreview("Cannot launch preview: ${validation.errors.joinToString("; ")}")
        }

        val launchIntent = context.packageManager.getLaunchIntentForPackage(GodotManager.GODOT_ANDROID_PACKAGE)
            ?: return failPreview("Godot Android Runtime (${GodotManager.GODOT_ANDROID_PACKAGE}) is not installed. Download & install it from the Engines tab.")

        return runCatching {
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", godotFile)
            launchIntent.action = Intent.ACTION_VIEW
            launchIntent.setDataAndType(uri, "application/octet-stream")
            launchIntent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(launchIntent)
            _session.value = preflight.copy(
                status = "Running",
                isRunning = true,
                error = null,
                logs = preflight.logs + "[Launch] Handed off ${godotFile.name} via FileProvider URI to Godot Android Runtime."
            )
        }.onFailure { ex ->
            failPreview("Failed to open project in Godot Android Runtime: ${ex.message}")
        }
    }

    fun stopPreview() {
        _session.value = _session.value.copy(
            status = "Stopped",
            isRunning = false,
            logs = _session.value.logs + "[Session] Preview session stopped."
        )
    }

    fun restartPreview(projectId: String): Result<Unit> {
        stopPreview()
        return startPreview(projectId)
    }

    fun toggleFullscreen() {
        _session.value = _session.value.copy(isFullscreen = !_session.value.isFullscreen)
    }

    private fun failPreview(reason: String): Result<Unit> {
        _session.value = _session.value.copy(
            status = "Error",
            isRunning = false,
            error = reason,
            logs = _session.value.logs + "[Error] $reason"
        )
        return Result.failure(IllegalStateException(reason))
    }
}
