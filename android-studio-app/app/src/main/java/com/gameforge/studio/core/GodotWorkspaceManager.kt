package com.gameforge.studio.core

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import com.gameforge.studio.data.ProjectFileRecord
import com.gameforge.studio.data.ProjectVersionSnapshot
import com.gameforge.studio.data.ValidationReport
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.util.UUID

class GodotWorkspaceManager(private val context: Context) {
    private val json = Json { prettyPrint = true; ignoreUnknownKeys = true }

    fun getProjectsRoot(): File = File(context.filesDir, "projects").apply { mkdirs() }

    fun getProjectDir(projectId: String): File = File(getProjectsRoot(), projectId).apply { mkdirs() }

    fun writeProjectFile(projectId: String, relativePath: String, content: String): ProjectFileRecord {
        val sanitized = relativePath.trimStart('/').replace("..", "")
        val target = File(getProjectDir(projectId), sanitized)
        target.parentFile?.mkdirs()
        target.writeText(content, Charsets.UTF_8)
        return ProjectFileRecord(
            relativePath = sanitized,
            status = "done",
            sizeBytes = target.length(),
            updatedAtEpochMs = System.currentTimeMillis()
        )
    }

    fun listProjectFiles(projectId: String): List<ProjectFileRecord> {
        val root = getProjectDir(projectId)
        if (!root.exists()) return emptyList()
        return root.walkTopDown()
            .filter { it.isFile && !it.path.contains("${File.separator}.history${File.separator}") }
            .map { file ->
                ProjectFileRecord(
                    relativePath = file.relativeTo(root).path.replace(File.separatorChar, '/'),
                    status = "done",
                    sizeBytes = file.length(),
                    updatedAtEpochMs = file.lastModified()
                )
            }
            .sortedBy { it.relativePath }
            .toList()
    }

    fun readProjectFile(projectId: String, relativePath: String): String {
        val target = File(getProjectDir(projectId), relativePath.trimStart('/').replace("..", ""))
        return if (target.exists() && target.isFile) target.readText(Charsets.UTF_8) else ""
    }

    fun createVersionSnapshot(projectId: String, prompt: String, changedFiles: List<String>): ProjectVersionSnapshot {
        val root = getProjectDir(projectId)
        val versionId = "v_${System.currentTimeMillis()}_${UUID.randomUUID().toString().take(6)}"
        val snapshotDir = File(root, ".history/$versionId").apply { mkdirs() }

        listProjectFiles(projectId).forEach { record ->
            val src = File(root, record.relativePath)
            val dst = File(snapshotDir, record.relativePath)
            dst.parentFile?.mkdirs()
            src.copyTo(dst, overwrite = true)
        }

        val snapshot = ProjectVersionSnapshot(
            versionId = versionId,
            timestampEpochMs = System.currentTimeMillis(),
            prompt = prompt,
            changedFiles = changedFiles
        )
        val historyIndex = File(root, ".history/index.json")
        val existing = if (historyIndex.exists()) {
            runCatching { json.decodeFromString<List<ProjectVersionSnapshot>>(historyIndex.readText()) }.getOrDefault(emptyList())
        } else emptyList()

        historyIndex.writeText(json.encodeToString(listOf(snapshot) + existing))
        return snapshot
    }

    fun restoreVersion(projectId: String, versionId: String): Boolean {
        val root = getProjectDir(projectId)
        val snapshotDir = File(root, ".history/$versionId")
        if (!snapshotDir.exists()) return false

        // Clear current project files except .history
        root.listFiles()?.filter { it.name != ".history" }?.forEach { it.deleteRecursively() }
        snapshotDir.walkTopDown().filter { it.isFile }.forEach { src ->
            val rel = src.relativeTo(snapshotDir).path
            val dst = File(root, rel)
            dst.parentFile?.mkdirs()
            src.copyTo(dst, overwrite = true)
        }
        return true
    }

    fun validateProject(projectId: String): ValidationReport {
        val root = getProjectDir(projectId)
        return validateGodotDirectory(root)
    }

    fun launchInGodotAndroidRuntime(projectId: String): Result<Unit> {
        val godotProjectFile = File(getProjectDir(projectId), "project.godot")
        if (!godotProjectFile.exists()) {
            return Result.failure(IllegalStateException("project.godot not found in workspace."))
        }
        val pm = context.packageManager
        val launchIntent = pm.getLaunchIntentForPackage("org.godotengine.editor.v4")
            ?: return Result.failure(IllegalStateException("Godot Android Runtime (org.godotengine.editor.v4) is not installed on this device yet."))

        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", godotProjectFile)
        launchIntent.action = Intent.ACTION_VIEW
        launchIntent.setDataAndType(uri, "application/octet-stream")
        launchIntent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(launchIntent)
        return Result.success(Unit)
    }

    companion object {
        private val RES_REF_REGEX = Regex("""res://([A-Za-z0-9_./-]+\.(?:tscn|gd|gdshader|tres|png|wav))""")

        fun validateGodotDirectory(root: File): ValidationReport {
            val errors = mutableListOf<String>()
            val warnings = mutableListOf<String>()
            val projectFile = File(root, "project.godot")

            if (!projectFile.exists()) {
                errors.add("Missing required project.godot manifest.")
                return ValidationReport(false, 0, errors, warnings)
            }

            val projectText = projectFile.readText(Charsets.UTF_8)
            if (!projectText.contains("config/name=")) {
                errors.add("project.godot is missing config/name.")
            }
            if (!projectText.contains("run/main_scene=")) {
                errors.add("project.godot is missing run/main_scene.")
            }

            val files = root.walkTopDown()
                .filter { it.isFile && !it.path.contains(".history") }
                .toList()

            files.forEach { file ->
                val text = file.readText(Charsets.UTF_8)
                RES_REF_REGEX.findAll(text).forEach { match ->
                    val refRel = match.groupValues[1]
                    if (!File(root, refRel).exists()) {
                        errors.add("Broken res:// reference '$refRel' in ${file.relativeTo(root).path}")
                    }
                }
                if (file.extension == "gd" && !text.contains("extends ")) {
                    warnings.add("GDScript ${file.name} does not declare an 'extends' base class.")
                }
            }

            return ValidationReport(
                passed = errors.isEmpty(),
                checkedFiles = files.size,
                errors = errors,
                warnings = warnings
            )
        }
    }
}
