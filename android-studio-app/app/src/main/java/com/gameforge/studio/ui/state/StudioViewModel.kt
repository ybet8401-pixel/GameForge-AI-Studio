package com.gameforge.studio.ui.state

import android.content.Context
import android.net.Uri
import com.gameforge.studio.core.*
import com.gameforge.studio.data.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File
import java.util.UUID

data class StudioUiState(
    val themeMode: StudioThemeMode = StudioThemeMode.SYSTEM,
    val projects: List<GameProjectMetadata> = emptyList(),
    val activeProject: GameProjectMetadata? = null,
    val activeFiles: List<ProjectFileRecord> = emptyList(),
    val activeValidation: ValidationReport? = null,
    val snapshots: List<ProjectVersionSnapshot> = emptyList(),
    val deviceHealth: DeviceHealthReport? = null,
    val usedStorageMb: Long = 0L,
    val gitHubConfig: GitHubActionsConfig = GitHubActionsConfig(),
    val latestWorkflowRun: WorkflowRunStatus? = null,
    val buildRunning: Boolean = false,
    val buildLogs: List<String> = emptyList(),
    val buildArtifact: ApkBuildArtifact? = null,
    val activities: List<RecentActivityItem> = emptyList(),
    val selectedEditorPath: String = "",
    val editorContent: String = "",
    val editorDirty: Boolean = false,
    val editorCanUndo: Boolean = false,
    val editorCanRedo: Boolean = false,
    val bannerMessage: String? = null
)

/**
 * Central StateFlow coordinator wiring all modular GAMEFORGE AI STUDIO managers cleanly.
 */
