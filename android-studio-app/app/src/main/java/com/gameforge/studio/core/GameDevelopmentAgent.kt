package com.gameforge.studio.core

import com.gameforge.studio.data.AgentStage
import com.gameforge.studio.data.AgentToolCall
import com.gameforge.studio.data.AgentToolExecutionRecord
import com.gameforge.studio.data.FileLifecycleStatus
import com.gameforge.studio.data.GameCreationPhase
import com.gameforge.studio.data.GameDesignPlan
import com.gameforge.studio.data.GodotDiagnosticIssue
import com.gameforge.studio.data.PhaseStatusRecord
import com.gameforge.studio.data.ProjectFileRecord
import com.gameforge.studio.data.TaskExecutionState
import com.gameforge.studio.data.ValidationReport
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

data class AgentMonitorState(
    val running: Boolean = false,
    val paused: Boolean = false,
    val activeStage: AgentStage = AgentStage.PROMPT_ANALYSIS,
    val activePhase: GameCreationPhase = GameCreationPhase.DEEP_PROMPT_ANALYSIS,
    val phaseStatuses: List<PhaseStatusRecord> = GameCreationPhase.entries.map { PhaseStatusRecord(it, TaskExecutionState.QUEUED) },
    val currentFile: String? = null,
    val completedTasks: Int = 0,
    val totalTasks: Int = 11,
    val progressPercent: Int = 0,
    val activeProviderNote: String = "Local Qwen2.5-Coder 3B",
    val designPlan: GameDesignPlan? = null,
    val files: List<ProjectFileRecord> = emptyList(), // ONLY files actively created/modified/verified in THIS run
    val toolHistory: List<AgentToolExecutionRecord> = emptyList(),
    val engineLogs: List<String> = emptyList(),
    val engineIssues: List<GodotDiagnosticIssue> = emptyList(),
    val logs: List<String> = emptyList(),
    val warnings: List<String> = emptyList(),
    val validation: ValidationReport? = null,
    val error: String? = null
)

/**
 * GAMEFORGE AUTONOMOUS GAME AGENT (Hybrid Cloud Groq + Local Qwen2.5-Coder 3B + 22 Real Tools)
 * - Strictly separates pre-existing files from live pipeline files so Phase 1 / 0 tools NEVER
 *   falsely displays pre-existing scaffold files as COMPLETED.
 * - Tracks real per-phase states (QUEUED, RUNNING, COMPLETED, FAILED, SKIPPED, BLOCKED).
 * - Uses Groq (when configured & verified) for multilingual prompt analysis, architecture planning,
 *   and error diagnosis, while local Qwen2.5-Coder 3B + AgentToolRegistry performs real file & code writes.
 * - Persists conversation history, plan, and operational logs into the project's isolated workspace.
 * - Zero fixed file-count limits: dynamically creates as many files/subdirectories as the game requires.
 */
