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
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

data class StudioUiState(
    val themeMode: StudioThemeMode = StudioThemeMode.SYSTEM,
    val projects: List<GameProjectMetadata> = emptyList(),
    val activeProject: GameProjectMetadata? = null,
    val activeFiles: List<ProjectFileRecord> = emptyList(),
    val activeValidation: ValidationReport? = null,
    val snapshots: List<ProjectVersionSnapshot> = emptyList(),
    val conversationMessages: List<ConversationMessage> = emptyList(),
    val savedPlan: PersistedProjectPlan? = null,
    val activeCheckpoint: TaskCheckpointState? = null,
    val deviceHealth: DeviceHealthReport? = null,
    val usedStorageMb: Long = 0L,
    val gitHubConfig: GitHubActionsConfig = GitHubActionsConfig(),
    val latestWorkflowRun: WorkflowRunStatus? = null,
    val groqTesting: Boolean = false,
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
 * Central StateFlow coordinator wiring all modular GAMEFORGE AI STUDIO managers cleanly:
 * - Offloads workspace, validation, and model I/O onto Dispatchers.IO (never stalling UI thread)
 * - Persistent ModelRepository (DataStore + filesDir/models/ + SHA-256/GGUF + resumable Range download)
 * - Hybrid Groq Cloud API + Local Qwen2.5-Coder 3B + 23 sandboxed tools + Checkpoint Resume
 * - Isolated per-game persistent workspaces (conversation_history.json, project_plan.json, task_checkpoint.json)
 * - In-app embedded Godot 4.8.0 preview runtime (GodotRuntimePreviewActivity)
 */
class StudioViewModel(appContext: Context) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val prefs = appContext.getSharedPreferences("gameforge_studio_prefs", Context.MODE_PRIVATE)

    val workspaceManager = WorkspaceManager(appContext)
    val deviceCompatibilityManager = DeviceCompatibilityManager(appContext)
    val historyManager = ProjectHistoryManager(workspaceManager)
    val projectSessionStore = ProjectSessionStore(workspaceManager)
    val projectManager = ProjectManager(workspaceManager, historyManager)

    private val nativeLlamaEngine = LlamaInferenceEngine()
    val aiInferenceEngine = AIInferenceEngine(nativeLlamaEngine, deviceCompatibilityManager)
    val modelRepository = ModelRepository(appContext, nativeLlamaEngine)
    val aiModelManager = AIModelManager(modelRepository, deviceCompatibilityManager)
    val groqApiClient = GroqApiClient(appContext)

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
        godotBridge = godotExecutionBridge,
        sessionStore = projectSessionStore,
        groqApiClient = groqApiClient
    )
    val previewManager = PreviewManager(
        context = appContext,
        workspaceManager = workspaceManager,
        projectManager = projectManager,
        godotManager = godotManager,
        godotBridge = godotExecutionBridge
    )
    val gitHubActionsManager = GitHubActionsManager(appContext)
    val buildManager = BuildManager(appContext, workspaceManager, godotManager, gitHubActionsManager)

    val modelState: StateFlow<ModelDownloadState> = aiModelManager.state
    val modelSpec: StateFlow<AiModelSpec> = aiModelManager.spec
    val groqConfig: StateFlow<GroqConfig> = groqApiClient.config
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
            activities = (listOf(item) + _uiState.value.activities).take(25)
        )
    }

    fun initializeWorkspace() {
        scope.launch {
            val defaultProject = withContext(Dispatchers.IO) {
                projectManager.ensureDefaultProjectExists()
            }
            refreshAllStateSuspend(preferredProjectId = defaultProject.id)
            // Restore persisted local GGUF model & Godot template status immediately before network refresh
            aiModelManager.refreshMetadataAndLocalStatus()
            withContext(Dispatchers.IO) { godotManager.refreshLocalInstallationStatus() }
            engineManager.refreshEngines()
            refreshDeviceAndStorageSuspend()
        }
    }

    fun refreshDeviceAndStorage() {
        scope.launch { refreshDeviceAndStorageSuspend() }
    }

    private suspend fun refreshDeviceAndStorageSuspend() {
        val (health, usedMb, gh) = withContext(Dispatchers.IO) {
            val h = deviceCompatibilityManager.inspectDevice()
            val u = workspaceManager.computeWorkspaceUsedBytes() / (1024L * 1024L)
            val releaseVer = godotStatus.value.detectedVersion.takeIf { it != "Not Resolved" }
            godotManager.refreshLocalInstallationStatus(latestReleaseVersion = releaseVer)
            Triple(h, u, gitHubActionsManager.loadConfig())
        }
        _uiState.value = _uiState.value.copy(
            deviceHealth = health,
            usedStorageMb = usedMb,
            gitHubConfig = gh
        )
    }

    fun refreshAllState(preferredProjectId: String? = null) {
        scope.launch { refreshAllStateSuspend(preferredProjectId) }
    }

    private suspend fun refreshAllStateSuspend(preferredProjectId: String? = null) {
        val currentActiveId = _uiState.value.activeProject?.id
        val loaded = withContext(Dispatchers.IO) {
            val projects = projectManager.listProjects()
            val targetId = preferredProjectId
                ?: currentActiveId?.takeIf { id -> projects.any { it.id == id } }
                ?: projects.firstOrNull()?.id

            val active = targetId?.let { id -> projects.firstOrNull { it.id == id } }
            val files = if (active != null) workspaceManager.listProjectEntries(active.id, includeDirectories = true) else emptyList()
            val validation = if (active != null) workspaceManager.validateProject(active.id) else null
            val snapshots = if (active != null) historyManager.listSnapshots(active.id) else emptyList()
            val conversation = if (active != null) projectSessionStore.loadConversation(active.id) else emptyList()
            val savedPlan = if (active != null) projectSessionStore.loadPlan(active.id) else null
            val checkpoint = if (active != null) projectSessionStore.loadCheckpoint(active.id) else null
            if (active != null) previewManager.inspectProjectForPreview(active.id)
            listOf(projects, active, files, validation, snapshots, conversation, savedPlan, checkpoint)
        }
        @Suppress("UNCHECKED_CAST")
        _uiState.value = _uiState.value.copy(
            projects = loaded[0] as List<GameProjectMetadata>,
            activeProject = loaded[1] as GameProjectMetadata?,
            activeFiles = loaded[2] as List<ProjectFileRecord>,
            activeValidation = loaded[3] as ValidationReport?,
            snapshots = loaded[4] as List<ProjectVersionSnapshot>,
            conversationMessages = loaded[5] as List<ConversationMessage>,
            savedPlan = loaded[6] as PersistedProjectPlan?,
            activeCheckpoint = loaded[7] as TaskCheckpointState?
        )
        refreshDeviceAndStorageSuspend()
    }

    fun selectProject(projectId: String) {
        scope.launch {
            refreshAllStateSuspend(preferredProjectId = projectId)
            val firstFile = _uiState.value.activeFiles.firstOrNull { !it.isDirectory }
            if (firstFile != null) {
                openFileInEditor(firstFile.relativePath)
            } else {
                _uiState.value = _uiState.value.copy(selectedEditorPath = "", editorContent = "", editorDirty = false)
            }
            recordActivity("Opened project", projectId, "Project")
        }
    }

    fun createNewProject(name: String, genre: String, description: String) {
        val godotVer = godotStatus.value.detectedVersion.takeIf { it != "Not Resolved" } ?: "4.8-stable"
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                projectManager.createProject(
                    displayName = name,
                    genre = genre,
                    description = description,
                    engineVersion = godotVer
                )
            }
            res.onSuccess { created ->
                refreshAllStateSuspend(preferredProjectId = created.id)
                openFileInEditor("project.godot")
                recordActivity("Created project", "${created.name} (project.godot verified)", "Project")
                _uiState.value = _uiState.value.copy(bannerMessage = "Created isolated workspace GAMEFORGE_PROJECTS/${created.id}")
            }.onFailure { err ->
                _uiState.value = _uiState.value.copy(bannerMessage = "Failed to create project: ${err.message}")
            }
        }
    }

    fun deleteProject(projectId: String) {
        scope.launch {
            val deleted = withContext(Dispatchers.IO) {
                val ok = projectManager.deleteProject(projectId)
                if (ok && projectManager.listProjects().isEmpty()) {
                    projectManager.ensureDefaultProjectExists()
                }
                ok
            }
            if (deleted) {
                refreshAllStateSuspend()
                recordActivity("Deleted project", projectId, "Project")
            }
        }
    }

    fun repairActiveProjectManifest() {
        val active = _uiState.value.activeProject ?: return
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                errorRecoveryManager.repairProjectManifestIfNeeded(active.id, active.name)
            }
            refreshAllStateSuspend(active.id)
            recordActivity("Manifest check", res.message, "System")
            _uiState.value = _uiState.value.copy(bannerMessage = res.message)
        }
    }

    fun openFileInEditor(relativePath: String) {
        val active = _uiState.value.activeProject ?: return
        scope.launch {
            val content = withContext(Dispatchers.IO) {
                workspaceManager.readFile(active.id, relativePath)
            }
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
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                assetManager.importAssetFromUri(appContextRef, active.id, uri, displayName)
            }
            res.onSuccess { record ->
                refreshAllStateSuspend(active.id)
                recordActivity("Imported asset", "${record.relativePath} (${record.format})", "Project")
                _uiState.value = _uiState.value.copy(bannerMessage = "Verified & imported ${record.relativePath}")
            }.onFailure { err ->
                _uiState.value = _uiState.value.copy(bannerMessage = "Asset import rejected: ${err.message}")
            }
        }
    }

    fun saveEditorFile() {
        val active = _uiState.value.activeProject ?: return
        val path = _uiState.value.selectedEditorPath
        if (path.isBlank()) return
        val contentToWrite = _uiState.value.editorContent
        scope.launch {
            withContext(Dispatchers.IO) {
                workspaceManager.writeFile(active.id, path, contentToWrite)
                historyManager.createSnapshot(active.id, "Manual CodeEditor save: $path", listOf(path), "Edited $path")
            }
            _uiState.value = _uiState.value.copy(editorDirty = false, bannerMessage = "Saved $path")
            refreshAllStateSuspend(active.id)
            recordActivity("Saved file", path, "Project")
        }
    }

    fun createFolderInActiveProject(folderPath: String) {
        val active = _uiState.value.activeProject ?: return
        scope.launch {
            val ok = withContext(Dispatchers.IO) { workspaceManager.createFolder(active.id, folderPath) }
            if (ok) {
                refreshAllStateSuspend(active.id)
                recordActivity("Created folder", folderPath, "Project")
            }
        }
    }

    fun createFileInActiveProject(filePath: String, initialContent: String = "") {
        val active = _uiState.value.activeProject ?: return
        scope.launch {
            withContext(Dispatchers.IO) { workspaceManager.writeFile(active.id, filePath, initialContent) }
            refreshAllStateSuspend(active.id)
            openFileInEditor(filePath)
            recordActivity("Created file", filePath, "Project")
        }
    }

    fun renameEntryInActiveProject(oldPath: String, newPath: String) {
        val active = _uiState.value.activeProject ?: return
        scope.launch {
            val ok = withContext(Dispatchers.IO) { workspaceManager.renameEntry(active.id, oldPath, newPath) }
            if (ok) {
                refreshAllStateSuspend(active.id)
                if (_uiState.value.selectedEditorPath == oldPath) {
                    openFileInEditor(newPath)
                }
                recordActivity("Renamed file", "$oldPath -> $newPath", "Project")
            }
        }
    }

    fun rollbackToVersion(versionId: String) {
        val active = _uiState.value.activeProject ?: return
        scope.launch {
            val ok = withContext(Dispatchers.IO) { historyManager.rollbackToSnapshot(active.id, versionId) }
            if (ok) {
                refreshAllStateSuspend(active.id)
                recordActivity("Rolled back version", versionId, "Project")
                _uiState.value = _uiState.value.copy(bannerMessage = "Restored project snapshot $versionId")
            }
        }
    }

    // ---- Local GGUF Model Lifecycle (Persistent ModelRepository) ----

    fun downloadAiModel(acknowledgeWarning: Boolean) {
        aiModelManager.startOrResumeDownload(scope, acknowledgeWarning)
        recordActivity("AI model action", modelSpec.value.displayName, "AI")
    }

    fun pauseAiModelDownload() {
        aiModelManager.pauseDownload()
        recordActivity("Paused model download", "Partial .part file preserved for resume", "AI")
    }

    fun deleteLocalAiModel() {
        scope.launch {
            aiModelManager.deleteLocalModel()
            refreshDeviceAndStorageSuspend()
            recordActivity("Deleted local model", modelSpec.value.filename, "AI")
            _uiState.value = _uiState.value.copy(bannerMessage = "Local GGUF model deleted from permanent storage.")
        }
    }

    // ---- Hybrid Groq Cloud API Integration ----

    fun saveGroqApiKey(rawKey: String) {
        val trimmed = rawKey.trim()
        if (trimmed.isEmpty()) {
            _uiState.value = _uiState.value.copy(bannerMessage = "Please enter a non-empty Groq API key.")
            return
        }
        groqApiClient.saveApiKey(trimmed)
        recordActivity("Groq API key saved", "Encrypted in Android Keystore", "AI")
        _uiState.value = _uiState.value.copy(bannerMessage = "Groq API key encrypted & saved. Tap 'Test Connection' to verify.")
    }

    fun testGroqConnection(overrideApiKey: String? = null) {
        if (_uiState.value.groqTesting) return
        _uiState.value = _uiState.value.copy(groqTesting = true)
        scope.launch {
            val result = groqApiClient.testConnectionAndFetchModels(overrideApiKey)
            _uiState.value = _uiState.value.copy(groqTesting = false)
            result.onSuccess { models ->
                recordActivity("Groq verified", "${models.size} live models fetched", "AI")
                _uiState.value = _uiState.value.copy(
                    bannerMessage = "Groq connected! Discovered ${models.size} live models."
                )
            }.onFailure { err ->
                _uiState.value = _uiState.value.copy(
                    bannerMessage = "Groq connection failed: ${err.message}"
                )
            }
        }
    }

    fun selectGroqModel(modelId: String) {
        groqApiClient.selectModel(modelId)
        recordActivity("Selected Groq model", modelId, "AI")
    }

    fun setGroqEnabled(enabled: Boolean) {
        groqApiClient.setEnabled(enabled)
        recordActivity(
            "Hybrid AI Mode",
            if (enabled) "Groq Cloud + Local Qwen2.5-Coder" else "Local Qwen2.5-Coder Only",
            "AI"
        )
    }

    fun deleteGroqApiKey() {
        groqApiClient.deleteApiKey()
        recordActivity("Deleted Groq API key", "Removed from Android Keystore", "AI")
        _uiState.value = _uiState.value.copy(bannerMessage = "Groq API key permanently removed.")
    }

    // ---- Godot Engine Management (Resumable Downloads + Release Refresh) ----

    fun refreshEngines() {
        scope.launch { engineManager.refreshEngines() }
    }

    fun downloadGodotEditor() {
        scope.launch {
            var info = engineManager.getGodotInfo()
            if (info == null) {
                engineManager.refreshEngines()
                info = engineManager.getGodotInfo()
            }
            if (info == null) {
                _uiState.value = _uiState.value.copy(bannerMessage = enginesError.value ?: "Unable to resolve Godot release URL from GitHub Releases API.")
                return@launch
            }
            godotManager.downloadGodotAndroidEditor(info)
                .onSuccess { apk ->
                    recordActivity("Downloaded Godot APK", apk.name, "Engine")
                    _uiState.value = _uiState.value.copy(bannerMessage = "Godot APK verified. Tap 'Install Editor APK' to finish installation.")
                    engineManager.refreshEngines()
                }
                .onFailure { err ->
                    _uiState.value = _uiState.value.copy(bannerMessage = "Godot download error: ${err.message}")
                }
        }
    }

    fun downloadGodotTemplates() {
        scope.launch {
            var info = engineManager.getGodotInfo()
            if (info == null) {
                engineManager.refreshEngines()
                info = engineManager.getGodotInfo()
            }
            if (info == null) {
                _uiState.value = _uiState.value.copy(bannerMessage = enginesError.value ?: "Unable to resolve Export Templates URL from GitHub Releases API.")
                return@launch
            }
            godotManager.downloadExportTemplates(info)
                .onSuccess { tpl ->
                    recordActivity("Verified Export Templates", tpl.name, "Engine")
                    _uiState.value = _uiState.value.copy(bannerMessage = "Export Templates verified on device.")
                    refreshDeviceAndStorageSuspend()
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

    // ---- Autonomous AI Game Development (Isolated Workspaces, Checkpoints, In-Place Edit) ----

    fun runAiNewGameInFreshWorkspace(prompt: String) {
        val trimmed = prompt.trim()
        if (trimmed.isEmpty()) return
        scope.launch {
            val label = deriveWorkspaceTitle(trimmed)
            val godotVer = godotStatus.value.detectedVersion.takeIf { it != "Not Resolved" } ?: "4.8-stable"
            val createdResult = withContext(Dispatchers.IO) {
                projectManager.createProject(
                    displayName = label,
                    genre = "AI Generated 3D/2D Game",
                    description = trimmed.take(240),
                    engineVersion = godotVer
                )
            }
            val targetProject = createdResult.getOrElse { err ->
                _uiState.value = _uiState.value.copy(bannerMessage = "Could not create isolated workspace: ${err.message}")
                return@launch
            }
            refreshAllStateSuspend(preferredProjectId = targetProject.id)
            gameDevelopmentAgent.abortRunningInference()
            activeAgentJob?.cancel()
            activeAgentJob = scope.launch(Dispatchers.IO) {
                recordActivity("New Isolated AI Game", "${targetProject.name} (${targetProject.id})", "AI")
                gameDevelopmentAgent.generateGameFromPrompt(targetProject.id, trimmed)
                refreshAllStateSuspend(targetProject.id)
            }
        }
    }

    fun runAiGameGeneration(prompt: String) {
        val active = _uiState.value.activeProject ?: return
        gameDevelopmentAgent.abortRunningInference()
        activeAgentJob?.cancel()
        activeAgentJob = scope.launch(Dispatchers.IO) {
            recordActivity("AI Game Generation", prompt.take(64), "AI")
            gameDevelopmentAgent.generateGameFromPrompt(active.id, prompt)
            refreshAllStateSuspend(active.id)
        }
    }

    fun resumeAgentBuild() {
        val active = _uiState.value.activeProject ?: return
        gameDevelopmentAgent.abortRunningInference()
        activeAgentJob?.cancel()
        activeAgentJob = scope.launch(Dispatchers.IO) {
            recordActivity("Resume Interrupted Build", active.name, "AI")
            gameDevelopmentAgent.resumeInterruptedBuild(active.id)
            refreshAllStateSuspend(active.id)
        }
    }

    fun runAiIncrementalEdit(modificationPrompt: String) {
        val active = _uiState.value.activeProject ?: return
        gameDevelopmentAgent.abortRunningInference()
        activeAgentJob?.cancel()
        activeAgentJob = scope.launch(Dispatchers.IO) {
            recordActivity("AI Incremental Edit", modificationPrompt.take(64), "AI")
            gameDevelopmentAgent.modifyExistingGame(active.id, modificationPrompt)
            refreshAllStateSuspend(active.id)
        }
    }

    private fun deriveWorkspaceTitle(prompt: String): String {
        val latinWords = Regex("[A-Za-z0-9]+").findAll(prompt).map { it.value }.take(3).toList()
        if (latinWords.isNotEmpty()) {
            return latinWords.joinToString(" ").replaceFirstChar { it.uppercase() }
        }
        val suffix = (System.currentTimeMillis() % 10_000L).toString().padStart(4, '0')
        return "GameForge_$suffix"
    }

    fun pauseAgent() = gameDevelopmentAgent.pause()
    fun resumeAgent() = gameDevelopmentAgent.resume()
    fun cancelAgent() {
        gameDevelopmentAgent.abortRunningInference()
        activeAgentJob?.cancel()
        activeAgentJob = null
    }

    // ---- In-App Embedded Godot 4.8.0 Preview + External Editor Handoff ----

    fun launchPreview() {
        val active = _uiState.value.activeProject ?: return
        previewManager.startPreview(active.id)
            .onSuccess { recordActivity("Launched Embedded Godot 4.8.0", active.name, "Engine") }
            .onFailure { err -> _uiState.value = _uiState.value.copy(bannerMessage = err.message) }
    }

    fun openExternalGodotEditor() {
        val active = _uiState.value.activeProject ?: return
        previewManager.openInExternalGodotEditor(active.id)
            .onSuccess { recordActivity("Opened in External Godot Editor", active.name, "Engine") }
            .onFailure { err -> _uiState.value = _uiState.value.copy(bannerMessage = err.message) }
    }

    fun stopPreview() = previewManager.stopPreview()
    fun restartPreview() {
        val active = _uiState.value.activeProject ?: return
        previewManager.restartPreview(active.id)
    }

    fun togglePreviewFullscreen() = previewManager.toggleFullscreen()

    // ---- APK Build & GitHub Actions ----

    fun runApkBuild() {
        val active = _uiState.value.activeProject ?: return
        _uiState.value = _uiState.value.copy(buildRunning = true, buildLogs = emptyList(), buildArtifact = null)
        scope.launch {
            recordActivity("APK Build started", active.name, "Build")
            buildManager.runRealBuildPipeline(active.id, active.name) { line ->
                _uiState.value = _uiState.value.copy(buildLogs = _uiState.value.buildLogs + line)
            }.onSuccess { artifact ->
                _uiState.value = _uiState.value.copy(buildRunning = false, buildArtifact = artifact)
                refreshAllStateSuspend(active.id)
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
        modelRepository.unloadModelFromMemory()
        val res = errorRecoveryManager.releaseNativeMemoryForSafety()
        refreshDeviceAndStorage()
        _uiState.value = _uiState.value.copy(bannerMessage = res.message)
    }

    fun clearPartialDownloads() {
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                errorRecoveryManager.clearCorruptedPartialDownloads()
            }
            refreshDeviceAndStorageSuspend()
            _uiState.value = _uiState.value.copy(bannerMessage = res.message)
        }
    }
}