class StudioViewModel(appContext: Context) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val prefs = appContext.getSharedPreferences("gameforge_studio_prefs", Context.MODE_PRIVATE)

    val workspaceManager = WorkspaceManager(appContext)
    val deviceCompatibilityManager = DeviceCompatibilityManager(appContext)
    val historyManager = ProjectHistoryManager(workspaceManager)
    val projectManager = ProjectManager(workspaceManager, historyManager)

    private val nativeLlamaEngine = LlamaInferenceEngine()
    val aiInferenceEngine = AIInferenceEngine(nativeLlamaEngine, deviceCompatibilityManager)
    private val modelDownloadManager = ModelDownloadManager(appContext, nativeLlamaEngine)
    val aiModelManager = AIModelManager(modelDownloadManager, deviceCompatibilityManager)

    val assetManager = AssetManager(workspaceManager)
    val godotManager = GodotManager(appContext, workspaceManager)
    val godotExecutionBridge = GodotExecutionBridge(appContext, workspaceManager, godotManager)
    val godotEngineManager = GodotEngineManager(godotManager, godotExecutionBridge, workspaceManager)
    private val engineDiscoveryService = EngineDiscoveryService()
    val engineManager = EngineManager(engineDiscoveryService, godotManager)

    val errorRecoveryManager = ErrorRecoveryManager(workspaceManager, nativeLlamaEngine, historyManager)
    val gameDevelopmentAgent = GameDevelopmentAgent(
        inferenceEngine = aiInferenceEngine,
        workspaceManager = workspaceManager,
        projectManager = projectManager,
        historyManager = historyManager,
        errorRecoveryManager = errorRecoveryManager,
        assetManager = assetManager,
        godotBridge = godotExecutionBridge
    )
    val previewManager = PreviewManager(appContext, workspaceManager, projectManager, godotManager)
    val gitHubActionsManager = GitHubActionsManager(appContext)
    val buildManager = BuildManager(appContext, workspaceManager, godotManager, gitHubActionsManager)

    val modelState: StateFlow<ModelDownloadState> = aiModelManager.state
    val modelSpec: StateFlow<AiModelSpec> = aiModelManager.spec
    val engines: StateFlow<List<GameEngineInfo>> = engineManager.engines
    val enginesLoading: StateFlow<Boolean> = engineManager.loading
    val enginesError: StateFlow<String?> = engineManager.error
    val godotStatus: StateFlow<GodotEnvironmentStatus> = engineManager.godotStatus
    val agentMonitor: StateFlow<AgentMonitorState> = gameDevelopmentAgent.monitor
    val previewSession: StateFlow<PreviewSessionState> = previewManager.session

    private val _uiState = MutableStateFlow(StudioUiState(themeMode = loadSavedThemeMode()))
    val uiState: StateFlow<StudioUiState> = _uiState.asStateFlow()

    private val appContextRef: Context = appContext
    private var activeAgentJob: Job? = null
    private val editorUndoStack = ArrayDeque<String>()
    private val editorRedoStack = ArrayDeque<String>()

    init {
        initializeWorkspace()
    }

    private fun loadSavedThemeMode(): StudioThemeMode {
        val raw = prefs.getString("theme_mode", StudioThemeMode.SYSTEM.name)
        return runCatching { StudioThemeMode.valueOf(raw ?: StudioThemeMode.SYSTEM.name) }
            .getOrDefault(StudioThemeMode.SYSTEM)
    }

    fun setThemeMode(mode: StudioThemeMode) {
        prefs.edit().putString("theme_mode", mode.name).apply()
        _uiState.value = _uiState.value.copy(themeMode = mode)
    }

    fun clearBanner() {
        _uiState.value = _uiState.value.copy(bannerMessage = null)
    }

    private fun recordActivity(title: String, detail: String, category: String) {
        val item = RecentActivityItem(
            id = UUID.randomUUID().toString(),
            title = title,
            detail = detail,
            timestampEpochMs = System.currentTimeMillis(),
            category = category
        )
        _uiState.value = _uiState.value.copy(
            activities = (listOf(item) + _uiState.value.activities).take(20)
        )
    }

    fun initializeWorkspace() {
        val defaultProject = projectManager.ensureDefaultProjectExists()
        refreshAllState(preferredProjectId = defaultProject.id)
        scope.launch {
            engineManager.refreshEngines()
            aiModelManager.refreshMetadataAndLocalStatus()
            refreshDeviceAndStorage()
        }
    }

    fun refreshDeviceAndStorage() {
        val health = deviceCompatibilityManager.inspectDevice()
        val usedMb = workspaceManager.computeWorkspaceUsedBytes() / (1024L * 1024L)
        godotManager.refreshLocalInstallationStatus()
        _uiState.value = _uiState.value.copy(
            deviceHealth = health,
            usedStorageMb = usedMb,
            gitHubConfig = gitHubActionsManager.loadConfig()
        )
    }

    fun refreshAllState(preferredProjectId: String? = null) {
        val projects = projectManager.listProjects()
        val targetId = preferredProjectId
            ?: _uiState.value.activeProject?.id?.takeIf { id -> projects.any { it.id == id } }
            ?: projects.firstOrNull()?.id

        val active = targetId?.let { id -> projects.firstOrNull { it.id == id } }
        val files = if (active != null) workspaceManager.listProjectEntries(active.id, includeDirectories = true) else emptyList()
        val validation = if (active != null) workspaceManager.validateProject(active.id) else null
        val snapshots = if (active != null) historyManager.listSnapshots(active.id) else emptyList()
        if (active != null) previewManager.inspectProjectForPreview(active.id)

        _uiState.value = _uiState.value.copy(
            projects = projects,
            activeProject = active,
            activeFiles = files,
            activeValidation = validation,
            snapshots = snapshots
        )
        refreshDeviceAndStorage()
    }

    fun selectProject(projectId: String) {
        refreshAllState(preferredProjectId = projectId)
        val firstFile = _uiState.value.activeFiles.firstOrNull { !it.isDirectory }
        if (firstFile != null) {
            openFileInEditor(firstFile.relativePath)
        } else {
            _uiState.value = _uiState.value.copy(selectedEditorPath = "", editorContent = "", editorDirty = false)
        }
        recordActivity("Opened project", projectId, "Project")
    }

    fun createNewProject(name: String, genre: String, description: String) {
        val godotVer = godotStatus.value.detectedVersion.takeIf { it != "Not Resolved" } ?: "4.3-stable"
        projectManager.createProject(
            displayName = name,
            genre = genre,
            description = description,
            engineVersion = godotVer
        ).onSuccess { created ->
            refreshAllState(preferredProjectId = created.id)
            openFileInEditor("project.godot")
            recordActivity("Created project", "${created.name} (project.godot verified)", "Project")
            _uiState.value = _uiState.value.copy(bannerMessage = "Created '${created.name}' in GAMEFORGE_PROJECTS/${created.id}")
        }.onFailure { err ->
            _uiState.value = _uiState.value.copy(bannerMessage = "Failed to create project: ${err.message}")
        }
    }

    fun deleteProject(projectId: String) {
        if (projectManager.deleteProject(projectId)) {
            if (projectManager.listProjects().isEmpty()) {
                projectManager.ensureDefaultProjectExists()
            }
            refreshAllState()
            recordActivity("Deleted project", projectId, "Project")
        }
    }

    fun repairActiveProjectManifest() {
        val active = _uiState.value.activeProject ?: return
        val res = errorRecoveryManager.repairProjectManifestIfNeeded(active.id, active.name)
        refreshAllState(active.id)
        recordActivity("Manifest check", res.message, "System")
        _uiState.value = _uiState.value.copy(bannerMessage = res.message)
    }

    fun openFileInEditor(relativePath: String) {
        val active = _uiState.value.activeProject ?: return
        val content = workspaceManager.readFile(active.id, relativePath)
        editorUndoStack.clear()
        editorRedoStack.clear()
        _uiState.value = _uiState.value.copy(
            selectedEditorPath = relativePath,
            editorContent = content,
            editorDirty = false,
            editorCanUndo = false,
            editorCanRedo = false
        )
    }

    fun updateEditorContent(newContent: String) {
        val prev = _uiState.value.editorContent
        if (prev != newContent) {
            if (editorUndoStack.size >= 40) editorUndoStack.removeFirst()
            editorUndoStack.addLast(prev)
            editorRedoStack.clear()
        }
        _uiState.value = _uiState.value.copy(
            editorContent = newContent,
            editorDirty = true,
            editorCanUndo = editorUndoStack.isNotEmpty(),
            editorCanRedo = editorRedoStack.isNotEmpty()
        )
    }

    fun undoEditor() {
        if (editorUndoStack.isEmpty()) return
        val current = _uiState.value.editorContent
        val previous = editorUndoStack.removeLast()
        editorRedoStack.addLast(current)
        _uiState.value = _uiState.value.copy(
            editorContent = previous,
            editorDirty = true,
            editorCanUndo = editorUndoStack.isNotEmpty(),
            editorCanRedo = editorRedoStack.isNotEmpty()
        )
    }

    fun redoEditor() {
        if (editorRedoStack.isEmpty()) return
        val current = _uiState.value.editorContent
        val next = editorRedoStack.removeLast()
        editorUndoStack.addLast(current)
        _uiState.value = _uiState.value.copy(
            editorContent = next,
            editorDirty = true,
            editorCanUndo = editorUndoStack.isNotEmpty(),
            editorCanRedo = editorRedoStack.isNotEmpty()
        )
    }

    fun importAssetUri(uri: Uri, displayName: String) {
        val active = _uiState.value.activeProject ?: return
        assetManager.importAssetFromUri(appContextRef, active.id, uri, displayName)
            .onSuccess { record ->
                refreshAllState(active.id)
                recordActivity("Imported asset", "${record.relativePath} (${record.format})", "Project")
                _uiState.value = _uiState.value.copy(bannerMessage = "Verified & imported ${record.relativePath}")
            }
            .onFailure { err ->
                _uiState.value = _uiState.value.copy(bannerMessage = "Asset import rejected: ${err.message}")
            }
    }

    fun saveEditorFile() {
        val active = _uiState.value.activeProject ?: return
        val path = _uiState.value.selectedEditorPath
        if (path.isBlank()) return
        workspaceManager.writeFile(active.id, path, _uiState.value.editorContent)
        historyManager.createSnapshot(active.id, "Manual CodeEditor save: $path", listOf(path), "Edited $path")
        _uiState.value = _uiState.value.copy(editorDirty = false, bannerMessage = "Saved $path")
        refreshAllState(active.id)
        recordActivity("Saved file", path, "Project")
    }

    fun createFolderInActiveProject(folderPath: String) {
        val active = _uiState.value.activeProject ?: return
        if (workspaceManager.createFolder(active.id, folderPath)) {
            refreshAllState(active.id)
            recordActivity("Created folder", folderPath, "Project")
        }
    }

    fun createFileInActiveProject(filePath: String, initialContent: String = "") {
        val active = _uiState.value.activeProject ?: return
        workspaceManager.writeFile(active.id, filePath, initialContent)
        refreshAllState(active.id)
        openFileInEditor(filePath)
        recordActivity("Created file", filePath, "Project")
    }

    fun renameEntryInActiveProject(oldPath: String, newPath: String) {
        val active = _uiState.value.activeProject ?: return
        if (workspaceManager.renameEntry(active.id, oldPath, newPath)) {
            refreshAllState(active.id)
            if (_uiState.value.selectedEditorPath == oldPath) {
                openFileInEditor(newPath)
            }
            recordActivity("Renamed file", "$oldPath -> $newPath", "Project")
        }
    }

    fun rollbackToVersion(versionId: String) {
        val active = _uiState.value.activeProject ?: return
        if (historyManager.rollbackToSnapshot(active.id, versionId)) {
            refreshAllState(active.id)
            recordActivity("Rolled back version", versionId, "Project")
            _uiState.value = _uiState.value.copy(bannerMessage = "Restored project snapshot $versionId")
        }
    }

    fun downloadAiModel(acknowledgeWarning: Boolean) {
        aiModelManager.startOrResumeDownload(scope, acknowledgeWarning)
        recordActivity("AI model download", modelSpec.value.displayName, "AI")
    }

    fun pauseAiModelDownload() {
        aiModelManager.pauseDownload()
        recordActivity("Paused model download", "Partial .part file preserved for resume", "AI")
    }

    fun refreshEngines() {
        scope.launch { engineManager.refreshEngines() }
    }

    fun downloadGodotEditor() {
        val info = engineManager.getGodotInfo() ?: return
        scope.launch {
            godotManager.downloadGodotAndroidEditor(info)
                .onSuccess { apk ->
                    recordActivity("Downloaded Godot APK", apk.name, "Engine")
                    _uiState.value = _uiState.value.copy(bannerMessage = "Godot APK verified. Tap 'Install Godot APK' to finish installation.")
                    engineManager.refreshEngines()
                }
                .onFailure { err ->
                    _uiState.value = _uiState.value.copy(bannerMessage = "Godot download error: ${err.message}")
                }
        }
    }

    fun downloadGodotTemplates() {
        val info = engineManager.getGodotInfo() ?: return
        scope.launch {
            godotManager.downloadExportTemplates(info)
                .onSuccess { tpl ->
                    recordActivity("Verified Export Templates", tpl.name, "Engine")
                    _uiState.value = _uiState.value.copy(bannerMessage = "Export Templates verified on device.")
                    refreshDeviceAndStorage()
                }
                .onFailure { err ->
                    _uiState.value = _uiState.value.copy(bannerMessage = "Templates download error: ${err.message}")
                }
        }
    }

    fun installCachedGodotApk() {
        val path = godotStatus.value.editorApkCachedPath ?: return
        godotManager.launchGodotApkInstaller(File(path))
            .onFailure { err -> _uiState.value = _uiState.value.copy(bannerMessage = err.message) }
    }

    fun runAiGameGeneration(prompt: String) {
        val active = _uiState.value.activeProject ?: return
        activeAgentJob?.cancel()
        activeAgentJob = scope.launch {
            recordActivity("AI Game Generation", prompt.take(64), "AI")
            gameDevelopmentAgent.generateGameFromPrompt(active.id, prompt)
            refreshAllState(active.id)
        }
    }

    fun runAiIncrementalEdit(modificationPrompt: String) {
        val active = _uiState.value.activeProject ?: return
        activeAgentJob?.cancel()
        activeAgentJob = scope.launch {
            recordActivity("AI Incremental Edit", modificationPrompt.take(64), "AI")
            gameDevelopmentAgent.modifyExistingGame(active.id, modificationPrompt)
            refreshAllState(active.id)
        }
    }

    fun pauseAgent() = gameDevelopmentAgent.pause()
    fun resumeAgent() = gameDevelopmentAgent.resume()
    fun cancelAgent() {
        activeAgentJob?.cancel()
        activeAgentJob = null
    }

    fun launchPreview() {
        val active = _uiState.value.activeProject ?: return
        previewManager.startPreview(active.id)
            .onSuccess { recordActivity("Launched Godot preview", active.name, "Engine") }
            .onFailure { err -> _uiState.value = _uiState.value.copy(bannerMessage = err.message) }
    }

    fun stopPreview() = previewManager.stopPreview()
    fun restartPreview() {
        val active = _uiState.value.activeProject ?: return
        previewManager.restartPreview(active.id)
    }

    fun togglePreviewFullscreen() = previewManager.toggleFullscreen()

    fun runApkBuild() {
        val active = _uiState.value.activeProject ?: return
        _uiState.value = _uiState.value.copy(buildRunning = true, buildLogs = emptyList(), buildArtifact = null)
        scope.launch {
            recordActivity("APK Build started", active.name, "Build")
            buildManager.runRealBuildPipeline(active.id, active.name) { line ->
                _uiState.value = _uiState.value.copy(buildLogs = _uiState.value.buildLogs + line)
            }.onSuccess { artifact ->
                _uiState.value = _uiState.value.copy(buildRunning = false, buildArtifact = artifact)
                refreshAllState(active.id)
            }.onFailure { err ->
                _uiState.value = _uiState.value.copy(
                    buildRunning = false,
                    buildLogs = _uiState.value.buildLogs + "[Error] ${err.message}",
                    bannerMessage = err.message
                )
            }
        }
    }

    fun installBuiltApk() {
        val path = _uiState.value.buildArtifact?.apkPath ?: return
        buildManager.installVerifiedApk(File(path))
            .onFailure { err -> _uiState.value = _uiState.value.copy(bannerMessage = err.message) }
    }

    fun saveGitHubConfig(owner: String, repo: String, branch: String, workflowFile: String, token: String?) {
        gitHubActionsManager.saveConfig(owner, repo, branch, workflowFile, token)
        _uiState.value = _uiState.value.copy(
            gitHubConfig = gitHubActionsManager.loadConfig(),
            bannerMessage = "Saved GitHub Actions configuration."
        )
    }

    fun checkLatestCiRun() {
        scope.launch {
            gitHubActionsManager.fetchLatestWorkflowRun()
                .onSuccess { run -> _uiState.value = _uiState.value.copy(latestWorkflowRun = run) }
                .onFailure { err -> _uiState.value = _uiState.value.copy(bannerMessage = err.message) }
        }
    }

    fun releaseNativeMemory() {
        val res = errorRecoveryManager.releaseNativeMemoryForSafety()
        refreshDeviceAndStorage()
        _uiState.value = _uiState.value.copy(bannerMessage = res.message)
    }

    fun clearPartialDownloads() {
        val res = errorRecoveryManager.clearCorruptedPartialDownloads()
        refreshDeviceAndStorage()
        _uiState.value = _uiState.value.copy(bannerMessage = res.message)
    }
}
