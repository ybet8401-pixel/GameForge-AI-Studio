package com.gameforge.studio.core

import com.gameforge.studio.data.ModelRuntimeState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.io.File

object LlamaNativeBridge {
    private var libraryLoaded: Boolean = false

    init {
        libraryLoaded = try {
            System.loadLibrary("gameforge_llama_jni")
            true
        } catch (_: UnsatisfiedLinkError) {
            false
        }
    }

    fun isLibraryAvailable(): Boolean = libraryLoaded && isBackendCompiled()

    fun safeAbort() {
        if (isLibraryAvailable()) {
            runCatching { nativeAbort() }
        }
    }

    external fun isBackendCompiled(): Boolean
    external fun nativeLoadModel(modelPath: String, contextSize: Int, threads: Int): Boolean
    external fun nativeGenerate(prompt: String, maxTokens: Int): String
    external fun nativeAbort()
    external fun nativeUnload()
}

data class InferenceVerificationResult(
    val success: Boolean,
    val latencyMs: Long,
    val output: String,
    val error: String? = null
)

/**
 * Manages real native llama.cpp model loading, inference verification, bounded-timeout generation,
 * atomic native abort, and unloading.
 * Distinguishes strictly between file presence on disk vs. a verified model loaded in native RAM.
 */
class LlamaInferenceEngine {
    @Volatile
    private var loadedModelPath: String? = null

    @Volatile
    private var inferenceVerifiedInMemory: Boolean = false

    private val _runtimeState = MutableStateFlow(ModelRuntimeState.MODEL_FILE_MISSING)
    val runtimeState: StateFlow<ModelRuntimeState> = _runtimeState.asStateFlow()

    private val _isGenerating = MutableStateFlow(false)
    val isGenerating: StateFlow<Boolean> = _isGenerating.asStateFlow()

    /**
     * Returns true ONLY when the GGUF model has actually been loaded into llama.cpp native memory
     * and passed live inference verification (never true for mere file presence on disk).
     */
    fun isLoaded(): Boolean =
        inferenceVerifiedInMemory &&
            loadedModelPath != null &&
            LlamaNativeBridge.isLibraryAvailable()

    /**
     * Returns true ONLY when the exact specified model file is currently loaded and verified in memory.
     */
    fun isModelLoaded(modelFile: File): Boolean =
        isLoaded() && loadedModelPath == modelFile.absolutePath

    fun getLoadedModelPath(): String? = if (isLoaded()) loadedModelPath else null

    fun abortGeneration() {
        LlamaNativeBridge.safeAbort()
    }

