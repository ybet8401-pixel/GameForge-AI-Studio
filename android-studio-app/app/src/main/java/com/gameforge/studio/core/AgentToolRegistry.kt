package com.gameforge.studio.core

import com.gameforge.studio.data.AgentToolCall
import com.gameforge.studio.data.AgentToolExecutionRecord
import com.gameforge.studio.data.FileLifecycleStatus
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File

/**
 * Sandboxed 22-tool execution engine for GAMEFORGE AUTONOMOUS GAME AGENT.
 * Zero fixed file-count limits — supports arbitrary nested subdirectories and files
 * bounded only by device storage safety checks. Strictly enforces tool allowlist and
 * workspace confinement (blocking path traversal and OS command injection).
 */
class AgentToolRegistry(
    private val projectRootProvider: (String) -> File,
    private val assetManager: AssetManager = AssetManager(),
    private val godotBridge: GodotExecutionBridge = GodotExecutionBridge(),
    private val onFileStatus: ((path: String, status: FileLifecycleStatus, sizeBytes: Long, error: String?) -> Unit)? = null
) {
    private val json = Json { ignoreUnknownKeys = true }

    fun executeTool(projectId: String, call: AgentToolCall): AgentToolExecutionRecord {
        val tool = call.tool.trim().lowercase()
        val now = System.currentTimeMillis()
        if (tool !in ALLOWED_TOOLS) {
            return AgentToolExecutionRecord(
                tool = tool,
                success = false,
                summary = "Blocked unauthorized tool '$tool'",
                output = "Security policy rejected unknown or disallowed tool '$tool'. Allowed tools: ${ALLOWED_TOOLS.joinToString(", ")}",
                timestampEpochMs = now
            )
        }

        val projectRoot = projectRootProvider(projectId).apply { mkdirs() }

        return runCatching {
            when (tool) {
                "create_project" -> handleCreateProject(projectRoot, projectId, call.arguments)
                "create_directory", "create_folder" -> handleCreateDirectory(projectRoot, call.arguments)
                "create_file" -> handleWriteFile(projectRoot, call.arguments, toolName = "create_file", failIfExists = true)
                "read_file" -> handleReadFile(projectRoot, call.arguments)
                "write_file" -> handleWriteFile(projectRoot, call.arguments, toolName = "write_file", failIfExists = false)
                "modify_file" -> handleModifyFile(projectRoot, call.arguments)
                "delete_file" -> handleDeleteFile(projectRoot, call.arguments)
                "rename_file" -> handleRenameFile(projectRoot, call.arguments)
                "list_files" -> handleListFiles(projectRoot, call.arguments)
                "inspect_project" -> handleInspectProject(projectRoot)
                "create_scene" -> handleCreateScene(projectRoot, call.arguments)
                "create_script" -> handleCreateScript(projectRoot, call.arguments)
                "create_material" -> handleCreateMaterial(projectRoot, call.arguments)
                "create_shader" -> handleCreateShader(projectRoot, call.arguments)
                "create_resource" -> handleCreateResource(projectRoot, call.arguments)
                "import_asset" -> handleImportAsset(projectRoot, call.arguments)
                "validate_project" -> handleValidateProject(projectRoot)
                "run_godot" -> handleRunGodot(projectId, projectRoot)
                "read_engine_logs" -> handleReadEngineLogs(call.arguments)
                "diagnose_error" -> handleDiagnoseError(projectRoot)
                "fix_error", "fix_errors" -> handleFixErrors(projectRoot, call.arguments, tool)
                "run_tests" -> handleRunTests(projectRoot)
                "export_game" -> handleExportGame(projectRoot)
                else -> error("Unhandled tool: $tool")
            }
        }.getOrElse { ex ->
            AgentToolExecutionRecord(
                tool = tool,
                success = false,
                summary = "Tool '$tool' failed: ${ex.message}",
                output = ex.message ?: "Unexpected tool execution error",
                timestampEpochMs = System.currentTimeMillis()
            )
        }
    }

    private fun handleCreateProject(projectRoot: File, projectId: String, args: Map<String, String>): AgentToolExecutionRecord {
        val name = args["name"]?.trim().takeUnless { it.isNullOrBlank() } ?: projectId
        listOf(
            "scenes", "scripts", "assets/models", "assets/textures", "assets/materials",
            "assets/animations", "assets/audio", "materials", "resources", "shaders",
            "UI", "addons", "logs", "exports"
        ).forEach { File(projectRoot, it).mkdirs() }

        writeSandboxed(projectRoot, "project.godot", ProjectManager.defaultProjectGodot(name), FileLifecycleStatus.CREATING)
        writeSandboxed(projectRoot, "icon.svg", ProjectManager.defaultIconSvg(), FileLifecycleStatus.CREATING)
        if (!File(projectRoot, "scenes/Main.tscn").exists()) {
            writeSandboxed(projectRoot, "scenes/Main.tscn", ProjectManager.defaultMainSceneTscn(name), FileLifecycleStatus.CREATING)
        }
        if (!File(projectRoot, "scripts/main.gd").exists()) {
            writeSandboxed(projectRoot, "scripts/main.gd", ProjectManager.defaultMainScriptGd(name), FileLifecycleStatus.CREATING)
        }
        if (!File(projectRoot, "export_presets.cfg").exists()) {
            writeSandboxed(projectRoot, "export_presets.cfg", ProjectManager.defaultExportPresetsCfg(name, projectId), FileLifecycleStatus.CREATING)
        }
        val report = WorkspaceManager.validateGodotDirectory(projectRoot)
        return AgentToolExecutionRecord(
            tool = "create_project",
            success = report.passed,
            summary = "Initialized Godot 4.8 project '$name' (${report.checkedFiles} files verified)",
            output = "project.godot verified at ${projectRoot.absolutePath}; valid=${report.passed}",
            timestampEpochMs = System.currentTimeMillis()
        )
    }

    private fun handleCreateDirectory(projectRoot: File, args: Map<String, String>): AgentToolExecutionRecord {
        val rel = requireArg(args, "path")
        val target = resolveSafeFile(projectRoot, rel)
        val ok = target.exists() || target.mkdirs()
        return AgentToolExecutionRecord(
            tool = "create_directory",
            success = ok,
            summary = "Created directory '$rel'",
            output = target.relativeTo(projectRoot.canonicalFile).path,
            timestampEpochMs = System.currentTimeMillis()
        )
    }

    private fun handleCreateScene(projectRoot: File, args: Map<String, String>): AgentToolExecutionRecord {
        val rel = requireArg(args, "path").let { if (it.endsWith(".tscn", true)) it else "$it.tscn" }
        val content = requireArg(args, "content")
        require(content.contains("[gd_scene")) { "Scene '$rel' must contain a valid Godot 4 '[gd_scene ... format=3]' header." }
        val saved = writeSandboxed(projectRoot, rel, content, FileLifecycleStatus.CREATING)
        return AgentToolExecutionRecord(
            tool = "create_scene",
            success = true,
            summary = "Created verified scene '$rel' (${saved.length()} bytes)",
            output = "Verified on disk: $rel (${saved.length()} bytes)",
            timestampEpochMs = System.currentTimeMillis()
        )
    }

    private fun handleCreateScript(projectRoot: File, args: Map<String, String>): AgentToolExecutionRecord {
        val rel = requireArg(args, "path")
        require(rel.endsWith(".gd", true) || rel.endsWith(".cs", true) || rel.endsWith(".gdshader", true)) {
            "Script '$rel' must end with .gd, .cs, or .gdshader."
        }
        val content = requireArg(args, "content")
        val saved = writeSandboxed(projectRoot, rel, content, FileLifecycleStatus.CREATING)
        return AgentToolExecutionRecord(
            tool = "create_script",
            success = true,
            summary = "Created verified script '$rel' (${saved.length()} bytes)",
            output = "Verified on disk: $rel (${saved.length()} bytes)",
            timestampEpochMs = System.currentTimeMillis()
        )
    }

    private fun handleCreateResource(projectRoot: File, args: Map<String, String>): AgentToolExecutionRecord {
        val rel = requireArg(args, "path").let { if (it.endsWith(".tres", true)) it else "$it.tres" }
        val content = requireArg(args, "content")
        require(content.contains("[gd_resource")) { "Resource '$rel' must contain a valid Godot 4 '[gd_resource ... format=3]' header." }
        val saved = writeSandboxed(projectRoot, rel, content, FileLifecycleStatus.CREATING)
        return AgentToolExecutionRecord(
            tool = "create_resource",
            success = true,
            summary = "Created Godot resource '$rel' (${saved.length()} bytes)",
            output = "res://$rel",
            timestampEpochMs = System.currentTimeMillis()
        )
    }

    private fun handleCreateShader(projectRoot: File, args: Map<String, String>): AgentToolExecutionRecord {
        val rawPath = args["path"]?.trim()?.takeIf { it.isNotBlank() }
            ?: args["name"]?.trim()?.takeIf { it.isNotBlank() }?.let { "shaders/${it.replace(" ", "_")}.gdshader" }
            ?: error("Missing required tool argument 'path' or 'name'.")
        val rel = if (rawPath.endsWith(".gdshader", ignoreCase = true)) rawPath else "$rawPath.gdshader"
        val content = requireArg(args, "content")
        require(SHADER_TYPE_REGEX.containsMatchIn(content)) {
            "Shader '$rel' must declare a valid Godot 4 shader_type (spatial, canvas_item, particles, sky, or fog)."
        }
        val saved = writeSandboxed(projectRoot, rel, content, FileLifecycleStatus.CREATING)
        return AgentToolExecutionRecord(
            tool = "create_shader",
            success = true,
            summary = "Created Godot 4 shader '$rel' (${saved.length()} bytes)",
            output = "res://$rel",
            timestampEpochMs = System.currentTimeMillis()
        )
    }

    private fun handleReadFile(projectRoot: File, args: Map<String, String>): AgentToolExecutionRecord {
        val rel = requireArg(args, "path")
        val target = resolveSafeFile(projectRoot, rel)
        require(target.exists() && target.isFile) { "File not found: $rel" }
        val content = target.readText(Charsets.UTF_8)
        return AgentToolExecutionRecord(
            tool = "read_file",
            success = true,
            summary = "Read '$rel' (${content.length} chars)",
            output = content.take(8000),
            timestampEpochMs = System.currentTimeMillis()
        )
    }

    private fun handleWriteFile(
        projectRoot: File,
        args: Map<String, String>,
        toolName: String,
        failIfExists: Boolean
    ): AgentToolExecutionRecord {
        val rel = requireArg(args, "path")
        val content = requireArg(args, "content")
        val existing = resolveSafeFile(projectRoot, rel).exists()
        if (failIfExists && existing) {
            error("File '$rel' already exists; use write_file or modify_file to update it.")
        }
        val saved = writeSandboxed(
            projectRoot,
            rel,
            content,
            if (existing) FileLifecycleStatus.MODIFYING else FileLifecycleStatus.CREATING
        )
        return AgentToolExecutionRecord(
            tool = toolName,
            success = true,
            summary = "${if (existing) "Updated" else "Created"} '$rel' (${saved.length()} bytes)",
            output = "Verified on disk: ${saved.relativeTo(projectRoot.canonicalFile).path}",
            timestampEpochMs = System.currentTimeMillis()
        )
    }

    private fun handleModifyFile(projectRoot: File, args: Map<String, String>): AgentToolExecutionRecord {
        val rel = requireArg(args, "path")
        val targetSnippet = requireArg(args, "target")
        val replacement = args["replacement"] ?: error("Missing required argument 'replacement'.")
        val file = resolveSafeFile(projectRoot, rel)
        require(file.exists() && file.isFile) { "Cannot modify missing file: $rel" }
        val current = file.readText(Charsets.UTF_8)
        require(current.contains(targetSnippet)) { "Target snippet not found in '$rel'." }
        val updated = current.replaceFirst(targetSnippet, replacement)
        val saved = writeSandboxed(projectRoot, rel, updated, FileLifecycleStatus.MODIFYING)
        return AgentToolExecutionRecord(
            tool = "modify_file",
            success = true,
            summary = "Modified '$rel' (${saved.length()} bytes)",
            output = "Applied surgical replacement to $rel",
            timestampEpochMs = System.currentTimeMillis()
        )
    }

    private fun handleDeleteFile(projectRoot: File, args: Map<String, String>): AgentToolExecutionRecord {
        val rel = requireArg(args, "path")
        require(rel != "project.godot") { "Protected manifest 'project.godot' cannot be deleted." }
        val target = resolveSafeFile(projectRoot, rel)
        require(target.exists() && target.isFile) { "Cannot delete missing file: $rel" }

        // Dependency safety check: ensure no other Godot scene/script/manifest references res://<rel>
        val resPath = "res://${rel.replace('\\', '/').trimStart('/')}"
        val referencing = projectRoot.walkTopDown()
            .onEnter { it.name != WorkspaceManager.HISTORY_DIR_NAME && it.name != ".godot" }
            .filter { it.isFile && it.canonicalFile != target.canonicalFile }
            .filter { it.extension.lowercase() in setOf("godot", "tscn", "tres", "gd", "cs", "cfg") }
            .filter { it.readText(Charsets.UTF_8).contains(resPath) }
            .map { it.relativeTo(projectRoot).path }
            .toList()

        require(referencing.isEmpty()) {
            "Refused to delete '$rel': still referenced by ${referencing.joinToString(", ")}."
        }

        val deleted = target.delete()
        require(deleted) { "Failed to delete file '$rel' from disk." }
        return AgentToolExecutionRecord(
            tool = "delete_file",
            success = true,
            summary = "Deleted unused file '$rel'",
            output = "Removed $rel after confirming zero active res:// references",
            timestampEpochMs = System.currentTimeMillis()
        )
    }

    private fun handleRenameFile(projectRoot: File, args: Map<String, String>): AgentToolExecutionRecord {
        val oldRel = requireArg(args, "old_path")
        val newRel = requireArg(args, "new_path")
        require(oldRel != "project.godot") { "Protected manifest 'project.godot' cannot be renamed." }
        val src = resolveSafeFile(projectRoot, oldRel)
        val dst = resolveSafeFile(projectRoot, newRel)
        require(src.exists() && src.isFile) { "Source file does not exist: $oldRel" }
        require(!dst.exists()) { "Destination already exists: $newRel" }
        dst.parentFile?.mkdirs()
        val ok = src.renameTo(dst)
        require(ok && dst.exists()) { "Failed to rename '$oldRel' to '$newRel'." }
        onFileStatus?.invoke(newRel, FileLifecycleStatus.COMPLETED, dst.length(), null)
        return AgentToolExecutionRecord(
            tool = "rename_file",
            success = true,
            summary = "Renamed '$oldRel' -> '$newRel'",
            output = "Moved $oldRel to $newRel",
            timestampEpochMs = System.currentTimeMillis()
        )
    }

    private fun handleListFiles(projectRoot: File, args: Map<String, String>): AgentToolExecutionRecord {
        val subPath = args["path"]?.trim().orEmpty()
        val baseDir = if (subPath.isBlank()) projectRoot else resolveSafeFile(projectRoot, subPath)
        require(baseDir.exists() && baseDir.isDirectory) { "Directory not found: $subPath" }
        val all = baseDir.walkTopDown()
            .onEnter { it.name != WorkspaceManager.HISTORY_DIR_NAME && it.name != ".godot" }
            .filter { it.isFile }
            .map { it.relativeTo(projectRoot).path.replace(File.separatorChar, '/') }
            .sorted()
            .toList()
        return AgentToolExecutionRecord(
            tool = "list_files",
            success = true,
            summary = "Listed ${all.size} file(s) (no fixed cap)",
            output = all.joinToString("\n"),
            timestampEpochMs = System.currentTimeMillis()
        )
    }

    private fun handleCreateMaterial(projectRoot: File, args: Map<String, String>): AgentToolExecutionRecord {
        val name = requireArg(args, "name")
        val albedoHex = args["albedo_hex"] ?: args["albedoHex"] ?: "#6B7280"
        val roughness = args["roughness"]?.toFloatOrNull() ?: 0.65f
        val metallic = args["metallic"]?.toFloatOrNull() ?: 0.1f
        val albedoTex = args["albedo_texture"]?.takeIf { it.isNotBlank() }
        val normalTex = args["normal_texture"]?.takeIf { it.isNotBlank() }

        val matFile = assetManager.createPbrMaterial(
            projectRoot = projectRoot,
            materialName = name,
            albedoHex = albedoHex,
            roughness = roughness,
            metallic = metallic,
            albedoTextureResPath = albedoTex,
            normalTextureResPath = normalTex
        ).getOrThrow()

        val rel = matFile.relativeTo(projectRoot).path.replace(File.separatorChar, '/')
        onFileStatus?.invoke(rel, FileLifecycleStatus.COMPLETED, matFile.length(), null)
        return AgentToolExecutionRecord(
            tool = "create_material",
            success = true,
            summary = "Created Godot 4 PBR material '$rel'",
            output = "res://$rel",
            timestampEpochMs = System.currentTimeMillis()
        )
    }

    private fun handleImportAsset(projectRoot: File, args: Map<String, String>): AgentToolExecutionRecord {
        val sourcePath = requireArg(args, "source_path")
        val license = args["license"] ?: "Verified Local Asset"
        val srcFile = File(sourcePath)
        val record = assetManager.importAssetFile(projectRoot, srcFile, license).getOrThrow()
        onFileStatus?.invoke(record.relativePath, FileLifecycleStatus.COMPLETED, record.sizeBytes, null)
        return AgentToolExecutionRecord(
            tool = "import_asset",
            success = true,
            summary = "Imported verified ${record.format} asset '${record.relativePath}' (${record.sizeBytes} bytes)",
            output = "res://${record.relativePath} (sha256=${record.sha256.take(12)}..., license=${record.license})",
            timestampEpochMs = System.currentTimeMillis()
        )
    }

    private fun handleInspectProject(projectRoot: File): AgentToolExecutionRecord {
        val files = projectRoot.walkTopDown()
            .onEnter { it.name != WorkspaceManager.HISTORY_DIR_NAME && it.name != ".godot" }
            .filter { it.isFile }
            .map { it.relativeTo(projectRoot).path.replace(File.separatorChar, '/') }
            .sorted()
            .toList()
        val hasManifest = File(projectRoot, "project.godot").isFile
        val verifiedAssets = assetManager.listVerifiedAssets(projectRoot)
        val freeMb = projectRoot.usableSpace / (1024L * 1024L)
        val storageNote = if (freeMb in 1..250) " WARNING: Low disk space ($freeMb MB free)." else ""
        return AgentToolExecutionRecord(
            tool = "inspect_project",
            success = hasManifest,
            summary = "Inspected ${files.size} file(s), ${verifiedAssets.size} verified asset(s), project.godot=$hasManifest.$storageNote",
            output = files.joinToString("\n"),
            timestampEpochMs = System.currentTimeMillis()
        )
    }

    private fun handleValidateProject(projectRoot: File): AgentToolExecutionRecord {
        val result = godotBridge.validateProjectDeep(projectRoot)
        val errorSummary = result.issues.filter { it.severity == "ERROR" }
            .joinToString("\n") { "${it.file}:${it.line} [${it.severity}] ${it.message}" }
        return AgentToolExecutionRecord(
            tool = "validate_project",
            success = result.passed,
            summary = if (result.passed) "Godot 4 validation passed (0 errors)" else "Validation found ${result.issues.count { it.severity == "ERROR" }} error(s)",
            output = if (errorSummary.isNotBlank()) errorSummary else result.logs.joinToString("\n"),
            timestampEpochMs = System.currentTimeMillis()
        )
    }

    private fun handleDiagnoseError(projectRoot: File): AgentToolExecutionRecord {
        val result = godotBridge.validateProjectDeep(projectRoot)
        val errors = result.issues.filter { it.severity == "ERROR" }
        val warnings = result.issues.filter { it.severity == "WARNING" }
        val diagText = if (errors.isEmpty()) {
            "Zero active errors detected in project files."
        } else {
            errors.joinToString("\n") { issue ->
                "FILE=${issue.file} LINE=${issue.line} CAUSE=${issue.message}"
            }
        }
        return AgentToolExecutionRecord(
            tool = "diagnose_error",
            success = result.passed,
            summary = if (result.passed) {
                "Diagnosed 0 errors and ${warnings.size} warning(s)"
            } else {
                "Diagnosed ${errors.size} error(s) and ${warnings.size} warning(s)"
            },
            output = diagText,
            timestampEpochMs = System.currentTimeMillis()
        )
    }

    private fun handleRunGodot(projectId: String, projectRoot: File): AgentToolExecutionRecord {
        val res = godotBridge.launchProjectInGodotAndroid(projectId)
        val finalRes = if (res.mode == "STATIC_ENGINE_VERIFIER") godotBridge.validateProjectDeep(projectRoot) else res
        return AgentToolExecutionRecord(
            tool = "run_godot",
            success = finalRes.passed,
            summary = if (finalRes.executedLocally) "Executed in Godot (${finalRes.mode})" else "Validated for Godot 4.8 (${finalRes.mode})",
            output = finalRes.logs.joinToString("\n"),
            timestampEpochMs = System.currentTimeMillis()
        )
    }

    private fun handleReadEngineLogs(args: Map<String, String>): AgentToolExecutionRecord {
        val limit = args["max_lines"]?.toIntOrNull()?.coerceIn(1, 200) ?: 50
        val logs = godotBridge.readRecentLogs(limit)
        return AgentToolExecutionRecord(
            tool = "read_engine_logs",
            success = true,
            summary = "Read ${logs.size} engine log line(s)",
            output = if (logs.isEmpty()) "No engine logs recorded yet." else logs.joinToString("\n"),
            timestampEpochMs = System.currentTimeMillis()
        )
    }

    private fun handleFixErrors(projectRoot: File, args: Map<String, String>, toolName: String): AgentToolExecutionRecord {
        val fixed = mutableListOf<String>()
        val before = godotBridge.validateProjectDeep(projectRoot)

        projectRoot.walkTopDown()
            .onEnter { it.name != WorkspaceManager.HISTORY_DIR_NAME && it.name != ".godot" }
            .filter { it.isFile && it.extension.equals("gd", ignoreCase = true) }
            .forEach { script ->
                val original = script.readText(Charsets.UTF_8)
                val updated = repairGdScript4(original)
                if (updated != original) {
                    val rel = script.relativeTo(projectRoot).path.replace(File.separatorChar, '/')
                    writeSandboxed(projectRoot, rel, updated, FileLifecycleStatus.MODIFYING)
                    fixed.add(rel)
                }
            }

        val name = args["project_name"]?.ifBlank { null } ?: projectRoot.name
        if (!File(projectRoot, "project.godot").isFile) {
            writeSandboxed(projectRoot, "project.godot", ProjectManager.defaultProjectGodot(name), FileLifecycleStatus.CREATING)
            fixed.add("project.godot")
        }

        val after = godotBridge.validateProjectDeep(projectRoot)
        return AgentToolExecutionRecord(
            tool = toolName,
            success = after.passed,
            summary = "Fixed ${fixed.size} file(s) from ${before.issues.count { it.severity == "ERROR" }} error(s); passed=${after.passed}",
            output = if (after.passed) "All detected Godot 4 errors resolved." else after.issues.joinToString("\n") { "${it.file}:${it.line} ${it.message}" },
            timestampEpochMs = System.currentTimeMillis()
        )
    }

    private fun handleRunTests(projectRoot: File): AgentToolExecutionRecord {
        val validation = godotBridge.validateProjectDeep(projectRoot)
        val checks = mutableListOf<String>()
        val failures = mutableListOf<String>()

        if (File(projectRoot, "project.godot").isFile) checks.add("PASS: project.godot present")
        else failures.add("FAIL: project.godot missing")

        if (File(projectRoot, "export_presets.cfg").isFile) checks.add("PASS: export_presets.cfg present")
        else failures.add("FAIL: export_presets.cfg missing")

        val sceneCount = projectRoot.walkTopDown().count { it.isFile && it.extension.equals("tscn", true) }
        val scriptCount = projectRoot.walkTopDown().count { it.isFile && it.extension.equals("gd", true) }
        if (sceneCount > 0) checks.add("PASS: $sceneCount Godot 4 scene(s) verified") else failures.add("FAIL: No .tscn scenes found")
        if (scriptCount > 0) checks.add("PASS: $scriptCount GDScript file(s) verified") else failures.add("FAIL: No .gd scripts found")

        validation.issues.filter { it.severity == "ERROR" }.forEach {
            failures.add("FAIL: ${it.file}:${it.line} ${it.message}")
        }

        val passed = validation.passed && failures.isEmpty()
        return AgentToolExecutionRecord(
            tool = "run_tests",
            success = passed,
            summary = if (passed) "Project tests passed (${checks.size} checks)" else "Project tests failed (${failures.size} failure(s))",
            output = (checks + failures).joinToString("\n"),
            timestampEpochMs = System.currentTimeMillis()
        )
    }

    private fun handleExportGame(projectRoot: File): AgentToolExecutionRecord {
        val validation = godotBridge.validateProjectDeep(projectRoot)
        val presets = File(projectRoot, "export_presets.cfg")
        val hasArm64 = presets.exists() && presets.readText(Charsets.UTF_8).contains("architectures/arm64-v8a=true")
        val ready = validation.passed && presets.exists() && hasArm64
        val msg = "Validation passed=${validation.passed}; export_presets.cfg=${presets.exists()}; arm64-v8a=$hasArm64. APK assembly runs via Godot Export Templates or GitHub Actions CI."
        return AgentToolExecutionRecord(
            tool = "export_game",
            success = ready,
            summary = if (ready) "Project verified & ready for Android APK export" else "Export prerequisites incomplete",
            output = msg,
            timestampEpochMs = System.currentTimeMillis()
        )
    }

    fun parseToolCalls(rawModelOutput: String): List<AgentToolCall> {
        val cleaned = stripMarkdownCodeFences(rawModelOutput).trim()
        if (cleaned.isBlank()) return emptyList()

        // 1. Fast path: complete JSON array
        val start = cleaned.indexOf('[')
        val end = cleaned.lastIndexOf(']')
        if (start != -1 && end > start) {
            val arr = runCatching {
                json.parseToJsonElement(cleaned.substring(start, end + 1)).jsonArray
            }.getOrNull()
            if (arr != null) {
                val parsed = arr.mapNotNull { elem ->
                    runCatching { elem.jsonObject }.getOrNull()?.let { parseToolObject(it) }
                }
                if (parsed.isNotEmpty()) return parsed
            }
        }

        // 2. Resilient recovery path: extract every complete balanced JSON object even if output was truncated before ']'
        val recovered = mutableListOf<AgentToolCall>()
        for (objText in extractBalancedJsonObjects(cleaned)) {
            val obj = runCatching { json.parseToJsonElement(objText).jsonObject }.getOrNull() ?: continue
            parseToolObject(obj)?.let { recovered.add(it) }
        }
        return recovered
    }

    private fun parseToolObject(obj: JsonObject): AgentToolCall? {
        val toolName = (obj["tool"] ?: obj["name"] ?: obj["function"])
            ?.let { runCatching { it.jsonPrimitive.content.trim() }.getOrNull() }
        if (!toolName.isNullOrBlank()) {
            val argsObj: JsonObject? = runCatching {
                (obj["arguments"] ?: obj["args"] ?: obj["params"])?.jsonObject
            }.getOrNull()
            val argsMap = buildMap {
                argsObj?.forEach { (k, v) ->
                    val strVal = if (v is JsonPrimitive) v.content else v.toString()
                    put(k, strVal)
                }
                // Also support flat tool objects where path/content sit beside "tool"
                if (argsObj == null) {
                    obj.forEach { (k, v) ->
                        if (k !in setOf("tool", "name", "function")) {
                            val strVal = if (v is JsonPrimitive) v.content else v.toString()
                            put(k, strVal)
                        }
                    }
                }
            }
            return AgentToolCall(tool = toolName, arguments = argsMap)
        }
        val path = obj["path"]?.let { runCatching { it.jsonPrimitive.content.trim() }.getOrNull() }
        val content = obj["content"]?.let { runCatching { it.jsonPrimitive.content }.getOrNull() }
        if (!path.isNullOrBlank() && content != null) {
            val inferredTool = when {
                path.endsWith(".tscn", true) -> "create_scene"
                path.endsWith(".tres", true) -> "create_resource"
                path.endsWith(".gdshader", true) -> "create_shader"
                path.endsWith(".gd", true) || path.endsWith(".cs", true) -> "create_script"
                else -> "write_file"
            }
            return AgentToolCall(tool = inferredTool, arguments = mapOf("path" to path, "content" to content))
        }
        return null
    }

    private fun stripMarkdownCodeFences(raw: String): String {
        val fenceRegex = Regex("""^```(?:json)?\s*\n?|```\s*$""", setOf(RegexOption.MULTILINE, RegexOption.IGNORE_CASE))
        return fenceRegex.replace(raw, "")
    }

    private fun extractBalancedJsonObjects(text: String): List<String> {
        val results = mutableListOf<String>()
        var depth = 0
        var objStart = -1
        var inString = false
        var escaped = false

        for (i in text.indices) {
            val ch = text[i]
            if (inString) {
                if (escaped) {
                    escaped = false
                } else if (ch == '\\') {
                    escaped = true
                } else if (ch == '"') {
                    inString = false
                }
                continue
            }
            when (ch) {
                '"' -> inString = true
                '{' -> {
                    if (depth == 0) objStart = i
                    depth++
                }
                '}' -> {
                    if (depth > 0) {
                        depth--
                        if (depth == 0 && objStart >= 0) {
                            results.add(text.substring(objStart, i + 1))
                            objStart = -1
                        }
                    }
                }
            }
        }
        return results
    }

    private fun writeSandboxed(projectRoot: File, rawPath: String, content: String, initialStatus: FileLifecycleStatus): File {
        require(content.isNotBlank()) { "Refused to write empty file '$rawPath'." }
        val target = resolveSafeFile(projectRoot, rawPath)
        val rel = target.relativeTo(projectRoot.canonicalFile).path.replace(File.separatorChar, '/')
        onFileStatus?.invoke(rel, initialStatus, 0L, null)
        onFileStatus?.invoke(rel, FileLifecycleStatus.WRITING, 0L, null)
        return try {
            target.parentFile?.mkdirs()
            target.writeText(content, Charsets.UTF_8)
            // Verify real existence and non-empty bytes on disk BEFORE reporting COMPLETED!
            require(target.exists() && target.isFile && target.length() > 0L) {
                "Post-write disk verification failed for '$rel'."
            }
            onFileStatus?.invoke(rel, FileLifecycleStatus.COMPLETED, target.length(), null)
            target
        } catch (ex: Exception) {
            onFileStatus?.invoke(rel, FileLifecycleStatus.ERROR, 0L, ex.message)
            throw ex
        }
    }

    private fun resolveSafeFile(projectRoot: File, rawRelativePath: String): File {
        val normalized = rawRelativePath.replace('\\', '/').trim()
        require(normalized.isNotBlank()) { "Path must not be blank." }
        require(!normalized.startsWith("/") && !normalized.contains("..")) {
            "Security error: path traversal or absolute path blocked ('$rawRelativePath')."
        }
        val canonicalRoot = projectRoot.canonicalFile
        val candidate = File(canonicalRoot, normalized).canonicalFile
        require(candidate.path == canonicalRoot.path || candidate.path.startsWith(canonicalRoot.path + File.separator)) {
            "Security error: path '$rawRelativePath' escapes project sandbox."
        }
        return candidate
    }

    private fun requireArg(args: Map<String, String>, key: String): String {
        return args[key]?.takeIf { it.isNotBlank() }
            ?: error("Missing required tool argument '$key'.")
    }

    companion object {
        private val EXPORT_VAR_LINE_REGEX = Regex("""^(\s*)export\s+var\b""")
        private val ONREADY_VAR_LINE_REGEX = Regex("""^(\s*)onready\s+var\b""")
        private val EXTENDS_SPATIAL_REGEX = Regex("""\bextends\s+Spatial\b""")
        private val KINEMATIC_2D_REGEX = Regex("""\bKinematicBody2D\b""")
        private val KINEMATIC_3D_REGEX = Regex("""\bKinematicBody3D\b""")
        private val KINEMATIC_GENERIC_REGEX = Regex("""\bKinematicBody\b""")
        private val MOVE_AND_SLIDE_CALL_PREFIX_REGEX =
            Regex("""^(\s*)(?:velocity\s*=\s*)?move_and_slide\s*\((.*)\)\s*$""")

        /**
         * Context-aware Godot 3 -> Godot 4.8.0 GDScript migrator.
         * Preserves indentation, # comments, and quoted string literals verbatim while
         * migrating export var, onready var, Spatial, KinematicBody{,2D,3D}, and
         * legacy move_and_slide(<velocity>, ...) calls cleanly into valid Godot 4 syntax.
         */
        fun repairGdScript4(source: String): String {
            val hadTrailingNewline = source.endsWith("\n")
            val lines = source.split("\n")
            val repairedLines = mutableListOf<String>()

            for (rawLine in lines) {
                val (codePart, commentPart) = splitCodeAndComment(rawLine)
                if (codePart.isBlank()) {
                    repairedLines.add(rawLine)
                    continue
                }

                // Handle legacy move_and_slide(<expr>[, up_direction...]) statements safely (including nested parens)
                val slideMatch = MOVE_AND_SLIDE_CALL_PREFIX_REGEX.matchEntire(codePart)
                if (slideMatch != null && slideMatch.groupValues[2].isNotBlank()) {
                    val indent = slideMatch.groupValues[1]
                    val velocityArg = extractFirstTopLevelArg(slideMatch.groupValues[2]).trim()
                    val suffix = if (commentPart.isNotEmpty()) " $commentPart" else ""
                    if (velocityArg.isNotEmpty()) {
                        if (velocityArg == "velocity") {
                            repairedLines.add("${indent}move_and_slide()$suffix")
                        } else {
                            repairedLines.add("${indent}velocity = $velocityArg")
                            repairedLines.add("${indent}move_and_slide()$suffix")
                        }
                        continue
                    }
                }

                // Transform only non-string segments of codePart so string literals are never corrupted
                val transformedCode = transformCodeSegmentsOutsideStrings(codePart) { segment, isFirstSegment ->
                    var s = segment
                    if (isFirstSegment) {
                        s = EXPORT_VAR_LINE_REGEX.replace(s, "$1@export var")
                        s = ONREADY_VAR_LINE_REGEX.replace(s, "$1@onready var")
                    }
                    s = EXTENDS_SPATIAL_REGEX.replace(s, "extends Node3D")
                    s = KINEMATIC_2D_REGEX.replace(s, "CharacterBody2D")
                    s = KINEMATIC_3D_REGEX.replace(s, "CharacterBody3D")
                    s = KINEMATIC_GENERIC_REGEX.replace(s, "CharacterBody3D")
                    s
                }

                repairedLines.add(transformedCode + commentPart)
            }

            val joined = repairedLines.joinToString("\n")
            return if (hadTrailingNewline && !joined.endsWith("\n")) "$joined\n" else joined
        }

        private fun splitCodeAndComment(line: String): Pair<String, String> {
            var inQuote: Char? = null
            var i = 0
            while (i < line.length) {
                val ch = line[i]
                if (inQuote != null) {
                    if (ch == '\\' && i + 1 < line.length) {
                        i += 2
                        continue
                    }
                    if (ch == inQuote) inQuote = null
                } else {
                    if (ch == '"' || ch == '\'') {
                        inQuote = ch
                    } else if (ch == '#') {
                        return line.substring(0, i) to line.substring(i)
                    }
                }
                i++
            }
            return line to ""
        }

        private fun extractFirstTopLevelArg(argList: String): String {
            var depth = 0
            var inQuote: Char? = null
            var i = 0
            while (i < argList.length) {
                val ch = argList[i]
                if (inQuote != null) {
                    if (ch == '\\' && i + 1 < argList.length) {
                        i += 2
                        continue
                    }
                    if (ch == inQuote) inQuote = null
                } else {
                    when (ch) {
                        '"', '\'' -> inQuote = ch
                        '(', '[', '{' -> depth++
                        ')', ']', '}' -> if (depth > 0) depth--
                        ',' -> if (depth == 0) return argList.substring(0, i)
                    }
                }
                i++
            }
            return argList
        }

        private fun transformCodeSegmentsOutsideStrings(
            code: String,
            transform: (segment: String, isFirstSegment: Boolean) -> String
        ): String {
            val out = StringBuilder(code.length + 16)
            val currentSegment = StringBuilder()
            var isFirst = true
            var inQuote: Char? = null
            var i = 0

            while (i < code.length) {
                val ch = code[i]
                if (inQuote != null) {
                    out.append(ch)
                    if (ch == '\\' && i + 1 < code.length) {
                        out.append(code[i + 1])
                        i += 2
                        continue
                    }
                    if (ch == inQuote) {
                        inQuote = null
                    }
                    i++
                    continue
                }

                if (ch == '"' || ch == '\'') {
                    if (currentSegment.isNotEmpty()) {
                        out.append(transform(currentSegment.toString(), isFirst))
                        currentSegment.clear()
                        isFirst = false
                    }
                    inQuote = ch
                    out.append(ch)
                    i++
                    continue
                }

                currentSegment.append(ch)
                i++
            }

            if (currentSegment.isNotEmpty()) {
                out.append(transform(currentSegment.toString(), isFirst))
            }
            return out.toString()
        }

        private val SHADER_TYPE_REGEX = Regex("""\bshader_type\s+(spatial|canvas_item|particles|sky|fog)\s*;""")

        val ALLOWED_TOOLS: Set<String> = setOf(
            "create_project",
            "create_directory",
            "create_folder",
            "create_file",
            "read_file",
            "write_file",
            "modify_file",
            "delete_file",
            "rename_file",
            "list_files",
            "inspect_project",
            "create_scene",
            "create_script",
            "create_material",
            "create_shader",
            "create_resource",
            "import_asset",
            "validate_project",
            "run_godot",
            "read_engine_logs",
            "diagnose_error",
            "fix_error",
            "fix_errors",
            "run_tests",
            "export_game"
        )
    }
}
