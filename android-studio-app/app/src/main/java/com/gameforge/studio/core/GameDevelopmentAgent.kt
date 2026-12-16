package com.gameforge.studio.core

import com.gameforge.studio.data.AgentStage
import com.gameforge.studio.data.AgentToolCall
import com.gameforge.studio.data.AgentToolExecutionRecord
import com.gameforge.studio.data.FileLifecycleStatus
import com.gameforge.studio.data.GameCreationPhase
import com.gameforge.studio.data.GameDesignPlan
import com.gameforge.studio.data.GodotDiagnosticIssue
import com.gameforge.studio.data.ProjectFileRecord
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
    val currentFile: String? = null,
    val completedTasks: Int = 0,
    val totalTasks: Int = 11,
    val progressPercent: Int = 0,
    val designPlan: GameDesignPlan? = null,
    val files: List<ProjectFileRecord> = emptyList(),
    val toolHistory: List<AgentToolExecutionRecord> = emptyList(),
    val engineLogs: List<String> = emptyList(),
    val engineIssues: List<GodotDiagnosticIssue> = emptyList(),
    val logs: List<String> = emptyList(),
    val warnings: List<String> = emptyList(),
    val validation: ValidationReport? = null,
    val error: String? = null
)

/**
 * GAMEFORGE AUTONOMOUS GAME AGENT
 * Executes an 11-phase prompt-to-playable Godot 4 workflow backed by 16 real sandboxed tools
 * (AgentToolRegistry), real GodotExecutionBridge validation/logs, real AssetManager PBR materials,
 * task-based progress calculation, pause/resume/cancel, and incremental prompt-based editing.
 */