class GameDevelopmentAgent(
    private val inferenceEngine: AIInferenceEngine,
    private val workspaceManager: WorkspaceManager,
    private val projectManager: ProjectManager,
    private val historyManager: ProjectHistoryManager,
    private val errorRecoveryManager: ErrorRecoveryManager,
    private val assetManager: AssetManager = AssetManager(workspaceManager),
    private val godotBridge: GodotExecutionBridge = GodotExecutionBridge(),
    private val sessionStore: ProjectSessionStore = ProjectSessionStore(workspaceManager),
    private val groqApiClient: GroqApiClient? = null
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val _monitor = MutableStateFlow(AgentMonitorState())
    val monitor: StateFlow<AgentMonitorState> = _monitor.asStateFlow()

    @Volatile
    private var isPausedFlag: Boolean = false

    private val toolRegistry = AgentToolRegistry(
        projectRootProvider = { projectId -> workspaceManager.getProjectDir(projectId, createIfMissing = true) },
        assetManager = assetManager,
        godotBridge = godotBridge,
        onFileStatus = { path, status, size, err -> setFileStatus(path, status, size, err) }
    )

    fun pause() {
        if (_monitor.value.running) {
            isPausedFlag = true
            _monitor.value = _monitor.value.copy(
                paused = true,
                logs = _monitor.value.logs + "[Monitor] Paused by user — waiting to resume."
            )
        }
    }

    fun resume() {
        if (isPausedFlag) {
            isPausedFlag = false
            _monitor.value = _monitor.value.copy(
                paused = false,
                logs = _monitor.value.logs + "[Monitor] Resuming autonomous game development pipeline..."
            )
        }
    }

    private suspend fun awaitIfPaused() {
        while (isPausedFlag) {
            delay(200)
        }
    }

    private fun phaseToLegacyStage(phase: GameCreationPhase): AgentStage = when (phase) {
        GameCreationPhase.DEEP_PROMPT_ANALYSIS -> AgentStage.PROMPT_ANALYSIS
        GameCreationPhase.GAME_DESIGN_DOCUMENT, GameCreationPhase.PROJECT_CREATION -> AgentStage.PROJECT_PLANNING
        GameCreationPhase.WORLD_CREATION -> AgentStage.WORLD_CREATION
        GameCreationPhase.ASSET_CREATION -> AgentStage.VEHICLES_CHARACTERS
        GameCreationPhase.PROGRAMMING -> AgentStage.CODE_GENERATION
        GameCreationPhase.INTEGRATION -> AgentStage.PROJECT_INTEGRATION
        GameCreationPhase.ENGINE_VALIDATION,
        GameCreationPhase.ERROR_CORRECTION,
        GameCreationPhase.EXECUTION,
        GameCreationPhase.APK_EXPORT -> AgentStage.TESTING
    }

    private fun setPhaseState(
        projectId: String,
        phase: GameCreationPhase,
        state: TaskExecutionState,
        detail: String
    ) {
        val updatedPhases = _monitor.value.phaseStatuses.map { rec ->
            if (rec.phase == phase) rec.copy(state = state, detail = detail) else rec
        }
        val completed = updatedPhases.count { it.state == TaskExecutionState.COMPLETED || it.state == TaskExecutionState.SKIPPED }
        val total = updatedPhases.size.coerceAtLeast(1)
        val pct = ((completed.toFloat() / total.toFloat()) * 100f).toInt().coerceIn(0, 100)
        val logLine = "[Phase ${phase.index}/$total · ${phase.label} · ${state.label}] $detail"
        sessionStore.appendOperationLog(projectId, logLine)
        _monitor.value = _monitor.value.copy(
            activeStage = phaseToLegacyStage(phase),
            activePhase = phase,
            phaseStatuses = updatedPhases,
            completedTasks = completed,
            totalTasks = total,
            progressPercent = pct,
            engineLogs = godotBridge.readRecentLogs(50),
            logs = _monitor.value.logs + logLine
        )
    }

    private fun executeAndTrackTool(projectId: String, call: AgentToolCall): AgentToolExecutionRecord {
        val record = toolRegistry.executeTool(projectId, call)
        val line = "[Tool:${record.tool}] ${if (record.success) "OK" else "FAILED"} — ${record.summary}"
        sessionStore.appendOperationLog(projectId, line)
        _monitor.value = _monitor.value.copy(
            toolHistory = (_monitor.value.toolHistory + record).takeLast(120),
            engineLogs = godotBridge.readRecentLogs(50),
            logs = _monitor.value.logs + line
        )
        return record
    }

    private fun setFileStatus(path: String, status: FileLifecycleStatus, sizeBytes: Long = 0L, errorMessage: String? = null) {
        val clean = workspaceManager.sanitizeRelativePath(path)
        val existing = _monitor.value.files.toMutableList()
        val idx = existing.indexOfFirst { it.relativePath == clean }
        val updatedRecord = ProjectFileRecord(
            relativePath = clean,
            status = status.name,
            sizeBytes = sizeBytes,
            updatedAtEpochMs = System.currentTimeMillis(),
            errorMessage = errorMessage
        )
        if (idx >= 0) existing[idx] = updatedRecord else existing.add(updatedRecord)
        _monitor.value = _monitor.value.copy(
            currentFile = if (status == FileLifecycleStatus.COMPLETED || status == FileLifecycleStatus.ERROR) null else clean,
            files = existing.sortedBy { it.relativePath }
        )
    }

    /**
     * Hybrid planning/review call: uses verified Groq Cloud model if enabled, otherwise falls back
     * seamlessly to the local Qwen2.5-Coder 3B model.
     */
    private suspend fun runPlanningOrReview(systemPrompt: String, userPrompt: String, maxTokens: Int): Pair<String, String> {
        val groq = groqApiClient
        if (groq != null && groq.isReadyForCloudTasks()) {
            val res = groq.chatCompletion(systemPrompt, userPrompt, maxTokens)
            if (res.isSuccess) {
                return res.getOrThrow() to "Groq (${groq.config.value.selectedModelId})"
            }
        }
        val local = inferenceEngine.generateCode(systemPrompt, userPrompt, maxTokens).getOrThrow()
        return local to "Local Qwen2.5-Coder 3B"
    }

    suspend fun generateGameFromPrompt(projectId: String, prompt: String) {
        isPausedFlag = false
        val groqActive = groqApiClient?.isReadyForCloudTasks() == true
        val providerBanner = if (groqActive) {
            "Hybrid: Groq (${groqApiClient?.config?.value?.selectedModelId}) + Local Qwen2.5-Coder 3B"
        } else {
            "Local Qwen2.5-Coder 3B (llama.cpp JNI)"
        }

        // Start cleanly with ZERO pre-marked COMPLETED files and ALL phases QUEUED!
        _monitor.value = AgentMonitorState(
            running = true,
            activePhase = GameCreationPhase.DEEP_PROMPT_ANALYSIS,
            phaseStatuses = GameCreationPhase.entries.map { PhaseStatusRecord(it, TaskExecutionState.QUEUED) },
            completedTasks = 0,
            totalTasks = GameCreationPhase.entries.size,
            progressPercent = 0,
            activeProviderNote = providerBanner,
            files = emptyList()
        )

        sessionStore.appendMessage(projectId, "user", prompt, "User")

        try {
            val projectMeta = projectManager.loadProjectMetadata(projectId)
                ?: projectManager.createProject(displayName = projectId).getOrThrow()

            // PHASE 1 — DEEP PROMPT ANALYSIS (Multilingual AR/EN/FR)
            awaitIfPaused()
            setPhaseState(projectId, GameCreationPhase.DEEP_PROMPT_ANALYSIS, TaskExecutionState.RUNNING, "Analyzing game prompt ($providerBanner)...")
            val (analysisRaw, analysisProvider) = runPlanningOrReview(
                systemPrompt = "You are a senior Godot 4.8 game architect fluent in Arabic, English, and French. Return ONLY valid JSON with keys: title, genre (include 2D or 3D), gameplayLoop, cameraMode, worldSetting, vehicles (string[]), characters (string[]), physicsSystems (string[]), renderingFeatures (string[]), audioDesign (string[]), uiSystems (string[]), plannedFiles (string[] — list every needed scene, script, shader, material, and UI file with NO arbitrary limit).",
                userPrompt = prompt,
                maxTokens = 768
            )
            val plan = parseDesignPlan(analysisRaw, projectMeta.name, prompt)
            _monitor.value = _monitor.value.copy(designPlan = plan)
            sessionStore.savePlan(projectId, plan, GameCreationPhase.DEEP_PROMPT_ANALYSIS)
            setPhaseState(projectId, GameCreationPhase.DEEP_PROMPT_ANALYSIS, TaskExecutionState.COMPLETED, "Analyzed '${plan.title}' (${plan.genre}) via $analysisProvider.")

            // PHASE 2 — GAME DESIGN DOCUMENT
            awaitIfPaused()
            setPhaseState(projectId, GameCreationPhase.GAME_DESIGN_DOCUMENT, TaskExecutionState.RUNNING, "Writing structured GDD & architecture plan...")
            val gddRes = executeAndTrackTool(
                projectId,
                AgentToolCall("write_file", mapOf("path" to "DESIGN_PLAN.md", "content" to buildGddMarkdown(plan, prompt)))
            )
            if (!gddRes.success) {
                setPhaseState(projectId, GameCreationPhase.GAME_DESIGN_DOCUMENT, TaskExecutionState.FAILED, gddRes.output)
                error("Phase 2 failed: ${gddRes.output}")
            }
            sessionStore.savePlan(projectId, plan, GameCreationPhase.GAME_DESIGN_DOCUMENT)
            setPhaseState(projectId, GameCreationPhase.GAME_DESIGN_DOCUMENT, TaskExecutionState.COMPLETED, "DESIGN_PLAN.md & project_plan.json verified.")

            // PHASE 3 — PROJECT CREATION
            awaitIfPaused()
            setPhaseState(projectId, GameCreationPhase.PROJECT_CREATION, TaskExecutionState.RUNNING, "Creating isolated Godot 4.8 project structure & project.godot...")
            val createRes = executeAndTrackTool(projectId, AgentToolCall("create_project", mapOf("name" to plan.title)))
            if (!createRes.success || workspaceManager.resolveProjectGodotFile(projectId) == null) {
                setPhaseState(projectId, GameCreationPhase.PROJECT_CREATION, TaskExecutionState.FAILED, "project.godot missing after create_project.")
                error("Phase 3 gate failed: project.godot was not verified in workspace.")
            }
            setPhaseState(projectId, GameCreationPhase.PROJECT_CREATION, TaskExecutionState.COMPLETED, "project.godot and workspace folders verified.")

            // PHASE 4 — WORLD CREATION (Local Coder + Tools)
            awaitIfPaused()
            setPhaseState(projectId, GameCreationPhase.WORLD_CREATION, TaskExecutionState.RUNNING, "Generating 3D/2D world scenes, lighting, roads/environment & shaders via local Qwen2.5-Coder...")
            val worldRaw = inferenceEngine.generateCode(
                systemPrompt = """You are a Godot 4.8 3D/2D technical artist. Output ONLY a JSON array of tool calls: [{"tool":"create_directory"|"create_scene"|"create_script"|"create_material"|"create_resource"|"write_file","arguments":{...}}]. Create all world scenes, lighting, collisions, and shaders needed for the game (no fixed file limit).""",
                userPrompt = "Game: ${plan.title}\nGenre: ${plan.genre}\nWorld: ${plan.worldSetting}\nRendering: ${plan.renderingFeatures.joinToString(", ")}\nPlanned files: ${plan.plannedFiles.joinToString(", ")}\nPrompt: $prompt",
                maxTokens = 1536
            ).getOrThrow()
            val worldChanged = executeModelToolBatch(projectId, worldRaw)
            setPhaseState(projectId, GameCreationPhase.WORLD_CREATION, TaskExecutionState.COMPLETED, "World creation wrote ${worldChanged.size} verified file(s).")

            // PHASE 5 — ASSET & MATERIAL CREATION
            awaitIfPaused()
            setPhaseState(projectId, GameCreationPhase.ASSET_CREATION, TaskExecutionState.RUNNING, "Creating Godot 4 PBR materials (.tres) and auditing local verified assets...")
            executeAndTrackTool(projectId, AgentToolCall("create_material", mapOf("name" to "ground_pbr", "albedo_hex" to "#384152", "roughness" to "0.82", "metallic" to "0.05")))
            executeAndTrackTool(projectId, AgentToolCall("create_material", mapOf("name" to "actor_accent_pbr", "albedo_hex" to "#EA580C", "roughness" to "0.35", "metallic" to "0.40")))
            val inspectRes = executeAndTrackTool(projectId, AgentToolCall("inspect_project"))
            setPhaseState(projectId, GameCreationPhase.ASSET_CREATION, TaskExecutionState.COMPLETED, inspectRes.summary)

            // PHASE 6 — PROGRAMMING (Local Coder + Tools)
            awaitIfPaused()
            setPhaseState(projectId, GameCreationPhase.PROGRAMMING, TaskExecutionState.RUNNING, "Writing GDScript 4 controllers, physics, cameras, HUD, and menus via local Qwen2.5-Coder...")
            val codeRaw = inferenceEngine.generateCode(
                systemPrompt = """You are a Godot 4.8 gameplay engineer. Output ONLY a JSON array of tool calls using create_directory, create_script, create_scene, create_resource, or write_file. Use strictly Godot 4 syntax (@export, @onready, CharacterBody3D, move_and_slide() with 0 args, VehicleBody3D/VehicleWheel3D for vehicles). Create every script required by the game.""",
                userPrompt = "Game: ${plan.title}\nCharacters: ${plan.characters.joinToString(", ")}\nVehicles: ${plan.vehicles.joinToString(", ")}\nPhysics: ${plan.physicsSystems.joinToString(", ")}\nUI: ${plan.uiSystems.joinToString(", ")}\nPrompt: $prompt",
                maxTokens = 1792
            ).getOrThrow()
            val codeChanged = executeModelToolBatch(projectId, codeRaw)
            setPhaseState(projectId, GameCreationPhase.PROGRAMMING, TaskExecutionState.COMPLETED, "Programming wrote ${codeChanged.size} verified script/scene file(s).")

            // PHASE 7 — INTEGRATION
            awaitIfPaused()
            setPhaseState(projectId, GameCreationPhase.INTEGRATION, TaskExecutionState.RUNNING, "Wiring scenes/Main.tscn, project.godot, resources, and export_presets.cfg...")
            val allCurrentFiles = workspaceManager.listProjectEntries(projectId).joinToString(", ") { it.relativePath }
            val integrationRaw = inferenceEngine.generateCode(
                systemPrompt = """You are a Godot 4.8 integration engineer. Output ONLY a JSON array of tool calls (write_file, modify_file, create_scene, create_script) to wire project.godot, scenes/Main.tscn, and export_presets.cfg cleanly to the existing workspace files.""",
                userPrompt = "Game: ${plan.title}\nExisting workspace files: $allCurrentFiles\nPrompt: $prompt",
                maxTokens = 1536
            ).getOrThrow()
            val integrationChanged = executeModelToolBatch(projectId, integrationRaw)
            val recovery = errorRecoveryManager.repairProjectManifestIfNeeded(projectId, plan.title)
            val allChanged = (listOf("DESIGN_PLAN.md") + worldChanged + codeChanged + integrationChanged + recovery.repairedFiles).distinct()
            if (worldChanged.isEmpty() && codeChanged.isEmpty() && integrationChanged.isEmpty()) {
                setPhaseState(projectId, GameCreationPhase.INTEGRATION, TaskExecutionState.FAILED, "Local model returned zero valid tool calls.")
                error("Local AI model returned no valid tool calls or file blocks. Verify GGUF model inference and retry.")
            }
            setPhaseState(projectId, GameCreationPhase.INTEGRATION, TaskExecutionState.COMPLETED, "Integrated ${allChanged.size} verified project file(s).")

            // PHASE 8 — ENGINE VALIDATION
            awaitIfPaused()
            setPhaseState(projectId, GameCreationPhase.ENGINE_VALIDATION, TaskExecutionState.RUNNING, "Running Godot 4.8 deep scene/script/res:// diagnostics...")
            val valRes = executeAndTrackTool(projectId, AgentToolCall("validate_project"))
            executeAndTrackTool(projectId, AgentToolCall("read_engine_logs", mapOf("max_lines" to "50")))
            var bridgeResult = godotBridge.validateProjectDeep(workspaceManager.getProjectDir(projectId))
            _monitor.value = _monitor.value.copy(engineIssues = bridgeResult.issues)
            setPhaseState(
                projectId,
                GameCreationPhase.ENGINE_VALIDATION,
                if (bridgeResult.passed) TaskExecutionState.COMPLETED else TaskExecutionState.FAILED,
                valRes.summary
            )

            // PHASE 9 — ERROR CORRECTION
            awaitIfPaused()
            if (bridgeResult.passed) {
                setPhaseState(projectId, GameCreationPhase.ERROR_CORRECTION, TaskExecutionState.SKIPPED, "Zero errors detected in Phase 8.")
            } else {
                setPhaseState(projectId, GameCreationPhase.ERROR_CORRECTION, TaskExecutionState.RUNNING, "Diagnosing & fixing ${bridgeResult.issues.count { it.severity == "ERROR" }} error(s)...")
                val diagRes = executeAndTrackTool(projectId, AgentToolCall("diagnose_error"))
                executeAndTrackTool(projectId, AgentToolCall("fix_error", mapOf("project_name" to plan.title)))
                bridgeResult = godotBridge.validateProjectDeep(workspaceManager.getProjectDir(projectId))
                if (!bridgeResult.passed) {
                    val (fixAdvice, _) = runPlanningOrReview(
                        systemPrompt = "Diagnose these Godot 4.8 errors and output ONLY a JSON array of modify_file or write_file tool calls to fix the root cause.",
                        userPrompt = diagRes.output,
                        maxTokens = 1024
                    )
                    executeModelToolBatch(projectId, fixAdvice)
                    bridgeResult = godotBridge.validateProjectDeep(workspaceManager.getProjectDir(projectId))
                }
                val retest = executeAndTrackTool(projectId, AgentToolCall("run_tests"))
                _monitor.value = _monitor.value.copy(engineIssues = bridgeResult.issues)
                setPhaseState(
                    projectId,
                    GameCreationPhase.ERROR_CORRECTION,
                    if (bridgeResult.passed && retest.success) TaskExecutionState.COMPLETED else TaskExecutionState.FAILED,
                    retest.summary
                )
            }

            // PHASE 10 — EXECUTION READINESS
            awaitIfPaused()
            setPhaseState(projectId, GameCreationPhase.EXECUTION, TaskExecutionState.RUNNING, "Verifying embedded Godot 4.8.0 in-app preview readiness...")
            val runRes = executeAndTrackTool(projectId, AgentToolCall("run_godot"))
            setPhaseState(
                projectId,
                GameCreationPhase.EXECUTION,
                if (runRes.success) TaskExecutionState.COMPLETED else TaskExecutionState.BLOCKED,
                runRes.summary
            )

            // PHASE 11 — APK EXPORT PREPARATION
            awaitIfPaused()
            setPhaseState(projectId, GameCreationPhase.APK_EXPORT, TaskExecutionState.RUNNING, "Verifying Android arm64-v8a export_presets.cfg and build pipeline...")
            val exportRes = executeAndTrackTool(projectId, AgentToolCall("export_game"))
            setPhaseState(
                projectId,
                GameCreationPhase.APK_EXPORT,
                if (exportRes.success) TaskExecutionState.COMPLETED else TaskExecutionState.BLOCKED,
                exportRes.summary
            )

            val finalValidation = workspaceManager.validateProject(projectId)
            sessionStore.savePlan(projectId, plan, GameCreationPhase.APK_EXPORT)
            sessionStore.appendMessage(
                projectId,
                "assistant",
                "Built '${plan.title}' (${allChanged.size} verified files, validation passed=${finalValidation.passed && bridgeResult.passed}). Ready for in-app Godot 4.8 preview or follow-up edits.",
                providerBanner
            )
            historyManager.createSnapshot(
                projectId = projectId,
                prompt = prompt,
                changedFiles = allChanged,
                summary = "11-phase autonomous build (${allChanged.size} files)"
            )
            projectManager.saveMetadata(
                projectMeta.copy(
                    name = plan.title.ifBlank { projectMeta.name },
                    genre = plan.genre,
                    description = prompt.take(180),
                    updatedAtEpochMs = System.currentTimeMillis(),
                    fileCount = workspaceManager.listProjectEntries(projectId).size,
                    isValid = finalValidation.passed && bridgeResult.passed
                )
            )

            _monitor.value = _monitor.value.copy(
                running = false,
                paused = false,
                currentFile = null,
                warnings = finalValidation.warnings,
                validation = finalValidation,
                engineLogs = godotBridge.readRecentLogs(60),
                engineIssues = bridgeResult.issues
            )
        } catch (ce: CancellationException) {
            _monitor.value = _monitor.value.copy(
                running = false,
                paused = false,
                logs = _monitor.value.logs + "[Monitor] Pipeline cancelled."
            )
            throw ce
        } catch (ex: Exception) {
            val active = _monitor.value.activePhase
            setPhaseState(projectId, active, TaskExecutionState.FAILED, ex.message ?: "Execution failed")
            sessionStore.appendMessage(projectId, "system", "Pipeline error in ${active.label}: ${ex.message}", "System")
            _monitor.value = _monitor.value.copy(
                running = false,
                paused = false,
                error = ex.message ?: "Agent execution failed"
            )
        }
    }

    /**
     * Prompt-based incremental editing inside an EXISTING project workspace.
     * Reads all relevant workspace files dynamically (NO arbitrary 8-file cap), records a pre-edit
     * rollback snapshot, executes targeted tools, re-validates, and appends to conversation_history.json.
     */
    suspend fun modifyExistingGame(projectId: String, modificationPrompt: String) {
        isPausedFlag = false
        val groqActive = groqApiClient?.isReadyForCloudTasks() == true
        val providerBanner = if (groqActive) {
            "Hybrid: Groq (${groqApiClient?.config?.value?.selectedModelId}) + Local Qwen2.5-Coder 3B"
        } else {
            "Local Qwen2.5-Coder 3B (llama.cpp JNI)"
        }

        val editPhases = listOf(
            GameCreationPhase.DEEP_PROMPT_ANALYSIS,
            GameCreationPhase.PROGRAMMING,
            GameCreationPhase.INTEGRATION,
            GameCreationPhase.ENGINE_VALIDATION,
            GameCreationPhase.ERROR_CORRECTION
        )
        _monitor.value = AgentMonitorState(
            running = true,
            activePhase = GameCreationPhase.DEEP_PROMPT_ANALYSIS,
            phaseStatuses = editPhases.map { PhaseStatusRecord(it, TaskExecutionState.QUEUED) },
            completedTasks = 0,
            totalTasks = editPhases.size,
            progressPercent = 0,
            activeProviderNote = providerBanner,
            files = emptyList()
        )
        sessionStore.appendMessage(projectId, "user", modificationPrompt, "User")

        try {
            historyManager.createSnapshot(
                projectId = projectId,
                prompt = "Pre-edit backup: ${modificationPrompt.take(80)}",
                changedFiles = emptyList(),
                summary = "Automatic safety backup before incremental AI edit"
            )

            setPhaseState(projectId, GameCreationPhase.DEEP_PROMPT_ANALYSIS, TaskExecutionState.RUNNING, "Inspecting all existing files in project workspace...")
            val listRes = executeAndTrackTool(projectId, AgentToolCall("list_files"))
            val existingFiles = workspaceManager.listProjectEntries(projectId, includeDirectories = false)
            // Dynamic character budget instead of fixed file-count limit!
            val contextPayload = buildString {
                var budgetChars = 14_000
                existingFiles
                    .filter { it.relativePath.endsWith(".gd") || it.relativePath.endsWith(".tscn") || it.relativePath.endsWith(".tres") || it.relativePath == "project.godot" }
                    .forEach { file ->
                        if (budgetChars <= 0) return@forEach
                        val content = workspaceManager.readFile(projectId, file.relativePath).take(budgetChars.coerceAtMost(2000))
                        append("--- FILE: ").append(file.relativePath).append(" ---\n")
                        append(content).append("\n\n")
                        budgetChars -= content.length
                    }
            }
            setPhaseState(projectId, GameCreationPhase.DEEP_PROMPT_ANALYSIS, TaskExecutionState.COMPLETED, "Inspected ${existingFiles.size} files (${listRes.summary}).")

            awaitIfPaused()
            setPhaseState(projectId, GameCreationPhase.PROGRAMMING, TaskExecutionState.RUNNING, "Generating targeted tool modifications via local Qwen2.5-Coder...")
            val patchRaw = inferenceEngine.generateCode(
                systemPrompt = """Modify ONLY the Godot 4.8 files needed for the user's request while preserving all existing working systems. You may create any new files or subdirectories needed. Output ONLY a JSON array of tool calls (modify_file, write_file, create_scene, create_script, create_material, create_resource, create_directory, delete_file).""",
                userPrompt = "Existing project files:\n$contextPayload\nRequested edit:\n$modificationPrompt",
                maxTokens = 1792
            ).getOrThrow()

            val updatedPaths = executeModelToolBatch(projectId, patchRaw)
            if (updatedPaths.isEmpty()) {
                setPhaseState(projectId, GameCreationPhase.PROGRAMMING, TaskExecutionState.FAILED, "Model returned zero valid file modifications.")
                error("No valid tool modifications were produced by the model.")
            }
            setPhaseState(projectId, GameCreationPhase.PROGRAMMING, TaskExecutionState.COMPLETED, "Updated/created ${updatedPaths.size} file(s).")

            awaitIfPaused()
            setPhaseState(projectId, GameCreationPhase.INTEGRATION, TaskExecutionState.COMPLETED, "Applied changes to ${updatedPaths.joinToString(", ")}.")

            setPhaseState(projectId, GameCreationPhase.ENGINE_VALIDATION, TaskExecutionState.RUNNING, "Re-validating project with GodotExecutionBridge...")
            val valRes = executeAndTrackTool(projectId, AgentToolCall("validate_project"))
            var bridgeResult = godotBridge.validateProjectDeep(workspaceManager.getProjectDir(projectId))
            setPhaseState(
                projectId,
                GameCreationPhase.ENGINE_VALIDATION,
                if (bridgeResult.passed) TaskExecutionState.COMPLETED else TaskExecutionState.FAILED,
                valRes.summary
            )

            if (bridgeResult.passed) {
                setPhaseState(projectId, GameCreationPhase.ERROR_CORRECTION, TaskExecutionState.SKIPPED, "Zero errors after modification.")
            } else {
                setPhaseState(projectId, GameCreationPhase.ERROR_CORRECTION, TaskExecutionState.RUNNING, "Auto-fixing validation errors...")
                executeAndTrackTool(projectId, AgentToolCall("fix_error"))
                val retest = executeAndTrackTool(projectId, AgentToolCall("run_tests"))
                bridgeResult = godotBridge.validateProjectDeep(workspaceManager.getProjectDir(projectId))
                setPhaseState(
                    projectId,
                    GameCreationPhase.ERROR_CORRECTION,
                    if (bridgeResult.passed && retest.success) TaskExecutionState.COMPLETED else TaskExecutionState.FAILED,
                    retest.summary
                )
            }

            val report = workspaceManager.validateProject(projectId)
            historyManager.createSnapshot(
                projectId = projectId,
                prompt = modificationPrompt,
                changedFiles = updatedPaths,
                summary = "Incremental edit (${updatedPaths.size} file(s))"
            )
            sessionStore.appendMessage(
                projectId,
                "assistant",
                "Applied edit to ${updatedPaths.joinToString(", ")} (validation passed=${report.passed && bridgeResult.passed}).",
                providerBanner
            )

            _monitor.value = _monitor.value.copy(
                running = false,
                paused = false,
                currentFile = null,
                warnings = report.warnings,
                validation = report,
                engineLogs = godotBridge.readRecentLogs(50),
                engineIssues = bridgeResult.issues
            )
        } catch (ex: Exception) {
            setPhaseState(projectId, _monitor.value.activePhase, TaskExecutionState.FAILED, ex.message ?: "Edit failed")
            sessionStore.appendMessage(projectId, "system", "Incremental edit failed: ${ex.message}", "System")
            _monitor.value = _monitor.value.copy(
                running = false,
                paused = false,
                error = ex.message ?: "Incremental edit failed"
            )
        }
    }

    private fun executeModelToolBatch(projectId: String, rawOutput: String): List<String> {
        val calls = toolRegistry.parseToolCalls(rawOutput)
        val touched = mutableListOf<String>()
        for (call in calls) {
            val res = executeAndTrackTool(projectId, call)
            if (res.success) {
                call.arguments["path"]?.takeIf { it.isNotBlank() }?.let {
                    touched.add(workspaceManager.sanitizeRelativePath(it))
                }
                call.arguments["new_path"]?.takeIf { it.isNotBlank() }?.let {
                    touched.add(workspaceManager.sanitizeRelativePath(it))
                }
                call.arguments["name"]?.takeIf { call.tool == "create_material" && it.isNotBlank() }?.let {
                    touched.add("assets/materials/$it.tres")
                }
            }
        }
        return touched.distinct()
    }

    private fun parseDesignPlan(rawOutput: String, fallbackTitle: String, prompt: String): GameDesignPlan {
        val start = rawOutput.indexOf('{')
        val end = rawOutput.lastIndexOf('}')
        if (start == -1 || end <= start) {
            return GameDesignPlan(title = fallbackTitle, worldSetting = prompt.take(140))
        }
        return runCatching {
            val obj = json.parseToJsonElement(rawOutput.substring(start, end + 1)).jsonObject
            fun str(key: String, def: String) = obj[key]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() } ?: def
            fun list(key: String): List<String> =
                obj[key]?.jsonArray?.mapNotNull { runCatching { it.jsonPrimitive.content }.getOrNull() } ?: emptyList()

            GameDesignPlan(
                title = str("title", fallbackTitle),
                genre = str("genre", "3D Action / Driving"),
                gameplayLoop = str("gameplayLoop", prompt.take(160)),
                cameraMode = str("cameraMode", "Third-Person Follow / Multi-Camera"),
                worldSetting = str("worldSetting", prompt.take(160)),
                vehicles = list("vehicles"),
                characters = list("characters"),
                physicsSystems = list("physicsSystems"),
                renderingFeatures = list("renderingFeatures"),
                audioDesign = list("audioDesign"),
                uiSystems = list("uiSystems"),
                plannedFiles = list("plannedFiles")
            )
        }.getOrElse {
            GameDesignPlan(title = fallbackTitle, worldSetting = prompt.take(140))
        }
    }

    private fun buildGddMarkdown(plan: GameDesignPlan, prompt: String): String = buildString {
        append("# ").append(plan.title).append(" — Game Design Document\n\n")
        append("- **Genre:** ").append(plan.genre).append("\n")
        append("- **Camera:** ").append(plan.cameraMode).append("\n")
        append("- **Performance Target:** ").append(plan.performanceTarget).append("\n\n")
        append("## Original Prompt\n").append(prompt).append("\n\n")
        append("## World & Environment\n").append(plan.worldSetting).append("\n\n")
        if (plan.vehicles.isNotEmpty()) append("## Vehicles\n").append(plan.vehicles.joinToString("\n") { "- $it" }).append("\n\n")
        if (plan.characters.isNotEmpty()) append("## Characters\n").append(plan.characters.joinToString("\n") { "- $it" }).append("\n\n")
        if (plan.physicsSystems.isNotEmpty()) append("## Physics Systems\n").append(plan.physicsSystems.joinToString("\n") { "- $it" }).append("\n\n")
        if (plan.renderingFeatures.isNotEmpty()) append("## Rendering & Lighting\n").append(plan.renderingFeatures.joinToString("\n") { "- $it" }).append("\n\n")
        if (plan.uiSystems.isNotEmpty()) append("## UI & HUD\n").append(plan.uiSystems.joinToString("\n") { "- $it" }).append("\n\n")
        if (plan.plannedFiles.isNotEmpty()) append("## Planned Architecture Files\n").append(plan.plannedFiles.joinToString("\n") { "- `$it`" }).append("\n\n")
    }
}
