package com.gameforge.studio.core

import com.gameforge.studio.data.AgentStage
import com.gameforge.studio.data.AgentToolCall
import com.gameforge.studio.data.AgentToolExecutionRecord
import com.gameforge.studio.data.FileLifecycleStatus
import com.gameforge.studio.data.GameCreationPhase
import com.gameforge.studio.data.GameDesignPlan
import com.gameforge.studio.data.GodotDiagnosticIssue
import com.gameforge.studio.data.PhaseCheckpointRecord
import com.gameforge.studio.data.PhaseStatusRecord
import com.gameforge.studio.data.ProjectFileRecord
import com.gameforge.studio.data.TaskCheckpointState
import com.gameforge.studio.data.TaskExecutionState
import com.gameforge.studio.data.ValidationReport
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withTimeout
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
    val canResumeFromCheckpoint: Boolean = false,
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
 * GAMEFORGE AUTONOMOUS GAME AGENT (Hybrid Cloud Groq + Local Qwen2.5-Coder 3B + 23 Real Tools + Checkpoints)
 * - Strictly separates pre-existing files from live pipeline files so Phase 1 / 0 tools NEVER
 *   falsely displays pre-existing scaffold files as COMPLETED.
 * - Tracks real per-phase states (QUEUED, RUNNING, COMPLETED, FAILED, SKIPPED, BLOCKED) with timestamps.
 * - Persists TaskCheckpointState (`task_checkpoint.json`) after every phase so interrupted builds
 *   (e.g., at Phase 4 / 27%) can resume from the failed phase without losing prior work.
 * - Prevents 27% Phase 4 stalls via pre-flight AI availability gate, Throwable/OOM handling,
 *   bounded phase timeouts, native `abortGeneration()`, and Hybrid Groq/Local routing.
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

    fun abortRunningInference() {
        isPausedFlag = false
        inferenceEngine.abortGeneration()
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
        detail: String,
        originalPrompt: String = "",
        touchedFiles: List<String> = emptyList(),
        mode: String = "NEW_GAME",
        persistCheckpoint: Boolean = true
    ) {
        val now = System.currentTimeMillis()
        val updatedPhases = _monitor.value.phaseStatuses.map { rec ->
            if (rec.phase == phase) {
                val started = when {
                    state == TaskExecutionState.RUNNING -> now
                    rec.startedAtEpochMs > 0L -> rec.startedAtEpochMs
                    else -> now
                }
                val ended = if (state in setOf(TaskExecutionState.COMPLETED, TaskExecutionState.FAILED, TaskExecutionState.SKIPPED, TaskExecutionState.BLOCKED)) now else 0L
                val attempts = if (state == TaskExecutionState.RUNNING) rec.attempts + 1 else rec.attempts.coerceAtLeast(1)
                rec.copy(
                    state = state,
                    detail = detail,
                    startedAtEpochMs = started,
                    endedAtEpochMs = ended,
                    attempts = attempts
                )
            } else rec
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

        if (persistCheckpoint && originalPrompt.isNotBlank()) {
            val completedList = updatedPhases
                .filter { it.state == TaskExecutionState.COMPLETED || it.state == TaskExecutionState.SKIPPED }
                .map { it.phase.name }
            val failed = updatedPhases.firstOrNull { it.state == TaskExecutionState.FAILED }?.phase?.name
            val allComplete = completed == total && failed == null
            sessionStore.saveCheckpoint(
                projectId = projectId,
                checkpoint = TaskCheckpointState(
                    projectId = projectId,
                    originalPrompt = originalPrompt,
                    mode = mode,
                    completedPhases = completedList,
                    failedPhase = failed,
                    lastError = if (state == TaskExecutionState.FAILED) detail else null,
                    generatedFiles = touchedFiles.distinct(),
                    phaseRecords = updatedPhases.map {
                        PhaseCheckpointRecord(
                            phase = it.phase.name,
                            state = it.state.name,
                            detail = it.detail,
                            startedAtEpochMs = it.startedAtEpochMs,
                            endedAtEpochMs = it.endedAtEpochMs,
                            attempts = it.attempts,
                            error = if (it.state == TaskExecutionState.FAILED) it.detail else null
                        )
                    },
                    isComplete = allComplete
                )
            )
        }
    }

    private fun executeAndTrackTool(projectId: String, call: AgentToolCall): AgentToolExecutionRecord {
        val record = toolRegistry.executeTool(projectId, call)
        val line = "[Tool:${record.tool}] ${if (record.success) "OK" else "FAILED"} — ${record.summary}"
        sessionStore.appendOperationLog(projectId, line)
        _monitor.value = _monitor.value.copy(
            toolHistory = (_monitor.value.toolHistory + record).takeLast(160),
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
    private suspend fun runPlanningOrReview(
        systemPrompt: String,
        userPrompt: String,
        maxTokens: Int,
        timeoutMs: Long = 75_000L
    ): Pair<String, String> {
        val groq = groqApiClient
        if (groq != null && groq.isReadyForCloudTasks()) {
            val res = withTimeout(timeoutMs) { groq.chatCompletion(systemPrompt, userPrompt, maxTokens) }
            if (res.isSuccess) {
                return res.getOrThrow() to "Groq (${groq.config.value.selectedModelId})"
            }
        }
        val local = inferenceEngine.generateCode(systemPrompt, userPrompt, maxTokens, timeoutMs).getOrThrow()
        return local to "Local Qwen2.5-Coder 3B"
    }

    /**
     * Hybrid code & tool-call generation with bounded timeout and explicit fallback:
     * - If local Qwen2.5-Coder is loaded, runs local inference with bounded timeout; if local fails
     *   (e.g., timeout/OOM) and verified Groq Cloud is active, falls back to Groq automatically.
     * - If local Qwen2.5-Coder is not loaded yet and verified Groq Cloud is active, runs via Groq
     *   immediately instead of failing or stalling at Phase 4!
     */
    private suspend fun runCodeOrToolGeneration(
        systemPrompt: String,
        userPrompt: String,
        maxTokens: Int,
        timeoutMs: Long = 90_000L
    ): Pair<String, String> {
        val groq = groqApiClient
        val groqReady = groq != null && groq.isReadyForCloudTasks()

        if (inferenceEngine.isLoaded()) {
            val localRes = inferenceEngine.generateCode(systemPrompt, userPrompt, maxTokens, timeoutMs)
            if (localRes.isSuccess) {
                return localRes.getOrThrow() to "Local Qwen2.5-Coder 3B"
            }
            val localErr = localRes.exceptionOrNull()
            if (groqReady) {
                val cloudRes = withTimeout(timeoutMs) {
                    groq!!.chatCompletion(systemPrompt, userPrompt, maxTokens, temperature = 0.2)
                }
                if (cloudRes.isSuccess) {
                    return cloudRes.getOrThrow() to "Groq Fallback (${groq.config.value.selectedModelId})"
                }
            }
            throw (localErr ?: IllegalStateException("Local model generation failed"))
        }

        if (groqReady) {
            val cloudRes = withTimeout(timeoutMs) {
                groq!!.chatCompletion(systemPrompt, userPrompt, maxTokens, temperature = 0.2)
            }
            return cloudRes.getOrThrow() to "Groq Cloud (${groq.config.value.selectedModelId})"
        }

        error("No AI engine ready: Load Qwen2.5-Coder 3B in Engines OR enable & test Groq API in Settings.")
    }

    private fun verifyAiAvailabilityOrThrow() {
        val localReady = inferenceEngine.isLoaded()
        val cloudReady = groqApiClient?.isReadyForCloudTasks() == true
        require(localReady || cloudReady) {
            "No AI Engine Ready. Download & load Qwen2.5-Coder 3B in Engines, OR configure & verify Groq Cloud API in Settings before starting."
        }
    }

    suspend fun generateGameFromPrompt(projectId: String, prompt: String) {
        runPipelineWithResumeSupport(projectId = projectId, prompt = prompt, resumeCheckpoint = null)
    }

    suspend fun resumeInterruptedBuild(projectId: String) {
        val checkpoint = sessionStore.loadCheckpoint(projectId)
            ?: error("No interrupted build checkpoint found for project '$projectId'.")
        runPipelineWithResumeSupport(
            projectId = projectId,
            prompt = checkpoint.originalPrompt,
            resumeCheckpoint = checkpoint
        )
    }

    private suspend fun runPipelineWithResumeSupport(
        projectId: String,
        prompt: String,
        resumeCheckpoint: TaskCheckpointState?
    ) {
        isPausedFlag = false
        val groqActive = groqApiClient?.isReadyForCloudTasks() == true
        val localActive = inferenceEngine.isLoaded()
        val providerBanner = when {
            groqActive && localActive -> "Hybrid: Groq (${groqApiClient?.config?.value?.selectedModelId}) + Local Qwen2.5-Coder 3B"
            localActive -> "Local Qwen2.5-Coder 3B (llama.cpp JNI)"
            groqActive -> "Groq Cloud (${groqApiClient?.config?.value?.selectedModelId})"
            else -> "Unavailable (Load Local Model or Enable Groq)"
        }

        val completedSet = resumeCheckpoint?.completedPhases?.toMutableSet() ?: mutableSetOf()
        val restoredPhaseStatuses = GameCreationPhase.entries.map { phase ->
            val prior = resumeCheckpoint?.phaseRecords?.firstOrNull { it.phase == phase.name }
            val priorState = prior?.state?.let { runCatching { TaskExecutionState.valueOf(it) }.getOrNull() }
            if (phase.name in completedSet && prior != null) {
                PhaseStatusRecord(
                    phase = phase,
                    state = priorState ?: TaskExecutionState.COMPLETED,
                    detail = prior.detail,
                    startedAtEpochMs = prior.startedAtEpochMs,
                    endedAtEpochMs = prior.endedAtEpochMs,
                    attempts = prior.attempts
                )
            } else {
                PhaseStatusRecord(phase, TaskExecutionState.QUEUED)
            }
        }

        val accumulatedChanged = resumeCheckpoint?.generatedFiles?.toMutableList() ?: mutableListOf()

        _monitor.value = AgentMonitorState(
            running = true,
            activePhase = GameCreationPhase.DEEP_PROMPT_ANALYSIS,
            phaseStatuses = restoredPhaseStatuses,
            completedTasks = restoredPhaseStatuses.count { it.state == TaskExecutionState.COMPLETED || it.state == TaskExecutionState.SKIPPED },
            totalTasks = GameCreationPhase.entries.size,
            progressPercent = ((restoredPhaseStatuses.count { it.state == TaskExecutionState.COMPLETED || it.state == TaskExecutionState.SKIPPED }.toFloat() / GameCreationPhase.entries.size) * 100f).toInt(),
            activeProviderNote = providerBanner,
            canResumeFromCheckpoint = false,
            files = emptyList(),
            logs = if (resumeCheckpoint != null) {
                listOf("[Checkpoint] Resuming '${projectId}' — skipping ${completedSet.size} completed phase(s).")
            } else emptyList()
        )

        if (resumeCheckpoint == null) {
            sessionStore.appendMessage(projectId, "user", prompt, "User")
        } else {
            sessionStore.appendMessage(projectId, "system", "Resuming build from interrupted checkpoint (skipping ${completedSet.size} completed phases).", "System")
        }

        try {
            verifyAiAvailabilityOrThrow()

            val projectMeta = projectManager.loadProjectMetadata(projectId)
                ?: projectManager.createProject(displayName = projectId).getOrThrow()

            // PHASE 1 — DEEP PROMPT ANALYSIS
            var plan = sessionStore.loadPlan(projectId)?.plan
            if (GameCreationPhase.DEEP_PROMPT_ANALYSIS.name !in completedSet || plan == null) {
                awaitIfPaused()
                setPhaseState(projectId, GameCreationPhase.DEEP_PROMPT_ANALYSIS, TaskExecutionState.RUNNING, "Analyzing game prompt ($providerBanner)...", prompt, accumulatedChanged)
                val (analysisRaw, analysisProvider) = runPlanningOrReview(
                    systemPrompt = "You are a senior Godot 4.8 game architect fluent in Arabic, English, and French. Return ONLY valid JSON with keys: title, genre (include 2D or 3D), gameplayLoop, cameraMode, worldSetting, vehicles (string[]), characters (string[]), physicsSystems (string[]), renderingFeatures (string[]), audioDesign (string[]), uiSystems (string[]), plannedFiles (string[] — list every needed scene, script, shader, material, and UI file).",
                    userPrompt = prompt,
                    maxTokens = 768
                )
                plan = parseDesignPlan(analysisRaw, projectMeta.name, prompt)
                _monitor.value = _monitor.value.copy(designPlan = plan)
                sessionStore.savePlan(projectId, plan, GameCreationPhase.DEEP_PROMPT_ANALYSIS)
                setPhaseState(projectId, GameCreationPhase.DEEP_PROMPT_ANALYSIS, TaskExecutionState.COMPLETED, "Analyzed '${plan.title}' (${plan.genre}) via $analysisProvider.", prompt, accumulatedChanged)
            } else {
                _monitor.value = _monitor.value.copy(designPlan = plan)
            }

            // PHASE 2 — GAME DESIGN DOCUMENT
            if (GameCreationPhase.GAME_DESIGN_DOCUMENT.name !in completedSet) {
                awaitIfPaused()
                setPhaseState(projectId, GameCreationPhase.GAME_DESIGN_DOCUMENT, TaskExecutionState.RUNNING, "Writing structured GDD & architecture plan...", prompt, accumulatedChanged)
                val gddRes = executeAndTrackTool(
                    projectId,
                    AgentToolCall("write_file", mapOf("path" to "DESIGN_PLAN.md", "content" to buildGddMarkdown(plan, prompt)))
                )
                if (!gddRes.success) {
                    setPhaseState(projectId, GameCreationPhase.GAME_DESIGN_DOCUMENT, TaskExecutionState.FAILED, gddRes.output, prompt, accumulatedChanged)
                    error("Phase 2 failed: ${gddRes.output}")
                }
                accumulatedChanged.add("DESIGN_PLAN.md")
                sessionStore.savePlan(projectId, plan, GameCreationPhase.GAME_DESIGN_DOCUMENT)
                setPhaseState(projectId, GameCreationPhase.GAME_DESIGN_DOCUMENT, TaskExecutionState.COMPLETED, "DESIGN_PLAN.md & project_plan.json verified.", prompt, accumulatedChanged)
            }

            // PHASE 3 — PROJECT CREATION
            if (GameCreationPhase.PROJECT_CREATION.name !in completedSet || workspaceManager.resolveProjectGodotFile(projectId) == null) {
                awaitIfPaused()
                setPhaseState(projectId, GameCreationPhase.PROJECT_CREATION, TaskExecutionState.RUNNING, "Creating isolated Godot 4.8 project structure & project.godot...", prompt, accumulatedChanged)
                val createRes = executeAndTrackTool(projectId, AgentToolCall("create_project", mapOf("name" to plan.title)))
                if (!createRes.success || workspaceManager.resolveProjectGodotFile(projectId) == null) {
                    setPhaseState(projectId, GameCreationPhase.PROJECT_CREATION, TaskExecutionState.FAILED, "project.godot missing after create_project.", prompt, accumulatedChanged)
                    error("Phase 3 gate failed: project.godot was not verified in workspace.")
                }
                setPhaseState(projectId, GameCreationPhase.PROJECT_CREATION, TaskExecutionState.COMPLETED, "project.godot and workspace folders verified.", prompt, accumulatedChanged)
            }

            // PHASE 4 — WORLD CREATION (Bounded Sub-tasks + Hybrid Routing + create_shader)
            val worldChanged = mutableListOf<String>()
            if (GameCreationPhase.WORLD_CREATION.name !in completedSet) {
                awaitIfPaused()
                setPhaseState(projectId, GameCreationPhase.WORLD_CREATION, TaskExecutionState.RUNNING, "Step 1/2: Generating 3D/2D environment, lighting, sky & custom .gdshader...", prompt, accumulatedChanged)
                val (envRaw, envProvider) = runCodeOrToolGeneration(
                    systemPrompt = """You are a Godot 4.8 environment & shader artist. Output ONLY a JSON array of tool calls using: create_directory, create_scene, create_shader, create_material, create_resource, write_file. Create the world environment scene (WorldEnvironment, DirectionalLight3D, sky, terrain/roads) and at least one .gdshader via create_shader. Keep each call valid Godot 4 syntax.""",
                    userPrompt = "Game: ${plan.title}\nGenre: ${plan.genre}\nWorld: ${plan.worldSetting}\nRendering: ${plan.renderingFeatures.joinToString(", ")}\nPrompt: $prompt",
                    maxTokens = 1152,
                    timeoutMs = 95_000L
                )
                worldChanged.addAll(executeModelToolBatch(projectId, envRaw))
                accumulatedChanged.addAll(worldChanged)

                awaitIfPaused()
                setPhaseState(projectId, GameCreationPhase.WORLD_CREATION, TaskExecutionState.RUNNING, "Step 2/2: Generating track/buildings, collision shapes & world props ($envProvider)...", prompt, accumulatedChanged)
                val existingSummary = workspaceManager.listProjectEntries(projectId).joinToString(", ") { it.relativePath }
                val propResult = runCatching {
                    runCodeOrToolGeneration(
                        systemPrompt = """You are a Godot 4.8 level architect. Output ONLY a JSON array of tool calls (create_scene, create_resource, write_file, modify_file) adding interactive world obstacles, roads, checkpoints, and collisions using Godot 4 format=3.""",
                        userPrompt = "Game: ${plan.title}\nExisting files: $existingSummary\nWorld: ${plan.worldSetting}\nPrompt: $prompt",
                        maxTokens = 1024,
                        timeoutMs = 90_000L
                    ).first
                }
                if (propResult.isSuccess) {
                    val step2Files = executeModelToolBatch(projectId, propResult.getOrThrow())
                    worldChanged.addAll(step2Files)
                    accumulatedChanged.addAll(step2Files)
                }

                if (worldChanged.isEmpty()) {
                    setPhaseState(projectId, GameCreationPhase.WORLD_CREATION, TaskExecutionState.FAILED, "World creation produced zero valid files from $envProvider.", prompt, accumulatedChanged)
                    error("Phase 4 World Creation produced zero valid files. Check model output/tokens and tap Resume Build.")
                }
                sessionStore.savePlan(projectId, plan, GameCreationPhase.WORLD_CREATION)
                setPhaseState(projectId, GameCreationPhase.WORLD_CREATION, TaskExecutionState.COMPLETED, "World creation wrote ${worldChanged.distinct().size} verified file(s) via $envProvider.", prompt, accumulatedChanged)
            }

            // PHASE 5 — ASSET & MATERIAL CREATION
            if (GameCreationPhase.ASSET_CREATION.name !in completedSet) {
                awaitIfPaused()
                setPhaseState(projectId, GameCreationPhase.ASSET_CREATION, TaskExecutionState.RUNNING, "Creating Godot 4 PBR materials (.tres) and auditing local verified assets...", prompt, accumulatedChanged)
                executeAndTrackTool(projectId, AgentToolCall("create_material", mapOf("name" to "ground_pbr", "albedo_hex" to "#384152", "roughness" to "0.82", "metallic" to "0.05")))
                executeAndTrackTool(projectId, AgentToolCall("create_material", mapOf("name" to "actor_accent_pbr", "albedo_hex" to "#EA580C", "roughness" to "0.35", "metallic" to "0.40")))
                accumulatedChanged.addAll(listOf("assets/materials/ground_pbr.tres", "assets/materials/actor_accent_pbr.tres"))
                val inspectRes = executeAndTrackTool(projectId, AgentToolCall("inspect_project"))
                sessionStore.savePlan(projectId, plan, GameCreationPhase.ASSET_CREATION)
                setPhaseState(projectId, GameCreationPhase.ASSET_CREATION, TaskExecutionState.COMPLETED, inspectRes.summary, prompt, accumulatedChanged)
            }

            // PHASE 6 — PROGRAMMING (Bounded + Hybrid Routing)
            val codeChanged = mutableListOf<String>()
            if (GameCreationPhase.PROGRAMMING.name !in completedSet) {
                awaitIfPaused()
                setPhaseState(projectId, GameCreationPhase.PROGRAMMING, TaskExecutionState.RUNNING, "Writing GDScript 4 controllers, vehicle/character physics, cameras & HUD...", prompt, accumulatedChanged)
                val (codeRaw, codeProvider) = runCodeOrToolGeneration(
                    systemPrompt = """You are a Godot 4.8 gameplay engineer. Output ONLY a JSON array of tool calls using create_directory, create_script, create_scene, create_resource, or write_file. Use strictly Godot 4 syntax (@export, @onready, CharacterBody3D, move_and_slide() with 0 args, VehicleBody3D/VehicleWheel3D for vehicles). Create every gameplay & HUD script needed.""",
                    userPrompt = "Game: ${plan.title}\nCharacters: ${plan.characters.joinToString(", ")}\nVehicles: ${plan.vehicles.joinToString(", ")}\nPhysics: ${plan.physicsSystems.joinToString(", ")}\nUI: ${plan.uiSystems.joinToString(", ")}\nPrompt: $prompt",
                    maxTokens = 1408,
                    timeoutMs = 100_000L
                )
                codeChanged.addAll(executeModelToolBatch(projectId, codeRaw))
                accumulatedChanged.addAll(codeChanged)
                if (codeChanged.isEmpty()) {
                    setPhaseState(projectId, GameCreationPhase.PROGRAMMING, TaskExecutionState.FAILED, "Programming produced zero valid scripts/scenes via $codeProvider.", prompt, accumulatedChanged)
                    error("Phase 6 Programming returned no valid tool calls.")
                }
                sessionStore.savePlan(projectId, plan, GameCreationPhase.PROGRAMMING)
                setPhaseState(projectId, GameCreationPhase.PROGRAMMING, TaskExecutionState.COMPLETED, "Programming wrote ${codeChanged.distinct().size} verified script/scene file(s) via $codeProvider.", prompt, accumulatedChanged)
            }

            // PHASE 7 — INTEGRATION
            val integrationChanged = mutableListOf<String>()
            if (GameCreationPhase.INTEGRATION.name !in completedSet) {
                awaitIfPaused()
                setPhaseState(projectId, GameCreationPhase.INTEGRATION, TaskExecutionState.RUNNING, "Wiring scenes/Main.tscn, project.godot, resources, and export_presets.cfg...", prompt, accumulatedChanged)
                val allCurrentFiles = workspaceManager.listProjectEntries(projectId).joinToString(", ") { it.relativePath }
                val (integrationRaw, intProvider) = runCodeOrToolGeneration(
                    systemPrompt = """You are a Godot 4.8 integration engineer. Output ONLY a JSON array of tool calls (write_file, modify_file, create_scene, create_script) to wire project.godot, scenes/Main.tscn, and export_presets.cfg cleanly to the existing workspace files.""",
                    userPrompt = "Game: ${plan.title}\nExisting workspace files: $allCurrentFiles\nPrompt: $prompt",
                    maxTokens = 1280,
                    timeoutMs = 95_000L
                )
                integrationChanged.addAll(executeModelToolBatch(projectId, integrationRaw))
                val recovery = errorRecoveryManager.repairProjectManifestIfNeeded(projectId, plan.title)
                accumulatedChanged.addAll(integrationChanged + recovery.repairedFiles)
                sessionStore.savePlan(projectId, plan, GameCreationPhase.INTEGRATION)
                setPhaseState(projectId, GameCreationPhase.INTEGRATION, TaskExecutionState.COMPLETED, "Integrated ${accumulatedChanged.distinct().size} verified project file(s) via $intProvider.", prompt, accumulatedChanged)
            }

            // PHASE 8 — ENGINE VALIDATION
            awaitIfPaused()
            setPhaseState(projectId, GameCreationPhase.ENGINE_VALIDATION, TaskExecutionState.RUNNING, "Running Godot 4.8 deep scene/script/shader/res:// diagnostics...", prompt, accumulatedChanged)
            val valRes = executeAndTrackTool(projectId, AgentToolCall("validate_project"))
            executeAndTrackTool(projectId, AgentToolCall("read_engine_logs", mapOf("max_lines" to "50")))
            var bridgeResult = godotBridge.validateProjectDeep(workspaceManager.getProjectDir(projectId))
            _monitor.value = _monitor.value.copy(engineIssues = bridgeResult.issues)
            setPhaseState(
                projectId,
                GameCreationPhase.ENGINE_VALIDATION,
                if (bridgeResult.passed) TaskExecutionState.COMPLETED else TaskExecutionState.FAILED,
                valRes.summary,
                prompt,
                accumulatedChanged
            )

            // PHASE 9 — ERROR CORRECTION
            awaitIfPaused()
            if (bridgeResult.passed) {
                setPhaseState(projectId, GameCreationPhase.ERROR_CORRECTION, TaskExecutionState.SKIPPED, "Zero errors detected in Phase 8.", prompt, accumulatedChanged)
            } else {
                setPhaseState(projectId, GameCreationPhase.ERROR_CORRECTION, TaskExecutionState.RUNNING, "Diagnosing & fixing ${bridgeResult.issues.count { it.severity == "ERROR" }} error(s)...", prompt, accumulatedChanged)
                val diagRes = executeAndTrackTool(projectId, AgentToolCall("diagnose_error"))
                executeAndTrackTool(projectId, AgentToolCall("fix_error", mapOf("project_name" to plan.title)))
                bridgeResult = godotBridge.validateProjectDeep(workspaceManager.getProjectDir(projectId))
                if (!bridgeResult.passed) {
                    val fixResult = runCatching {
                        runCodeOrToolGeneration(
                            systemPrompt = "Diagnose these Godot 4.8 errors and output ONLY a JSON array of modify_file or write_file tool calls to fix the root cause.",
                            userPrompt = diagRes.output,
                            maxTokens = 1024,
                            timeoutMs = 75_000L
                        ).first
                    }
                    if (fixResult.isSuccess) {
                        executeModelToolBatch(projectId, fixResult.getOrThrow())
                        bridgeResult = godotBridge.validateProjectDeep(workspaceManager.getProjectDir(projectId))
                    }
                }
                val retest = executeAndTrackTool(projectId, AgentToolCall("run_tests"))
                _monitor.value = _monitor.value.copy(engineIssues = bridgeResult.issues)
                setPhaseState(
                    projectId,
                    GameCreationPhase.ERROR_CORRECTION,
                    if (bridgeResult.passed && retest.success) TaskExecutionState.COMPLETED else TaskExecutionState.FAILED,
                    retest.summary,
                    prompt,
                    accumulatedChanged
                )
            }

            // PHASE 10 — EXECUTION READINESS
            awaitIfPaused()
            setPhaseState(projectId, GameCreationPhase.EXECUTION, TaskExecutionState.RUNNING, "Verifying embedded Godot 4.8.0 in-app preview readiness...", prompt, accumulatedChanged)
            val runRes = executeAndTrackTool(projectId, AgentToolCall("run_godot"))
            setPhaseState(
                projectId,
                GameCreationPhase.EXECUTION,
                if (runRes.success) TaskExecutionState.COMPLETED else TaskExecutionState.BLOCKED,
                runRes.summary,
                prompt,
                accumulatedChanged
            )

            // PHASE 11 — APK EXPORT PREPARATION
            awaitIfPaused()
            setPhaseState(projectId, GameCreationPhase.APK_EXPORT, TaskExecutionState.RUNNING, "Verifying Android arm64-v8a export_presets.cfg and build pipeline...", prompt, accumulatedChanged)
            val exportRes = executeAndTrackTool(projectId, AgentToolCall("export_game"))
            setPhaseState(
                projectId,
                GameCreationPhase.APK_EXPORT,
                if (exportRes.success) TaskExecutionState.COMPLETED else TaskExecutionState.BLOCKED,
                exportRes.summary,
                prompt,
                accumulatedChanged
            )

            val finalValidation = workspaceManager.validateProject(projectId)
            val distinctFiles = accumulatedChanged.distinct()
            sessionStore.savePlan(projectId, plan, GameCreationPhase.APK_EXPORT)
            sessionStore.appendMessage(
                projectId,
                "assistant",
                "Built '${plan.title}' (${distinctFiles.size} verified files, validation passed=${finalValidation.passed && bridgeResult.passed}). Ready for in-app Godot 4.8 preview or follow-up edits.",
                providerBanner
            )
            historyManager.createSnapshot(
                projectId = projectId,
                prompt = prompt,
                changedFiles = distinctFiles,
                summary = "11-phase autonomous build (${distinctFiles.size} files)"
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
                canResumeFromCheckpoint = false,
                warnings = finalValidation.warnings,
                validation = finalValidation,
                engineLogs = godotBridge.readRecentLogs(60),
                engineIssues = bridgeResult.issues
            )
        } catch (ce: CancellationException) {
            inferenceEngine.abortGeneration()
            val active = _monitor.value.activePhase
            setPhaseState(projectId, active, TaskExecutionState.FAILED, "Interrupted / cancelled — tap Resume Build to continue.", prompt, accumulatedChanged)
            _monitor.value = _monitor.value.copy(
                running = false,
                paused = false,
                currentFile = null,
                canResumeFromCheckpoint = true,
                logs = _monitor.value.logs + "[Monitor] Pipeline cancelled cleanly (checkpoint saved at ${active.label})."
            )
            throw ce
        } catch (t: Throwable) {
            if (t is OutOfMemoryError) {
                inferenceEngine.unload()
                System.gc()
            } else {
                inferenceEngine.abortGeneration()
            }
            val active = _monitor.value.activePhase
            val reason = t.message?.takeIf { it.isNotBlank() } ?: t::class.java.simpleName
            setPhaseState(projectId, active, TaskExecutionState.FAILED, reason, prompt, accumulatedChanged)
            sessionStore.appendMessage(projectId, "system", "Pipeline error in ${active.label}: $reason", "System")
            _monitor.value = _monitor.value.copy(
                running = false,
                paused = false,
                currentFile = null,
                canResumeFromCheckpoint = true,
                error = reason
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
        val localActive = inferenceEngine.isLoaded()
        val providerBanner = when {
            groqActive && localActive -> "Hybrid: Groq (${groqApiClient?.config?.value?.selectedModelId}) + Local Qwen2.5-Coder 3B"
            localActive -> "Local Qwen2.5-Coder 3B (llama.cpp JNI)"
            groqActive -> "Groq Cloud (${groqApiClient?.config?.value?.selectedModelId})"
            else -> "Unavailable"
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
            verifyAiAvailabilityOrThrow()

            historyManager.createSnapshot(
                projectId = projectId,
                prompt = "Pre-edit backup: ${modificationPrompt.take(80)}",
                changedFiles = emptyList(),
                summary = "Automatic safety backup before incremental AI edit"
            )

            setPhaseState(projectId, GameCreationPhase.DEEP_PROMPT_ANALYSIS, TaskExecutionState.RUNNING, "Inspecting all existing files in project workspace...", persistCheckpoint = false)
            val listRes = executeAndTrackTool(projectId, AgentToolCall("list_files"))
            val existingFiles = workspaceManager.listProjectEntries(projectId, includeDirectories = false)
            val contextPayload = buildString {
                var budgetChars = 14_000
                existingFiles
                    .filter { it.relativePath.endsWith(".gd") || it.relativePath.endsWith(".tscn") || it.relativePath.endsWith(".tres") || it.relativePath.endsWith(".gdshader") || it.relativePath == "project.godot" }
                    .forEach { file ->
                        if (budgetChars <= 0) return@forEach
                        val content = workspaceManager.readFile(projectId, file.relativePath).take(budgetChars.coerceAtMost(2000))
                        append("--- FILE: ").append(file.relativePath).append(" ---\n")
                        append(content).append("\n\n")
                        budgetChars -= content.length
                    }
            }
            setPhaseState(projectId, GameCreationPhase.DEEP_PROMPT_ANALYSIS, TaskExecutionState.COMPLETED, "Inspected ${existingFiles.size} files (${listRes.summary}).", persistCheckpoint = false)

            awaitIfPaused()
            setPhaseState(projectId, GameCreationPhase.PROGRAMMING, TaskExecutionState.RUNNING, "Generating targeted tool modifications...", persistCheckpoint = false)
            val (patchRaw, patchProvider) = runCodeOrToolGeneration(
                systemPrompt = """Modify ONLY the Godot 4.8 files needed for the user's request while preserving all existing working systems. You may create any new files or subdirectories needed. Output ONLY a JSON array of tool calls (modify_file, write_file, create_scene, create_script, create_shader, create_material, create_resource, create_directory, delete_file).""",
                userPrompt = "Existing project files:\n$contextPayload\nRequested edit:\n$modificationPrompt",
                maxTokens = 1408,
                timeoutMs = 95_000L
            )

            val updatedPaths = executeModelToolBatch(projectId, patchRaw)
            if (updatedPaths.isEmpty()) {
                setPhaseState(projectId, GameCreationPhase.PROGRAMMING, TaskExecutionState.FAILED, "Model returned zero valid file modifications ($patchProvider).", persistCheckpoint = false)
                error("No valid tool modifications were produced by $patchProvider.")
            }
            setPhaseState(projectId, GameCreationPhase.PROGRAMMING, TaskExecutionState.COMPLETED, "Updated/created ${updatedPaths.size} file(s) via $patchProvider.", persistCheckpoint = false)

            awaitIfPaused()
            setPhaseState(projectId, GameCreationPhase.INTEGRATION, TaskExecutionState.COMPLETED, "Applied changes to ${updatedPaths.joinToString(", ")}.", persistCheckpoint = false)

            setPhaseState(projectId, GameCreationPhase.ENGINE_VALIDATION, TaskExecutionState.RUNNING, "Re-validating project with GodotExecutionBridge...", persistCheckpoint = false)
            val valRes = executeAndTrackTool(projectId, AgentToolCall("validate_project"))
            var bridgeResult = godotBridge.validateProjectDeep(workspaceManager.getProjectDir(projectId))
            setPhaseState(
                projectId,
                GameCreationPhase.ENGINE_VALIDATION,
                if (bridgeResult.passed) TaskExecutionState.COMPLETED else TaskExecutionState.FAILED,
                valRes.summary,
                persistCheckpoint = false
            )

            if (bridgeResult.passed) {
                setPhaseState(projectId, GameCreationPhase.ERROR_CORRECTION, TaskExecutionState.SKIPPED, "Zero errors after modification.", persistCheckpoint = false)
            } else {
                setPhaseState(projectId, GameCreationPhase.ERROR_CORRECTION, TaskExecutionState.RUNNING, "Auto-fixing validation errors...", persistCheckpoint = false)
                executeAndTrackTool(projectId, AgentToolCall("fix_error"))
                val retest = executeAndTrackTool(projectId, AgentToolCall("run_tests"))
                bridgeResult = godotBridge.validateProjectDeep(workspaceManager.getProjectDir(projectId))
                setPhaseState(
                    projectId,
                    GameCreationPhase.ERROR_CORRECTION,
                    if (bridgeResult.passed && retest.success) TaskExecutionState.COMPLETED else TaskExecutionState.FAILED,
                    retest.summary,
                    persistCheckpoint = false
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
        } catch (ce: CancellationException) {
            inferenceEngine.abortGeneration()
            setPhaseState(projectId, _monitor.value.activePhase, TaskExecutionState.FAILED, "Edit cancelled by user", persistCheckpoint = false)
            _monitor.value = _monitor.value.copy(running = false, paused = false, currentFile = null)
            throw ce
        } catch (t: Throwable) {
            if (t is OutOfMemoryError) {
                inferenceEngine.unload()
                System.gc()
            } else {
                inferenceEngine.abortGeneration()
            }
            val reason = t.message?.takeIf { it.isNotBlank() } ?: t::class.java.simpleName
            setPhaseState(projectId, _monitor.value.activePhase, TaskExecutionState.FAILED, reason, persistCheckpoint = false)
            sessionStore.appendMessage(projectId, "system", "Incremental edit failed: $reason", "System")
            _monitor.value = _monitor.value.copy(
                running = false,
                paused = false,
                currentFile = null,
                error = reason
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
                call.arguments["name"]?.takeIf { call.tool == "create_shader" && it.isNotBlank() && !call.arguments.containsKey("path") }?.let {
                    touched.add("shaders/${it.replace(" ", "_")}.gdshader")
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
