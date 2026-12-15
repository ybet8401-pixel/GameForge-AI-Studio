package com.gameforge.studio.core

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.FileProvider
import com.gameforge.studio.data.GameEngineInfo
import com.gameforge.studio.data.GodotEnvironmentStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit

/**
 * Inspects and manages the real Godot 4 Android Editor runtime and matching Export Templates.
 * Never reports Engine Ready unless org.godotengine.editor.v4 is genuinely verified on device.
 */
class GodotManager(
    private val context: Context,
    private val workspaceManager: WorkspaceManager
) {
    private val client = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    private val _status = MutableStateFlow(GodotEnvironmentStatus())
    val status: StateFlow<GodotEnvironmentStatus> = _status.asStateFlow()

    fun refreshLocalInstallationStatus(latestReleaseVersion: String? = null): GodotEnvironmentStatus {
        val installedVersion = queryInstalledGodotPackageVersion()
        val versionFolder = latestReleaseVersion ?: installedVersion ?: "latest"
        val engineDir = File(workspaceManager.getEnginesRoot(), "godot/$versionFolder")
        val apkFile = findCachedEditorApk(engineDir)
        val templatesFile = findCachedTemplatesFile(engineDir)

        val current = _status.value
        val updated = current.copy(
            detectedVersion = latestReleaseVersion ?: current.detectedVersion.takeIf { it != "Not Resolved" } ?: (installedVersion ?: "Not Resolved"),
            editorPackageInstalled = installedVersion != null,
            installedPackageVersion = installedVersion,
            editorApkCachedPath = apkFile?.absolutePath,
            exportTemplatesInstalled = templatesFile != null && templatesFile.length() > 10_000_000L,
            exportTemplatesPath = templatesFile?.absolutePath,
            templatesVerifiedBytes = templatesFile?.length() ?: 0L,
            downloadStatus = when {
                current.isDownloading -> current.downloadStatus
                installedVersion != null && templatesFile != null -> "Godot $installedVersion + Export Templates Ready"
                installedVersion != null -> "Godot $installedVersion Installed (Export Templates Optional for Preview)"
                apkFile != null -> "Godot Editor APK Downloaded — Tap Install"
                else -> "Godot Android Editor Not Installed"
            }
        )
        _status.value = updated
        return updated
    }

    fun isGodotInstalled(): Boolean = queryInstalledGodotPackageVersion() != null

    fun queryInstalledGodotPackageVersion(): String? {
        val pm = context.packageManager
        return try {
            val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageInfo(GODOT_ANDROID_PACKAGE, PackageManager.PackageInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageInfo(GODOT_ANDROID_PACKAGE, 0)
            }
            info.versionName ?: "installed"
        } catch (_: Exception) {
            null
        }
    }

    suspend fun downloadGodotAndroidEditor(godotInfo: GameEngineInfo): Result<File> = withContext(Dispatchers.IO) {
        val url = godotInfo.primaryDownloadUrl
            ?: return@withContext Result.failure(IllegalStateException("Official Godot Android Editor APK URL was not returned by GitHub Releases API."))

        val versionDir = File(workspaceManager.getEnginesRoot(), "godot/${godotInfo.stableVersion}").apply { mkdirs() }
        val destApk = File(versionDir, "godot-${godotInfo.stableVersion}-android-editor.apk")
        val partFile = File(versionDir, "${destApk.name}.part")

        _status.value = _status.value.copy(
            detectedVersion = godotInfo.stableVersion,
            isDownloading = true,
            downloadProgress = 0f,
            downloadStatus = "Downloading Godot ${godotInfo.stableVersion} Android Editor APK...",
            error = null
        )

        runCatching {
            streamDownload(url, partFile) { written, total ->
                val pct = if (total > 0) (written.toFloat() / total).coerceIn(0f, 1f) else 0f
                _status.value = _status.value.copy(
                    downloadProgress = pct,
                    downloadStatus = "Downloading Godot APK (${written / (1024 * 1024)} / ${(if (total > 0) total else written) / (1024 * 1024)} MB)"
                )
            }
            if (partFile.length() < 15_000_000L) {
                partFile.delete()
                error("Downloaded Godot APK appears truncated (${partFile.length()} bytes).")
            }
            if (!partFile.renameTo(destApk)) {
                partFile.copyTo(destApk, overwrite = true)
                partFile.delete()
            }
            _status.value = _status.value.copy(
                isDownloading = false,
                downloadProgress = 1f,
                editorApkCachedPath = destApk.absolutePath,
                downloadStatus = "Godot ${godotInfo.stableVersion} APK Verified — Ready to Install",
                error = null
            )
            destApk
        }.onFailure { err ->
            _status.value = _status.value.copy(
                isDownloading = false,
                downloadStatus = "Godot APK Download Failed",
                error = err.message ?: "Network error while downloading Godot APK"
            )
        }
    }

    suspend fun downloadExportTemplates(godotInfo: GameEngineInfo): Result<File> = withContext(Dispatchers.IO) {
        val url = godotInfo.exportTemplatesUrl
            ?: return@withContext Result.failure(IllegalStateException("Official Godot Export Templates (.tpz) URL not available."))

        val templatesDir = File(workspaceManager.getEnginesRoot(), "godot/${godotInfo.stableVersion}/templates").apply { mkdirs() }
        val destFile = File(templatesDir, "Godot_v${godotInfo.stableVersion}_export_templates.tpz")
        val partFile = File(templatesDir, "${destFile.name}.part")

        _status.value = _status.value.copy(
            detectedVersion = godotInfo.stableVersion,
            isDownloading = true,
            downloadProgress = 0f,
            downloadStatus = "Downloading Godot ${godotInfo.stableVersion} Export Templates (.tpz)...",
            error = null
        )

        runCatching {
            streamDownload(url, partFile) { written, total ->
                val pct = if (total > 0) (written.toFloat() / total).coerceIn(0f, 1f) else 0f
                _status.value = _status.value.copy(
                    downloadProgress = pct,
                    downloadStatus = "Export Templates (${written / (1024 * 1024)} / ${(if (total > 0) total else written) / (1024 * 1024)} MB)"
                )
            }
            if (partFile.length() < 50_000_000L) {
                partFile.delete()
                error("Downloaded Export Templates archive appears incomplete.")
            }
            if (!partFile.renameTo(destFile)) {
                partFile.copyTo(destFile, overwrite = true)
                partFile.delete()
            }
            refreshLocalInstallationStatus(godotInfo.stableVersion)
            _status.value = _status.value.copy(
                isDownloading = false,
                downloadProgress = 1f,
                exportTemplatesInstalled = true,
                exportTemplatesPath = destFile.absolutePath,
                templatesVerifiedBytes = destFile.length(),
                downloadStatus = "Export Templates Verified (${destFile.length() / (1024 * 1024)} MB)",
                error = null
            )
            destFile
        }.onFailure { err ->
            _status.value = _status.value.copy(
                isDownloading = false,
                downloadStatus = "Templates Download Failed",
                error = err.message ?: "Network error while downloading export templates"
            )
        }
    }

    fun launchGodotApkInstaller(apkFile: File): Result<Unit> = runCatching {
        require(apkFile.exists() && apkFile.length() > 15_000_000L) {
            "Verified Godot Editor APK not found at ${apkFile.absolutePath}"
        }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", apkFile)
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }

    private fun streamDownload(url: String, destFile: File, onProgress: (Long, Long) -> Unit) {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", "GameForge-AI-Studio-Android")
            .build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) error("HTTP ${resp.code} while downloading $url")
            val total = resp.body?.contentLength() ?: -1L
            val input = resp.body?.byteStream() ?: error("Empty response stream")
            FileOutputStream(destFile).use { output ->
                val buf = ByteArray(64 * 1024)
                var read: Int
                var written = 0L
                while (input.read(buf).also { read = it } != -1) {
                    output.write(buf, 0, read)
                    written += read
                    onProgress(written, total)
                }
            }
        }
    }

    private fun findCachedEditorApk(versionDir: File): File? {
        if (!versionDir.exists()) return null
        return versionDir.listFiles()?.firstOrNull { it.isFile && it.extension.equals("apk", ignoreCase = true) && it.length() > 15_000_000L }
    }

    private fun findCachedTemplatesFile(versionDir: File): File? {
        val dir = File(versionDir, "templates")
        if (!dir.exists()) return null
        return dir.listFiles()?.firstOrNull { it.isFile && it.extension.equals("tpz", ignoreCase = true) && it.length() > 10_000_000L }
    }

    companion object {
        const val GODOT_ANDROID_PACKAGE = "org.godotengine.editor.v4"
    }
}