class GameDevelopmentAgent(
    private val inferenceEngine: AIInferenceEngine,
    private val workspaceManager: WorkspaceManager,
    private val projectManager: ProjectManager,
    private val historyManager: ProjectHistoryManager,
    private val errorRecoveryManager: ErrorRecoveryManager,
    private val assetManager: AssetManager = AssetManager(workspaceManager),
    private val godotBridge: GodotExecutionBridge = GodotExecutionBridge()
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

    private fun updatePhaseProgress(
        phase: GameCreationPhase,
        completedTasks: Int,
        totalTasks: Int,
        message: String,
        currentFile: String? = null
    ) {
        val safeTotal = totalTasks.coerceAtLeast(1)
        val pct = ((completedTasks.toFloat() / safeTotal.toFloat()) * 100f).toInt().coerceIn(0, 100)
        _monitor.value = _monitor.value.copy(
            activeStage = phaseToLegacyStage(phase),
            activePhase = phase,
            currentFile = currentFile,
            completedTasks = completedTasks,
            totalTasks = safeTotal,
            progressPercent = pct,
            engineLogs = godotBridge.readRecentLogs(40),
            logs = _monitor.value.logs + "[Phase ${phase.index}/11 · ${phase.label}] $message"
        )
    }

    private fun executeAndTrackTool(projectId: String, call: AgentToolCall): AgentToolExecutionRecord {
        val record = toolRegistry.executeTool(projectId, call)
        _monitor.value = _monitor.value.copy(
            toolHistory = (_monitor.value.toolHistory + record).takeLast(60),
            engineLogs = godotBridge.readRecentLogs(40),
            logs = _monitor.value.logs + "[Tool:${record.tool}] ${if (record.success) "OK" else "FAIL"} — ${record.summary}"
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
            currentFile = if (status == FileLifecycleStatus.COMPLETED) null else clean,
            files = existing.sortedBy { it.relativePath }
        )
    }

    suspend fun generateGameFromPrompt(projectId: String, prompt: String) {
        isPausedFlag = false
        val totalPhases = 11
        _monitor.value = AgentMonitorState(
            running = true,
            totalTasks = totalPhases,
            files = workspaceManager.listProjectEntries(projectId, includeDirectories = false)
        )

        try {
            val projectMeta = projectManager.loadProjectMetadata(projectId)
                ?: projectManager.createProject(displayName = projectId).getOrThrow()

            // PHASE 1 — DEEP PROMPT ANALYSIS
            awaitIfPaused()
            updatePhaseProgress(GameCreationPhase.DEEP_PROMPT_ANALYSIS, 0, totalPhases, "Analyzing game prompt with local Qwen2.5-Coder...")
            val analysisRaw = inferenceEngine.generateCode(
                systemPrompt = "You are a senior Godot 4 game architect. Return ONLY valid JSON with keys: title, genre, gameplayLoop, cameraMode, worldSetting, vehicles (string[]), characters (string[]), physicsSystems (string[]), renderingFeatures (string[]), audioDesign (string[]), uiSystems (string[]), plannedFiles (string[]).",
                userPrompt = prompt,
                maxTokens = 512
            ).getOrThrow()
            val plan = parseDesignPlan(analysisRaw, projectMeta.name, prompt)
            _monitor.value = _monitor.value.copy(designPlan = plan)
            updatePhaseProgress(GameCreationPhase.DEEP_PROMPT_ANALYSIS, 1, totalPhases, "Extracted specification for '${plan.title}' (${plan.genre}).")

            // PHASE 2 — GAME DESIGN DOCUMENT
            awaitIfPaused()
            updatePhaseProgress(GameCreationPhase.GAME_DESIGN_DOCUMENT, 1, totalPhases, "Writing structured Game Design Document (DESIGN_PLAN.md)...")
            val gddRes = executeAndTrackTool(
                projectId,
                AgentToolCall("write_file", mapOf("path" to "DESIGN_PLAN.md", "content" to buildGddMarkdown(plan, prompt)))
            )
            if (!gddRes.success) error("Phase 2 failed: ${gddRes.output}")
            updatePhaseProgress(GameCreationPhase.GAME_DESIGN_DOCUMENT, 2, totalPhases, "GDD verified on disk.")

            // PHASE 3 — PROJECT CREATION (Phase Gate: project.godot MUST exist & pass)
            awaitIfPaused()
            updatePhaseProgress(GameCreationPhase.PROJECT_CREATION, 2, totalPhases, "Verifying Godot 4 project scaffold & project.godot...")
            val createRes = executeAndTrackTool(projectId, AgentToolCall("create_project", mapOf("name" to plan.title)))
            if (!createRes.success || workspaceManager.resolveProjectGodotFile(projectId) == null) {
                error("Phase 3 gate failed: project.godot was not verified in workspace.")
            }
            updatePhaseProgress(GameCreationPhase.PROJECT_CREATION, 3, totalPhases, "Verified project.godot and directory tree.")

            // PHASE 4 — WORLD CREATION
            awaitIfPaused()
            updatePhaseProgress(GameCreationPhase.WORLD_CREATION, 3, totalPhases, "Generating 3D world, DirectionalLight3D shadows, WorldEnvironment & terrain/roads...")
            val worldRaw = inferenceEngine.generateCode(
                systemPrompt = """You are a Godot 4.3 3D technical artist. Output ONLY a JSON array of tool calls: [{"tool":"create_scene"|"create_script"|"create_material"|"write_file","arguments":{...}}]. Create realistic 3D lighting, ProceduralSkyMaterial, floor/roads, collisions, and shaders.""",
                userPrompt = "Game: ${plan.title}\nWorld: ${plan.worldSetting}\nRendering: ${plan.renderingFeatures.joinToString(", ")}\nPrompt: $prompt",
                maxTokens = 1280
            ).getOrThrow()
            val worldChanged = executeModelToolBatch(projectId, worldRaw)
            updatePhaseProgress(GameCreationPhase.WORLD_CREATION, 4, totalPhases, "World phase executed ${worldChanged.size} tool operation(s).")

            // PHASE 5 — ASSET CREATION (Real PBR .tres materials + inspect verified local assets)
            awaitIfPaused()
            updatePhaseProgress(GameCreationPhase.ASSET_CREATION, 4, totalPhases, "Creating Godot 4 PBR materials (.tres) and auditing local assets...")
            executeAndTrackTool(
                projectId,
                AgentToolCall("create_material", mapOf("name" to "ground_pbr", "albedo_hex" to "#384152", "roughness" to "0.82", "metallic" to "0.05"))
            )
            executeAndTrackTool(
                projectId,
                AgentToolCall("create_material", mapOf("name" to "actor_accent_pbr", "albedo_hex" to "#EA580C", "roughness" to "0.35", "metallic" to "0.40"))
            )
            val assetInspect = executeAndTrackTool(projectId, AgentToolCall("inspect_project"))
            updatePhaseProgress(GameCreationPhase.ASSET_CREATION, 5, totalPhases, "PBR materials ready; ${assetInspect.summary}. External GLB models can be imported in Explorer.")

            // PHASE 6 — PROGRAMMING
            awaitIfPaused()
            updatePhaseProgress(GameCreationPhase.PROGRAMMING, 5, totalPhases, "Generating GDScript 4 controllers (CharacterBody3D / VehicleBody3D, Camera3D, HUD, Main Menu)...")
            val codeRaw = inferenceEngine.generateCode(
                systemPrompt = """You are a Godot 4.3 gameplay engineer. Output ONLY a JSON array of tool calls using tools create_script, create_scene, or write_file. Use strictly Godot 4 syntax (@export, @onready, CharacterBody3D, move_and_slide() with 0 args, VehicleBody3D/VehicleWheel3D when vehicles are requested).""",
                userPrompt = "Game: ${plan.title}\nCharacters: ${plan.characters.joinToString(", ")}\nVehicles: ${plan.vehicles.joinToString(", ")}\nPhysics: ${plan.physicsSystems.joinToString(", ")}\nUI: ${plan.uiSystems.joinToString(", ")}\nPrompt: $prompt",
                maxTokens = 1536
            ).getOrThrow()
            val codeChanged = executeModelToolBatch(projectId, codeRaw)
            updatePhaseProgress(GameCreationPhase.PROGRAMMING, 6, totalPhases, "Programming phase executed ${codeChanged.size} tool operation(s).")

            // PHASE 7 — INTEGRATION
            awaitIfPaused()
            updatePhaseProgress(GameCreationPhase.INTEGRATION, 6, totalPhases, "Wiring scenes/Main.tscn, project.godot, and export_presets.cfg...")
            val existingList = workspaceManager.listProjectEntries(projectId).joinToString(", ") { it.relativePath }
            val integrationRaw = inferenceEngine.generateCode(
                systemPrompt = """You are a Godot 4.3 integration engineer. Output ONLY a JSON array of tool calls (write_file, create_scene, create_script) to ensure project.godot, scenes/Main.tscn, and export_presets.cfg reference existing project files cleanly.""",
                userPrompt = "Game: ${plan.title}\nWorkspace files: $existingList\nPrompt: $prompt",
                maxTokens = 1280
            ).getOrThrow()
            val integrationChanged = executeModelToolBatch(projectId, integrationRaw)
            val recovery = errorRecoveryManager.repairProjectManifestIfNeeded(projectId, plan.title)
            val allChanged = (listOf("DESIGN_PLAN.md") + worldChanged + codeChanged + integrationChanged + recovery.repairedFiles).distinct()
            if (worldChanged.isEmpty() && codeChanged.isEmpty() && integrationChanged.isEmpty()) {
                error("Local AI model returned no valid tool calls or file blocks. Verify GGUF model inference and retry.")
            }
            updatePhaseProgress(GameCreationPhase.INTEGRATION, 7, totalPhases, "Integrated ${allChanged.size} file(s).")

            // PHASE 8 — ENGINE VALIDATION (Real GodotExecutionBridge diagnostics + logs)
            awaitIfPaused()
            updatePhaseProgress(GameCreationPhase.ENGINE_VALIDATION, 7, totalPhases, "Running Godot 4 scene/script/res:// engine validation...")
            val valToolRes = executeAndTrackTool(projectId, AgentToolCall("validate_project"))
            executeAndTrackTool(projectId, AgentToolCall("read_engine_logs", mapOf("max_lines" to "40")))
            var bridgeResult = godotBridge.validateProjectDeep(workspaceManager.getProjectDir(projectId))
            _monitor.value = _monitor.value.copy(engineIssues = bridgeResult.issues)
            updatePhaseProgress(GameCreationPhase.ENGINE_VALIDATION, 8, totalPhases, valToolRes.summary)

            // PHASE 9 — ERROR CORRECTION
            awaitIfPaused()
            if (!bridgeResult.passed) {
                updatePhaseProgress(GameCreationPhase.ERROR_CORRECTION, 8, totalPhases, "Found ${bridgeResult.issues.count { it.severity == "ERROR" }} error(s); applying automated Godot 4 fix...")
                executeAndTrackTool(projectId, AgentToolCall("fix_errors", mapOf("project_name" to plan.title)))
                bridgeResult = godotBridge.validateProjectDeep(workspaceManager.getProjectDir(projectId))
                if (!bridgeResult.passed) {
                    val aiFixRaw = inferenceEngine.generateCode(
                        systemPrompt = "Fix ONLY the Godot 4 errors listed below using JSON array of write_file/modify_file tool calls.",
                        userPrompt = bridgeResult.issues.joinToString("\n") { "${it.file}:${it.line} ${it.message}" },
                        maxTokens = 1024
                    ).getOrNull()
                    if (!aiFixRaw.isNullOrBlank()) {
                        executeModelToolBatch(projectId, aiFixRaw)
                        bridgeResult = godotBridge.validateProjectDeep(workspaceManager.getProjectDir(projectId))
                    }
                }
            }
            val testRes = executeAndTrackTool(projectId, AgentToolCall("run_tests"))
            _monitor.value = _monitor.value.copy(engineIssues = bridgeResult.issues)
            updatePhaseProgress(GameCreationPhase.ERROR_CORRECTION, 9, totalPhases, testRes.summary)

            // PHASE 10 — EXECUTION
            awaitIfPaused()
            updatePhaseProgress(GameCreationPhase.EXECUTION, 9, totalPhases, "Checking Godot runtime execution handoff...")
            val runRes = executeAndTrackTool(projectId, AgentToolCall("run_godot"))
            updatePhaseProgress(GameCreationPhase.EXECUTION, 10, totalPhases, runRes.summary)

            // PHASE 11 — APK EXPORT PREPARATION
            awaitIfPaused()
            updatePhaseProgress(GameCreationPhase.APK_EXPORT, 10, totalPhases, "Checking Android arm64-v8a APK export prerequisites...")
            val exportRes = executeAndTrackTool(projectId, AgentToolCall("export_game"))

            val finalValidation = workspaceManager.validateProject(projectId)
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
                activeStage = AgentStage.TESTING,
                activePhase = GameCreationPhase.APK_EXPORT,
                currentFile = null,
                completedTasks = totalPhases,
                totalTasks = totalPhases,
                progressPercent = 100,
                files = workspaceManager.listProjectEntries(projectId),
                warnings = finalValidation.warnings,
                validation = finalValidation,
                engineLogs = godotBridge.readRecentLogs(60),
                engineIssues = bridgeResult.issues,
                logs = _monitor.value.logs + "[Phase 11/11 · APK Export] ${exportRes.summary}"
            )
        } catch (ce: CancellationException) {
            _monitor.value = _monitor.value.copy(
                running = false,
                paused = false,
                logs = _monitor.value.logs + "[Monitor] Pipeline cancelled."
            )
            throw ce
        } catch (ex: Exception) {
            _monitor.value = _monitor.value.copy(
                running = false,
                paused = false,
                error = ex.message ?: "Agent execution failed",
                logs = _monitor.value.logs + "[Error] ${ex.message}"
            )
        }
    }

    /**
     * Prompt-based incremental game editing: snapshots current state, inspects impacted files,
     * runs targeted tool calls (modify_file / write_file), re-validates via GodotExecutionBridge,
     * and records a rollback snapshot without rebuilding the game from scratch.
     */
    suspend fun modifyExistingGame(projectId: String, modificationPrompt: String) {
        isPausedFlag = false
        val totalTasks = 5
        _monitor.value = AgentMonitorState(
            running = true,
            totalTasks = totalTasks,
            files = workspaceManager.listProjectEntries(projectId)
        )

        try {
            // Backup snapshot BEFORE editing
            historyManager.createSnapshot(
                projectId = projectId,
                prompt = "Pre-edit backup: ${modificationPrompt.take(80)}",
                changedFiles = emptyList(),
                summary = "Automatic safety backup before AI incremental edit"
            )

            val existingFiles = workspaceManager.listProjectEntries(projectId)
            updatePhaseProgress(GameCreationPhase.DEEP_PROMPT_ANALYSIS, 0, totalTasks, "Inspecting ${existingFiles.size} project files for surgical modification...")

            val contextFiles = existingFiles
                .filter { it.relativePath.endsWith(".gd") || it.relativePath.endsWith(".tscn") || it.relativePath == "project.godot" }
                .take(8)
            val contextPayload = buildString {
                contextFiles.forEach { file ->
                    val content = workspaceManager.readFile(projectId, file.relativePath).take(1200)
                    append("--- FILE: ").append(file.relativePath).append(" ---\n")
                    append(content).append("\n\n")
                }
            }
            updatePhaseProgress(GameCreationPhase.GAME_DESIGN_DOCUMENT, 1, totalTasks, "Prepared surgical modification context (${contextFiles.size} files read).")

            awaitIfPaused()
            updatePhaseProgress(GameCreationPhase.PROGRAMMING, 2, totalTasks, "Generating targeted tool patch via local Qwen2.5-Coder...")
            val patchRaw = inferenceEngine.generateCode(
                systemPrompt = """Modify ONLY the Godot 4 files needed for the user's request while preserving existing working systems. Output ONLY a JSON array of tool calls using modify_file, write_file, create_scene, create_script, or create_material.""",
                userPrompt = "Existing project files:\n$contextPayload\nRequested edit:\n$modificationPrompt",
                maxTokens = 1536
            ).getOrThrow()

            awaitIfPaused()
            val updatedPaths = executeModelToolBatch(projectId, patchRaw)
            if (updatedPaths.isEmpty()) {
                error("No valid tool modifications were produced by the model.")
            }
            updatePhaseProgress(GameCreationPhase.INTEGRATION, 3, totalTasks, "Applied updates to ${updatedPaths.joinToString(", ")}.")

            executeAndTrackTool(projectId, AgentToolCall("validate_project"))
            val testRes = executeAndTrackTool(projectId, AgentToolCall("run_tests"))
            updatePhaseProgress(GameCreationPhase.ENGINE_VALIDATION, 4, totalTasks, testRes.summary)

            val report = workspaceManager.validateProject(projectId)
            historyManager.createSnapshot(
                projectId = projectId,
                prompt = modificationPrompt,
                changedFiles = updatedPaths,
                summary = "Incremental edit (${updatedPaths.size} file(s))"
            )

            _monitor.value = _monitor.value.copy(
                running = false,
                paused = false,
                activeStage = AgentStage.TESTING,
                activePhase = GameCreationPhase.ENGINE_VALIDATION,
                currentFile = null,
                completedTasks = totalTasks,
                totalTasks = totalTasks,
                progressPercent = 100,
                files = workspaceManager.listProjectEntries(projectId),
                warnings = report.warnings,
                validation = report,
                engineLogs = godotBridge.readRecentLogs(40),
                logs = _monitor.value.logs + "[Phase 8/11 · Validation] Incremental edit saved & rollback snapshot recorded (passed=${report.passed})."
            )
        } catch (ex: Exception) {
            _monitor.value = _monitor.value.copy(
                running = false,
                paused = false,
                error = ex.message ?: "Incremental edit failed",
                logs = _monitor.value.logs + "[Error] ${ex.message}"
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
    }
}
