package com.gameforge.studio.core

import com.gameforge.studio.data.EngineType
import com.gameforge.studio.data.GameProjectMetadata
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

/**
 * Manages real Godot 4 project creation, metadata persistence, directory structure,
 * and ensures every project immediately contains a valid `project.godot`, `icon.svg`,
 * `scenes/Main.tscn`, `scripts/main.gd`, and `export_presets.cfg` on disk.
 */
class ProjectManager(
    private val workspaceManager: WorkspaceManager,
    private val historyManager: ProjectHistoryManager
) {
    private val json = Json { prettyPrint = true; ignoreUnknownKeys = true }

    fun createProject(
        displayName: String,
        genre: String = "3D Open-World Driving",
        description: String = "Created with GAMEFORGE AI STUDIO",
        engineVersion: String = "4.8-stable",
        engineType: EngineType = EngineType.GODOT
    ): Result<GameProjectMetadata> = runCatching {
        val cleanName = displayName.trim().ifBlank { "Untitled Game" }
        val projectId = workspaceManager.sanitizeProjectId(cleanName)
        val projectRoot = workspaceManager.getProjectDir(projectId, createIfMissing = true)

        // Create extensible Godot 4.8 project directories (no fixed file cap)
        listOf(
            "scenes",
            "scripts",
            "assets/models",
            "assets/textures",
            "assets/materials",
            "assets/animations",
            "assets/audio",
            "materials",
            "resources",
            "shaders",
            "UI",
            "addons",
            "logs",
            "exports"
        ).forEach { dir -> workspaceManager.createFolder(projectId, dir) }

        val createdFiles = mutableListOf<String>()
        workspaceManager.writeFile(projectId, "project.godot", defaultProjectGodot(cleanName)).also { createdFiles.add(it.relativePath) }
        workspaceManager.writeFile(projectId, "icon.svg", defaultIconSvg()).also { createdFiles.add(it.relativePath) }
        workspaceManager.writeFile(projectId, "scenes/Main.tscn", defaultMainSceneTscn(cleanName)).also { createdFiles.add(it.relativePath) }
        workspaceManager.writeFile(projectId, "scripts/main.gd", defaultMainScriptGd(cleanName)).also { createdFiles.add(it.relativePath) }
        workspaceManager.writeFile(projectId, "export_presets.cfg", defaultExportPresetsCfg(cleanName, projectId)).also { createdFiles.add(it.relativePath) }

        val validation = workspaceManager.validateProject(projectId)
        val now = System.currentTimeMillis()
        val metadata = GameProjectMetadata(
            id = projectId,
            name = cleanName,
            engineType = engineType,
            engineVersion = engineVersion,
            genre = genre,
            description = description,
            rootPath = projectRoot.absolutePath,
            mainScene = "res://scenes/Main.tscn",
            createdAtEpochMs = now,
            updatedAtEpochMs = now,
            fileCount = workspaceManager.listProjectEntries(projectId).size,
            isValid = validation.passed
        )
        saveMetadata(metadata)
        historyManager.createSnapshot(
            projectId = projectId,
            prompt = "Initial Godot 4.8 project scaffold: $cleanName",
            changedFiles = createdFiles,
            summary = "Created valid project.godot, Main.tscn, main.gd, and Android arm64-v8a export preset"
        )
        metadata
    }

    fun ensureDefaultProjectExists(engineVersion: String = "4.8-stable"): GameProjectMetadata {
        val existing = listProjects()
        if (existing.isNotEmpty()) {
            return existing.first()
        }
        return createProject(
            displayName = "OpenWorldRacer",
            genre = "3D Realistic Driving",
            description = "Open-world 3D driving sandbox with suspension physics, PBR lighting, and multi-camera HUD.",
            engineVersion = engineVersion
        ).getOrThrow()
    }

    fun listProjects(): List<GameProjectMetadata> {
        return workspaceManager.listProjectIds().mapNotNull { id ->
            loadProjectMetadata(id)
        }.sortedByDescending { it.updatedAtEpochMs }
    }

    fun loadProjectMetadata(projectId: String): GameProjectMetadata? {
        val dir = workspaceManager.getProjectDir(projectId, createIfMissing = false)
        if (!dir.exists()) return null
        val metaFile = File(dir, META_FILE_NAME).takeIf { it.exists() } ?: File(dir, LEGACY_META_FILE_NAME)
        val validation = workspaceManager.validateProject(projectId)
        val filesCount = workspaceManager.listProjectEntries(projectId).size

        if (metaFile.exists()) {
            val saved = runCatching {
                json.decodeFromString<GameProjectMetadata>(metaFile.readText(Charsets.UTF_8))
            }.getOrNull()
            if (saved != null) {
                return saved.copy(
                    rootPath = dir.absolutePath,
                    fileCount = filesCount,
                    isValid = validation.passed
                )
            }
        }

        val godotText = workspaceManager.resolveProjectGodotFile(projectId)?.readText(Charsets.UTF_8).orEmpty()
        val parsedName = Regex("""config/name="([^"]+)"""").find(godotText)?.groupValues?.getOrNull(1) ?: projectId
        val parsedMainScene = Regex("""run/main_scene="([^"]+)"""").find(godotText)?.groupValues?.getOrNull(1) ?: "res://scenes/Main.tscn"

        return GameProjectMetadata(
            id = projectId,
            name = parsedName,
            engineType = EngineType.GODOT,
            engineVersion = "4.8-stable",
            genre = "Godot 4.8 Project",
            description = "Local workspace project",
            rootPath = dir.absolutePath,
            mainScene = parsedMainScene,
            createdAtEpochMs = dir.lastModified(),
            updatedAtEpochMs = dir.lastModified(),
            fileCount = filesCount,
            isValid = validation.passed
        )
    }

    fun saveMetadata(metadata: GameProjectMetadata) {
        val dir = workspaceManager.getProjectDir(metadata.id, createIfMissing = true)
        val encoded = json.encodeToString(metadata)
        File(dir, META_FILE_NAME).writeText(encoded, Charsets.UTF_8)
        File(dir, LEGACY_META_FILE_NAME).writeText(encoded, Charsets.UTF_8)
    }

    fun deleteProject(projectId: String): Boolean {
        val dir = workspaceManager.getProjectDir(projectId, createIfMissing = false)
        return if (dir.exists()) dir.deleteRecursively() else false
    }

    companion object {
        private const val META_FILE_NAME = "project_metadata.json"
        private const val LEGACY_META_FILE_NAME = ".gameforge_project.json"

        fun defaultProjectGodot(projectName: String): String = """
            ; Engine configuration file generated by GAMEFORGE AI STUDIO
            config_version=5

            [application]
            config/name="$projectName"
            run/main_scene="res://scenes/Main.tscn"
            config/features=PackedStringArray("4.8", "Mobile")
            config/icon="res://icon.svg"

            [display]
            window/size/viewport_width=1280
            window/size/viewport_height=720
            window/handheld/orientation=0

            [rendering]
            renderer/rendering_method="mobile"
            textures/vram_compression/import_etc2_astc=true
            anti_aliasing/quality/msaa_3d=2
        """.trimIndent() + "\n"

        fun defaultIconSvg(): String = """
            <svg xmlns="http://www.w3.org/2000/svg" width="128" height="128" viewBox="0 0 128 128">
              <rect width="128" height="128" rx="28" fill="#0F172A"/>
              <path d="M28 84 L64 24 L100 84 Z" fill="#EA580C"/>
              <circle cx="64" cy="74" r="16" fill="#2563EB"/>
            </svg>
        """.trimIndent() + "\n"

        fun defaultMainSceneTscn(projectName: String): String = """
            [gd_scene load_steps=7 format=3]

            [ext_resource type="Script" path="res://scripts/main.gd" id="1_main"]

            [sub_resource type="ProceduralSkyMaterial" id="SkyMat_1"]
            sky_top_color = Color(0.18, 0.38, 0.72, 1)
            sky_horizon_color = Color(0.86, 0.72, 0.58, 1)
            ground_bottom_color = Color(0.14, 0.16, 0.2, 1)

            [sub_resource type="Sky" id="Sky_1"]
            sky_material = SubResource("SkyMat_1")

            [sub_resource type="Environment" id="Env_1"]
            background_mode = 2
            sky = SubResource("Sky_1")
            tonemap_mode = 2
            ssao_enabled = true
            glow_enabled = true

            [sub_resource type="StandardMaterial3D" id="GroundMat_1"]
            albedo_color = Color(0.22, 0.24, 0.28, 1)
            roughness = 0.85

            [sub_resource type="BoxMesh" id="GroundMesh_1"]
            size = Vector3(120, 0.5, 120)

            [node name="Main" type="Node3D"]
            script = ExtResource("1_main")

            [node name="WorldEnvironment" type="WorldEnvironment" parent="."]
            environment = SubResource("Env_1")

            [node name="SunLight" type="DirectionalLight3D" parent="."]
            transform = Transform3D(0.866, -0.354, 0.354, 0, 0.707, 0.707, -0.5, -0.612, 0.612, 0, 24, 0)
            light_energy = 1.4
            shadow_enabled = true

            [node name="Ground" type="MeshInstance3D" parent="."]
            transform = Transform3D(1, 0, 0, 0, 1, 0, 0, 0, 1, 0, -0.25, 0)
            mesh = SubResource("GroundMesh_1")
            surface_material_override/0 = SubResource("GroundMat_1")

            [node name="StudioCamera" type="Camera3D" parent="."]
            transform = Transform3D(1, 0, 0, 0, 0.906, 0.423, 0, -0.423, 0.906, 0, 6.5, 14)
            current = true

            [node name="HUD" type="CanvasLayer" parent="."]

            [node name="TitleLabel" type="Label" parent="HUD"]
            offset_left = 20.0
            offset_top = 18.0
            text = "$projectName — Godot 4 Mobile Renderer"
        """.trimIndent() + "\n"

        fun defaultMainScriptGd(projectName: String): String = """
            extends Node3D

            @export var project_title: String = "$projectName"
            @onready var camera: Camera3D = ${'$'}StudioCamera

            var _orbit_angle: float = 0.0

            func _ready() -> void:
                print("GAMEFORGE AI STUDIO initialized scene: ", project_title)

            func _process(delta: float) -> void:
                _orbit_angle += delta * 0.12
                if camera:
                    camera.look_at(Vector3.ZERO, Vector3.UP)
        """.trimIndent() + "\n"

        fun defaultExportPresetsCfg(projectName: String, projectId: String): String = """
            [preset.0]
            name="Android"
            platform="Android"
            runnable=true
            dedicated_server=false
            export_filter="all_resources"
            export_path="exports/$projectId.apk"

            [preset.0.options]
            architectures/arm64-v8a=true
            architectures/armeabi-v7a=false
            package/unique_name="com.gameforge.${projectId.lowercase().replace("_", "")}"
            package/name="$projectName"
            version/code=1
            version/name="1.0.0"
            gradle_build/min_sdk="26"
            gradle_build/target_sdk="35"
        """.trimIndent() + "\n"
    }
}
