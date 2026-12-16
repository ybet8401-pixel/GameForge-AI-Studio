package com.gameforge.studio.core

import android.app.ActivityManager
import android.content.Context
import android.os.StatFs
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.gameforge.studio.data.AiModelSpec
import com.gameforge.studio.data.ModelDownloadState
import com.gameforge.studio.data.ModelLifecycleState
import com.gameforge.studio.data.ModelRuntimeState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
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
import java.util.concurrent.atomic.AtomicBoolean

private val Context.modelRepoDataStore: DataStore<Preferences> by preferencesDataStore(name = "gameforge_model_repo")

/**
 * Unified persistent ModelRepository for Qwen2.5-Coder 3B Instruct Q4_K_M.
 * - Stores GGUF permanently under context.filesDir/models/ (never cacheDir).
 * - Persists verified path, size, SHA-256, and model ID in Jetpack DataStore so closing
 *   and reopening the app NEVER triggers an unnecessary re-download.
 * - Enforces explicit ModelLifecycleState transitions:
 *   NOT_DOWNLOADED -> DOWNLOADING -> VERIFYING -> READY -> LOADING -> LOADED (or ERROR).
 * - Prevents duplicate concurrent downloads and supports resumable HTTP Range downloads,
 *   storage/RAM safety guards, OOM protection, and manual model deletion.
 */
