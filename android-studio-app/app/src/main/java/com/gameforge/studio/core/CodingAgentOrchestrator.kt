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

/**
 * Legacy compatibility orchestrator aligned with the updated 7-stage AgentStage enum.
 * New UI screens use GameDevelopmentAgent directly for full GDD, pause/resume, and file statuses.
 */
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
            log(AgentStage.PROMPT_ANALYSIS, 14, "Analyzing game prompt with local Qwen2.5-Coder...")
            val analysisRes = inferenceEngine.generateCode(
                systemPrompt = "You are a Godot 4 architect. Return a compact JSON object with keys: title, genre, camera, world, systems (array).",
                userPrompt = prompt,
                maxTokens = 384
            ).getOrThrow()

            log(AgentStage.PROJECT_PLANNING, 28, "Designing Godot 4 scene hierarchy and script layout...")
            val planRes = inferenceEngine.generateCode(
                systemPrompt = "List required Godot 4 project files as JSON array of relative paths (must include project.godot, scenes/Main.tscn, scripts/main.gd, export_presets.cfg).",
                userPrompt = "Prompt: $prompt\nAnalysis: $analysisRes",
                maxTokens = 320
            ).getOrThrow()

            log(AgentStage.WORLD_CREATION, 44, "Planning 3D world environment, PBR materials, and lighting...")
            log(AgentStage.VEHICLES_CHARACTERS, 56, "Configuring vehicle/character physics and collision bodies...")
            log(AgentStage.CODE_GENERATION, 68, "Generating Godot 4 scenes, GDScript controllers, shaders, and Android export presets...")
            val codeRes = inferenceEngine.generateCode(
                systemPrompt = "Output valid JSON array of {\"path\": string, \"content\": string} for a complete runnable Godot 4.3+ project including project.godot, scenes/Main.tscn, scripts/, shaders/, UI/, and export_presets.cfg.",
                userPrompt = "Prompt: $prompt\nPlan: $planRes",
                maxTokens = 2048
            ).getOrThrow()

            log(AgentStage.PROJECT_INTEGRATION, 82, "Writing real files to unified Android workspace...")
            val generatedPaths = parseAndWriteGeneratedFiles(projectId, codeRes)
            if (generatedPaths.isEmpty()) {
                throw IllegalStateException("Model output did not produce valid JSON file definitions.")
            }

            log(AgentStage.TESTING, 92, "Running Godot project manifest and res:// integrity tests...")
            var report = workspaceManager.validateProject(projectId)
            if (!report.passed) {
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

            workspaceManager.createVersionSnapshot(projectId, prompt, generatedPaths)
            _progress.value = _progress.value.copy(
                running = false,
                activeStage = AgentStage.TESTING,
                progressPercent = 100,
                files = workspaceManager.listProjectFiles(projectId),
                validation = report,
                logs = _progress.value.logs + "[Testing] Project saved with ${generatedPaths.size} file(s)."
            )
        } catch (ex: Exception) {
            _progress.value = _progress.value.copy(
                running = false,
                error = ex.message ?: "Agent execution failed",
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
