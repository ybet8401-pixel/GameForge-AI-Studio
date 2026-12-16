package com.gameforge.studio.core

import com.gameforge.studio.data.ConversationMessage
import com.gameforge.studio.data.GameCreationPhase
import com.gameforge.studio.data.GameDesignPlan
import com.gameforge.studio.data.TaskCheckpointState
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
 * Persists per-project conversation history, game design plan, task execution checkpoints,
 * and operational logs directly inside each isolated project workspace:
 *   GAMEFORGE_PROJECTS/<projectId>/conversation_history.json
 *   GAMEFORGE_PROJECTS/<projectId>/project_plan.json
 *   GAMEFORGE_PROJECTS/<projectId>/task_checkpoint.json
 *   GAMEFORGE_PROJECTS/<projectId>/logs/agent_operations.log
 */
class ProjectSessionStore(private val workspaceManager: WorkspaceManager? = null) {
    private val json = Json { prettyPrint = true; ignoreUnknownKeys = true }

    private fun resolveDir(projectId: String, explicitRoot: File? = null): File {
        return explicitRoot ?: workspaceManager?.getProjectDir(projectId, createIfMissing = true)
            ?: error("Either explicitRoot or WorkspaceManager must be provided.")
    }

    private fun writeAtomically(target: File, content: String) {
        target.parentFile?.mkdirs()
        val tmp = File(target.parentFile, "${target.name}.tmp")
        tmp.writeText(content, Charsets.UTF_8)
        if (target.exists()) target.delete()
        if (!tmp.renameTo(target)) {
            tmp.copyTo(target, overwrite = true)
            tmp.delete()
        }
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
        writeAtomically(file, json.encodeToString(updated))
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
        writeAtomically(file, json.encodeToString(record))
    }

    fun loadPlan(projectId: String, explicitRoot: File? = null): PersistedProjectPlan? {
        val file = File(resolveDir(projectId, explicitRoot), PLAN_FILE)
        if (!file.exists()) return null
        return runCatching {
            json.decodeFromString<PersistedProjectPlan>(file.readText(Charsets.UTF_8))
        }.getOrNull()
    }

    fun saveCheckpoint(
        projectId: String,
        checkpoint: TaskCheckpointState,
        explicitRoot: File? = null
    ) {
        val dir = resolveDir(projectId, explicitRoot)
        val file = File(dir, CHECKPOINT_FILE)
        writeAtomically(file, json.encodeToString(checkpoint.copy(updatedAtEpochMs = System.currentTimeMillis())))
    }

    fun loadCheckpoint(projectId: String, explicitRoot: File? = null): TaskCheckpointState? {
        val file = File(resolveDir(projectId, explicitRoot), CHECKPOINT_FILE)
        if (!file.exists()) return null
        return runCatching {
            json.decodeFromString<TaskCheckpointState>(file.readText(Charsets.UTF_8))
        }.getOrNull()
    }

    fun clearCheckpoint(projectId: String, explicitRoot: File? = null) {
        val file = File(resolveDir(projectId, explicitRoot), CHECKPOINT_FILE)
        if (file.exists()) file.delete()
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
        const val CHECKPOINT_FILE = "task_checkpoint.json"
    }
}
