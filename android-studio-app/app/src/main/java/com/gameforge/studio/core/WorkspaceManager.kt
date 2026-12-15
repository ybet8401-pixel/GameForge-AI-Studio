package com.gameforge.studio.core

import android.content.Context
import com.gameforge.studio.data.FileLifecycleStatus
import com.gameforge.studio.data.ProjectFileRecord
import com.gameforge.studio.data.ValidationReport
import java.io.File

/**
 * Single source of truth for all filesystem paths across ProjectManager,
 * PreviewManager, BuildManager, GameDevelopmentAgent, and ProjectHistoryManager.
 * Prevents path mismatch bugs such as "project.godot not found in workspace".
 */
class WorkspaceManager(private val context: Context) {

    fun getWorkspaceRoot(): File =
        File(context.filesDir, PROJECTS_DIR_NAME).apply { mkdirs() }

    fun getLegacyProjectsRoot(): File =
        File(context.filesDir, LEGACY_PROJECTS_DIR_NAME)

    fun getEnginesRoot(): File =
        File(context.filesDir, "engines").apply { mkdirs() }

    fun getModelsRoot(): File =
        File(context.filesDir, "models").apply { mkdirs() }

    fun getExportsRoot(): File =
        File(context.filesDir, "exports").apply { mkdirs() }

    fun sanitizeProjectId(rawName: String): String {
        val cleaned = rawName.trim()
            .replace(Regex("[^A-Za-z0-9_\\- ]"), "")
            .replace(Regex("\\s+"), "_")
            .trim('_')
        return if (cleaned.isNotBlank()) cleaned.take(48) else "GameForge_Project"
    }

    /**
     * Resolves a project root deterministically. If a project exists only in the legacy
     * `files/projects/<id>` directory from an earlier app version, migrates it transparently
     * into `files/GAMEFORGE_PROJECTS/<id>` so every module sees the exact same directory.
     */
    fun getProjectDir(projectId: String, createIfMissing: Boolean = true): File {
        val safeId = sanitizeProjectId(projectId)
        val canonicalDir = File(getWorkspaceRoot(), safeId)
        val legacyDir = File(getLegacyProjectsRoot(), safeId)

        if (!canonicalDir.exists() && legacyDir.exists() && legacyDir.isDirectory) {
            canonicalDir.mkdirs()
            legacyDir.copyRecursively(canonicalDir, overwrite = true)
        }
        if (createIfMissing && !canonicalDir.exists()) {
            canonicalDir.mkdirs()
        }
        return canonicalDir
    }

    /**
     * Locates `project.godot` at the canonical root (and checks one subdirectory deep
     * in case an imported archive wrapped the project inside a subfolder).
     */
    fun resolveProjectGodotFile(projectId: String): File? {
        val root = getProjectDir(projectId, createIfMissing = false)
        if (!root.exists()) return null
        val direct = File(root, "project.godot")
        if (direct.exists() && direct.isFile) return direct

        // Fallback search 1 level deep (excluding .history)
        return root.listFiles()
            ?.firstOrNull { it.isDirectory && it.name != HISTORY_DIR_NAME && File(it, "project.godot").isFile }
            ?.let { File(it, "project.godot") }
    }

    fun resolveProjectFile(projectId: String, relativePath: String): File {
        val sanitized = sanitizeRelativePath(relativePath)
        val projectRoot = getProjectDir(projectId, createIfMissing = true)
        val candidate = File(projectRoot, sanitized).canonicalFile
        val canonicalRoot = projectRoot.canonicalFile
        require(candidate.path == canonicalRoot.path || candidate.path.startsWith(canonicalRoot.path + File.separator)) {
            "Path escapes project workspace: $relativePath"
        }
        return candidate
    }

    fun sanitizeRelativePath(relativePath: String): String {
        return relativePath
            .replace('\\', '/')
            .trimStart('/')
            .split('/')
            .filter { it.isNotBlank() && it != "." && it != ".." }
            .joinToString("/")
    }

    fun writeFile(projectId: String, relativePath: String, content: String): ProjectFileRecord {
        val sanitized = sanitizeRelativePath(relativePath)
        val target = resolveProjectFile(projectId, sanitized)
        target.parentFile?.mkdirs()
        target.writeText(content, Charsets.UTF_8)
        return ProjectFileRecord(
            relativePath = sanitized,
            status = FileLifecycleStatus.COMPLETED.name,
            sizeBytes = target.length(),
            updatedAtEpochMs = target.lastModified()
        )
    }

    fun readFile(projectId: String, relativePath: String): String {
        val target = resolveProjectFile(projectId, relativePath)
        return if (target.exists() && target.isFile) target.readText(Charsets.UTF_8) else ""
    }

    fun createFolder(projectId: String, relativeFolderPath: String): Boolean {
        val sanitized = sanitizeRelativePath(relativeFolderPath)
        if (sanitized.isBlank()) return false
        val target = resolveProjectFile(projectId, sanitized)
        return target.exists() || target.mkdirs()
    }

