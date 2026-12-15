package com.gameforge.studio.core

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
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

    external fun isBackendCompiled(): Boolean
    external fun nativeLoadModel(modelPath: String, contextSize: Int, threads: Int): Boolean
    external fun nativeGenerate(prompt: String, maxTokens: Int): String
    external fun nativeUnload()
}

data class InferenceVerificationResult(
    val success: Boolean,
    val latencyMs: Long,
    val output: String,
    val error: String? = null
)

class LlamaInferenceEngine {
    @Volatile
    private var loadedModelPath: String? = null

    suspend fun loadAndVerify(modelFile: File): InferenceVerificationResult = withContext(Dispatchers.IO) {
        if (!modelFile.exists() || modelFile.length() < 1024 * 1024) {
            return@withContext InferenceVerificationResult(
                success = false,
                latencyMs = 0L,
                output = "",
                error = "Model file missing or incomplete on disk."
            )
        }
        if (!LlamaNativeBridge.isLibraryAvailable()) {
            return@withContext InferenceVerificationResult(
                success = false,
                latencyMs = 0L,
                output = "",
                error = "Native llama.cpp shared library was not bundled in this build. Build via GitHub Actions CI to include llama.cpp."
            )
        }

        val cpuCores = Runtime.getRuntime().availableProcessors().coerceIn(2, 6)
        val loaded = LlamaNativeBridge.nativeLoadModel(modelFile.absolutePath, 4096, cpuCores)
        if (!loaded) {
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
        val raw = LlamaNativeBridge.nativeGenerate(testPrompt, 48)
        val elapsed = System.currentTimeMillis() - startMs

        if (raw.startsWith("ERROR:") || raw.isBlank()) {
            return@withContext InferenceVerificationResult(
                success = false,
                latencyMs = elapsed,
                output = raw,
                error = "Real inference verification failed: $raw"
            )
        }

        InferenceVerificationResult(
            success = true,
            latencyMs = elapsed,
            output = raw.trim()
        )
    }

    suspend fun generateCode(systemPrompt: String, userPrompt: String, maxTokens: Int = 1024): Result<String> =
        withContext(Dispatchers.IO) {
            if (loadedModelPath == null || !LlamaNativeBridge.isLibraryAvailable()) {
                return@withContext Result.failure(IllegalStateException("Local AI model is not loaded and verified."))
            }
            val formatted = buildString {
                append("<|im_start|>system\n").append(systemPrompt).append("<|im_end|>\n")
                append("<|im_start|>user\n").append(userPrompt).append("<|im_end|>\n")
                append("<|im_start|>assistant\n")
            }
            val output = LlamaNativeBridge.nativeGenerate(formatted, maxTokens)
            if (output.startsWith("ERROR:")) {
                Result.failure(RuntimeException(output))
            } else {
                Result.success(output)
            }
        }

    fun unload() {
        if (loadedModelPath != null && LlamaNativeBridge.isLibraryAvailable()) {
            LlamaNativeBridge.nativeUnload()
        }
        loadedModelPath = null
    }
}