    suspend fun loadAndVerify(modelFile: File): InferenceVerificationResult = withContext(Dispatchers.IO) {
        if (!modelFile.exists() || modelFile.length() < 1024 * 1024) {
            loadedModelPath = null
            inferenceVerifiedInMemory = false
            _runtimeState.value = ModelRuntimeState.MODEL_FILE_MISSING
            return@withContext InferenceVerificationResult(
                success = false,
                latencyMs = 0L,
                output = "",
                error = "Model file missing or incomplete on disk."
            )
        }
        if (!LlamaNativeBridge.isLibraryAvailable()) {
            loadedModelPath = null
            inferenceVerifiedInMemory = false
            _runtimeState.value = ModelRuntimeState.MODEL_ERROR
            return@withContext InferenceVerificationResult(
                success = false,
                latencyMs = 0L,
                output = "",
                error = "Native llama.cpp shared library was not bundled in this build. Build via GitHub Actions CI to include llama.cpp."
            )
        }

        _runtimeState.value = ModelRuntimeState.MODEL_LOADING
        inferenceVerifiedInMemory = false

        val cpuCores = Runtime.getRuntime().availableProcessors().coerceIn(2, 6)
        val loaded = LlamaNativeBridge.nativeLoadModel(modelFile.absolutePath, 4096, cpuCores)
        if (!loaded) {
            loadedModelPath = null
            inferenceVerifiedInMemory = false
            _runtimeState.value = ModelRuntimeState.MODEL_ERROR
            return@withContext InferenceVerificationResult(
                success = false,
                latencyMs = 0L,
                output = "",
                error = "llama.cpp failed to load GGUF model (insufficient RAM or corrupted quantization header)."
            )
        }
        loadedModelPath = modelFile.absolutePath

        val startMs = System.currentTimeMillis()
        val testPrompt = "<|im_start|>system\nRespond with a valid 2-line GDScript function named ping() returning true.<|im_end|>\n<|im_start|>user\nping()<|im_end|>\n<|im_start|>assistant\n"
        val raw = try {
            withTimeout(45_000L) {
                LlamaNativeBridge.nativeGenerate(testPrompt, 48)
            }
        } catch (te: TimeoutCancellationException) {
            LlamaNativeBridge.safeAbort()
            "ERROR:VERIFICATION_TIMEOUT"
        } catch (ce: CancellationException) {
            LlamaNativeBridge.safeAbort()
            throw ce
        }
        val elapsed = System.currentTimeMillis() - startMs

        if (raw.startsWith("ERROR:") || raw.isBlank()) {
            LlamaNativeBridge.nativeUnload()
            loadedModelPath = null
            inferenceVerifiedInMemory = false
            _runtimeState.value = ModelRuntimeState.MODEL_ERROR
            return@withContext InferenceVerificationResult(
                success = false,
                latencyMs = elapsed,
                output = raw,
                error = "Real inference verification failed: $raw"
            )
        }

        inferenceVerifiedInMemory = true
        _runtimeState.value = ModelRuntimeState.MODEL_LOADED
        InferenceVerificationResult(
            success = true,
            latencyMs = elapsed,
            output = raw.trim()
        )
    }

    suspend fun generateCode(
        systemPrompt: String,
        userPrompt: String,
        maxTokens: Int = 1024,
        timeoutMs: Long = DEFAULT_INFERENCE_TIMEOUT_MS
    ): Result<String> = withContext(Dispatchers.IO) {
        if (!isLoaded()) {
            return@withContext Result.failure(IllegalStateException("Local AI model is not loaded and verified in memory."))
        }
        val formatted = buildString {
            append("<|im_start|>system\n").append(systemPrompt).append("<|im_end|>\n")
            append("<|im_start|>user\n").append(userPrompt).append("<|im_end|>\n")
            append("<|im_start|>assistant\n")
        }
        _isGenerating.value = true
        try {
            val output = withTimeout(timeoutMs) {
                LlamaNativeBridge.nativeGenerate(formatted, maxTokens)
            }
            if (output.startsWith("ERROR:")) {
                Result.failure(RuntimeException(output))
            } else {
                Result.success(output)
            }
        } catch (_: TimeoutCancellationException) {
            LlamaNativeBridge.safeAbort()
            Result.failure(IllegalStateException("Local llama.cpp generation exceeded ${timeoutMs / 1000}s timeout and was cleanly aborted."))
        } catch (ce: CancellationException) {
            LlamaNativeBridge.safeAbort()
            throw ce
        } catch (t: Throwable) {
            Result.failure(IllegalStateException(t.message ?: "Native inference error", t))
        } finally {
            _isGenerating.value = false
        }
    }

    fun unload(fileStillAvailableOnDisk: Boolean = false) {
        LlamaNativeBridge.safeAbort()
        _runtimeState.value = ModelRuntimeState.MODEL_UNLOADING
        if (loadedModelPath != null && LlamaNativeBridge.isLibraryAvailable()) {
            LlamaNativeBridge.nativeUnload()
        }
        loadedModelPath = null
        inferenceVerifiedInMemory = false
        _isGenerating.value = false
        _runtimeState.value = if (fileStillAvailableOnDisk) {
            ModelRuntimeState.MODEL_FILE_AVAILABLE
        } else {
            ModelRuntimeState.MODEL_FILE_MISSING
        }
    }

    companion object {
        const val DEFAULT_INFERENCE_TIMEOUT_MS = 90_000L
    }
}