    fun renameEntry(projectId: String, oldRelativePath: String, newRelativePath: String): Boolean {
        val oldClean = sanitizeRelativePath(oldRelativePath)
        val newClean = sanitizeRelativePath(newRelativePath)
        if (oldClean.isBlank() || newClean.isBlank() || oldClean == "project.godot") return false
        val src = resolveProjectFile(projectId, oldClean)
        val dst = resolveProjectFile(projectId, newClean)
        if (!src.exists() || dst.exists()) return false
        dst.parentFile?.mkdirs()
        return src.renameTo(dst)
    }

    fun deleteEntry(projectId: String, relativePath: String): Boolean {
        val clean = sanitizeRelativePath(relativePath)
        if (clean.isBlank() || clean == "project.godot") return false
        val target = resolveProjectFile(projectId, clean)
        return if (target.exists()) target.deleteRecursively() else false
    }

    fun listProjectEntries(projectId: String, includeDirectories: Boolean = false): List<ProjectFileRecord> {
        val root = getProjectDir(projectId, createIfMissing = false)
        if (!root.exists()) return emptyList()
        return root.walkTopDown()
            .onEnter { dir -> dir.name != HISTORY_DIR_NAME && dir.name != ".godot" }
            .filter { entry ->
                entry != root && (entry.isFile || (includeDirectories && entry.isDirectory))
            }
            .map { entry ->
                ProjectFileRecord(
                    relativePath = entry.relativeTo(root).path.replace(File.separatorChar, '/'),
                    status = FileLifecycleStatus.COMPLETED.name,
                    sizeBytes = if (entry.isFile) entry.length() else 0L,
                    updatedAtEpochMs = entry.lastModified(),
                    isDirectory = entry.isDirectory
                )
            }
            .sortedWith(compareBy<ProjectFileRecord> { !it.isDirectory }.thenBy { it.relativePath.lowercase() })
            .toList()
    }

    fun listProjectIds(): List<String> {
        val workspaceRoot = getWorkspaceRoot()
        // Auto-migrate any legacy project folders found
        val legacyRoot = getLegacyProjectsRoot()
        if (legacyRoot.exists() && legacyRoot.isDirectory) {
            legacyRoot.listFiles()?.filter { it.isDirectory }?.forEach { legacyDir ->
                val target = File(workspaceRoot, sanitizeProjectId(legacyDir.name))
                if (!target.exists()) {
                    legacyDir.copyRecursively(target, overwrite = true)
                }
            }
        }
        return workspaceRoot.listFiles()
            ?.filter { it.isDirectory && !it.name.startsWith(".") }
            ?.sortedByDescending { it.lastModified() }
            ?.map { it.name }
            ?: emptyList()
    }

    fun computeWorkspaceUsedBytes(): Long {
        fun dirSize(dir: File): Long {
            if (!dir.exists()) return 0L
            return dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
        }
        return dirSize(getWorkspaceRoot()) + dirSize(getModelsRoot()) + dirSize(getEnginesRoot()) + dirSize(getExportsRoot())
    }

    fun validateProject(projectId: String): ValidationReport {
        val godotFile = resolveProjectGodotFile(projectId)
        val root = godotFile?.parentFile ?: getProjectDir(projectId, createIfMissing = false)
        return validateGodotDirectory(root)
    }

    companion object {
        const val PROJECTS_DIR_NAME = "GAMEFORGE_PROJECTS"
        const val LEGACY_PROJECTS_DIR_NAME = "projects"
        const val HISTORY_DIR_NAME = ".history"
        private val RES_REF_REGEX = Regex("""res://([A-Za-z0-9_./-]+\.(?:tscn|gd|cs|gdshader|tres|svg|png|jpg|glb|gltf|wav|ogg))""")

        fun validateGodotDirectory(root: File): ValidationReport {
            val errors = mutableListOf<String>()
            val warnings = mutableListOf<String>()
            val projectFile = File(root, "project.godot")

            if (!projectFile.exists() || !projectFile.isFile) {
                errors.add("Missing required project.godot manifest at ${root.absolutePath}.")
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
                .onEnter { dir -> dir.name != HISTORY_DIR_NAME && dir.name != ".godot" }
                .filter { it.isFile }
                .toList()

            val textExtensions = setOf("godot", "tscn", "tres", "gd", "cs", "gdshader", "cfg", "json")
            files.forEach { file ->
                if (file.name == "project.godot" || file.extension.lowercase() in textExtensions) {
                    val text = file.readText(Charsets.UTF_8)
                    RES_REF_REGEX.findAll(text).forEach { match ->
                        val refRel = match.groupValues[1]
                        if (!File(root, refRel).exists()) {
                            errors.add("Broken res:// reference '$refRel' in ${file.relativeTo(root).path}")
                        }
                    }
                    if (file.extension.equals("gd", ignoreCase = true) && !text.contains("extends ")) {
                        warnings.add("GDScript ${file.name} does not declare an 'extends' base class.")
                    }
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
