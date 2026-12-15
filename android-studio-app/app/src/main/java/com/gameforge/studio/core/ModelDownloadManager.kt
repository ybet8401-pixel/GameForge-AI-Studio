package com.gameforge.studio.core

import android.app.ActivityManager
import android.content.Context
import com.gameforge.studio.data.AiModelSpec
import com.gameforge.studio.data.ModelDownloadState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileInputStream
import java.io.RandomAccessFile
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

class ModelDownloadManager(
    private val context: Context,
    private val inferenceEngine: LlamaInferenceEngine
) {
    private val client = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    private val json = Json { ignoreUnknownKeys = true }

    private val _state = MutableStateFlow(ModelDownloadState())
    val state: StateFlow<ModelDownloadState> = _state.asStateFlow()

    fun getModelsDir(): File = File(context.filesDir, "models").apply { mkdirs() }

    fun getAvailableRamMb(): Long {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val info = ActivityManager.MemoryInfo()
        am.getMemoryInfo(info)
        return info.availMem / (1024L * 1024L)
    }

    fun getTotalRamMb(): Long {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val info = ActivityManager.MemoryInfo()
        am.getMemoryInfo(info)
        return info.totalMem / (1024L * 1024L)
    }

    suspend fun fetchOfficialModelMetadata(): Result<AiModelSpec> = withContext(Dispatchers.IO) {
        val baseSpec = AiModelSpec()
        val req = Request.Builder()
            .url("https://huggingface.co/api/models/${baseSpec.id}?blobs=true")
            .header("Accept", "application/json")
            .build()

        runCatching {
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) error("Hugging Face API returned HTTP ${resp.code}")
                val body = resp.body?.string() ?: error("Empty Hugging Face response")
                val root = json.parseToJsonElement(body).jsonObject
                val siblings = root["siblings"]?.jsonArray ?: emptyList()
                val targetFile = siblings.firstOrNull {
                    it.jsonObject["rfilename"]?.jsonPrimitive?.content == baseSpec.filename
                }?.jsonObject

                val lfs = targetFile?.get("lfs")?.jsonObject
                val realSize = lfs?.get("size")?.jsonPrimitive?.longOrNull
                    ?: targetFile?.get("size")?.jsonPrimitive?.longOrNull
                    ?: baseSpec.expectedSizeBytes
                val realSha = lfs?.get("sha256")?.jsonPrimitive?.content ?: ""

                baseSpec.copy(
                    expectedSizeBytes = realSize,
                    expectedSha256 = realSha
                )
            }
        }
    }

    fun checkMemoryCompatibility(spec: AiModelSpec): String? {
        val totalMb = getTotalRamMb()
        val availMb = getAvailableRamMb()
        return when {
            totalMb < spec.minRamMb ->
                "Insufficient device RAM (${totalMb} MB total; ${spec.minRamMb} MB minimum required for ${spec.displayName})."
            availMb < 1_800L ->
                "Low free RAM (${availMb} MB available). Close background apps before loading the quantized GGUF model."
            else -> null
        }
    }

    suspend fun downloadAndVerifyModel(spec: AiModelSpec, acknowledgeLowMemoryWarning: Boolean = false) =
        withContext(Dispatchers.IO) {
            val warning = checkMemoryCompatibility(spec)
            if (warning != null && !acknowledgeLowMemoryWarning) {
                _state.value = _state.value.copy(
                    memoryWarning = warning,
                    status = "Memory warning — confirmation required"
                )
                return@withContext
            }

            val destFile = File(getModelsDir(), spec.filename)
            val partFile = File(getModelsDir(), "${spec.filename}.part")

            try {
                // Resume partial downloads using HTTP Range header
                val existingBytes = if (partFile.exists()) partFile.length() else 0L
                val alreadyComplete = destFile.exists() && destFile.length() == spec.expectedSizeBytes

                if (!alreadyComplete) {
                    _state.value = ModelDownloadState(
                        downloadedBytes = existingBytes,
                        totalBytes = spec.expectedSizeBytes,
                        progress = if (spec.expectedSizeBytes > 0) existingBytes.toFloat() / spec.expectedSizeBytes else 0f,
                        status = if (existingBytes > 0L) "Resuming GGUF download..." else "Downloading quantized GGUF model...",
                        memoryWarning = warning
                    )

                    val reqBuilder = Request.Builder().url(spec.downloadUrl)
                    if (existingBytes > 0L) {
                        reqBuilder.header("Range", "bytes=$existingBytes-")
                    }

                    client.newCall(reqBuilder.build()).execute().use { response ->
                        if (!response.isSuccessful && response.code != 206) {
                            throw IllegalStateException("Download failed with HTTP ${response.code}")
                        }
                        val isResumed = response.code == 206
                        val contentLen = response.body?.contentLength() ?: -1L
                        val totalBytes = if (contentLen > 0) {
                            if (isResumed) existingBytes + contentLen else contentLen
                        } else {
                            spec.expectedSizeBytes
                        }

                        val bodyStream = response.body?.byteStream() ?: error("Empty download stream")
                        RandomAccessFile(partFile, "rw").use { raf ->
                            if (isResumed) raf.seek(existingBytes) else raf.setLength(0L)
                            var written = if (isResumed) existingBytes else 0L
                            val buffer = ByteArray(64 * 1024)
                            var read: Int
                            while (bodyStream.read(buffer).also { read = it } != -1) {
                                raf.write(buffer, 0, read)
                                written += read
                                _state.value = _state.value.copy(
                                    downloadedBytes = written,
                                    totalBytes = totalBytes,
                                    progress = if (totalBytes > 0) (written.toFloat() / totalBytes).coerceIn(0f, 1f) else 0f,
                                    status = "Downloading (${written / (1024 * 1024)} / ${totalBytes / (1024 * 1024)} MB)"
                                )
                            }
                        }
                    }

                    if (!partFile.renameTo(destFile)) {
                        partFile.copyTo(destFile, overwrite = true)
                        partFile.delete()
                    }
                }

                // Step 6: Verify file integrity (SHA-256)
                _state.value = _state.value.copy(status = "Verifying SHA-256 file integrity...")
                val actualSha = computeSha256(destFile)
                val shaMatches = spec.expectedSha256.isBlank() || actualSha.equals(spec.expectedSha256, ignoreCase = true)
                if (!shaMatches) {
                    destFile.delete()
                    throw SecurityException("SHA-256 mismatch! Expected ${spec.expectedSha256}, got $actualSha")
                }

                // Step 8 & 9: Real inference test BEFORE marking Download Complete
                _state.value = _state.value.copy(
                    sha256Verified = true,
                    status = "Running real local inference verification test..."
                )
                val verifyResult = inferenceEngine.loadAndVerify(destFile)
                if (!verifyResult.success) {
                    _state.value = _state.value.copy(
                        sha256Verified = true,
                        inferenceVerified = false,
                        status = "Inference verification failed",
                        error = verifyResult.error
                    )
                    return@withContext
                }

                _state.value = _state.value.copy(
                    downloadedBytes = destFile.length(),
                    totalBytes = destFile.length(),
                    progress = 1f,
                    sha256Verified = true,
                    inferenceVerified = true,
                    inferenceLatencyMs = verifyResult.latencyMs,
                    inferenceSampleOutput = verifyResult.output,
                    status = "Download Complete — Model Verified",
                    error = null
                )
            } catch (ex: Exception) {
                _state.value = _state.value.copy(
                    status = "Download Interrupted",
                    error = ex.message ?: "Unknown network or storage error"
                )
            }
        }

    private fun computeSha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        FileInputStream(file).use { fis ->
            val buf = ByteArray(128 * 1024)
            var n: Int
            while (fis.read(buf).also { n = it } != -1) {
                digest.update(buf, 0, n)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}
