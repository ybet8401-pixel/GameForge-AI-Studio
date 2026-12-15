package com.gameforge.studio.core

import com.gameforge.studio.data.AgentStage
import com.gameforge.studio.data.ProjectFileRecord
import com.gameforge.studio.data.ValidationReport
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

data class AgentProgressState(
    val running: Boolean = false,
    val activeStage: AgentStage = AgentStage.PROMPT_ANALYSIS,
    val progressPercent: Int = 0,
    val logs: List<String> = emptyList(),
    val files: List<ProjectFileRecord> = emptyList(),
    val validation: ValidationReport? = null,
    val error: String? = null
)

class CodingAgentOrchestrator(
    private val inferenceEngine: LlamaInferenceEngine,
    private val workspaceManager: GodotWorkspaceManager
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val _progress = MutableStateFlow(AgentProgressState())
    val progress: StateFlow<AgentProgressState> = _progress.asStateFlow()

    private fun log(stage: AgentStage, percent: Int, message: String) {
        _progress.value = _progress.value.copy(
            activeStage = stage,
            progressPercent = percent,
            logs = _progress.value.logs + "[${stage.label}] $message"
        )
    }

    suspend fun generateProject(projectId: String, prompt: String) {
        _progress.value = AgentProgressState(running = true)
        try {
            // Stage 1: Prompt Analysis
            log(AgentStage.PROMPT_ANALYSIS, 10, "Analyzing game prompt with local Qwen2.5-Coder...")
            val analysisRes = inferenceEngine.generateCode(
                systemPrompt = "You are a Godot 4 architect. Return a compact JSON object with keys: title, genre, camera, world, systems (array).",
                userPrompt = prompt,
                maxTokens = 384
            ).getOrThrow()
            log(AgentStage.PROMPT_ANALYSIS, 18, "Extracted structured game specification.")

            // Stage 2: Project Planning
            log(AgentStage.PROJECT_PLANNING, 28, "Designing Godot 4 scene hierarchy and script layout...")
            val planRes = inferenceEngine.generateCode(
                systemPrompt = "List required Godot 4 project files as JSON array of relative paths (must include project.godot, scenes/Main.tscn, scripts/main.gd, export_presets.cfg).",
                userPrompt = "Prompt: $prompt\nAnalysis: $analysisRes",
                maxTokens = 320
            ).getOrThrow()
            log(AgentStage.PROJECT_PLANNING, 38, "Planned file architecture.")

            // Stage 3: Asset Planning
            log(AgentStage.ASSET_PLANNING, 46, "Planning procedural PBR materials, shaders, and audio nodes...")

            // Stage 4: Code Generation
            log(AgentStage.CODE_GENERATION, 58, "Generating Godot 4 scenes, GDScript controllers, shaders, and Android export presets...")
            val codeRes = inferenceEngine.generateCode(
                systemPrompt = "Output valid JSON array of {\"path\": string, \"content\": string} for a complete runnable Godot 4.3+ project including project.godot, scenes/Main.tscn, scripts/, shaders/, UI/, tests/, and export_presets.cfg.",
                userPrompt = "Prompt: $prompt\nPlan: $planRes",
                maxTokens = 2048
            ).getOrThrow()

            // Stage 5: Project Integration
            log(AgentStage.PROJECT_INTEGRATION, 74, "Writing real files to local Android workspace...")
            val generatedPaths = parseAndWriteGeneratedFiles(projectId, codeRes)
            if (generatedPaths.isEmpty()) {
                throw IllegalStateException("Model output did not produce valid JSON file definitions.")
            }

            // Stage 6: Testing & Auto-Fix
            log(AgentStage.TESTING, 86, "Running Godot project manifest and res:// integrity tests...")
            var report = workspaceManager.validateProject(projectId)
            if (!report.passed) {
                log(AgentStage.TESTING, 90, "Detected ${report.errors.size} validation issue(s); requesting targeted fix...")
                val fixRes = inferenceEngine.generateCode(
                    systemPrompt = "Fix only the broken Godot 4 files and return JSON array of {\"path\": string, \"content\": string}.",
                    userPrompt = "Validation errors:\n${report.errors.joinToString("\n")}",
                    maxTokens = 1024
                ).getOrNull()
                if (!fixRes.isNullOrBlank()) {
                    parseAndWriteGeneratedFiles(projectId, fixRes)
                    report = workspaceManager.validateProject(projectId)
                }
            }

            // Stage 7: Final Build
            log(AgentStage.FINAL_BUILD, 98, "Saving version history snapshot on device...")
            workspaceManager.createVersionSnapshot(projectId, prompt, generatedPaths)

            _progress.value = _progress.value.copy(
                running = false,
                activeStage = AgentStage.FINAL_BUILD,
                progressPercent = 100,
                files = workspaceManager.listProjectFiles(projectId),
                validation = report,
                logs = _progress.value.logs + "[Final Build] Project saved with ${generatedPaths.size} file(s)."
            )
        } catch (ex: Exception) {
            _progress.value = _progress.value.copy(
                running = false,
                error = ex.message ?: "Agent execution failed",
                logs = _progress.value.logs + "[Error] ${ex.message}"
            )
        }
    }

    suspend fun modifyProject(projectId: String, modificationPrompt: String) {
        _progress.value = AgentProgressState(running = true)
        try {
            val existingFiles = workspaceManager.listProjectFiles(projectId)
            log(AgentStage.PROMPT_ANALYSIS, 20, "Loading ${existingFiles.size} existing project files for incremental edit...")
            val fileSummaries = existingFiles.joinToString("\n") { it.relativePath }
            val patchRes = inferenceEngine.generateCode(
                systemPrompt = "Modify ONLY affected Godot 4 files without deleting unrelated functionality. Return JSON array of {\"path\": string, \"content\": string}.",
                userPrompt = "Existing files:\n$fileSummaries\n\nRequested modification:\n$modificationPrompt",
                maxTokens = 1536
            ).getOrThrow()

            log(AgentStage.PROJECT_INTEGRATION, 65, "Applying incremental file updates...")
            val updated = parseAndWriteGeneratedFiles(projectId, patchRes)
            val report = workspaceManager.validateProject(projectId)
            workspaceManager.createVersionSnapshot(projectId, modificationPrompt, updated)

            _progress.value = _progress.value.copy(
                running = false,
                activeStage = AgentStage.FINAL_BUILD,
                progressPercent = 100,
                files = workspaceManager.listProjectFiles(projectId),
                validation = report,
                logs = _progress.value.logs + "[Final Build] Updated ${updated.size} file(s) and recorded new version."
            )
        } catch (ex: Exception) {
            _progress.value = _progress.value.copy(
                running = false,
                error = ex.message ?: "Modification failed",
                logs = _progress.value.logs + "[Error] ${ex.message}"
            )
        }
    }

    private fun parseAndWriteGeneratedFiles(projectId: String, rawOutput: String): List<String> {
        val start = rawOutput.indexOf('[')
        val end = rawOutput.lastIndexOf(']')
        if (start == -1 || end <= start) return emptyList()
        val array = json.parseToJsonElement(rawOutput.substring(start, end + 1)).jsonArray
        val written = mutableListOf<String>()
        for (item in array) {
            val obj = item.jsonObject
            val path = obj["path"]?.jsonPrimitive?.content ?: continue
            val content = obj["content"]?.jsonPrimitive?.content ?: continue
            workspaceManager.writeProjectFile(projectId, path, content)
            written.add(path)
        }
        return written
    }
}
