package com.gameforge.studio.core

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Memory-safe facade over LlamaInferenceEngine (native llama.cpp JNI arm64-v8a).
 * Checks device RAM before loading or executing heavy code generation so Android
 * does not terminate the process under low-memory conditions.
 */
class AIInferenceEngine(
    private val nativeEngine: LlamaInferenceEngine,
    private val deviceCompatibilityManager: DeviceCompatibilityManager
) {
    private val _loaded = MutableStateFlow(false)
    val loaded: StateFlow<Boolean> = _loaded.asStateFlow()

    val runtimeState: StateFlow<com.gameforge.studio.data.ModelRuntimeState> = nativeEngine.runtimeState
    val isGenerating: StateFlow<Boolean> = nativeEngine.isGenerating

    private val _lastError = MutableStateFlow<String?>(null)
    val lastError: StateFlow<String?> = _lastError.asStateFlow()

    fun isLoaded(): Boolean = nativeEngine.isLoaded()

    fun isNativeBackendAvailable(): Boolean = LlamaNativeBridge.isLibraryAvailable()

    fun abortGeneration() {
        nativeEngine.abortGeneration()
    }

    suspend fun loadAndVerify(modelFile: File): InferenceVerificationResult = withContext(Dispatchers.IO) {
        val health = deviceCompatibilityManager.inspectDevice()
        if (health.memoryPressure == "Critical") {
            val msg = "Critical memory pressure (${health.availableRamMb} MB free). Close background apps before loading GGUF model."
            _lastError.value = msg
            return@withContext InferenceVerificationResult(false, 0L, "", msg)
        }
        val result = nativeEngine.loadAndVerify(modelFile)
        _loaded.value = result.success
        _lastError.value = result.error
        result
    }

    suspend fun generateCode(
        systemPrompt: String,
        userPrompt: String,
        maxTokens: Int = 1024,
        timeoutMs: Long = LlamaInferenceEngine.DEFAULT_INFERENCE_TIMEOUT_MS
    ): Result<String> = withContext(Dispatchers.IO) {
        val health = deviceCompatibilityManager.inspectDevice()
        if (health.memoryPressure == "Critical") {
            return@withContext Result.failure(
                IllegalStateException("Inference paused to prevent OOM: only ${health.availableRamMb} MB RAM free.")
            )
        }
        val safeMaxTokens = if (health.memoryPressure == "Moderate") maxTokens.coerceAtMost(768) else maxTokens
        nativeEngine.generateCode(systemPrompt, userPrompt, safeMaxTokens, timeoutMs)
    }

    fun unload() {
        nativeEngine.unload()
        _loaded.value = false
    }
}
