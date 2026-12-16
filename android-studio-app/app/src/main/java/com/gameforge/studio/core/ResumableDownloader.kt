package com.gameforge.studio.core

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.EOFException
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.io.InterruptedIOException
import java.io.RandomAccessFile
import java.net.SocketException
import java.net.SocketTimeoutException
import java.util.concurrent.TimeUnit
import java.util.zip.ZipFile
import javax.net.ssl.SSLException

/**
 * Shared resilient HTTP Range resumable downloader with bounded transient-socket retry,
 * partial-file preservation across restarts, and ZIP / APK / TPZ structural integrity checks.
 */
object ResumableDownloader {

    data class DownloadOutcome(
        val file: File,
        val totalBytes: Long,
        val resumedFromBytes: Long,
        val attemptsUsed: Int
    )

    fun createClient(): OkHttpClient = OkHttpClient.Builder()
        .retryOnConnectionFailure(true)
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(90, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    suspend fun downloadWithResume(
        client: OkHttpClient,
        url: String,
        destFile: File,
        partFile: File = File(destFile.parentFile, "${destFile.name}.part"),
        expectedSizeBytes: Long = 0L,
        maxAttempts: Int = 5,
        onProgress: (writtenBytes: Long, totalBytes: Long, attempt: Int, maxAttempts: Int, note: String?) -> Unit = { _, _, _, _, _ -> }
    ): DownloadOutcome {
        destFile.parentFile?.mkdirs()
        partFile.parentFile?.mkdirs()

        val initialOffset = if (partFile.exists()) partFile.length() else 0L
        var lastError: Throwable? = null

        for (attempt in 1..maxAttempts) {
            currentCoroutineContext().ensureActive()
            val resumeOffset = if (partFile.exists()) partFile.length() else 0L

            if (attempt > 1) {
                onProgress(
                    resumeOffset,
                    expectedSizeBytes.coerceAtLeast(resumeOffset),
                    attempt,
                    maxAttempts,
                    "Reconnecting (attempt $attempt/$maxAttempts from ${resumeOffset / (1024 * 1024)} MB)..."
                )
            }

            try {
                val reqBuilder = Request.Builder()
                    .url(url)
                    .header("User-Agent", "GameForge-AI-Studio-Android")
                    .header("Accept-Encoding", "identity")
                if (resumeOffset > 0L) {
                    reqBuilder.header("Range", "bytes=$resumeOffset-")
                }

                client.newCall(reqBuilder.build()).execute().use { response ->
                    val code = response.code

                    // Server says requested range >= file length (partial file is already complete or stale)
                    if (code == 416) {
                        val contentRange = response.header("Content-Range").orEmpty()
                        val fullTotal = parseTotalFromContentRange(contentRange)
                        if (fullTotal != null && fullTotal > 0L && resumeOffset == fullTotal) {
                            finalizePartFile(partFile, destFile)
                            return DownloadOutcome(destFile, destFile.length(), initialOffset, attempt)
                        }
                        // Stale .part length — reset and retry cleanly
                        partFile.delete()
                        if (attempt < maxAttempts) {
                            lastError = IOException("HTTP 416 Range Not Satisfiable ($contentRange); resetting partial transfer.")
                            return@use
                        }
                        error("HTTP 416 Range Not Satisfiable while downloading $url")
                    }

                    if (!response.isSuccessful && code != 206) {
                        val errMsg = "HTTP $code while downloading ${url.substringAfterLast('/')}"
                        if (code in setOf(408, 429, 500, 502, 503, 504) && attempt < maxAttempts) {
                            lastError = IOException(errMsg)
                            return@use
                        }
                        error(errMsg)
                    }

                    val isResumed = code == 206
                    val body = response.body ?: error("Empty HTTP response body")
                    val contentLength = body.contentLength()
                    val headerTotal = parseTotalFromContentRange(response.header("Content-Range").orEmpty())
                    val totalBytes = when {
                        headerTotal != null && headerTotal > 0L -> headerTotal
                        contentLength > 0L && isResumed -> resumeOffset + contentLength
                        contentLength > 0L -> contentLength
                        expectedSizeBytes > 0L -> expectedSizeBytes
                        else -> -1L
                    }

                    val input = body.byteStream()
                    var written = if (isResumed) resumeOffset else 0L

                    RandomAccessFile(partFile, "rw").use { raf ->
                        if (isResumed) {
                            raf.seek(resumeOffset)
                        } else {
                            raf.setLength(0L)
                        }

                        val buffer = ByteArray(64 * 1024)
                        var bytesRead: Int
                        var lastEmitBytes = written
                        while (input.read(buffer).also { bytesRead = it } != -1) {
                            currentCoroutineContext().ensureActive()
                            raf.write(buffer, 0, bytesRead)
                            written += bytesRead
                            if (written - lastEmitBytes >= 128 * 1024L || (totalBytes > 0L && written >= totalBytes)) {
                                lastEmitBytes = written
                                onProgress(written, totalBytes, attempt, maxAttempts, null)
                            }
                        }
                    }

                    onProgress(written, totalBytes.coerceAtLeast(written), attempt, maxAttempts, null)
                    if (totalBytes > 0L && written < totalBytes) {
                        // Server closed connection early cleanly at EOF — retry via Range!
                        lastError = EOFException("Stream ended early at $written / $totalBytes bytes")
                        if (attempt < maxAttempts) {
                            return@use
                        }
                        error("Incomplete download ($written / $totalBytes bytes)")
                    }

                    finalizePartFile(partFile, destFile)
                    return DownloadOutcome(destFile, destFile.length(), initialOffset, attempt)
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                val retryable = isTransientSocketFailure(t)
                lastError = t
                if (!retryable || attempt >= maxAttempts) {
                    val savedMb = if (partFile.exists()) partFile.length() / (1024L * 1024L) else 0L
                    val reason = t.message ?: t::class.java.simpleName
                    throw IOException(
                        "$reason (saved $savedMb MB in .part for resume after $attempt/$maxAttempts attempt(s))",
                        t
                    )
                }
            }

            delay(minOf(8_000L, 900L * (1 shl (attempt - 1))))
        }

        throw IOException(lastError?.message ?: "Download failed after $maxAttempts attempts", lastError)
    }

    private fun finalizePartFile(partFile: File, destFile: File) {
        if (destFile.exists()) destFile.delete()
        if (!partFile.renameTo(destFile)) {
            partFile.copyTo(destFile, overwrite = true)
            partFile.delete()
        }
        require(destFile.exists() && destFile.length() > 0L) {
            "Failed to finalize downloaded file ${destFile.name}"
        }
    }

    internal fun parseTotalFromContentRange(header: String): Long? {
        if (header.isBlank()) return null
        val slash = header.lastIndexOf('/')
        if (slash == -1 || slash == header.lastIndex) return null
        val tail = header.substring(slash + 1).trim()
        return if (tail == "*") null else tail.toLongOrNull()
    }

    internal fun isTransientSocketFailure(t: Throwable): Boolean {
        if (t is CancellationException) return false
        var cur: Throwable? = t
        while (cur != null) {
            if (cur is SocketException ||
                cur is EOFException ||
                cur is SocketTimeoutException ||
                cur is InterruptedIOException ||
                cur is SSLException
            ) {
                return true
            }
            val msg = cur.message?.lowercase().orEmpty()
            if (msg.contains("connection abort") ||
                msg.contains("connection reset") ||
                msg.contains("broken pipe") ||
                msg.contains("unexpected end of stream") ||
                msg.contains("stream was reset")
            ) {
                return true
            }
            cur = cur.cause
        }
        return false
    }

    /**
     * Verifies both PK\x03\x04 ZIP header AND real ZipFile central-directory entries.
     * Rejects truncated downloads, HTML error pages, and corrupted .apk / .tpz archives.
     */
    fun isValidZipArchive(file: File, minSizeBytes: Long = 1024L, minEntries: Int = 1): Boolean {
        if (!file.exists() || !file.isFile || file.length() < minSizeBytes) return false
        val header = ByteArray(4)
        val okMagic = runCatching {
            FileInputStream(file).use { fis ->
                fis.read(header) == 4 &&
                    header[0] == 0x50.toByte() && // 'P'
                    header[1] == 0x4B.toByte() && // 'K'
                    (header[2] == 0x03.toByte() || header[2] == 0x05.toByte()) &&
                    (header[3] == 0x04.toByte() || header[3] == 0x06.toByte())
            }
        }.getOrDefault(false)
        if (!okMagic) return false

        return runCatching {
            ZipFile(file).use { zip ->
                val entries = zip.entries()
                var count = 0
                while (entries.hasMoreElements()) {
                    entries.nextElement()
                    count++
                    if (count >= minEntries) return@use true
                }
                false
            }
        }.getOrDefault(false)
    }
}
