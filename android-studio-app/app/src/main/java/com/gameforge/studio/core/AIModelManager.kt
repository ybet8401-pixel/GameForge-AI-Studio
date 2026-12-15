package com.gameforge.studio.core

import com.gameforge.studio.data.AiModelSpec
import com.gameforge.studio.data.ModelDownloadState
import kotlinx.coroutines.Job
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File

/**
 * Coordinates AI model metadata discovery, on-disk verification, resumable download,
 * pause/cancel control, and real local inference testing.
 */
class AIModelManager(
    private val downloadManager: ModelDownloadManager,
    private val deviceCompatibilityManager: DeviceCompatibilityManager
) {
    val state: StateFlow<ModelDownloadState> = downloadManager.state

    private val _spec = MutableStateFlow(AiModelSpec())
    val spec: StateFlow<AiModelSpec> = _spec.asStateFlow()

    private var activeDownloadJob: Job? = null

    suspend fun refreshMetadataAndLocalStatus() {
        downloadManager.fetchOfficialModelMetadata()
            .onSuccess { fetched -> _spec.value = fetched }

        val currentSpec = _spec.value
        val existingModel = File(downloadManager.getModelsDir(), currentSpec.filename)
        if (existingModel.exists() && existingModel.length() >= (currentSpec.expectedSizeBytes * 0.95).toLong() && !state.value.isReady) {
            // Re-verify existing file on disk through real llama.cpp inference before marking Ready
            downloadManager.downloadAndVerifyModel(currentSpec, acknowledgeLowMemoryWarning = true)
        }
    }

    fun startOrResumeDownload(scope: CoroutineScope, acknowledgeLowMemoryWarning: Boolean = false) {
        if (activeDownloadJob?.isActive == true) return
        activeDownloadJob = scope.launch {
            downloadManager.downloadAndVerifyModel(_spec.value, acknowledgeLowMemoryWarning)
        }
    }

    fun pauseDownload() {
        activeDownloadJob?.cancel()
        activeDownloadJob = null
    }

    fun getMemoryCompatibilityWarning(): String? {
        val health = deviceCompatibilityManager.inspectDevice()
        return if (!health.canRunLocalLlm) health.recommendation else downloadManager.checkMemoryCompatibility(_spec.value)
    }

    fun getModelFile(): File = File(downloadManager.getModelsDir(), _spec.value.filename)
}
