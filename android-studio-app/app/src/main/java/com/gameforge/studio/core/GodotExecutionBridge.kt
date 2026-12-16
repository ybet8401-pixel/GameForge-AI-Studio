package com.gameforge.studio.core

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import com.gameforge.studio.data.GodotDiagnosticIssue
import com.gameforge.studio.data.GodotExecutionResult
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Real Godot Execution & Diagnostics Bridge.
 * Inspects Godot 4 projects, validates scenes (.tscn), GDScript 4 syntax, res:// links,
 * executes headless Godot CLI when available on the host, or hands off verified project.godot
 * via FileProvider to org.godotengine.editor.v4 on Android.
 * Never claims Godot executed a project if no Godot runtime actually launched.
 */
class GodotExecutionBridge(
    private val context: Context? = null,
    private val workspaceManager: WorkspaceManager? = null,
    private val godotManager: GodotManager? = null
) {
    private val _engineLogs = MutableStateFlow<List<String>>(emptyList())
    val engineLogs: StateFlow<List<String>> = _engineLogs.asStateFlow()

    fun appendLog(line: String) {
        _engineLogs.value = (_engineLogs.value + line).takeLast(200)
    }

    fun readRecentLogs(maxLines: Int = 50): List<String> =
        _engineLogs.value.takeLast(maxLines.coerceAtLeast(1))

    fun clearLogs() {
        _engineLogs.value = emptyList()
    }

    /**
     * Deep Godot 4 engine validation across project.godot, .tscn scenes, .gd scripts, and .tres materials.
     * Returns exact file + line diagnostics suitable for feeding back to the AI Agent's fix_errors loop.
     */
    fun validateProjectDeep(projectRoot: File): GodotExecutionResult {
        val logs = mutableListOf<String>()
        val issues = mutableListOf<GodotDiagnosticIssue>()
        logs.add("[GodotBridge] Validating Godot 4 workspace at ${projectRoot.absolutePath}")

        val baseReport = WorkspaceManager.validateGodotDirectory(projectRoot)
        baseReport.errors.forEach { err ->
            issues.add(GodotDiagnosticIssue("project.godot", 1, "ERROR", err))
        }
        baseReport.warnings.forEach { warn ->
            issues.add(GodotDiagnosticIssue("project.godot", 1, "WARNING", warn))
        }

        val allFiles = projectRoot.walkTopDown()
            .onEnter { it.name != WorkspaceManager.HISTORY_DIR_NAME && it.name != ".godot" }
            .filter { it.isFile }
            .toList()

        // 1. Validate .tscn Godot 4 scenes
        allFiles.filter { it.extension.equals("tscn", ignoreCase = true) }.forEach { scene ->
            val rel = scene.relativeTo(projectRoot).path.replace(File.separatorChar, '/')
            val lines = scene.readLines(Charsets.UTF_8)
            val firstNonEmpty = lines.indexOfFirst { it.isNotBlank() }
            if (firstNonEmpty < 0 || !lines[firstNonEmpty].trim().startsWith("[gd_scene")) {
                issues.add(GodotDiagnosticIssue(rel, 1, "ERROR", "Invalid Godot scene header: expected '[gd_scene ... format=3]'."))
            } else if (!lines[firstNonEmpty].contains("format=3")) {
                issues.add(GodotDiagnosticIssue(rel, firstNonEmpty + 1, "ERROR", "Scene must use Godot 4 format=3 header."))
            }

            val definedExtIds = mutableSetOf<String>()
            val definedSubIds = mutableSetOf<String>()
            var hasRootNode = false

            lines.forEachIndexed { idx, line ->
                val trimmed = line.trim()
                val extId = EXT_ID_REGEX.find(trimmed)?.groupValues?.getOrNull(1)
                if (trimmed.startsWith("[ext_resource") && extId != null) definedExtIds.add(extId)
                val subId = SUB_ID_REGEX.find(trimmed)?.groupValues?.getOrNull(1)
                if (trimmed.startsWith("[sub_resource") && subId != null) definedSubIds.add(subId)
                if (trimmed.startsWith("[node ") && !trimmed.contains("parent=")) hasRootNode = true

                EXT_REF_REGEX.findAll(trimmed).forEach { m ->
                    val refId = m.groupValues[1]
                    if (refId !in definedExtIds) {
                        issues.add(GodotDiagnosticIssue(rel, idx + 1, "ERROR", "Unresolved ExtResource(\"$refId\") in scene."))
                    }
                }
                SUB_REF_REGEX.findAll(trimmed).forEach { m ->
                    val refId = m.groupValues[1]
                    if (refId !in definedSubIds) {
                        issues.add(GodotDiagnosticIssue(rel, idx + 1, "ERROR", "Unresolved SubResource(\"$refId\") in scene."))
                    }
                }
            }
            if (!hasRootNode) {
                issues.add(GodotDiagnosticIssue(rel, 1, "ERROR", "Scene has no root [node ...] declaration."))
            }
        }

        // 2. Validate .gd GDScript 4 compatibility (detects common Godot 3 legacy bugs that crash Godot 4)
        allFiles.filter { it.extension.equals("gd", ignoreCase = true) }.forEach { script ->
            val rel = script.relativeTo(projectRoot).path.replace(File.separatorChar, '/')
            val lines = script.readLines(Charsets.UTF_8)
            var parenBalance = 0
            lines.forEachIndexed { idx, rawLine ->
                val codeOnly = stripCommentsAndStrings(rawLine)
                val trimmed = codeOnly.trim()
                if (trimmed.isEmpty()) return@forEachIndexed

                if (EXPORT_VAR_REGEX.containsMatchIn(trimmed)) {
                    issues.add(GodotDiagnosticIssue(rel, idx + 1, "ERROR", "Godot 3 syntax 'export var' is invalid in Godot 4; use '@export var'."))
                }
                if (ONREADY_VAR_REGEX.containsMatchIn(trimmed)) {
                    issues.add(GodotDiagnosticIssue(rel, idx + 1, "ERROR", "Godot 3 syntax 'onready var' is invalid in Godot 4; use '@onready var'."))
                }
                if (KINEMATIC_2D_REGEX.containsMatchIn(trimmed)) {
                    issues.add(GodotDiagnosticIssue(rel, idx + 1, "ERROR", "Godot 3 class 'KinematicBody2D' was replaced by 'CharacterBody2D' in Godot 4."))
                }
                if (KINEMATIC_3D_REGEX.containsMatchIn(trimmed)) {
                    issues.add(GodotDiagnosticIssue(rel, idx + 1, "ERROR", "Godot 3 class 'KinematicBody' was replaced by 'CharacterBody3D' in Godot 4."))
                }
                if (EXTENDS_SPATIAL_REGEX.containsMatchIn(trimmed)) {
                    issues.add(GodotDiagnosticIssue(rel, idx + 1, "ERROR", "Godot 3 class 'Spatial' was renamed to 'Node3D' in Godot 4."))
                }
                if (MOVE_AND_SLIDE_ARGS_REGEX.containsMatchIn(trimmed)) {
                    issues.add(GodotDiagnosticIssue(rel, idx + 1, "ERROR", "Godot 4 CharacterBody3D.move_and_slide() takes 0 arguments (set velocity property first)."))
                }
                parenBalance += codeOnly.count { it == '(' } - codeOnly.count { it == ')' }
            }
            if (parenBalance != 0) {
                issues.add(GodotDiagnosticIssue(rel, lines.size.coerceAtLeast(1), "ERROR", "Unbalanced parentheses in GDScript (delta=$parenBalance)."))
            }
        }

        // 2b. Validate .gdshader files (shader_type + balanced braces/parens)
        allFiles.filter { it.extension.equals("gdshader", ignoreCase = true) }.forEach { shader ->
            val rel = shader.relativeTo(projectRoot).path.replace(File.separatorChar, '/')
            val text = shader.readText(Charsets.UTF_8)
            if (!SHADER_TYPE_REGEX.containsMatchIn(text)) {
                issues.add(GodotDiagnosticIssue(rel, 1, "ERROR", "Godot 4 shader must declare 'shader_type spatial;' (or canvas_item/particles/sky/fog)."))
            }
            val braceDelta = text.count { it == '{' } - text.count { it == '}' }
            if (braceDelta != 0) {
                issues.add(GodotDiagnosticIssue(rel, 1, "ERROR", "Unbalanced curly braces in shader (delta=$braceDelta)."))
            }
            val parenDelta = text.count { it == '(' } - text.count { it == ')' }
            if (parenDelta != 0) {
                issues.add(GodotDiagnosticIssue(rel, 1, "ERROR", "Unbalanced parentheses in shader (delta=$parenDelta)."))
            }
        }

        // 2c. Validate .tres Godot 4 resource files
        allFiles.filter { it.extension.equals("tres", ignoreCase = true) }.forEach { resFile ->
            val rel = resFile.relativeTo(projectRoot).path.replace(File.separatorChar, '/')
            val lines = resFile.readLines(Charsets.UTF_8)
            val firstNonEmpty = lines.indexOfFirst { it.isNotBlank() }
            if (firstNonEmpty < 0 || !lines[firstNonEmpty].trim().startsWith("[gd_resource")) {
                issues.add(GodotDiagnosticIssue(rel, 1, "ERROR", "Invalid Godot 4 resource header: expected '[gd_resource ... format=3]'."))
            }
        }

        // 3. Optionally execute real headless Godot binary if installed on host OS (CI/Desktop)
        val headlessBin = findHostGodotBinary()
        if (headlessBin != null && issues.none { it.severity == "ERROR" }) {
            logs.add("[GodotBridge] Found headless Godot binary: $headlessBin — running --headless --quit check...")
            val procResult = runHeadlessCheck(headlessBin, projectRoot)
            logs.addAll(procResult.logs)
            issues.addAll(procResult.issues)
            logs.forEach { appendLog(it) }
            return procResult.copy(logs = logs, issues = issues)
        }

        val errorCount = issues.count { it.severity == "ERROR" }
        val warnCount = issues.count { it.severity == "WARNING" }
        logs.add("[GodotBridge] Static Godot 4 verification finished: ${allFiles.size} files checked, $errorCount error(s), $warnCount warning(s).")
        if (headlessBin == null) {
            logs.add("[GodotBridge] Note: Desktop headless Godot CLI is not present in this process; real runtime execution on Android uses org.godotengine.editor.v4.")
        }
        logs.forEach { appendLog(it) }

        return GodotExecutionResult(
            executedLocally = false,
            mode = "STATIC_ENGINE_VERIFIER",
            passed = errorCount == 0,
            exitCode = if (errorCount == 0) 0 else 1,
            logs = logs,
            issues = issues
        )
    }

    /**
     * Launches the verified project.godot inside the real installed Godot 4 Android Editor
     * using FileProvider URI handoff (documented Android ACTION_VIEW handoff).
     */
    fun launchProjectInGodotAndroid(projectId: String): GodotExecutionResult {
        val ctx = context
        val ws = workspaceManager
        val gm = godotManager
        if (ctx == null || ws == null || gm == null) {
            val msg = "[GodotBridge] Android context/GodotManager unavailable in JVM test mode."
            appendLog(msg)
            return GodotExecutionResult(false, "STATIC_ENGINE_VERIFIER", false, 1, listOf(msg))
        }

        val godotFile = ws.resolveProjectGodotFile(projectId)
        if (godotFile == null || !godotFile.exists()) {
            val msg = "[GodotBridge] ERROR: project.godot not found in workspace for '$projectId'."
            appendLog(msg)
            return GodotExecutionResult(
                executedLocally = false,
                mode = "ANDROID_GODOT_EDITOR_HANDOFF",
                passed = false,
                exitCode = 1,
                logs = listOf(msg),
                issues = listOf(GodotDiagnosticIssue("project.godot", 1, "ERROR", msg))
            )
        }

        val validation = validateProjectDeep(godotFile.parentFile ?: ws.getProjectDir(projectId))
        if (!validation.passed) {
            return validation
        }

        if (!gm.isGodotInstalled()) {
            val msg = "[GodotBridge] Godot Android Editor (${GodotManager.GODOT_ANDROID_PACKAGE}) is not installed on this device. Install it from the Engines tab."
            appendLog(msg)
            return GodotExecutionResult(
                executedLocally = false,
                mode = "ANDROID_GODOT_EDITOR_HANDOFF",
                passed = false,
                exitCode = 2,
                logs = validation.logs + msg,
                issues = validation.issues
            )
        }

        return runCatching {
            val pm = ctx.packageManager
            val launchIntent = pm.getLaunchIntentForPackage(GodotManager.GODOT_ANDROID_PACKAGE)
                ?: error("Package ${GodotManager.GODOT_ANDROID_PACKAGE} has no launchable Activity.")
            val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", godotFile)
            launchIntent.action = Intent.ACTION_VIEW
            launchIntent.setDataAndType(uri, "application/octet-stream")
            launchIntent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            ctx.startActivity(launchIntent)
            val okMsg = "[GodotBridge] Handed off verified ${godotFile.name} to ${GodotManager.GODOT_ANDROID_PACKAGE} (${gm.queryInstalledGodotPackageVersion()})."
            appendLog(okMsg)
            GodotExecutionResult(
                executedLocally = true,
                mode = "ANDROID_GODOT_EDITOR_HANDOFF",
                passed = true,
                exitCode = 0,
                logs = validation.logs + okMsg,
                issues = validation.issues
            )
        }.getOrElse { err ->
            val errMsg = "[GodotBridge] Failed to launch Godot Android Editor: ${err.message}"
            appendLog(errMsg)
            GodotExecutionResult(
                executedLocally = false,
                mode = "ANDROID_GODOT_EDITOR_HANDOFF",
                passed = false,
                exitCode = 1,
                logs = validation.logs + errMsg,
                issues = validation.issues + GodotDiagnosticIssue("project.godot", 1, "ERROR", errMsg)
            )
        }
    }

    private fun findHostGodotBinary(): String? {
        val candidates = listOf("godot4", "godot", "/usr/bin/godot4", "/usr/local/bin/godot4")
        for (bin in candidates) {
            val f = File(bin)
            if (f.isAbsolute && f.canExecute()) return f.absolutePath
        }
        return null
    }

    private fun runHeadlessCheck(binary: String, projectRoot: File): GodotExecutionResult {
        val outLogs = mutableListOf<String>()
        val issues = mutableListOf<GodotDiagnosticIssue>()
        return runCatching {
            val proc = ProcessBuilder(binary, "--headless", "--path", projectRoot.absolutePath, "--quit")
                .redirectErrorStream(true)
                .start()
            val finished = proc.waitFor(20, TimeUnit.SECONDS)
            val output = proc.inputStream.bufferedReader().readLines()
            outLogs.addAll(output)
            if (!finished) {
                proc.destroyForcibly()
                issues.add(GodotDiagnosticIssue("project.godot", 1, "ERROR", "Headless Godot check timed out after 20s."))
                return@runCatching GodotExecutionResult(true, "HEADLESS_GODOT_CLI", false, -1, outLogs, issues)
            }
            output.forEach { line ->
                if (line.contains("SCRIPT ERROR", ignoreCase = true) || line.contains("Parse Error", ignoreCase = true)) {
                    issues.add(GodotDiagnosticIssue("scripts/", 1, "ERROR", line))
                }
            }
            val code = proc.exitValue()
            GodotExecutionResult(true, "HEADLESS_GODOT_CLI", code == 0 && issues.none { it.severity == "ERROR" }, code, outLogs, issues)
        }.getOrElse { err ->
            GodotExecutionResult(false, "HEADLESS_GODOT_CLI", false, 1, listOf("Headless execution error: ${err.message}"), issues)
        }
    }

    companion object {
        private val EXT_ID_REGEX = Regex("""id="([^"]+)"""")
        private val SUB_ID_REGEX = Regex("""id="([^"]+)"""")
        private val EXT_REF_REGEX = Regex("""ExtResource\("([^"]+)"\)""")
        private val SUB_REF_REGEX = Regex("""SubResource\("([^"]+)"\)""")
        private val EXPORT_VAR_REGEX = Regex("""^export\s+var\b""")
        private val ONREADY_VAR_REGEX = Regex("""^onready\s+var\b""")
        private val KINEMATIC_2D_REGEX = Regex("""\bKinematicBody2D\b""")
        private val KINEMATIC_3D_REGEX = Regex("""\bKinematicBody(?:3D)?\b""")
        private val EXTENDS_SPATIAL_REGEX = Regex("""\bextends\s+Spatial\b""")
        private val MOVE_AND_SLIDE_ARGS_REGEX = Regex("""\bmove_and_slide\s*\([^)]+\)""")
        private val SHADER_TYPE_REGEX = Regex("""\bshader_type\s+(spatial|canvas_item|particles|sky|fog)\s*;""")

        /**
         * Strips # comments and quoted string literal contents from a GDScript line
         * so syntax diagnostics never trigger false positives on comments or string text.
         */
        internal fun stripCommentsAndStrings(line: String): String {
            val sb = StringBuilder(line.length)
            var i = 0
            var inQuote: Char? = null
            while (i < line.length) {
                val ch = line[i]
                if (inQuote != null) {
                    if (ch == '\\' && i + 1 < line.length) {
                        i += 2
                        continue
                    }
                    if (ch == inQuote) {
                        inQuote = null
                    }
                    i++
                    continue
                }
                when (ch) {
                    '#' -> break
                    '"', '\'' -> {
                        inQuote = ch
                        sb.append("\"\"")
                    }
                    else -> sb.append(ch)
                }
                i++
            }
            return sb.toString()
        }
    }
}
