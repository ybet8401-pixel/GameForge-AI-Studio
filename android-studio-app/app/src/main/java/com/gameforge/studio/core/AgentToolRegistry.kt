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
 * Sandboxed 16-tool execution engine for GAMEFORGE AUTONOMOUS GAME AGENT.
 * Strictly validates tool names against an explicit allowlist, blocks path traversal,
 * blocks arbitrary OS/shell commands, executes real file/asset/Godot operations,
 * and returns structured results back to the local AI model.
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
                "create_folder" -> handleCreateFolder(projectRoot, call.arguments)
                "create_scene" -> handleCreateScene(projectRoot, call.arguments)
                "create_script" -> handleCreateScript(projectRoot, call.arguments)
                "read_file" -> handleReadFile(projectRoot, call.arguments)
                "write_file" -> handleWriteFile(projectRoot, call.arguments)
                "modify_file" -> handleModifyFile(projectRoot, call.arguments)
                "create_material" -> handleCreateMaterial(projectRoot, call.arguments)
                "import_asset" -> handleImportAsset(projectRoot, call.arguments)
                "inspect_project" -> handleInspectProject(projectRoot)
                "validate_project" -> handleValidateProject(projectRoot)
                "run_godot" -> handleRunGodot(projectId, projectRoot)
                "read_engine_logs" -> handleReadEngineLogs(call.arguments)
                "fix_errors" -> handleFixErrors(projectRoot, call.arguments)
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
        listOf("scenes", "scripts", "assets/models", "assets/textures", "assets/materials", "assets/animations", "assets/audio", "shaders", "UI", "addons")
            .forEach { File(projectRoot, it).mkdirs() }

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
            summary = "Initialized Godot 4 project '$name' (${report.checkedFiles} files verified)",
            output = "project.godot created at ${projectRoot.absolutePath}; valid=${report.passed}",
            timestampEpochMs = System.currentTimeMillis()
        )
    }

    private fun handleCreateFolder(projectRoot: File, args: Map<String, String>): AgentToolExecutionRecord {
        val rel = requireArg(args, "path")
        val target = resolveSafeFile(projectRoot, rel)
        val ok = target.exists() || target.mkdirs()
        return AgentToolExecutionRecord(
            tool = "create_folder",
            success = ok,
            summary = "Created folder '$rel'",
            output = target.relativeTo(projectRoot).path,
            timestampEpochMs = System.currentTimeMillis()
        )
    }

    private fun handleCreateScene(projectRoot: File, args: Map<String, String>): AgentToolExecutionRecord {
        val rel = requireArg(args, "path").let { if (it.endsWith(".tscn", true)) it else "$it.tscn" }
        val content = requireArg(args, "content")
        require(content.contains("[gd_scene")) { "Scene file '$rel' must contain a valid Godot 4 '[gd_scene ... format=3]' header." }
        val saved = writeSandboxed(projectRoot, rel, content, FileLifecycleStatus.CREATING)
        return AgentToolExecutionRecord(
            tool = "create_scene",
            success = true,
            summary = "Created Godot 4 scene '$rel' (${saved.length()} bytes)",
            output = "Wrote $rel",
            timestampEpochMs = System.currentTimeMillis()
        )
    }

    private fun handleCreateScript(projectRoot: File, args: Map<String, String>): AgentToolExecutionRecord {
        val rel = requireArg(args, "path")
        require(rel.endsWith(".gd", true) || rel.endsWith(".cs", true) || rel.endsWith(".gdshader", true)) {
            "Script path '$rel' must end with .gd, .cs, or .gdshader."
        }
        val content = requireArg(args, "content")
        val saved = writeSandboxed(projectRoot, rel, content, FileLifecycleStatus.CREATING)
        return AgentToolExecutionRecord(
            tool = "create_script",
            success = true,
            summary = "Created script '$rel' (${saved.length()} bytes)",
            output = "Wrote $rel",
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
            output = content.take(4000),
            timestampEpochMs = System.currentTimeMillis()
        )
    }

    private fun handleWriteFile(projectRoot: File, args: Map<String, String>): AgentToolExecutionRecord {
        val rel = requireArg(args, "path")
        val content = requireArg(args, "content")
        val exists = resolveSafeFile(projectRoot, rel).exists()
        val saved = writeSandboxed(
            projectRoot,
            rel,
            content,
            if (exists) FileLifecycleStatus.MODIFYING else FileLifecycleStatus.CREATING
        )
        return AgentToolExecutionRecord(
            tool = "write_file",
            success = true,
            summary = "${if (exists) "Updated" else "Created"} '$rel' (${saved.length()} bytes)",
            output = "Wrote ${saved.relativeTo(projectRoot).path}",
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
        return AgentToolExecutionRecord(
            tool = "inspect_project",
            success = hasManifest,
            summary = "Inspected ${files.size} file(s), ${verifiedAssets.size} verified asset(s), project.godot=$hasManifest",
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

    private fun handleRunGodot(projectId: String, projectRoot: File): AgentToolExecutionRecord {
        val res = godotBridge.launchProjectInGodotAndroid(projectId)
        // If Android runtime isn't attached (e.g., JVM test), fall back honestly to deep validation without claiming Android launch
        val finalRes = if (res.mode == "STATIC_ENGINE_VERIFIER") godotBridge.validateProjectDeep(projectRoot) else res
        return AgentToolExecutionRecord(
            tool = "run_godot",
            success = finalRes.passed,
            summary = if (finalRes.executedLocally) "Executed in Godot (${finalRes.mode})" else "Verified project (${finalRes.mode}; Godot runtime launch requires device package)",
            output = finalRes.logs.joinToString("\n"),
            timestampEpochMs = System.currentTimeMillis()
        )
    }

    private fun handleReadEngineLogs(args: Map<String, String>): AgentToolExecutionRecord {
        val limit = args["max_lines"]?.toIntOrNull()?.coerceIn(1, 200) ?: 40
        val logs = godotBridge.readRecentLogs(limit)
        return AgentToolExecutionRecord(
            tool = "read_engine_logs",
            success = true,
            summary = "Read ${logs.size} engine log line(s)",
            output = if (logs.isEmpty()) "No engine logs recorded yet." else logs.joinToString("\n"),
            timestampEpochMs = System.currentTimeMillis()
        )
    }

    private fun handleFixErrors(projectRoot: File, args: Map<String, String>): AgentToolExecutionRecord {
        val fixed = mutableListOf<String>()
        val before = godotBridge.validateProjectDeep(projectRoot)

        // 1. Auto-fix Godot 3 legacy syntax in GDScript files into valid Godot 4 syntax
        projectRoot.walkTopDown()
            .onEnter { it.name != WorkspaceManager.HISTORY_DIR_NAME && it.name != ".godot" }
            .filter { it.isFile && it.extension.equals("gd", ignoreCase = true) }
            .forEach { script ->
                val original = script.readText(Charsets.UTF_8)
                var updated = original
                    .replace(Regex("""(?m)^(\s*)export\s+var\b"""), "$1@export var")
                    .replace(Regex("""(?m)^(\s*)onready\s+var\b"""), "$1@onready var")
                    .replace("extends KinematicBody3D", "extends CharacterBody3D")
                    .replace("extends Spatial", "extends Node3D")
                if (updated != original) {
                    val rel = script.relativeTo(projectRoot).path.replace(File.separatorChar, '/')
                    writeSandboxed(projectRoot, rel, updated, FileLifecycleStatus.MODIFYING)
                    fixed.add(rel)
                }
            }

        // 2. Ensure project.godot exists if missing
        val name = args["project_name"]?.ifBlank { null } ?: projectRoot.name
        if (!File(projectRoot, "project.godot").isFile) {
            writeSandboxed(projectRoot, "project.godot", ProjectManager.defaultProjectGodot(name), FileLifecycleStatus.CREATING)
            fixed.add("project.godot")
        }

        val after = godotBridge.validateProjectDeep(projectRoot)
        return AgentToolExecutionRecord(
            tool = "fix_errors",
            success = after.passed,
            summary = "Auto-fix processed ${before.issues.count { it.severity == "ERROR" }} error(s); fixed ${fixed.size} file(s); passed=${after.passed}",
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
        val msg = buildString {
            append("Validation passed=${validation.passed}; ")
            append("export_presets.cfg=${presets.exists()}; ")
            append("arm64-v8a=$hasArm64. ")
            append("Android APK compilation requires Godot Export Templates + Android SDK/JDK (via Godot Android Editor or GitHub Actions CI).")
        }
        return AgentToolExecutionRecord(
            tool = "export_game",
            success = ready,
            summary = if (ready) "Project verified & ready for Android APK export" else "Export prerequisites incomplete",
            output = msg,
            timestampEpochMs = System.currentTimeMillis()
        )
    }

    /**
     * Parses structured JSON tool calls `[{"tool":"...","arguments":{...}}]`
     * as well as standard file-batch JSON `[{"path":"...","content":"..."}]` into AgentToolCalls.
     */
    fun parseToolCalls(rawModelOutput: String): List<AgentToolCall> {
        val start = rawModelOutput.indexOf('[')
        val end = rawModelOutput.lastIndexOf(']')
        if (start == -1 || end <= start) return emptyList()

        val arr = runCatching {
            json.parseToJsonElement(rawModelOutput.substring(start, end + 1)).jsonArray
        }.getOrNull() ?: return emptyList()

        val calls = mutableListOf<AgentToolCall>()
        for (elem in arr) {
            val obj = runCatching { elem.jsonObject }.getOrNull() ?: continue
            val toolName = obj["tool"]?.jsonPrimitive?.content?.trim()
            if (!toolName.isNullOrBlank()) {
                val argsObj: JsonObject? = runCatching { obj["arguments"]?.jsonObject }.getOrNull()
                val argsMap = buildMap {
                    argsObj?.forEach { (k, v) ->
                        val strVal = if (v is JsonPrimitive) v.content else v.toString()
                        put(k, strVal)
                    }
                }
                calls.add(AgentToolCall(tool = toolName, arguments = argsMap))
            } else {
                val path = obj["path"]?.jsonPrimitive?.content?.trim()
                val content = obj["content"]?.jsonPrimitive?.content
                if (!path.isNullOrBlank() && content != null) {
                    val inferredTool = when {
                        path.endsWith(".tscn", true) -> "create_scene"
                        path.endsWith(".gd", true) || path.endsWith(".cs", true) || path.endsWith(".gdshader", true) -> "create_script"
                        else -> "write_file"
                    }
                    calls.add(AgentToolCall(tool = inferredTool, arguments = mapOf("path" to path, "content" to content)))
                }
            }
        }
        return calls
    }

    private fun writeSandboxed(projectRoot: File, rawPath: String, content: String, initialStatus: FileLifecycleStatus): File {
        val target = resolveSafeFile(projectRoot, rawPath)
        val rel = target.relativeTo(projectRoot.canonicalFile).path.replace(File.separatorChar, '/')
        onFileStatus?.invoke(rel, initialStatus, 0L, null)
        onFileStatus?.invoke(rel, FileLifecycleStatus.WRITING, 0L, null)
        return try {
            target.parentFile?.mkdirs()
            target.writeText(content, Charsets.UTF_8)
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
        val ALLOWED_TOOLS: Set<String> = setOf(
            "create_project",
            "create_folder",
            "create_scene",
            "create_script",
            "read_file",
            "write_file",
            "modify_file",
            "create_material",
            "import_asset",
            "inspect_project",
            "validate_project",
            "run_godot",
            "read_engine_logs",
            "fix_errors",
            "run_tests",
            "export_game"
        )
    }
}
