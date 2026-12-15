package com.gameforge.studio.core

import com.gameforge.studio.data.AgentStage
import com.gameforge.studio.data.FileLifecycleStatus
import com.gameforge.studio.data.GameDesignPlan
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
    val currentFile: String? = null,
    val completedTasks: Int = 0,
    val totalTasks: Int = 7,
    val progressPercent: Int = 0,
    val designPlan: GameDesignPlan? = null,
    val files: List<ProjectFileRecord> = emptyList(),
    val logs: List<String> = emptyList(),
    val warnings: List<String> = emptyList(),
    val validation: ValidationReport? = null,
    val error: String? = null
)

/**
 * 7-Stage AI Game Development Agent powered by real local llama.cpp inference.
 * Supports full prompt-to-playable Godot 4 generation, incremental prompt-based editing,
 * live file lifecycle states (CREATING/WRITING/MODIFYING/COMPLETED/ERROR), task-based
 * real progress calculation, pause/resume, and automatic validation/snapshot rollback.
 */
class GameDevelopmentAgent(
    private val inferenceEngine: AIInferenceEngine,
    private val workspaceManager: WorkspaceManager,
    private val projectManager: ProjectManager,
    private val historyManager: ProjectHistoryManager,
    private val errorRecoveryManager: ErrorRecoveryManager
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val _monitor = MutableStateFlow(AgentMonitorState())
    val monitor: StateFlow<AgentMonitorState> = _monitor.asStateFlow()

    @Volatile
    private var isPausedFlag: Boolean = false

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
                logs = _monitor.value.logs + "[Monitor] Resuming game development pipeline..."
            )
        }
    }

    private suspend fun awaitIfPaused() {
        while (isPausedFlag) {
            delay(200)
        }
    }

    private fun updateTaskProgress(
        stage: AgentStage,
        completedTasks: Int,
        totalTasks: Int,
        message: String,
        currentFile: String? = null
    ) {
        val safeTotal = totalTasks.coerceAtLeast(1)
        val pct = ((completedTasks.toFloat() / safeTotal.toFloat()) * 100f).toInt().coerceIn(0, 100)
        _monitor.value = _monitor.value.copy(
            activeStage = stage,
            currentFile = currentFile,
            completedTasks = completedTasks,
            totalTasks = safeTotal,
            progressPercent = pct,
            logs = _monitor.value.logs + "[${stage.index}/7 ${stage.label}] $message"
        )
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
        val totalTasks = 7
        _monitor.value = AgentMonitorState(
            running = true,
            totalTasks = totalTasks,
            files = workspaceManager.listProjectEntries(projectId, includeDirectories = false)
        )

        try {
            val projectMeta = projectManager.loadProjectMetadata(projectId)
                ?: projectManager.createProject(displayName = projectId).getOrThrow()

            // Stage 1: Prompt Analysis -> Structured Game Design Specification
            awaitIfPaused()
            updateTaskProgress(AgentStage.PROMPT_ANALYSIS, 0, totalTasks, "Analyzing game prompt with local AI model...")
            val analysisPrompt = """
                Analyze this game concept and output compact JSON with keys:
                title, genre, gameplayLoop, cameraMode, worldSetting, vehicles (string[]),
                characters (string[]), physicsSystems (string[]), renderingFeatures (string[]),
                audioDesign (string[]), uiSystems (string[]), plannedFiles (string[]).
                Prompt: $prompt
            """.trimIndent()

            val analysisRaw = inferenceEngine.generateCode(
                systemPrompt = "You are a senior Godot 4 game architect. Return ONLY valid JSON.",
                userPrompt = analysisPrompt,
                maxTokens = 512
            ).getOrThrow()
            val plan = parseDesignPlan(analysisRaw, projectMeta.name, prompt)
            _monitor.value = _monitor.value.copy(designPlan = plan)
            updateTaskProgress(AgentStage.PROMPT_ANALYSIS, 1, totalTasks, "Extracted GDD for '${plan.title}' (${plan.genre}).")

            // Stage 2: Architecture & GDD Planning
            awaitIfPaused()
            updateTaskProgress(AgentStage.PROJECT_PLANNING, 1, totalTasks, "Planning Godot 4 scene tree, dependencies, and mobile performance budget...")
            val planDoc = buildGddMarkdown(plan, prompt)
            writeTrackedFile(projectId, "DESIGN_PLAN.md", planDoc, FileLifecycleStatus.CREATING)
            updateTaskProgress(AgentStage.PROJECT_PLANNING, 2, totalTasks, "Saved internal GDD & architecture plan (DESIGN_PLAN.md).")

            // Stage 3: 3D World & Environment Generation
            awaitIfPaused()
            updateTaskProgress(AgentStage.WORLD_CREATION, 2, totalTasks, "Generating 3D environment, lighting, PBR materials, roads & shaders...")
            val worldRaw = inferenceEngine.generateCode(
                systemPrompt = "You are a Godot 4.3 3D technical artist. Output ONLY a JSON array of {\"path\": string, \"content\": string} creating scenes/WorldEnvironment.tscn (DirectionalLight3D shadows, ProceduralSkyMaterial, ReflectionProbe, roads, buildings/terrain PBR) and shaders/asphalt_pbr.gdshader.",
                userPrompt = "Game: ${plan.title}\nWorld: ${plan.worldSetting}\nRendering: ${plan.renderingFeatures.joinToString(", ")}\nPrompt: $prompt",
                maxTokens = 1280
            ).getOrThrow()
            val worldWritten = applyModelFileBatch(projectId, worldRaw, modifying = false)
            updateTaskProgress(AgentStage.WORLD_CREATION, 3, totalTasks, "Generated ${worldWritten.size} 3D world/environment asset file(s).")

            // Stage 4: Vehicles, Characters & Physics Bodies
            awaitIfPaused()
            updateTaskProgress(AgentStage.VEHICLES_CHARACTERS, 3, totalTasks, "Generating vehicle/character physics, suspension, collision shapes & cameras...")
            val vehicleRaw = inferenceEngine.generateCode(
                systemPrompt = "You are a Godot 4.3 gameplay & physics engineer. Output ONLY a JSON array of {\"path\": string, \"content\": string} implementing real VehicleBody3D/VehicleWheel3D suspension, weight transfer, tire friction, gearbox, steering, braking, multi-camera rig, procedural audio pitch, or character controller scripts matching the prompt.",
                userPrompt = "Game: ${plan.title}\nVehicles: ${plan.vehicles.joinToString(", ")}\nCharacters: ${plan.characters.joinToString(", ")}\nPhysics: ${plan.physicsSystems.joinToString(", ")}\nPrompt: $prompt",
                maxTokens = 1536
            ).getOrThrow()
            val physicsWritten = applyModelFileBatch(projectId, vehicleRaw, modifying = false)
            updateTaskProgress(AgentStage.VEHICLES_CHARACTERS, 4, totalTasks, "Generated ${physicsWritten.size} vehicle/character & physics script(s).")

            // Stage 5: Core Gameplay Systems, HUD & Main Scene
            awaitIfPaused()
            updateTaskProgress(AgentStage.CODE_GENERATION, 4, totalTasks, "Writing main scene, HUD controls, save system, and settings scripts...")
            val coreRaw = inferenceEngine.generateCode(
                systemPrompt = "You are a Godot 4.3 engineer. Output ONLY a JSON array of {\"path\": string, \"content\": string} containing project.godot, scenes/Main.tscn, scripts/main.gd, UI/hud.gd, and export_presets.cfg wired cleanly to the existing scenes/scripts.",
                userPrompt = "Game: ${plan.title}\nExisting files: ${workspaceManager.listProjectEntries(projectId).joinToString(", ") { it.relativePath }}\nPrompt: $prompt",
                maxTokens = 1536
            ).getOrThrow()
            val coreWritten = applyModelFileBatch(projectId, coreRaw, modifying = false)
            updateTaskProgress(AgentStage.CODE_GENERATION, 5, totalTasks, "Generated ${coreWritten.size} core scene/UI/config file(s).")

            // Stage 6: Project Integration & Manifest Verification
            awaitIfPaused()
            updateTaskProgress(AgentStage.PROJECT_INTEGRATION, 5, totalTasks, "Verifying project.godot manifest, export_presets.cfg, and res:// links...")
            val recovery = errorRecoveryManager.repairProjectManifestIfNeeded(projectId, plan.title)
            val allWritten = (listOf("DESIGN_PLAN.md") + worldWritten + physicsWritten + coreWritten + recovery.repairedFiles).distinct()
            if (allWritten.size <= 1) {
                throw IllegalStateException("Local AI model did not return valid JSON file blocks. Check model verification and retry.")
            }
            updateTaskProgress(AgentStage.PROJECT_INTEGRATION, 6, totalTasks, "Integrated ${allWritten.size} file(s) into workspace root.")

            // Stage 7: Testing & Auto-Fix + Snapshot
            awaitIfPaused()
            updateTaskProgress(AgentStage.TESTING, 6, totalTasks, "Running Godot 4 project validation and broken-reference checks...")
            var report = workspaceManager.validateProject(projectId)
            if (!report.passed) {
                _monitor.value = _monitor.value.copy(
                    logs = _monitor.value.logs + "[7/7 Validation & Auto-Fix] Found ${report.errors.size} error(s); requesting targeted AI repair..."
                )
                val fixRaw = inferenceEngine.generateCode(
                    systemPrompt = "Fix ONLY the broken Godot 4 files listed below. Output ONLY a JSON array of {\"path\": string, \"content\": string}.",
                    userPrompt = "Errors:\n${report.errors.joinToString("\n")}",
                    maxTokens = 1024
                ).getOrNull()
                if (!fixRaw.isNullOrBlank()) {
                    applyModelFileBatch(projectId, fixRaw, modifying = true)
                    report = workspaceManager.validateProject(projectId)
                }
            }

            historyManager.createSnapshot(
                projectId = projectId,
                prompt = prompt,
                changedFiles = allWritten,
                summary = "7-stage AI generation (${allWritten.size} files)"
            )
            projectManager.saveMetadata(
                projectMeta.copy(
                    name = plan.title.ifBlank { projectMeta.name },
                    genre = plan.genre,
                    description = prompt.take(180),
                    updatedAtEpochMs = System.currentTimeMillis(),
                    fileCount = workspaceManager.listProjectEntries(projectId).size,
                    isValid = report.passed
                )
            )

            _monitor.value = _monitor.value.copy(
                running = false,
                paused = false,
                activeStage = AgentStage.TESTING,
                currentFile = null,
                completedTasks = totalTasks,
                totalTasks = totalTasks,
                progressPercent = 100,
                files = workspaceManager.listProjectEntries(projectId),
                warnings = report.warnings,
                validation = report,
                logs = _monitor.value.logs + "[7/7 Validation & Auto-Fix] Completed. Validation passed=${report.passed} (${report.checkedFiles} files checked)."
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
     * Prompt-based incremental game editing: reads affected existing files, modifies ONLY
     * impacted files without regenerating from scratch, re-validates, and records a rollback snapshot.
     */
    suspend fun modifyExistingGame(projectId: String, modificationPrompt: String) {
        isPausedFlag = false
        val totalTasks = 4
        _monitor.value = AgentMonitorState(
            running = true,
            totalTasks = totalTasks,
            files = workspaceManager.listProjectEntries(projectId)
        )

        try {
            val existingFiles = workspaceManager.listProjectEntries(projectId)
            updateTaskProgress(AgentStage.PROMPT_ANALYSIS, 0, totalTasks, "Inspecting ${existingFiles.size} project files to identify affected modules...")

            // Read compact excerpts of key existing files so the AI preserves existing logic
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
            updateTaskProgress(AgentStage.PROJECT_PLANNING, 1, totalTasks, "Prepared surgical modification context (${contextFiles.size} files read).")

            awaitIfPaused()
            updateTaskProgress(AgentStage.CODE_GENERATION, 2, totalTasks, "Generating incremental Godot 4 patch via local AI...")
            val patchRaw = inferenceEngine.generateCode(
                systemPrompt = "Modify ONLY the Godot 4 files needed for the user's request while preserving all existing working systems. Output ONLY a JSON array of {\"path\": string, \"content\": string}.",
                userPrompt = "Existing project files:\n$contextPayload\nRequested edit:\n$modificationPrompt",
                maxTokens = 1536
            ).getOrThrow()

            awaitIfPaused()
            val updatedPaths = applyModelFileBatch(projectId, patchRaw, modifying = true)
            if (updatedPaths.isEmpty()) {
                throw IllegalStateException("No valid file modifications were produced by the model.")
            }
            updateTaskProgress(AgentStage.PROJECT_INTEGRATION, 3, totalTasks, "Applied updates to ${updatedPaths.joinToString(", ")}.")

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
                currentFile = null,
                completedTasks = totalTasks,
                totalTasks = totalTasks,
                progressPercent = 100,
                files = workspaceManager.listProjectEntries(projectId),
                warnings = report.warnings,
                validation = report,
                logs = _monitor.value.logs + "[7/7 Validation & Auto-Fix] Incremental edit saved & snapshot recorded (passed=${report.passed})."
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

    private fun writeTrackedFile(projectId: String, path: String, content: String, initialStatus: FileLifecycleStatus) {
        setFileStatus(path, initialStatus)
        setFileStatus(path, FileLifecycleStatus.WRITING)
        try {
            val saved = workspaceManager.writeFile(projectId, path, content)
            setFileStatus(saved.relativePath, FileLifecycleStatus.COMPLETED, saved.sizeBytes)
        } catch (ex: Exception) {
            setFileStatus(path, FileLifecycleStatus.ERROR, errorMessage = ex.message)
            throw ex
        }
    }

    private fun applyModelFileBatch(projectId: String, rawOutput: String, modifying: Boolean): List<String> {
        val start = rawOutput.indexOf('[')
        val end = rawOutput.lastIndexOf(']')
        if (start == -1 || end <= start) return emptyList()
        val array = runCatching {
            json.parseToJsonElement(rawOutput.substring(start, end + 1)).jsonArray
        }.getOrNull() ?: return emptyList()

        val written = mutableListOf<String>()
        for (item in array) {
            val obj = runCatching { item.jsonObject }.getOrNull() ?: continue
            val path = obj["path"]?.jsonPrimitive?.content ?: continue
            val content = obj["content"]?.jsonPrimitive?.content ?: continue
            val initial = if (modifying) FileLifecycleStatus.MODIFYING else FileLifecycleStatus.CREATING
            writeTrackedFile(projectId, path, content, initial)
            written.add(workspaceManager.sanitizeRelativePath(path))
        }
        return written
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
                cameraMode = str("cameraMode", "Chase / Hood / Cockpit"),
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
