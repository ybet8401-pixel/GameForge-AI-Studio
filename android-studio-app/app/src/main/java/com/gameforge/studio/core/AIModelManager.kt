package com.gameforge.studio.core

import com.gameforge.studio.data.AiModelSpec
import com.gameforge.studio.data.ModelDownloadState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.io.File

/**
 * Coordinates local AI model lifecycle through persistent ModelRepository.
 * Restores verified GGUF models from permanent storage immediately on startup without re-downloading.
 */
class AIModelManager(
    val repository: ModelRepository,
    private val deviceCompatibilityManager: DeviceCompatibilityManager
) {
    val state: StateFlow<ModelDownloadState> = repository.state
    val spec: StateFlow<AiModelSpec> = repository.spec

    private var activeDownloadJob: Job? = null

    suspend fun refreshMetadataAndLocalStatus() {
        // 1. First restore already-downloaded permanent GGUF immediately (works offline!)
        repository.restoreAndInspectLocalModel(autoLoadIfMemoryHealthy = true)
        // 2. Refresh latest Hugging Face metadata in background without wiping local verified state
        repository.refreshRemoteMetadata()
    }

    fun startOrResumeDownload(scope: CoroutineScope, acknowledgeLowMemoryWarning: Boolean = false) {
        if (activeDownloadJob?.isActive == true) return
        activeDownloadJob = scope.launch {
            repository.downloadOrLoadModel(acknowledgeLowMemoryWarning)
        }
    }

    fun pauseDownload() {
        activeDownloadJob?.cancel()
        activeDownloadJob = null
    }

    suspend fun deleteLocalModel() {
        pauseDownload()
        repository.deleteModelManually()
    }

    fun getMemoryCompatibilityWarning(): String? {
        val health = deviceCompatibilityManager.inspectDevice()
        return if (!health.canRunLocalLlm) health.recommendation else repository.checkMemoryCompatibility(spec.value)
    }

    fun getModelFile(): File = repository.getModelFile()
}
