package com.gameforge.studio.core

import android.content.Context
import com.gameforge.studio.data.GroqConfig
import com.gameforge.studio.data.GroqModelInfo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * Real Groq Cloud API integration for Hybrid AI Architecture:
 * - Stores user's Groq API key encrypted in Android Keystore (never logged or saved to project files).
 * - Tests connection and dynamically discovers live models via GET https://api.groq.com/openai/v1/models.
 * - Verifies selected model capabilities before using Groq for planning, architecture review,
 *   code review, and error diagnosis — alongside local Qwen2.5-Coder + AgentToolRegistry.
 */
class GroqApiClient(context: Context) {
    private val secureStore = SecureKeyStore(context)
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true }
    private val client = OkHttpClient.Builder()
        .retryOnConnectionFailure(true)
        .connectTimeout(25, TimeUnit.SECONDS)
        .readTimeout(65, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build()

    private val _config = MutableStateFlow(loadPersistedConfig())
    val config: StateFlow<GroqConfig> = _config.asStateFlow()

    private fun loadPersistedConfig(): GroqConfig {
        val hasKey = secureStore.hasSecret(SECRET_GROQ_API_KEY)
        val modelsRaw = prefs.getString(KEY_MODELS_JSON, null)
        val models = if (!modelsRaw.isNullOrBlank()) {
            runCatching { json.decodeFromString<List<GroqModelInfo>>(modelsRaw) }.getOrDefault(emptyList())
        } else emptyList()
        return GroqConfig(
            enabled = prefs.getBoolean(KEY_ENABLED, false) && hasKey,
            apiKeyConfigured = hasKey,
            connectionVerified = prefs.getBoolean(KEY_VERIFIED, false) && hasKey && models.isNotEmpty(),
            selectedModelId = prefs.getString(KEY_SELECTED_MODEL, "").orEmpty(),
            availableModels = models,
            lastVerifiedEpochMs = prefs.getLong(KEY_LAST_VERIFIED, 0L)
        )
    }

    fun setEnabled(enabled: Boolean) {
        val canEnable = enabled && secureStore.hasSecret(SECRET_GROQ_API_KEY)
        prefs.edit().putBoolean(KEY_ENABLED, canEnable).apply()
        _config.value = _config.value.copy(enabled = canEnable)
    }

    fun selectModel(modelId: String) {
        val clean = modelId.trim()
        prefs.edit().putString(KEY_SELECTED_MODEL, clean).apply()
        _config.value = _config.value.copy(selectedModelId = clean)
    }

    fun saveApiKey(rawKey: String) {
        val trimmed = rawKey.trim()
        if (trimmed.isEmpty()) return
        secureStore.putSecret(SECRET_GROQ_API_KEY, trimmed)
        // Reset verification until real API test succeeds with the newly saved key
        prefs.edit()
            .putBoolean(KEY_VERIFIED, false)
            .apply()
        _config.value = _config.value.copy(
            apiKeyConfigured = true,
            connectionVerified = false,
            lastError = null
        )
    }

    fun deleteApiKey() {
        secureStore.removeSecret(SECRET_GROQ_API_KEY)
        prefs.edit()
            .putBoolean(KEY_ENABLED, false)
            .putBoolean(KEY_VERIFIED, false)
            .remove(KEY_SELECTED_MODEL)
            .remove(KEY_MODELS_JSON)
            .remove(KEY_LAST_VERIFIED)
            .apply()
        _config.value = GroqConfig()
    }

    fun isReadyForCloudTasks(): Boolean {
        val cfg = _config.value
        return cfg.enabled && cfg.apiKeyConfigured && cfg.connectionVerified && cfg.selectedModelId.isNotBlank()
    }

    fun selectedModelInfo(): GroqModelInfo? {
        val cfg = _config.value
        return cfg.availableModels.firstOrNull { it.id == cfg.selectedModelId }
    }

    /**
     * Tests the stored (or newly provided) Groq API key against the real Groq Models API
     * and populates the dynamic model list. Never claims success unless HTTP 200 returns models.
     */
    suspend fun testConnectionAndFetchModels(overrideApiKey: String? = null): Result<List<GroqModelInfo>> =
        withContext(Dispatchers.IO) {
            val keyToUse = overrideApiKey?.trim()?.takeIf { it.isNotEmpty() }
                ?: secureStore.getSecret(SECRET_GROQ_API_KEY)
            if (keyToUse.isBlank()) {
                val msg = "Enter a valid Groq API key before testing connection."
                _config.value = _config.value.copy(connectionVerified = false, lastError = msg)
                return@withContext Result.failure(IllegalStateException(msg))
            }

            if (!overrideApiKey.isNullOrBlank()) {
                secureStore.putSecret(SECRET_GROQ_API_KEY, keyToUse)
            }

            val req = Request.Builder()
                .url("$GROQ_API_BASE/models")
                .header("Authorization", "Bearer $keyToUse")
                .header("Accept", "application/json")
                .get()
                .build()

            runCatching {
                client.newCall(req).execute().use { resp ->
                    val body = resp.body?.string().orEmpty()
                    if (!resp.isSuccessful) {
                        val safeErr = when (resp.code) {
                            401, 403 -> "Authentication failed (HTTP ${resp.code}): invalid or revoked Groq API key."
                            429 -> "Rate limit reached (HTTP 429): retry shortly."
                            else -> "Groq API error (HTTP ${resp.code})."
                        }
                        error(safeErr)
                    }
                    val parsed = parseGroqModelsResponse(body)
                    if (parsed.isEmpty()) {
                        error("Groq API connected, but no chat/coding models were returned for this account.")
                    }
                    val now = System.currentTimeMillis()
                    val currentSelected = _config.value.selectedModelId
                    val nextSelected = if (parsed.any { it.id == currentSelected }) currentSelected else parsed.first().id

                    prefs.edit()
                        .putBoolean(KEY_ENABLED, true)
                        .putBoolean(KEY_VERIFIED, true)
                        .putString(KEY_SELECTED_MODEL, nextSelected)
                        .putString(KEY_MODELS_JSON, json.encodeToString(parsed))
                        .putLong(KEY_LAST_VERIFIED, now)
                        .apply()

                    _config.value = GroqConfig(
                        enabled = true,
                        apiKeyConfigured = true,
                        connectionVerified = true,
                        selectedModelId = nextSelected,
                        availableModels = parsed,
                        lastVerifiedEpochMs = now,
                        lastError = null
                    )
                    parsed
                }
            }.onFailure { err ->
                prefs.edit().putBoolean(KEY_VERIFIED, false).apply()
                _config.value = _config.value.copy(
                    apiKeyConfigured = secureStore.hasSecret(SECRET_GROQ_API_KEY),
                    connectionVerified = false,
                    lastError = err.message ?: "Unable to connect to Groq API."
                )
            }
        }

    /**
     * Executes a real chat completion request against Groq for planning, prompt analysis,
     * architecture review, coding/tool batches, or error diagnosis using the user's selected live model.
     */
    suspend fun chatCompletion(
        systemPrompt: String,
        userPrompt: String,
        maxTokens: Int = 1024,
        temperature: Double = 0.25
    ): Result<String> = withContext(Dispatchers.IO) {
        val cfg = _config.value
        val apiKey = secureStore.getSecret(SECRET_GROQ_API_KEY)
        if (!cfg.enabled || !cfg.connectionVerified || apiKey.isBlank() || cfg.selectedModelId.isBlank()) {
            return@withContext Result.failure(IllegalStateException("Groq is not configured and verified."))
        }

        val clampedTokens = maxTokens.coerceIn(64, (selectedModelInfo()?.contextWindow ?: 8192).coerceAtMost(4096))
        val payload = buildJsonObject {
            put("model", cfg.selectedModelId)
            put("temperature", temperature)
            put("max_tokens", clampedTokens)
            put(
                "messages",
                buildJsonArray {
                    add(buildJsonObject {
                        put("role", "system")
                        put("content", systemPrompt)
                    })
                    add(buildJsonObject {
                        put("role", "user")
                        put("content", userPrompt)
                    })
                }
            )
        }.toString()

        val req = Request.Builder()
            .url("$GROQ_API_BASE/chat/completions")
            .header("Authorization", "Bearer $apiKey")
            .header("Content-Type", "application/json")
            .post(payload.toRequestBody("application/json".toMediaType()))
            .build()

        var lastFailure: Throwable? = null
        for (attempt in 1..3) {
            try {
                client.newCall(req).execute().use { resp ->
                    val body = resp.body?.string().orEmpty()
                    if (!resp.isSuccessful) {
                        val safeErr = when (resp.code) {
                            401, 403 -> "Groq authentication failed (HTTP ${resp.code})."
                            429 -> "Groq rate limit exceeded (HTTP 429)."
                            400 -> "Groq rejected request for model '${cfg.selectedModelId}' (HTTP 400)."
                            else -> "Groq chat request failed (HTTP ${resp.code})."
                        }
                        if ((resp.code == 429 || resp.code in 500..599) && attempt < 3) {
                            lastFailure = IllegalStateException(safeErr)
                            return@use
                        }
                        return@withContext Result.failure(IllegalStateException(safeErr))
                    }
                    val root = json.parseToJsonElement(body).jsonObject
                    val content = root["choices"]?.jsonArray
                        ?.firstOrNull()?.jsonObject
                        ?.get("message")?.jsonObject
                        ?.get("content")?.jsonPrimitive?.content
                        ?: error("Groq returned empty completion content.")
                    return@withContext Result.success(content.trim())
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (io: IOException) {
                lastFailure = io
                if (attempt >= 3) break
            } catch (t: Throwable) {
                return@withContext Result.failure(t)
            }
            delay(650L * attempt)
        }
        Result.failure(lastFailure ?: IllegalStateException("Groq request failed after retries."))
    }

    companion object {
        private const val GROQ_API_BASE = "https://api.groq.com/openai/v1"
        private const val PREFS_NAME = "gameforge_groq_meta"
        private const val SECRET_GROQ_API_KEY = "groq_api_key"
        private const val KEY_ENABLED = "enabled"
        private const val KEY_VERIFIED = "verified"
        private const val KEY_SELECTED_MODEL = "selected_model"
        private const val KEY_MODELS_JSON = "models_json"
        private const val KEY_LAST_VERIFIED = "last_verified_ms"

        /**
         * Parses real Groq /openai/v1/models JSON into text/coding capable models,
         * excluding non-chat audio/whisper/guard models and inferring capabilities conservatively.
         */
        fun parseGroqModelsResponse(rawJson: String): List<GroqModelInfo> {
            val parser = Json { ignoreUnknownKeys = true }
            val root = runCatching { parser.parseToJsonElement(rawJson).jsonObject }.getOrNull() ?: return emptyList()
            val data = root["data"]?.jsonArray ?: return emptyList()
            val nonChatKeywords = listOf("whisper", "tts", "playai", "distil-whisper", "guard", "safeguard")

            return data.mapNotNull { elem ->
                val obj: JsonObject = runCatching { elem.jsonObject }.getOrNull() ?: return@mapNotNull null
                val id = obj["id"]?.jsonPrimitive?.content?.trim().orEmpty()
                if (id.isBlank()) return@mapNotNull null
                val lower = id.lowercase()
                if (nonChatKeywords.any { lower.contains(it) }) return@mapNotNull null

                val ownedBy = obj["owned_by"]?.jsonPrimitive?.content.orEmpty()
                val ctx = obj["context_window"]?.jsonPrimitive?.intOrNull ?: 8192
                val supportsTools = lower.contains("llama-3.3") || lower.contains("llama-3.1") ||
                    lower.contains("qwen") || lower.contains("deepseek") || lower.contains("gpt-oss")
                val supportsVision = lower.contains("vision") || lower.contains("llama-4")
                val supportsReasoning = lower.contains("deepseek-r1") || lower.contains("qwq") ||
                    lower.contains("reasoning") || lower.contains("o1") || lower.contains("o3")

                GroqModelInfo(
                    id = id,
                    ownedBy = ownedBy,
                    contextWindow = ctx,
                    supportsTools = supportsTools,
                    supportsVision = supportsVision,
                    supportsReasoning = supportsReasoning
                )
            }.sortedBy { it.id }
        }
    }
}
