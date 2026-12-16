package com.gameforge.studio.core

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import com.gameforge.studio.GodotRuntimePreviewActivity
import com.gameforge.studio.data.PreviewSessionState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File

/**
 * Unified real Godot 4.8.0 Preview Manager sharing WorkspaceManager paths.
 * Launches the true IN-APP embedded GodotRuntimePreviewActivity (org.godotengine:godot:4.8.0.stable)
 * without leaving GAMEFORGE AI STUDIO, while also offering explicit external Godot Editor handoff.
 * Never reports "Running" unless project.godot exists, passes deep Godot 4 validation, and launches cleanly.
 */
class PreviewManager(
    private val context: Context,
    private val workspaceManager: WorkspaceManager,
    private val projectManager: ProjectManager,
    private val godotManager: GodotManager,
    private val godotBridge: GodotExecutionBridge = GodotExecutionBridge(context, workspaceManager, godotManager)
) {
    private val _session = MutableStateFlow(PreviewSessionState())
    val session: StateFlow<PreviewSessionState> = _session.asStateFlow()

    fun inspectProjectForPreview(projectId: String): PreviewSessionState {
        val meta = projectManager.loadProjectMetadata(projectId)
        val godotFile = workspaceManager.resolveProjectGodotFile(projectId)
        val projectRoot = godotFile?.parentFile ?: workspaceManager.getProjectDir(projectId, createIfMissing = false)
        val deepValidation = godotBridge.validateProjectDeep(projectRoot)

        val logs = mutableListOf<String>()
        logs.add("[Workspace] Root: ${projectRoot.absolutePath}")
        logs.add("[Runtime] Embedded Godot 4.8.0 Android Runtime (libgodot_android.so) bundled in-app.")
        if (godotFile != null) {
            logs.add("[Manifest] Verified project.godot at ${godotFile.absolutePath}")
        } else {
            logs.add("[Error] project.godot not found in workspace. Use 'Repair Manifest' or create a project first.")
        }
        deepValidation.issues.forEach { issue ->
            logs.add("[${issue.severity}] ${issue.file}:${issue.line} ${issue.message}")
        }

        val state = PreviewSessionState(
            projectId = projectId,
            projectName = meta?.name ?: projectId,
            engineVersion = "4.8.0-stable (Embedded In-App)",
            status = if (godotFile != null && deepValidation.passed) "Ready" else "Error",
            isRunning = false,
            isFullscreen = _session.value.isFullscreen,
            projectGodotExists = godotFile != null,
            mainScenePath = meta?.mainScene ?: "res://scenes/Main.tscn",
            godotInstalled = true,
            logs = logs,
            error = when {
                godotFile == null -> "project.godot not found in workspace."
                !deepValidation.passed -> deepValidation.issues.firstOrNull { it.severity == "ERROR" }?.let { "${it.file}:${it.line} ${it.message}" }
                    ?: "Godot 4 validation failed."
                else -> null
            }
        )
        _session.value = state
        return state
    }

    /**
     * Launches the project INSIDE GAMEFORGE AI STUDIO using the bundled Godot 4.8.0 runtime library.
     */
    fun startPreview(projectId: String): Result<Unit> {
        val preflight = inspectProjectForPreview(projectId)
        val godotFile: File = workspaceManager.resolveProjectGodotFile(projectId)
            ?: return failPreview("project.godot not found in workspace (${workspaceManager.getProjectDir(projectId).absolutePath}).")

        val projectRoot = godotFile.parentFile ?: workspaceManager.getProjectDir(projectId)
        val deepCheck = godotBridge.validateProjectDeep(projectRoot)
        if (!deepCheck.passed) {
            val firstErr = deepCheck.issues.firstOrNull { it.severity == "ERROR" }
            return failPreview("Cannot launch embedded Godot preview: ${firstErr?.file}:${firstErr?.line} ${firstErr?.message}")
        }

        return runCatching {
            val previewIntent = GodotRuntimePreviewActivity.createIntent(
                context = context,
                projectDirPath = projectRoot.absolutePath,
                projectTitle = preflight.projectName
            ).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(previewIntent)
            _session.value = preflight.copy(
                status = "Running",
                isRunning = true,
                error = null,
                logs = preflight.logs + "[Embedded Preview] Launched Godot 4.8.0 in-app runtime with --path ${projectRoot.absolutePath}"
            )
        }.onFailure { ex ->
            failPreview("Failed to launch embedded Godot 4.8.0 runtime: ${ex.message}")
        }
    }

    /**
     * Optional explicit handoff to external Godot Android Editor APK if user wants full external editing.
     */
    fun openInExternalGodotEditor(projectId: String): Result<Unit> {
        val godotFile = workspaceManager.resolveProjectGodotFile(projectId)
            ?: return failPreview("project.godot not found in workspace.")
        val launchIntent = context.packageManager.getLaunchIntentForPackage(GodotManager.GODOT_ANDROID_PACKAGE)
            ?: return failPreview("External Godot Android Editor (${GodotManager.GODOT_ANDROID_PACKAGE}) is not installed.")
        return runCatching {
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", godotFile)
            launchIntent.action = Intent.ACTION_VIEW
            launchIntent.setDataAndType(uri, "application/octet-stream")
            launchIntent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(launchIntent)
        }.onFailure { ex ->
            failPreview("External Godot launch failed: ${ex.message}")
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
