package com.gameforge.studio.core

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.StatFs
import androidx.core.content.FileProvider
import com.gameforge.studio.data.GameEngineInfo
import com.gameforge.studio.data.GodotEnvironmentStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Inspects and manages the real Godot 4 Android Editor runtime and matching Export Templates (.tpz).
 * - Uses ResumableDownloader (HTTP Range + backoff retries on Software caused connection abort).
 * - Validates APK & .tpz archives via real PK ZIP central-directory verification.
 * - Preserves already-verified .tpz & .apk files across refreshes (even if latestReleaseVersion is null).
 * - Never reports Engine Ready unless org.godotengine.editor.v4 is genuinely verified on device.
 */
class GodotManager(
    private val context: Context,
    private val workspaceManager: WorkspaceManager
) {
    private val client = ResumableDownloader.createClient()
    private val downloadLock = AtomicBoolean(false)

    private val _status = MutableStateFlow(GodotEnvironmentStatus())
    val status: StateFlow<GodotEnvironmentStatus> = _status.asStateFlow()

    fun refreshLocalInstallationStatus(
        latestReleaseVersion: String? = null,
        apkExpectedBytes: Long = 0L,
        templatesExpectedBytes: Long = 0L
    ): GodotEnvironmentStatus {
        val installedVersion = queryInstalledGodotPackageVersion()
        val godotBaseDir = File(workspaceManager.getEnginesRoot(), "godot")
        val preferredVersionDir = latestReleaseVersion?.let { File(godotBaseDir, it) }

        val apkFile = findCachedEditorApk(preferredVersionDir, godotBaseDir)
        val templatesFile = findCachedTemplatesFile(preferredVersionDir, godotBaseDir)
        val apkPart = findPartialFile(preferredVersionDir, godotBaseDir, ".apk.part")
        val tplPart = findPartialFile(File(preferredVersionDir ?: godotBaseDir, "templates"), godotBaseDir, ".tpz.part")

        val current = _status.value
        val resolvedApkExpected = apkExpectedBytes.takeIf { it > 0L } ?: current.apkExpectedBytes
        val resolvedTplExpected = templatesExpectedBytes.takeIf { it > 0L } ?: current.templatesExpectedBytes
        val apkPartial = apkPart?.length() ?: 0L
        val tplPartial = tplPart?.length() ?: 0L

        val templatesVerified = templatesFile != null && ResumableDownloader.isValidZipArchive(templatesFile, MIN_VALID_TPZ_BYTES)
        val verifiedTemplatesFile = if (templatesVerified) templatesFile else null

        val resolvedVersion = latestReleaseVersion
            ?: current.detectedVersion.takeIf { it != "Not Resolved" }
            ?: installedVersion
            ?: verifiedTemplatesFile?.parentFile?.parentFile?.name
            ?: apkFile?.parentFile?.name
            ?: "Not Resolved"

        val updated = current.copy(
            detectedVersion = resolvedVersion,
            editorPackageInstalled = installedVersion != null,
            installedPackageVersion = installedVersion,
            editorApkCachedPath = apkFile?.absolutePath,
            apkPartialBytes = if (apkFile != null) 0L else apkPartial,
            apkExpectedBytes = resolvedApkExpected,
            exportTemplatesInstalled = verifiedTemplatesFile != null,
            exportTemplatesPath = verifiedTemplatesFile?.absolutePath,
            templatesVerifiedBytes = verifiedTemplatesFile?.length() ?: 0L,
            templatesPartialBytes = if (verifiedTemplatesFile != null) 0L else tplPartial,
            templatesExpectedBytes = resolvedTplExpected,
            downloadStatus = when {
                current.isDownloading -> current.downloadStatus
                installedVersion != null && verifiedTemplatesFile != null ->
                    "Godot $installedVersion + Export Templates Ready"
                verifiedTemplatesFile != null && apkFile != null ->
                    "APK Cached + Export Templates Verified (${verifiedTemplatesFile.length() / (1024 * 1024)} MB)"
                verifiedTemplatesFile != null ->
                    "Export Templates Verified (${verifiedTemplatesFile.length() / (1024 * 1024)} MB)"
                installedVersion != null ->
                    "Godot $installedVersion Installed (Templates Optional for Preview)"
                apkFile != null ->
                    "Godot Editor APK Verified — Tap Install"
                tplPartial > 0L ->
                    "Export Templates Paused (${tplPartial / (1024 * 1024)} MB saved — Tap Resume)"
                apkPartial > 0L ->
                    "Godot APK Paused (${apkPartial / (1024 * 1024)} MB saved — Tap Resume)"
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

        // Skip re-downloading if valid ZIP-verified APK already exists
        if (ResumableDownloader.isValidZipArchive(destApk, MIN_VALID_APK_BYTES)) {
            refreshLocalInstallationStatus(godotInfo.stableVersion)
            return@withContext Result.success(destApk)
        }

        if (!downloadLock.compareAndSet(false, true)) {
            return@withContext Result.failure(IllegalStateException("Another Godot download is already running."))
        }

        try {
            val expectedBytes = (godotInfo.downloadSizeBytes - godotInfo.exportTemplatesSizeBytes).coerceAtLeast(0L)
            val freeMb = getFreeStorageMb(versionDir)
            val existingPart = if (partFile.exists()) partFile.length() else 0L
            val neededMb = (((expectedBytes.takeIf { it > 0L } ?: 140_000_000L) - existingPart).coerceAtLeast(0L) / (1024L * 1024L)) + 64L
            if (freeMb < neededMb) {
                error("Insufficient free storage for Godot APK: need ~${neededMb} MB, only $freeMb MB free.")
            }

            _status.value = _status.value.copy(
                detectedVersion = godotInfo.stableVersion,
                isDownloading = true,
                downloadTarget = "APK",
                apkPartialBytes = existingPart,
                apkExpectedBytes = expectedBytes,
                downloadProgress = if (expectedBytes > 0L) (existingPart.toFloat() / expectedBytes).coerceIn(0f, 1f) else 0f,
                downloadStatus = if (existingPart > 0L) {
                    "Resuming Godot ${godotInfo.stableVersion} APK from ${existingPart / (1024 * 1024)} MB..."
                } else {
                    "Downloading Godot ${godotInfo.stableVersion} Android Editor APK..."
                },
                error = null
            )

            ResumableDownloader.downloadWithResume(
                client = client,
                url = url,
                destFile = destApk,
                partFile = partFile,
                expectedSizeBytes = expectedBytes,
                maxAttempts = 5
            ) { written, total, attempt, maxAttempts, retryNote ->
                val resolvedTotal = total.takeIf { it > 0L } ?: expectedBytes.takeIf { it > 0L } ?: written
                val pct = if (resolvedTotal > 0L) (written.toFloat() / resolvedTotal).coerceIn(0f, 1f) else 0f
                _status.value = _status.value.copy(
                    apkPartialBytes = written,
                    apkExpectedBytes = resolvedTotal,
                    downloadProgress = pct,
                    downloadStatus = retryNote ?: "Downloading Godot APK (${written / (1024 * 1024)} / ${resolvedTotal / (1024 * 1024)} MB · #$attempt/$maxAttempts)"
                )
            }

            if (!ResumableDownloader.isValidZipArchive(destApk, MIN_VALID_APK_BYTES)) {
                destApk.delete()
                error("Downloaded Godot APK failed ZIP integrity verification (${destApk.length()} bytes).")
            }

            refreshLocalInstallationStatus(godotInfo.stableVersion)
            _status.value = _status.value.copy(
                isDownloading = false,
                downloadTarget = "",
                downloadProgress = 1f,
                editorApkCachedPath = destApk.absolutePath,
                apkPartialBytes = 0L,
                downloadStatus = "Godot ${godotInfo.stableVersion} APK Verified — Ready to Install",
                error = null
            )
            Result.success(destApk)
        } catch (ce: CancellationException) {
            val savedBytes = if (partFile.exists()) partFile.length() else _status.value.apkPartialBytes
            _status.value = _status.value.copy(
                isDownloading = false,
                downloadTarget = "",
                apkPartialBytes = savedBytes,
                downloadStatus = "Godot APK Paused (${savedBytes / (1024 * 1024)} MB saved — Tap Resume)"
            )
            throw ce
        } catch (err: Throwable) {
            val savedBytes = if (partFile.exists()) partFile.length() else _status.value.apkPartialBytes
            _status.value = _status.value.copy(
                isDownloading = false,
                downloadTarget = "",
                apkPartialBytes = savedBytes,
                downloadStatus = if (savedBytes > 0L) {
                    "Godot APK Download Interrupted (${savedBytes / (1024 * 1024)} MB saved — Tap Retry)"
                } else {
                    "Godot APK Download Failed"
                },
                error = err.message ?: "Network error while downloading Godot APK"
            )
            Result.failure(err)
        } finally {
            downloadLock.set(false)
        }
    }

    suspend fun downloadExportTemplates(godotInfo: GameEngineInfo): Result<File> = withContext(Dispatchers.IO) {
        val url = godotInfo.exportTemplatesUrl
            ?: return@withContext Result.failure(IllegalStateException("Official Godot Export Templates (.tpz) URL not available."))

        val templatesDir = File(workspaceManager.getEnginesRoot(), "godot/${godotInfo.stableVersion}/templates").apply { mkdirs() }
        val destFile = File(templatesDir, "Godot_v${godotInfo.stableVersion}_export_templates.tpz")
        val partFile = File(templatesDir, "${destFile.name}.part")

        // Skip re-downloading if valid ZIP-verified .tpz already exists on disk!
        if (ResumableDownloader.isValidZipArchive(destFile, MIN_VALID_TPZ_BYTES)) {
            refreshLocalInstallationStatus(godotInfo.stableVersion)
            return@withContext Result.success(destFile)
        }

        if (!downloadLock.compareAndSet(false, true)) {
            return@withContext Result.failure(IllegalStateException("Another Godot download is already running."))
        }

        try {
            val expectedBytes = godotInfo.exportTemplatesSizeBytes.takeIf { it > 0L } ?: 0L
            val existingPart = if (partFile.exists()) partFile.length() else 0L
            val freeMb = getFreeStorageMb(templatesDir)
            val estimatedRemainingMb = if (expectedBytes > 0L) {
                ((expectedBytes - existingPart).coerceAtLeast(0L) / (1024L * 1024L)) + 150L
            } else 1_150L
            if (freeMb < estimatedRemainingMb) {
                error("Insufficient storage for Export Templates (.tpz): need ~${estimatedRemainingMb} MB free, only $freeMb MB available.")
            }

            _status.value = _status.value.copy(
                detectedVersion = godotInfo.stableVersion,
                isDownloading = true,
                downloadTarget = "TEMPLATES",
                templatesPartialBytes = existingPart,
                templatesExpectedBytes = expectedBytes,
                downloadProgress = if (expectedBytes > 0L) (existingPart.toFloat() / expectedBytes).coerceIn(0f, 1f) else 0f,
                downloadStatus = if (existingPart > 0L) {
                    "Resuming Export Templates (.tpz) from ${existingPart / (1024 * 1024)} MB..."
                } else {
                    "Downloading Godot ${godotInfo.stableVersion} Export Templates (.tpz)..."
                },
                error = null
            )

            ResumableDownloader.downloadWithResume(
                client = client,
                url = url,
                destFile = destFile,
                partFile = partFile,
                expectedSizeBytes = expectedBytes,
                maxAttempts = 5
            ) { written, total, attempt, maxAttempts, retryNote ->
                val resolvedTotal = total.takeIf { it > 0L } ?: expectedBytes.takeIf { it > 0L } ?: written
                val pct = if (resolvedTotal > 0L) (written.toFloat() / resolvedTotal).coerceIn(0f, 1f) else 0f
                _status.value = _status.value.copy(
                    templatesPartialBytes = written,
                    templatesExpectedBytes = resolvedTotal,
                    downloadProgress = pct,
                    downloadStatus = retryNote ?: "Export Templates (${written / (1024 * 1024)} / ${resolvedTotal / (1024 * 1024)} MB · #$attempt/$maxAttempts)"
                )
            }

            if (!ResumableDownloader.isValidZipArchive(destFile, MIN_VALID_TPZ_BYTES)) {
                destFile.delete()
                error("Downloaded Export Templates (.tpz) failed ZIP archive verification.")
            }

            refreshLocalInstallationStatus(godotInfo.stableVersion)
            _status.value = _status.value.copy(
                isDownloading = false,
                downloadTarget = "",
                downloadProgress = 1f,
                exportTemplatesInstalled = true,
                exportTemplatesPath = destFile.absolutePath,
                templatesVerifiedBytes = destFile.length(),
                templatesPartialBytes = 0L,
                downloadStatus = "Export Templates Verified (${destFile.length() / (1024 * 1024)} MB)",
                error = null
            )
            Result.success(destFile)
        } catch (ce: CancellationException) {
            val savedBytes = if (partFile.exists()) partFile.length() else _status.value.templatesPartialBytes
            _status.value = _status.value.copy(
                isDownloading = false,
                downloadTarget = "",
                templatesPartialBytes = savedBytes,
                downloadStatus = "Export Templates Paused (${savedBytes / (1024 * 1024)} MB saved — Tap Resume)"
            )
            throw ce
        } catch (err: Throwable) {
            val savedBytes = if (partFile.exists()) partFile.length() else _status.value.templatesPartialBytes
            _status.value = _status.value.copy(
                isDownloading = false,
                downloadTarget = "",
                templatesPartialBytes = savedBytes,
                downloadStatus = if (savedBytes > 0L) {
                    "Templates Interrupted at ${savedBytes / (1024 * 1024)} MB — Tap Retry/Resume"
                } else {
                    "Templates Download Failed"
                },
                error = err.message ?: "Network error while downloading export templates"
            )
            Result.failure(err)
        } finally {
            downloadLock.set(false)
        }
    }

    fun launchGodotApkInstaller(apkFile: File): Result<Unit> = runCatching {
        require(ResumableDownloader.isValidZipArchive(apkFile, MIN_VALID_APK_BYTES)) {
            "Verified Godot Editor APK not found or invalid at ${apkFile.absolutePath}"
        }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", apkFile)
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }

    private fun getFreeStorageMb(dir: File): Long {
        dir.mkdirs()
        return runCatching { StatFs(dir.absolutePath).availableBytes / (1024L * 1024L) }.getOrDefault(4096L)
    }

    private fun findCachedEditorApk(preferredVersionDir: File?, godotBaseDir: File): File? {
        if (preferredVersionDir != null && preferredVersionDir.exists()) {
            preferredVersionDir.listFiles()
                ?.firstOrNull { it.isFile && it.extension.equals("apk", true) && ResumableDownloader.isValidZipArchive(it, MIN_VALID_APK_BYTES) }
                ?.let { return it }
        }
        if (!godotBaseDir.exists()) return null
        return godotBaseDir.walkTopDown()
            .maxDepth(2)
            .firstOrNull { it.isFile && it.extension.equals("apk", true) && ResumableDownloader.isValidZipArchive(it, MIN_VALID_APK_BYTES) }
    }

    private fun findCachedTemplatesFile(preferredVersionDir: File?, godotBaseDir: File): File? {
        if (preferredVersionDir != null) {
            val dir = File(preferredVersionDir, "templates")
            if (dir.exists()) {
                dir.listFiles()
                    ?.firstOrNull { it.isFile && it.extension.equals("tpz", true) && ResumableDownloader.isValidZipArchive(it, MIN_VALID_TPZ_BYTES) }
                    ?.let { return it }
            }
        }
        if (!godotBaseDir.exists()) return null
        return godotBaseDir.walkTopDown()
            .maxDepth(3)
            .firstOrNull { it.isFile && it.extension.equals("tpz", true) && ResumableDownloader.isValidZipArchive(it, MIN_VALID_TPZ_BYTES) }
    }

    private fun findPartialFile(preferredDir: File?, godotBaseDir: File, suffix: String): File? {
        if (preferredDir != null && preferredDir.exists()) {
            preferredDir.listFiles()
                ?.firstOrNull { it.isFile && it.name.endsWith(suffix, ignoreCase = true) && it.length() > 0L }
                ?.let { return it }
        }
        if (!godotBaseDir.exists()) return null
        return godotBaseDir.walkTopDown()
            .maxDepth(3)
            .firstOrNull { it.isFile && it.name.endsWith(suffix, ignoreCase = true) && it.length() > 0L }
    }

    companion object {
        const val GODOT_ANDROID_PACKAGE = "org.godotengine.editor.v4"
        const val MIN_VALID_APK_BYTES = 15_000_000L
        const val MIN_VALID_TPZ_BYTES = 50_000_000L
    }
}
