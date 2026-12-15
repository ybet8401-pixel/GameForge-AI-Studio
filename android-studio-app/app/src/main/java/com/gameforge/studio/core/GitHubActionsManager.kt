package com.gameforge.studio.core

import android.content.Context
import com.gameforge.studio.data.GitHubActionsConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.util.concurrent.TimeUnit

data class WorkflowRunStatus(
    val runId: Long,
    val status: String,
    val conclusion: String?,
    val htmlUrl: String
)

/**
 * Manages real GitHub Actions integration for building Android APKs when local
 * Android devices do not have desktop JDK/Gradle/Android SDK toolchains installed.
 */
class GitHubActionsManager(private val context: Context) {
    private val json = Json { prettyPrint = true; ignoreUnknownKeys = true }
    private val client = OkHttpClient.Builder()
        .connectTimeout(25, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .build()

    private val prefs = context.getSharedPreferences("gameforge_ci_prefs", Context.MODE_PRIVATE)

    fun loadConfig(): GitHubActionsConfig {
        return GitHubActionsConfig(
            owner = prefs.getString("owner", "").orEmpty(),
            repo = prefs.getString("repo", "").orEmpty(),
            branch = prefs.getString("branch", "main").orEmpty().ifBlank { "main" },
            workflowFile = prefs.getString("workflowFile", "build-android-apk.yml").orEmpty().ifBlank { "build-android-apk.yml" },
            tokenConfigured = !prefs.getString("pat", "").isNullOrBlank()
        )
    }

    fun saveConfig(owner: String, repo: String, branch: String, workflowFile: String, personalAccessToken: String?) {
        prefs.edit().apply {
            putString("owner", owner.trim())
            putString("repo", repo.trim())
            putString("branch", branch.trim().ifBlank { "main" })
            putString("workflowFile", workflowFile.trim().ifBlank { "build-android-apk.yml" })
            if (personalAccessToken != null) {
                putString("pat", personalAccessToken.trim())
            }
            apply()
        }
    }

    suspend fun triggerApkBuildWorkflow(): Result<String> = withContext(Dispatchers.IO) {
        val cfg = loadConfig()
        val token = prefs.getString("pat", "").orEmpty()
        if (cfg.owner.isBlank() || cfg.repo.isBlank() || token.isBlank()) {
            return@withContext Result.failure(
                IllegalStateException("Configure GitHub Owner, Repository, and Personal Access Token (actions:write) in Settings before dispatching a remote APK build.")
            )
        }

        val url = "https://api.github.com/repos/${cfg.owner}/${cfg.repo}/actions/workflows/${cfg.workflowFile}/dispatches"
        val payload = """{"ref":"${cfg.branch}"}""".toRequestBody("application/json".toMediaType())
        val req = Request.Builder()
            .url(url)
            .header("Accept", "application/vnd.github+json")
            .header("Authorization", "Bearer $token")
            .header("User-Agent", "GameForge-AI-Studio-Android")
            .post(payload)
            .build()

        runCatching {
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    error("GitHub Actions dispatch failed (HTTP ${resp.code}): ${resp.body?.string().orEmpty().take(200)}")
                }
                "https://github.com/${cfg.owner}/${cfg.repo}/actions/workflows/${cfg.workflowFile}"
            }
        }
    }

    suspend fun fetchLatestWorkflowRun(): Result<WorkflowRunStatus> = withContext(Dispatchers.IO) {
        val cfg = loadConfig()
        val token = prefs.getString("pat", "").orEmpty()
        if (cfg.owner.isBlank() || cfg.repo.isBlank()) {
            return@withContext Result.failure(IllegalStateException("GitHub repository is not configured in Settings."))
        }
        val url = "https://api.github.com/repos/${cfg.owner}/${cfg.repo}/actions/workflows/${cfg.workflowFile}/runs?per_page=1"
        val builder = Request.Builder()
            .url(url)
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", "GameForge-AI-Studio-Android")
        if (token.isNotBlank()) builder.header("Authorization", "Bearer $token")

        runCatching {
            client.newCall(builder.build()).execute().use { resp ->
                if (!resp.isSuccessful) error("GitHub API returned HTTP ${resp.code}")
                val body = resp.body?.string() ?: error("Empty response")
                val runs = json.parseToJsonElement(body).jsonObject["workflow_runs"]?.jsonArray
                    ?: error("No workflow runs found")
                val first = runs.firstOrNull()?.jsonObject ?: error("No runs recorded yet for ${cfg.workflowFile}")
                WorkflowRunStatus(
                    runId = first["id"]?.jsonPrimitive?.content?.toLongOrNull() ?: 0L,
                    status = first["status"]?.jsonPrimitive?.content ?: "unknown",
                    conclusion = first["conclusion"]?.jsonPrimitive?.content,
                    htmlUrl = first["html_url"]?.jsonPrimitive?.content ?: ""
                )
            }
        }
    }

    fun writeProjectExportWorkflow(projectDir: File, projectName: String, godotVersion: String): File {
        val workflowDir = File(projectDir, ".github/workflows").apply { mkdirs() }
        val file = File(workflowDir, "export-godot-apk.yml")
        val cleanVersion = godotVersion.removeSuffix("-stable").ifBlank { "4.3" }
        file.writeText(
            """
            name: Export $projectName Android APK
            on:
              workflow_dispatch:
              push:
                branches: [ main ]
            jobs:
              export-apk:
                runs-on: ubuntu-24.04
                steps:
                  - uses: actions/checkout@v4
                  - uses: actions/setup-java@v4
                    with:
                      distribution: temurin
                      java-version: '17'
                  - uses: android-actions/setup-android@v3
                    with:
                      packages: "platforms;android-35 build-tools;35.0.0 ndk;27.0.12077973"
                  - name: Download Godot $cleanVersion Headless & Templates
                    run: |
                      set -euo pipefail
                      curl -sSL -o godot.zip "https://github.com/godotengine/godot/releases/download/${cleanVersion}-stable/Godot_v${cleanVersion}-stable_linux.x86_64.zip"
                      unzip -q godot.zip
                      chmod +x Godot_v${cleanVersion}-stable_linux.x86_64
                      mkdir -p "${'$'}HOME/.local/share/godot/export_templates/${cleanVersion}.stable"
                      curl -sSL -o templates.tpz "https://github.com/godotengine/godot/releases/download/${cleanVersion}-stable/Godot_v${cleanVersion}-stable_export_templates.tpz"
                      unzip -q templates.tpz -d /tmp/tpl
                      mv /tmp/tpl/templates/* "${'$'}HOME/.local/share/godot/export_templates/${cleanVersion}.stable/"
                  - name: Export Android APK (arm64-v8a)
                    run: |
                      set -euo pipefail
                      mkdir -p exports
                      ./Godot_v${cleanVersion}-stable_linux.x86_64 --headless --export-debug "Android" exports/game-debug.apk
                      test -s exports/game-debug.apk
                      unzip -l exports/game-debug.apk | grep -q 'lib/arm64-v8a/'
                  - uses: actions/upload-artifact@v4
                    with:
                      name: ${projectName.lowercase().replace(Regex("[^a-z0-9]+"), "-")}-apk
                      if-no-files-found: error
                      path: exports/game-debug.apk
            """.trimIndent() + "\n",
            Charsets.UTF_8
        )
        return file
    }
}
