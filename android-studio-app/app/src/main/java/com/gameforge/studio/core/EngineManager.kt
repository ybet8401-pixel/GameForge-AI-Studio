package com.gameforge.studio.core

import com.gameforge.studio.data.EngineInstallStatus
import com.gameforge.studio.data.EngineType
import com.gameforge.studio.data.GameEngineInfo
import com.gameforge.studio.data.GodotEnvironmentStatus
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Coordinates official engine discovery (Godot, Unity, Unreal) with local Godot verification.
 * Guarantees Godot is never marked "Engine Ready" unless verified on device.
 */
class EngineManager(
    private val discoveryService: EngineDiscoveryService,
    val godotManager: GodotManager
) {
    private val _engines = MutableStateFlow<List<GameEngineInfo>>(emptyList())
    val engines: StateFlow<List<GameEngineInfo>> = _engines.asStateFlow()

    private val _loading = MutableStateFlow(false)
    val loading: StateFlow<Boolean> = _loading.asStateFlow()

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()

    val godotStatus: StateFlow<GodotEnvironmentStatus> = godotManager.status

    suspend fun refreshEngines() {
        _loading.value = true
        _error.value = null
        discoveryService.discoverLatestEngines()
            .onSuccess { list ->
                val godotRelease = list.firstOrNull { it.type == EngineType.GODOT }
                val apkExpected = ((godotRelease?.downloadSizeBytes ?: 0L) - (godotRelease?.exportTemplatesSizeBytes ?: 0L)).coerceAtLeast(0L)
                val localStatus = godotManager.refreshLocalInstallationStatus(
                    latestReleaseVersion = godotRelease?.stableVersion,
                    apkExpectedBytes = apkExpected,
                    templatesExpectedBytes = godotRelease?.exportTemplatesSizeBytes ?: 0L
                )
                _engines.value = list.map { info ->
                    if (info.type == EngineType.GODOT) {
                        val realStatus = when {
                            localStatus.isEngineReady -> EngineInstallStatus.READY.label
                            localStatus.editorApkCachedPath != null -> EngineInstallStatus.APK_READY_TO_INSTALL.label
                            else -> EngineInstallStatus.NOT_INSTALLED.label
                        }
                        info.copy(installStatus = realStatus)
                    } else {
                        info.copy(installStatus = "Desktop / CI Agent Required")
                    }
                }
            }
            .onFailure { err ->
                godotManager.refreshLocalInstallationStatus(null)
                _error.value = err.message ?: "Unable to fetch latest official engine releases."
            }
        _loading.value = false
    }

    fun getGodotInfo(): GameEngineInfo? = _engines.value.firstOrNull { it.type == EngineType.GODOT }
}
