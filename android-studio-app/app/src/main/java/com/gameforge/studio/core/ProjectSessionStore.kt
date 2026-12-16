package com.gameforge.studio.core

import com.gameforge.studio.data.ConversationMessage
import com.gameforge.studio.data.GameCreationPhase
import com.gameforge.studio.data.GameDesignPlan
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.util.UUID

@Serializable
data class PersistedProjectPlan(
    val plan: GameDesignPlan = GameDesignPlan(),
    val lastCompletedPhase: String = GameCreationPhase.DEEP_PROMPT_ANALYSIS.name,
    val updatedAtEpochMs: Long = 0L
)

/**
 * Persists per-project conversation history, game design plan, last completed phase,
 * and operational logs directly inside each isolated project workspace:
 *   GAMEFORGE_PROJECTS/<projectId>/conversation_history.json
 *   GAMEFORGE_PROJECTS/<projectId>/project_plan.json
 *   GAMEFORGE_PROJECTS/<projectId>/logs/agent_operations.log
 */
class ProjectSessionStore(private val workspaceManager: WorkspaceManager? = null) {
    private val json = Json { prettyPrint = true; ignoreUnknownKeys = true }

    private fun resolveDir(projectId: String, explicitRoot: File? = null): File {
        return explicitRoot ?: workspaceManager?.getProjectDir(projectId, createIfMissing = true)
            ?: error("Either explicitRoot or WorkspaceManager must be provided.")
    }

    fun loadConversation(projectId: String, explicitRoot: File? = null): List<ConversationMessage> {
        val file = File(resolveDir(projectId, explicitRoot), CONVERSATION_FILE)
        if (!file.exists()) return emptyList()
        return runCatching {
            json.decodeFromString<List<ConversationMessage>>(file.readText(Charsets.UTF_8))
        }.getOrDefault(emptyList())
    }

    fun appendMessage(
        projectId: String,
        role: String,
        content: String,
        provider: String = "Local Qwen2.5-Coder",
        explicitRoot: File? = null
    ): ConversationMessage {
        val dir = resolveDir(projectId, explicitRoot)
        val file = File(dir, CONVERSATION_FILE)
        val msg = ConversationMessage(
            id = UUID.randomUUID().toString(),
            role = role,
            content = content,
            timestampEpochMs = System.currentTimeMillis(),
            provider = provider
        )
        val updated = loadConversation(projectId, dir) + msg
        file.writeText(json.encodeToString(updated), Charsets.UTF_8)
        return msg
    }

    fun savePlan(
        projectId: String,
        plan: GameDesignPlan,
        lastCompletedPhase: GameCreationPhase,
        explicitRoot: File? = null
    ) {
        val dir = resolveDir(projectId, explicitRoot)
        val file = File(dir, PLAN_FILE)
        val record = PersistedProjectPlan(
            plan = plan,
            lastCompletedPhase = lastCompletedPhase.name,
            updatedAtEpochMs = System.currentTimeMillis()
        )
        file.writeText(json.encodeToString(record), Charsets.UTF_8)
    }

    fun loadPlan(projectId: String, explicitRoot: File? = null): PersistedProjectPlan? {
        val file = File(resolveDir(projectId, explicitRoot), PLAN_FILE)
        if (!file.exists()) return null
        return runCatching {
            json.decodeFromString<PersistedProjectPlan>(file.readText(Charsets.UTF_8))
        }.getOrNull()
    }

    fun appendOperationLog(projectId: String, line: String, explicitRoot: File? = null) {
        val dir = resolveDir(projectId, explicitRoot)
        val logFile = File(dir, "logs/agent_operations.log")
        logFile.parentFile?.mkdirs()
        logFile.appendText("${System.currentTimeMillis()} | $line\n", Charsets.UTF_8)
    }

    companion object {
        const val CONVERSATION_FILE = "conversation_history.json"
        const val PLAN_FILE = "project_plan.json"
    }
}
