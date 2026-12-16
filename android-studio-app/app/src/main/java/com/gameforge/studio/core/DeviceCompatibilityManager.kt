package com.gameforge.studio.core

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.os.StatFs
import com.gameforge.studio.data.DeviceHealthReport

/**
 * Inspects real device RAM, free storage, CPU cores, ABI support, and memory pressure
 * so local LLM inference and Godot workspace tasks never crash due to OOM or disk exhaustion.
 */
class DeviceCompatibilityManager(private val context: Context) {

    fun inspectDevice(): DeviceHealthReport {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val memInfo = ActivityManager.MemoryInfo()
        am.getMemoryInfo(memInfo)

        val totalRamMb = memInfo.totalMem / (1024L * 1024L)
        val availRamMb = memInfo.availMem / (1024L * 1024L)

        val statFs = StatFs(context.filesDir.absolutePath)
        val freeStorageMb = statFs.availableBytes / (1024L * 1024L)
        val totalStorageMb = statFs.totalBytes / (1024L * 1024L)

        val cores = Runtime.getRuntime().availableProcessors().coerceAtLeast(1)
        val abis = Build.SUPPORTED_ABIS?.toList().orEmpty()
        val primaryAbi = abis.firstOrNull() ?: "unknown"
        val supportsArm64 = abis.any { it.equals("arm64-v8a", ignoreCase = true) }

        val pressure = when {
            memInfo.lowMemory || availRamMb < 1_100L -> "Critical"
            availRamMb < 2_000L -> "Moderate"
            else -> "Healthy"
        }

        val canRunLlm = supportsArm64 && totalRamMb >= 3_200L && availRamMb >= 1_200L && freeStorageMb >= 2_400L

        val recommendation = when {
            !supportsArm64 ->
                "Device primary ABI is $primaryAbi. Native llama.cpp acceleration requires arm64-v8a."
            totalRamMb < 3_200L ->
                "Total RAM ($totalRamMb MB) is below 3.2 GB minimum for Qwen2.5-Coder 3B Q4_K_M."
            freeStorageMb < 2_400L ->
                "Free storage ($freeStorageMb MB) is low. Free at least 2.5 GB before downloading model & Godot."
            pressure == "Critical" ->
                "Critical memory pressure ($availRamMb MB free). Unload unused models or close background apps."
            pressure == "Moderate" ->
                "Moderate RAM available ($availRamMb MB free). Studio will limit context size to keep stability."
            else ->
                "Device ready for arm64-v8a llama.cpp inference and Godot 4 workspace projects."
        }

        val glesVersion = runCatching {
            am.deviceConfigurationInfo?.glEsVersion?.takeIf { it.isNotBlank() } ?: "Unknown"
        }.getOrDefault("Unknown")

        val qualityTier = when {
            totalRamMb >= 7_000L && availRamMb >= 2_500L && cores >= 8 -> "High (PBR + Shadows + MSAA 4x + LOD)"
            totalRamMb >= 4_000L && availRamMb >= 1_500L && cores >= 4 -> "Medium (PBR + Shadows + MSAA 2x + LOD)"
            else -> "Low (Compressed Textures + Reduced Shadows + Aggressive LOD)"
        }

        return DeviceHealthReport(
            totalRamMb = totalRamMb,
            availableRamMb = availRamMb,
            freeStorageMb = freeStorageMb,
            totalStorageMb = totalStorageMb,
            cpuCores = cores,
            primaryAbi = primaryAbi,
            supportsArm64 = supportsArm64,
            memoryPressure = pressure,
            canRunLocalLlm = canRunLlm,
            recommendation = recommendation,
            glesVersion = "OpenGL ES $glesVersion",
            recommendedQualityTier = qualityTier
        )
    }

    fun recommendedInferenceThreads(): Int {
        val cores = Runtime.getRuntime().availableProcessors()
        return (cores - 2).coerceIn(2, 6)
    }

    fun recommendedContextSize(): Int {
        val availMb = inspectDevice().availableRamMb
        return when {
            availMb >= 3_500L -> 4096
            availMb >= 2_200L -> 3072
            else -> 2048
        }
    }
}