class ModelRepository(
    private val context: Context,
    private val inferenceEngine: LlamaInferenceEngine
) {
    private val client = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    private val json = Json { ignoreUnknownKeys = true }
    private val downloadLock = AtomicBoolean(false)

    private val _state = MutableStateFlow(ModelDownloadState())
    val state: StateFlow<ModelDownloadState> = _state.asStateFlow()

    private val _spec = MutableStateFlow(AiModelSpec())
    val spec: StateFlow<AiModelSpec> = _spec.asStateFlow()

    fun getPermanentModelsDir(): File = File(context.filesDir, "models").apply { mkdirs() }

    fun getModelFile(modelSpec: AiModelSpec = _spec.value): File =
        File(getPermanentModelsDir(), modelSpec.filename)

    fun getPartialFile(modelSpec: AiModelSpec = _spec.value): File =
        File(getPermanentModelsDir(), "${modelSpec.filename}.part")

    /**
     * Restores persisted model state on startup from Jetpack DataStore + permanent disk check.
     * If a valid, previously verified GGUF file exists on disk, transitions directly to READY
     * (and loads it into llama.cpp when RAM allows) without EVER re-downloading it.
     */
    suspend fun restoreAndInspectLocalModel(autoLoadIfMemoryHealthy: Boolean = true) = withContext(Dispatchers.IO) {
        val prefs = context.modelRepoDataStore.data.first()
        val persistedPath = prefs[KEY_MODEL_PATH].orEmpty()
        val persistedSize = prefs[KEY_MODEL_SIZE] ?: 0L
        val persistedSha = prefs[KEY_MODEL_SHA256].orEmpty()
        val persistedVerified = prefs[KEY_MODEL_VERIFIED] ?: false

        val currentSpec = _spec.value
        val candidateFile = listOfNotNull(
            persistedPath.takeIf { it.isNotBlank() }?.let { File(it) },
            getModelFile(currentSpec)
        ).firstOrNull { it.exists() && it.isFile && it.length() >= MIN_VALID_GGUF_BYTES }

        if (candidateFile != null && hasValidGgufMagic(candidateFile)) {
            val fileSize = candidateFile.length()
            val matchesPersistedRecord = persistedVerified &&
                persistedSha.isNotBlank() &&
                (persistedSize == 0L || persistedSize == fileSize)

            if (matchesPersistedRecord) {
                val alreadyLoaded = inferenceEngine.isModelLoaded(candidateFile)
                _state.value = ModelDownloadState(
                    lifecycleState = if (alreadyLoaded) ModelLifecycleState.LOADED else ModelLifecycleState.READY,
                    runtimeState = if (alreadyLoaded) ModelRuntimeState.MODEL_LOADED else ModelRuntimeState.MODEL_FILE_AVAILABLE,
                    downloadedBytes = fileSize,
                    totalBytes = fileSize,
                    progress = 1f,
                    status = if (alreadyLoaded) {
                        "AI Model Loaded & Ready (${fileSize / (1024 * 1024)} MB)"
                    } else {
                        "Verified on Disk (${fileSize / (1024 * 1024)} MB)"
                    },
                    downloading = false,
                    paused = false,
                    sha256Verified = true,
                    verifiedSha256 = persistedSha,
                    modelFilePath = candidateFile.absolutePath,
                    inferenceVerified = alreadyLoaded,
                    error = null
                )
                if (!alreadyLoaded && autoLoadIfMemoryHealthy) {
                    loadVerifiedModelIntoRuntime(candidateFile, persistedSha)
                }
                return@withContext
            }

            // File exists on disk with valid GGUF header, verify SHA-256 once and persist it
            _state.value = _state.value.copy(
                lifecycleState = ModelLifecycleState.VERIFYING,
                runtimeState = ModelRuntimeState.MODEL_FILE_AVAILABLE,
                downloadedBytes = fileSize,
                totalBytes = fileSize,
                progress = 1f,
                status = "Verifying existing GGUF file on disk...",
                error = null
            )
            val sha = computeSha256(candidateFile)
            persistVerifiedRecord(candidateFile, sha, currentSpec.id)
            val alreadyLoaded = inferenceEngine.isModelLoaded(candidateFile)
            _state.value = _state.value.copy(
                lifecycleState = if (alreadyLoaded) ModelLifecycleState.LOADED else ModelLifecycleState.READY,
                runtimeState = if (alreadyLoaded) ModelRuntimeState.MODEL_LOADED else ModelRuntimeState.MODEL_FILE_AVAILABLE,
                sha256Verified = true,
                verifiedSha256 = sha,
                modelFilePath = candidateFile.absolutePath,
                inferenceVerified = alreadyLoaded,
                status = "Verified on Disk (${fileSize / (1024 * 1024)} MB)",
                error = null
            )
            if (!alreadyLoaded && autoLoadIfMemoryHealthy) {
                loadVerifiedModelIntoRuntime(candidateFile, sha)
            }
            return@withContext
        }

        // Check if an interrupted partial download exists so user can resume instead of restarting
        val partFile = getPartialFile(currentSpec)
        if (partFile.exists() && partFile.length() > 0L) {
            val partialBytes = partFile.length()
            val expected = currentSpec.expectedSizeBytes.coerceAtLeast(partialBytes)
            _state.value = ModelDownloadState(
                lifecycleState = ModelLifecycleState.NOT_DOWNLOADED,
                downloadedBytes = partialBytes,
                totalBytes = expected,
                progress = (partialBytes.toFloat() / expected.toFloat()).coerceIn(0f, 0.99f),
                status = "Paused (${partialBytes / (1024 * 1024)} / ${expected / (1024 * 1024)} MB) — Tap to Resume",
                paused = true,
                downloading = false
            )
        } else {
            _state.value = ModelDownloadState(
                lifecycleState = ModelLifecycleState.NOT_DOWNLOADED,
                totalBytes = currentSpec.expectedSizeBytes,
                status = "Not Downloaded"
            )
        }
    }

    suspend fun refreshRemoteMetadata(): Result<AiModelSpec> = withContext(Dispatchers.IO) {
        val baseSpec = _spec.value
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
                val realSha = lfs?.get("sha256")?.jsonPrimitive?.content ?: baseSpec.expectedSha256

                baseSpec.copy(expectedSizeBytes = realSize, expectedSha256 = realSha).also {
                    _spec.value = it
                }
            }
        }
    }

    suspend fun downloadOrLoadModel(acknowledgeLowMemoryWarning: Boolean = false) = withContext(Dispatchers.IO) {
        if (!downloadLock.compareAndSet(false, true)) return@withContext
        try {
            val currentSpec = _spec.value
            val destFile = getModelFile(currentSpec)
            val partFile = getPartialFile(currentSpec)

            // Never re-download if valid GGUF already exists permanently on disk!
            if (destFile.exists() && destFile.length() >= MIN_VALID_GGUF_BYTES && hasValidGgufMagic(destFile)) {
                val prefs = context.modelRepoDataStore.data.first()
                val sha = prefs[KEY_MODEL_SHA256]?.takeIf { it.isNotBlank() && prefs[KEY_MODEL_SIZE] == destFile.length() }
                    ?: run {
                        _state.value = _state.value.copy(
                            lifecycleState = ModelLifecycleState.VERIFYING,
                            status = "Verifying SHA-256 of local GGUF...",
                            error = null
                        )
                        computeSha256(destFile).also { persistVerifiedRecord(destFile, it, currentSpec.id) }
                    }
                loadVerifiedModelIntoRuntime(destFile, sha)
                return@withContext
            }

            // Storage check before downloading
            val freeMb = getFreeStorageMb()
            val neededMb = ((currentSpec.expectedSizeBytes - (if (partFile.exists()) partFile.length() else 0L)).coerceAtLeast(0L) / (1024L * 1024L)) + 300L
            if (freeMb < neededMb) {
                _state.value = _state.value.copy(
                    lifecycleState = ModelLifecycleState.ERROR,
                    downloading = false,
                    status = "Insufficient Storage",
                    error = "Need ~${neededMb} MB free storage, only ${freeMb} MB available."
                )
                return@withContext
            }

            val memWarning = checkMemoryCompatibility(currentSpec)
            if (memWarning != null && !acknowledgeLowMemoryWarning) {
                _state.value = _state.value.copy(
                    memoryWarning = memWarning,
                    status = "Low RAM warning — confirmation required"
                )
                return@withContext
            }

            val existingBytes = if (partFile.exists()) partFile.length() else 0L
            _state.value = _state.value.copy(
                lifecycleState = ModelLifecycleState.DOWNLOADING,
                downloadedBytes = existingBytes,
                totalBytes = currentSpec.expectedSizeBytes,
                progress = if (currentSpec.expectedSizeBytes > 0) (existingBytes.toFloat() / currentSpec.expectedSizeBytes).coerceIn(0f, 1f) else 0f,
                downloading = true,
                paused = false,
                status = if (existingBytes > 0L) "Resuming GGUF download..." else "Downloading Qwen2.5-Coder 3B Q4_K_M...",
                memoryWarning = memWarning,
                error = null
            )

            val reqBuilder = Request.Builder().url(currentSpec.downloadUrl)
            if (existingBytes > 0L) {
                reqBuilder.header("Range", "bytes=$existingBytes-")
            }

            client.newCall(reqBuilder.build()).execute().use { response ->
                if (!response.isSuccessful && response.code != 206) {
                    error("Download failed with HTTP ${response.code}")
                }
                val isResumed = response.code == 206
                val contentLen = response.body?.contentLength() ?: -1L
                val totalBytes = when {
                    contentLen > 0 && isResumed -> existingBytes + contentLen
                    contentLen > 0 -> contentLen
                    else -> currentSpec.expectedSizeBytes
                }

                val bodyStream = response.body?.byteStream() ?: error("Empty response stream")
                RandomAccessFile(partFile, "rw").use { raf ->
                    if (isResumed) raf.seek(existingBytes) else raf.setLength(0L)
                    var written = if (isResumed) existingBytes else 0L
                    val buffer = ByteArray(64 * 1024)
                    var read: Int
                    while (bodyStream.read(buffer).also { read = it } != -1) {
                        raf.write(buffer, 0, read)
                        written += read
                        _state.value = _state.value.copy(
                            lifecycleState = ModelLifecycleState.DOWNLOADING,
                            downloadedBytes = written,
                            totalBytes = totalBytes,
                            progress = if (totalBytes > 0) (written.toFloat() / totalBytes).coerceIn(0f, 1f) else 0f,
                            downloading = true,
                            status = "Downloading (${written / (1024 * 1024)} / ${totalBytes / (1024 * 1024)} MB)"
                        )
                    }
                }
            }

            if (!partFile.renameTo(destFile)) {
                partFile.copyTo(destFile, overwrite = true)
                partFile.delete()
            }

            // GGUF Magic + SHA-256 verification
            _state.value = _state.value.copy(
                lifecycleState = ModelLifecycleState.VERIFYING,
                downloading = false,
                progress = 1f,
                status = "Verifying GGUF header & SHA-256..."
            )
            if (!hasValidGgufMagic(destFile) || destFile.length() < MIN_VALID_GGUF_BYTES) {
                destFile.delete()
                error("Downloaded file is not a valid GGUF model archive.")
            }

            val actualSha = computeSha256(destFile)
            val expectedSha = currentSpec.expectedSha256
            if (expectedSha.isNotBlank() && !actualSha.equals(expectedSha, ignoreCase = true)) {
                destFile.delete()
                error("SHA-256 verification failed! Expected ${expectedSha.take(12)}..., got ${actualSha.take(12)}...")
            }

            persistVerifiedRecord(destFile, actualSha, currentSpec.id)
            _state.value = _state.value.copy(
                lifecycleState = ModelLifecycleState.READY,
                downloadedBytes = destFile.length(),
                totalBytes = destFile.length(),
                progress = 1f,
                sha256Verified = true,
                verifiedSha256 = actualSha,
                modelFilePath = destFile.absolutePath,
                status = "Verified on Disk — Loading into llama.cpp..."
            )

            loadVerifiedModelIntoRuntime(destFile, actualSha)
        } catch (ce: CancellationException) {
            val partLen = getPartialFile().takeIf { it.exists() }?.length() ?: _state.value.downloadedBytes
            _state.value = _state.value.copy(
                lifecycleState = ModelLifecycleState.NOT_DOWNLOADED,
                downloadedBytes = partLen,
                downloading = false,
                paused = true,
                status = "Download Paused (${partLen / (1024 * 1024)} MB saved for resume)"
            )
            throw ce
        } catch (oom: OutOfMemoryError) {
            inferenceEngine.unload()
            _state.value = _state.value.copy(
                lifecycleState = ModelLifecycleState.ERROR,
                downloading = false,
                inferenceVerified = false,
                status = "Out of Memory",
                error = "Device ran out of memory while loading model. Close background apps and retry."
            )
        } catch (ex: Exception) {
            _state.value = _state.value.copy(
                lifecycleState = ModelLifecycleState.ERROR,
                downloading = false,
                status = "Model Setup Failed",
                error = ex.message ?: "Network, storage, or verification error"
            )
        } finally {
            downloadLock.set(false)
        }
    }

    suspend fun loadVerifiedModelIntoRuntime(modelFile: File, sha256: String) = withContext(Dispatchers.IO) {
        if (!modelFile.exists() || modelFile.length() < MIN_VALID_GGUF_BYTES) {
            _state.value = _state.value.copy(
                lifecycleState = ModelLifecycleState.NOT_DOWNLOADED,
                runtimeState = ModelRuntimeState.MODEL_FILE_MISSING,
                sha256Verified = false,
                inferenceVerified = false,
                status = "Model File Missing on Disk",
                error = "GGUF model file is missing from permanent storage."
            )
            return@withContext
        }

        val availMb = getAvailableRamMb()
        if (availMb < 1_100L) {
            _state.value = _state.value.copy(
                lifecycleState = ModelLifecycleState.READY,
                runtimeState = ModelRuntimeState.MODEL_FILE_AVAILABLE,
                sha256Verified = true,
                verifiedSha256 = sha256,
                modelFilePath = modelFile.absolutePath,
                inferenceVerified = false,
                status = "Verified on Disk (Low Free RAM: $availMb MB — Free RAM to Load)",
                memoryWarning = "Only $availMb MB RAM free. Close other apps then tap Load Model."
            )
            return@withContext
        }

        _state.value = _state.value.copy(
            lifecycleState = ModelLifecycleState.LOADING,
            runtimeState = ModelRuntimeState.MODEL_LOADING,
            sha256Verified = true,
            verifiedSha256 = sha256,
            modelFilePath = modelFile.absolutePath,
            inferenceVerified = false,
            status = "Loading GGUF into llama.cpp & testing inference...",
            error = null
        )

        val verifyResult = try {
            inferenceEngine.loadAndVerify(modelFile)
        } catch (oom: OutOfMemoryError) {
            inferenceEngine.unload(fileStillAvailableOnDisk = true)
            _state.value = _state.value.copy(
                lifecycleState = ModelLifecycleState.ERROR,
                runtimeState = ModelRuntimeState.MODEL_ERROR,
                inferenceVerified = false,
                status = "OOM During Load",
                error = "Insufficient RAM to allocate llama.cpp context."
            )
            return@withContext
        }

        if (!verifyResult.success || !inferenceEngine.isModelLoaded(modelFile)) {
            _state.value = _state.value.copy(
                lifecycleState = ModelLifecycleState.ERROR,
                runtimeState = ModelRuntimeState.MODEL_ERROR,
                sha256Verified = true,
                verifiedSha256 = sha256,
                modelFilePath = modelFile.absolutePath,
                inferenceVerified = false,
                status = "Inference Verification Failed",
                error = verifyResult.error ?: "Native llama.cpp failed to keep model loaded."
            )
            return@withContext
        }

        _state.value = _state.value.copy(
            lifecycleState = ModelLifecycleState.LOADED,
            runtimeState = ModelRuntimeState.MODEL_LOADED,
            downloadedBytes = modelFile.length(),
            totalBytes = modelFile.length(),
            progress = 1f,
            downloading = false,
            paused = false,
            sha256Verified = true,
            verifiedSha256 = sha256,
            modelFilePath = modelFile.absolutePath,
            inferenceVerified = true,
            inferenceLatencyMs = verifyResult.latencyMs,
            inferenceSampleOutput = verifyResult.output,
            status = "AI Model Loaded & Ready (${verifyResult.latencyMs} ms)",
            error = null
        )
    }

    /**
     * Unloads model from native RAM while preserving the verified GGUF file on disk.
     */
    fun unloadModelFromMemory() {
        val fileExists = getModelFile().let { it.exists() && it.length() >= MIN_VALID_GGUF_BYTES }
        _state.value = _state.value.copy(
            runtimeState = ModelRuntimeState.MODEL_UNLOADING,
            status = "Unloading model from RAM..."
        )
        inferenceEngine.unload(fileStillAvailableOnDisk = fileExists)
        _state.value = _state.value.copy(
            lifecycleState = if (fileExists) ModelLifecycleState.READY else ModelLifecycleState.NOT_DOWNLOADED,
            runtimeState = if (fileExists) ModelRuntimeState.MODEL_FILE_AVAILABLE else ModelRuntimeState.MODEL_FILE_MISSING,
            inferenceVerified = false,
            status = if (fileExists) "Verified on Disk (Unloaded from RAM)" else "Not Downloaded"
        )
    }

    suspend fun deleteModelManually() = withContext(Dispatchers.IO) {
        _state.value = _state.value.copy(
            runtimeState = ModelRuntimeState.MODEL_UNLOADING,
            status = "Unloading & deleting local model..."
        )
        inferenceEngine.unload(fileStillAvailableOnDisk = false)
        getModelFile().delete()
        getPartialFile().delete()
        context.modelRepoDataStore.edit { prefs ->
            prefs.remove(KEY_MODEL_PATH)
            prefs.remove(KEY_MODEL_SIZE)
            prefs.remove(KEY_MODEL_SHA256)
            prefs.remove(KEY_MODEL_VERSION)
            prefs.remove(KEY_MODEL_VERIFIED)
        }
        _state.value = ModelDownloadState(
            lifecycleState = ModelLifecycleState.NOT_DOWNLOADED,
            runtimeState = ModelRuntimeState.MODEL_FILE_MISSING,
            totalBytes = _spec.value.expectedSizeBytes,
            status = "Model Deleted — Not Downloaded"
        )
    }

    fun checkMemoryCompatibility(modelSpec: AiModelSpec = _spec.value): String? {
        val totalMb = getTotalRamMb()
        val availMb = getAvailableRamMb()
        return when {
            totalMb < modelSpec.minRamMb ->
                "Total RAM (${totalMb} MB) is below ${modelSpec.minRamMb} MB minimum for ${modelSpec.displayName}."
            availMb < 1_500L ->
                "Low free RAM (${availMb} MB available). Close background apps before loading the local GGUF model."
            else -> null
        }
    }

    private suspend fun persistVerifiedRecord(file: File, sha256: String, modelVersion: String) {
        context.modelRepoDataStore.edit { prefs ->
            prefs[KEY_MODEL_PATH] = file.absolutePath
            prefs[KEY_MODEL_SIZE] = file.length()
            prefs[KEY_MODEL_SHA256] = sha256
            prefs[KEY_MODEL_VERSION] = modelVersion
            prefs[KEY_MODEL_VERIFIED] = true
        }
    }

    private fun getAvailableRamMb(): Long {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val info = ActivityManager.MemoryInfo()
        am.getMemoryInfo(info)
        return info.availMem / (1024L * 1024L)
    }

    private fun getTotalRamMb(): Long {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val info = ActivityManager.MemoryInfo()
        am.getMemoryInfo(info)
        return info.totalMem / (1024L * 1024L)
    }

    private fun getFreeStorageMb(): Long {
        val statFs = StatFs(getPermanentModelsDir().absolutePath)
        return statFs.availableBytes / (1024L * 1024L)
    }

    companion object {
        // Real Qwen2.5-Coder 3B Q4_K_M is ~2.1 GB; reject tiny corrupted HTML error pages
        const val MIN_VALID_GGUF_BYTES = 100L * 1024L * 1024L

        private val KEY_MODEL_PATH = stringPreferencesKey("model_path")
        private val KEY_MODEL_SIZE = longPreferencesKey("model_size_bytes")
        private val KEY_MODEL_SHA256 = stringPreferencesKey("model_sha256")
        private val KEY_MODEL_VERSION = stringPreferencesKey("model_version")
        private val KEY_MODEL_VERIFIED = booleanPreferencesKey("model_verified")

        /**
         * Validates GGUF binary magic header ("GGUF" = 0x47 0x47 0x55 0x46).
         */
        fun hasValidGgufMagic(file: File): Boolean {
            if (!file.exists() || !file.isFile || file.length() < 8L) return false
            val header = ByteArray(4)
            FileInputStream(file).use { fis ->
                if (fis.read(header) != 4) return false
            }
            return header[0] == 0x47.toByte() &&
                header[1] == 0x47.toByte() &&
                header[2] == 0x55.toByte() &&
                header[3] == 0x46.toByte()
        }

        fun computeSha256(file: File): String {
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
}
