package com.gameforge.studio

import com.gameforge.studio.core.AgentMonitorState
import com.gameforge.studio.core.AgentToolRegistry
import com.gameforge.studio.core.AssetManager
import com.gameforge.studio.core.GodotExecutionBridge
import com.gameforge.studio.core.GroqApiClient
import com.gameforge.studio.core.ModelRepository
import com.gameforge.studio.core.ProjectSessionStore
import com.gameforge.studio.core.ResumableDownloader
import com.gameforge.studio.data.AgentToolCall
import com.gameforge.studio.data.GameCreationPhase
import com.gameforge.studio.data.GameDesignPlan
import com.gameforge.studio.data.PhaseCheckpointRecord
import com.gameforge.studio.data.PhaseStatusRecord
import com.gameforge.studio.data.TaskCheckpointState
import com.gameforge.studio.data.TaskExecutionState
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.ServerSocket
import java.nio.charset.StandardCharsets
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.concurrent.thread

class AutonomousGameAgentAcceptanceTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun allTwentyThreeSandboxedToolsRegisteredAndUnauthorizedToolsBlocked() {
        assertEquals(25, AgentToolRegistry.ALLOWED_TOOLS.size) // 23 canonical tools + 2 backward-compatible aliases (create_folder, fix_errors)
        val registry = AgentToolRegistry(projectRootProvider = { File(tempFolder.root, it) })

        val shellAttempt = registry.executeTool("sec_test", AgentToolCall("bash", mapOf("cmd" to "rm -rf /")))
        assertFalse("Disallowed shell tool must be blocked", shellAttempt.success)

        val traversalAttempt = registry.executeTool(
            "sec_test",
            AgentToolCall("write_file", mapOf("path" to "../../escape.txt", "content" to "blocked"))
        )
        assertFalse("Path traversal outside workspace must be blocked", traversalAttempt.success)
    }

    @Test
    fun unlimitedMultiFileCreationAndDependencySafeDeleteAndRenameWorkRealistically() {
        val projectRoot = File(tempFolder.root, "large_game").apply { mkdirs() }
        val registry = AgentToolRegistry(projectRootProvider = { projectRoot })

        assertTrue(registry.executeTool("large_game", AgentToolCall("create_project", mapOf("name" to "LargeOpenWorld"))).success)

        // Create >30 files across arbitrary nested folders to prove NO fixed 6/20/50 cap exists
        for (i in 1..32) {
            val subDir = "scripts/systems/module_${i % 4}"
            assertTrue(registry.executeTool("large_game", AgentToolCall("create_directory", mapOf("path" to subDir))).success)
            val scriptPath = "$subDir/system_$i.gd"
            val res = registry.executeTool(
                "large_game",
                AgentToolCall("create_file", mapOf("path" to scriptPath, "content" to "extends Node\nvar module_id: int = $i\n"))
            )
            assertTrue("Expected creation of $scriptPath to succeed", res.success)
        }

        val listed = registry.executeTool("large_game", AgentToolCall("list_files", mapOf("path" to "scripts/systems")))
        assertTrue(listed.success)
        assertTrue("Expected all 32 generated scripts to be listed", listed.output.contains("system_32.gd"))

        // Create resource file
        val resFile = registry.executeTool(
            "large_game",
            AgentToolCall("create_resource", mapOf("path" to "resources/car_stats.tres", "content" to "[gd_resource type=\"Resource\" format=3]\n"))
        )
        assertTrue(resFile.success)

        // Rename file
        val renameRes = registry.executeTool(
            "large_game",
            AgentToolCall("rename_file", mapOf("old_path" to "scripts/systems/module_1/system_1.gd", "new_path" to "scripts/systems/module_1/renamed_1.gd"))
        )
        assertTrue(renameRes.success)
        assertTrue(File(projectRoot, "scripts/systems/module_1/renamed_1.gd").exists())

        // Reference a script from a scene, then verify delete_file blocks unsafe deletion
        val refScene = """
            [gd_scene load_steps=2 format=3]
            [ext_resource type="Script" path="res://scripts/systems/module_1/renamed_1.gd" id="1_ref"]
            [node name="RefNode" type="Node"]
            script = ExtResource("1_ref")
        """.trimIndent() + "\n"
        assertTrue(registry.executeTool("large_game", AgentToolCall("create_scene", mapOf("path" to "scenes/RefScene.tscn", "content" to refScene))).success)

        val blockedDelete = registry.executeTool("large_game", AgentToolCall("delete_file", mapOf("path" to "scripts/systems/module_1/renamed_1.gd")))
        assertFalse("delete_file must block deleting a file referenced by a scene unless force=true", blockedDelete.success)

        val safeDelete = registry.executeTool("large_game", AgentToolCall("delete_file", mapOf("path" to "scripts/systems/module_2/system_2.gd")))
        assertTrue("Unreferenced file deletion must succeed", safeDelete.success)
    }

    @Test
    fun projectSessionStorePersistsConversationAndPlanAcrossRestarts() {
        val projectRoot = File(tempFolder.root, "persisted_game").apply { mkdirs() }
        val store = ProjectSessionStore()

        store.appendMessage("persisted_game", "user", "Build a 3D racing game", "Developer", explicitRoot = projectRoot)
        store.appendMessage("persisted_game", "assistant", "Planned 3D vehicle physics & city", "Groq + Local", explicitRoot = projectRoot)
        store.savePlan(
            projectId = "persisted_game",
            plan = GameDesignPlan(title = "Apex Racer", genre = "3D Racing", worldSetting = "Open City"),
            lastCompletedPhase = GameCreationPhase.WORLD_CREATION,
            explicitRoot = projectRoot
        )

        // Simulate app restart with a fresh ProjectSessionStore instance
        val reloadedStore = ProjectSessionStore()
        val messages = reloadedStore.loadConversation("persisted_game", explicitRoot = projectRoot)
        assertEquals(2, messages.size)
        assertEquals("Build a 3D racing game", messages[0].content)

        val reloadedPlan = reloadedStore.loadPlan("persisted_game", explicitRoot = projectRoot)
        assertNotNull(reloadedPlan)
        assertEquals("Apex Racer", reloadedPlan?.plan?.title)
        assertEquals(GameCreationPhase.WORLD_CREATION.name, reloadedPlan?.lastCompletedPhase)
    }

    @Test
    fun modelRepositoryGgufMagicAndSha256VerificationWorkDeterministically() {
        val validGguf = File(tempFolder.root, "valid.gguf")
        validGguf.writeBytes(byteArrayOf('G'.code.toByte(), 'G'.code.toByte(), 'U'.code.toByte(), 'F'.code.toByte(), 3, 0, 0, 0))
        assertTrue("Valid GGUF header must pass", ModelRepository.hasValidGgufMagic(validGguf))

        val hash = ModelRepository.computeSha256(validGguf)
        assertEquals(64, hash.length)

        val corruptGguf = File(tempFolder.root, "corrupt.gguf")
        corruptGguf.writeText("not a gguf binary")
        assertFalse("Corrupt file must fail GGUF header check", ModelRepository.hasValidGgufMagic(corruptGguf))
    }

    @Test
    fun llamaInferenceEngineIsLoadedStartsFalseAndTracksUnloadTransitionsHonestly() {
        val engine = com.gameforge.studio.core.LlamaInferenceEngine()
        val dummyFile = File(tempFolder.root, "fake.gguf").apply { writeBytes(ByteArray(32)) }

        assertFalse("Engine must never claim isLoaded() before native load", engine.isLoaded())
        assertFalse("Engine must not claim isModelLoaded() for disk-only file", engine.isModelLoaded(dummyFile))
        assertEquals(com.gameforge.studio.data.ModelRuntimeState.MODEL_FILE_MISSING, engine.runtimeState.value)

        engine.unload(fileStillAvailableOnDisk = true)
        assertFalse(engine.isLoaded())
        assertEquals(com.gameforge.studio.data.ModelRuntimeState.MODEL_FILE_AVAILABLE, engine.runtimeState.value)

        engine.unload(fileStillAvailableOnDisk = false)
        assertEquals(com.gameforge.studio.data.ModelRuntimeState.MODEL_FILE_MISSING, engine.runtimeState.value)
    }

    @Test
    fun groqModelListParserFiltersNonChatModelsAndExtractsCapabilities() {
        val samplePayload = """
            {
              "object": "list",
              "data": [
                {"id": "llama-3.3-70b-versatile", "owned_by": "Meta", "active": true, "context_window": 131072},
                {"id": "whisper-large-v3", "owned_by": "OpenAI", "active": true, "context_window": 448},
                {"id": "llama-3.2-11b-vision-preview", "owned_by": "Meta", "active": true, "context_window": 8192},
                {"id": "deepseek-r1-distill-llama-70b", "owned_by": "DeepSeek", "active": true, "context_window": 131072}
              ]
            }
        """.trimIndent()

        val models = GroqApiClient.parseGroqModelsResponse(samplePayload)
        assertEquals(3, models.size)
        assertFalse("Whisper audio model must be filtered out", models.any { it.id.contains("whisper") })

        val llama70b = models.first { it.id == "llama-3.3-70b-versatile" }
        assertTrue(llama70b.supportsTools)
        assertEquals(131072, llama70b.contextWindow)

        val vision = models.first { it.id == "llama-3.2-11b-vision-preview" }
        assertTrue(vision.supportsVision)

        val r1 = models.first { it.id == "deepseek-r1-distill-llama-70b" }
        assertTrue(r1.supportsReasoning)
    }

    @Test
    fun liveMonitorInitialStateNeverShowsFalseCompletedFilesOrPhases() {
        val initial = AgentMonitorState()
        assertEquals(0, initial.completedTasks)
        assertEquals(11, initial.phaseStatuses.size)
        assertTrue("All phases must start QUEUED", initial.phaseStatuses.all { it.state == TaskExecutionState.QUEUED })
        assertTrue("No pre-existing scaffold files may be falsely listed as COMPLETED before run", initial.files.isEmpty())
    }

    @Test
    fun assetManagerValidatesRealBinaryHeadersAndRejectsCorruptFiles() {
        val projectRoot = File(tempFolder.root, "asset_game").apply { mkdirs() }
        val assetManager = AssetManager()

        // Valid minimal GLB header ('glTF' magic + version 2 + length 12)
        val validGlb = byteArrayOf(0x67, 0x6C, 0x54, 0x46, 0x02, 0x00, 0x00, 0x00, 0x0C, 0x00, 0x00, 0x00)
        val glbRes = assetManager.importAssetBytes(projectRoot, "hero_car.glb", validGlb, "CC0")
        assertTrue("Valid GLB header must pass", glbRes.isSuccess)
        assertEquals("assets/models/hero_car.glb", glbRes.getOrThrow().relativePath)

        // Corrupt GLB must fail
        val fakeGlb = "not a real 3d model".toByteArray()
        assertTrue(assetManager.importAssetBytes(projectRoot, "fake.glb", fakeGlb, "CC0").isFailure)

        // Valid PNG signature
        val validPng = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0x00)
        assertTrue(assetManager.importAssetBytes(projectRoot, "asphalt.png", validPng, "CC0").isSuccess)

        // Real PBR StandardMaterial3D (.tres) wired to verified texture
        val matRes = assetManager.createPbrMaterial(
            projectRoot = projectRoot,
            materialName = "asphalt_pbr",
            albedoHex = "#2A2E35",
            roughness = 0.85f,
            metallic = 0.05f,
            albedoTextureResPath = "res://assets/textures/asphalt.png"
        )
        assertTrue("PBR material referencing verified texture must succeed", matRes.isSuccess)
        assertTrue(matRes.getOrThrow().readText().contains("StandardMaterial3D"))

        // Reject PBR material referencing non-existent texture
        val brokenMat = assetManager.createPbrMaterial(
            projectRoot = projectRoot,
            materialName = "broken_mat",
            albedoTextureResPath = "res://assets/textures/does_not_exist.png"
        )
        assertTrue("PBR material with missing texture must fail", brokenMat.isFailure)
    }

    @Test
    fun godotExecutionBridgeDiagnosesGodot3LegacySyntaxAndFixErrorResolvesIt() {
        val projectRoot = File(tempFolder.root, "legacy_fix_game").apply { mkdirs() }
        val bridge = GodotExecutionBridge()
        val registry = AgentToolRegistry(projectRootProvider = { projectRoot }, godotBridge = bridge)

        assertTrue(registry.executeTool("legacy_fix_game", AgentToolCall("create_project", mapOf("name" to "LegacyTest"))).success)

        // Introduce Godot 3 legacy GDScript errors
        val badScript = """
            extends Spatial
            export var speed: float = 5.0
            onready var cam = ${'$'}Camera3D
            func _ready() -> void:
                pass
        """.trimIndent()
        assertTrue(registry.executeTool("legacy_fix_game", AgentToolCall("create_script", mapOf("path" to "scripts/bad.gd", "content" to badScript))).success)

        val diagRes = registry.executeTool("legacy_fix_game", AgentToolCall("diagnose_error"))
        assertFalse("diagnose_error must report Godot 3 legacy issues", diagRes.success)
        assertTrue("diagnose_error output must cite offending file and line", diagRes.output.contains("FILE=scripts/bad.gd"))

        val fixRes = registry.executeTool("legacy_fix_game", AgentToolCall("fix_error"))
        assertTrue("fix_error must repair legacy syntax into Godot 4", fixRes.success)

        val diagAfterFix = registry.executeTool("legacy_fix_game", AgentToolCall("diagnose_error"))
        assertTrue("diagnose_error must return success=true once all errors are fixed", diagAfterFix.success)

        val afterVal = registry.executeTool("legacy_fix_game", AgentToolCall("validate_project"))
        assertTrue("Validation must pass after fix_error", afterVal.success)
    }

    @Test
    fun fixErrorMigratesGodot3MoveAndSlideAndKinematicBodiesWithoutCorruptingCommentsOrStrings() {
        val projectRoot = File(tempFolder.root, "godot4_migration_game").apply { mkdirs() }
        val bridge = GodotExecutionBridge()
        val registry = AgentToolRegistry(projectRootProvider = { projectRoot }, godotBridge = bridge)

        assertTrue(registry.executeTool("godot4_migration_game", AgentToolCall("create_project", mapOf("name" to "MigrationGame"))).success)

        val legacyController = """
            # Legacy note: export var old_speed and extends Spatial KinematicBody3D move_and_slide(v)
            extends KinematicBody3D
            export var speed: float = 8.0
            onready var mesh_node = ${'$'}MeshInstance3D
            var doc_label: String = "Migrated from extends Spatial KinematicBody3D move_and_slide(vel) :)"

            func _physics_process(delta: float) -> void:
                var move_vec := Vector3(speed, 0.0, 0.0)
                velocity = move_and_slide(move_vec, Vector3.UP) # keep comment
        """.trimIndent() + "\n"

        val legacy2d = """
            extends KinematicBody2D
            func _physics_process(_delta: float) -> void:
                move_and_slide(velocity)
        """.trimIndent() + "\n"

        assertTrue(registry.executeTool("godot4_migration_game", AgentToolCall("create_script", mapOf("path" to "scripts/player_3d.gd", "content" to legacyController))).success)
        assertTrue(registry.executeTool("godot4_migration_game", AgentToolCall("create_script", mapOf("path" to "scripts/enemy_2d.gd", "content" to legacy2d))).success)

        val diagBefore = registry.executeTool("godot4_migration_game", AgentToolCall("diagnose_error"))
        assertFalse("diagnose_error must flag Godot 3 classes and move_and_slide args", diagBefore.success)
        assertTrue(diagBefore.output.contains("FILE=scripts/player_3d.gd"))
        assertTrue(diagBefore.output.contains("FILE=scripts/enemy_2d.gd"))

        val fixRes = registry.executeTool("godot4_migration_game", AgentToolCall("fix_error"))
        assertTrue("fix_error must migrate all Godot 3 constructs cleanly: ${fixRes.output}", fixRes.success)

        val repaired3d = File(projectRoot, "scripts/player_3d.gd").readText()
        assertTrue("Comment must remain verbatim", repaired3d.contains("# Legacy note: export var old_speed and extends Spatial KinematicBody3D move_and_slide(v)"))
        assertTrue("String literal must remain verbatim", repaired3d.contains("\"Migrated from extends Spatial KinematicBody3D move_and_slide(vel) :)\""))
        assertTrue(repaired3d.contains("extends CharacterBody3D"))
        assertTrue(repaired3d.contains("@export var speed: float = 8.0"))
        assertTrue(repaired3d.contains("@onready var mesh_node"))
        assertTrue(repaired3d.contains("velocity = move_vec"))
        assertTrue(repaired3d.contains("move_and_slide() # keep comment"))

        val repaired2d = File(projectRoot, "scripts/enemy_2d.gd").readText()
        assertTrue(repaired2d.contains("extends CharacterBody2D"))
        assertTrue(repaired2d.contains("move_and_slide()"))

        val diagAfter = registry.executeTool("godot4_migration_game", AgentToolCall("diagnose_error"))
        assertTrue("diagnose_error must succeed with zero errors after repair: ${diagAfter.output}", diagAfter.success)

        val valAfter = registry.executeTool("godot4_migration_game", AgentToolCall("validate_project"))
        assertTrue("validate_project must pass after repair: ${valAfter.output}", valAfter.success)
    }

    @Test
    fun groqModelListParserHandlesMalformedJsonAndEmptyDataGracefully() {
        assertTrue(GroqApiClient.parseGroqModelsResponse("").isEmpty())
        assertTrue(GroqApiClient.parseGroqModelsResponse("{not valid json").isEmpty())
        assertTrue(GroqApiClient.parseGroqModelsResponse("""{"object":"list","data":[]}""").isEmpty())
        assertTrue(
            GroqApiClient.parseGroqModelsResponse(
                """{"object":"list","data":[{"id":"playai-tts"},{"id":"llama-guard-3-8b"}]}"""
            ).isEmpty()
        )
    }

    @Test
    fun projectCreationIsolatesMultipleWorkspacesWithGodot48Manifests() {
        val rootA = File(tempFolder.root, "project_alpha").apply { mkdirs() }
        val rootB = File(tempFolder.root, "project_beta").apply { mkdirs() }
        val registry = AgentToolRegistry(
            projectRootProvider = { id -> if (id == "alpha") rootA else rootB }
        )

        assertTrue(registry.executeTool("alpha", AgentToolCall("create_project", mapOf("name" to "AlphaRacer"))).success)
        assertTrue(registry.executeTool("beta", AgentToolCall("create_project", mapOf("name" to "BetaQuest"))).success)

        assertTrue(File(rootA, "project.godot").readText().contains("""config/name="AlphaRacer""""))
        assertTrue(File(rootA, "project.godot").readText().contains("4.8"))
        assertTrue(File(rootB, "project.godot").readText().contains("""config/name="BetaQuest""""))
        assertTrue(File(rootA, "export_presets.cfg").readText().contains("architectures/arm64-v8a=true"))
        assertTrue(File(rootB, "export_presets.cfg").readText().contains("architectures/arm64-v8a=true"))

        assertTrue(registry.executeTool("alpha", AgentToolCall("create_script", mapOf("path" to "scripts/only_alpha.gd", "content" to "extends Node\n"))).success)
        assertTrue(File(rootA, "scripts/only_alpha.gd").exists())
        assertFalse("Project beta must stay isolated from project alpha files", File(rootB, "scripts/only_alpha.gd").exists())
    }

    @Test
    fun section20AcceptanceTestCreatesComplete3DCharacterGameWithCollisionCameraLightAndMenu() {
        val projectRoot = File(tempFolder.root, "Mini3DAdventure").apply { mkdirs() }
        val bridge = GodotExecutionBridge()
        val registry = AgentToolRegistry(projectRootProvider = { projectRoot }, godotBridge = bridge)

        assertTrue(registry.executeTool("Mini3DAdventure", AgentToolCall("create_project", mapOf("name" to "Mini3DAdventure"))).success)
        assertTrue(registry.executeTool("Mini3DAdventure", AgentToolCall("create_material", mapOf("name" to "floor_pbr", "albedo_hex" to "#3B4252", "roughness" to "0.80"))).success)
        assertTrue(registry.executeTool("Mini3DAdventure", AgentToolCall("create_material", mapOf("name" to "player_pbr", "albedo_hex" to "#EA580C", "roughness" to "0.35", "metallic" to "0.25"))).success)

        val playerScript = """
            extends CharacterBody3D

            @export var move_speed: float = 6.5
            @export var jump_velocity: float = 4.8
            @export var gravity: float = 9.8

            func _physics_process(delta: float) -> void:
                if not is_on_floor():
                    velocity.y -= gravity * delta
                if Input.is_action_just_pressed("ui_accept") and is_on_floor():
                    velocity.y = jump_velocity
                var input_dir := Input.get_vector("ui_left", "ui_right", "ui_up", "ui_down")
                var dir := (transform.basis * Vector3(input_dir.x, 0.0, input_dir.y)).normalized()
                if dir != Vector3.ZERO:
                    velocity.x = dir.x * move_speed
                    velocity.z = dir.z * move_speed
                else:
                    velocity.x = move_toward(velocity.x, 0.0, move_speed)
                    velocity.z = move_toward(velocity.z, 0.0, move_speed)
                move_and_slide()
        """.trimIndent() + "\n"

        val menuScript = """
            extends Control

            func _on_play_pressed() -> void:
                get_tree().change_scene_to_file("res://scenes/Main.tscn")
        """.trimIndent() + "\n"

        val mainScene = """
            [gd_scene load_steps=9 format=3]

            [ext_resource type="Script" path="res://scripts/player_controller.gd" id="1_player"]
            [ext_resource type="Material" path="res://assets/materials/floor_pbr.tres" id="2_floor_mat"]
            [ext_resource type="Material" path="res://assets/materials/player_pbr.tres" id="3_player_mat"]

            [sub_resource type="ProceduralSkyMaterial" id="SkyMat_1"]
            [sub_resource type="Sky" id="Sky_1"]
            sky_material = SubResource("SkyMat_1")
            [sub_resource type="Environment" id="Env_1"]
            background_mode = 2
            sky = SubResource("Sky_1")
            [sub_resource type="BoxShape3D" id="FloorCol_1"]
            size = Vector3(60, 1, 60)
            [sub_resource type="BoxMesh" id="FloorMesh_1"]
            size = Vector3(60, 1, 60)
            [sub_resource type="CapsuleShape3D" id="PlayerCol_1"]
            [sub_resource type="CapsuleMesh" id="PlayerMesh_1"]

            [node name="Main" type="Node3D"]

            [node name="WorldEnvironment" type="WorldEnvironment" parent="."]
            environment = SubResource("Env_1")

            [node name="SunLight" type="DirectionalLight3D" parent="."]
            shadow_enabled = true

            [node name="Floor" type="StaticBody3D" parent="."]
            [node name="FloorCollision" type="CollisionShape3D" parent="Floor"]
            shape = SubResource("FloorCol_1")
            [node name="FloorMesh" type="MeshInstance3D" parent="Floor"]
            mesh = SubResource("FloorMesh_1")
            surface_material_override/0 = ExtResource("2_floor_mat")

            [node name="Player" type="CharacterBody3D" parent="."]
            transform = Transform3D(1, 0, 0, 0, 1, 0, 0, 0, 1, 0, 1.5, 0)
            script = ExtResource("1_player")
            [node name="PlayerCollision" type="CollisionShape3D" parent="Player"]
            shape = SubResource("PlayerCol_1")
            [node name="PlayerMesh" type="MeshInstance3D" parent="Player"]
            mesh = SubResource("PlayerMesh_1")
            surface_material_override/0 = ExtResource("3_player_mat")
            [node name="FollowCamera" type="Camera3D" parent="Player"]
            transform = Transform3D(1, 0, 0, 0, 0.9, 0.43, 0, -0.43, 0.9, 0, 3.2, 6.5)
            current = true
        """.trimIndent() + "\n"

        val mainMenuScene = """
            [gd_scene load_steps=2 format=3]

            [ext_resource type="Script" path="res://scripts/main_menu.gd" id="1_menu"]

            [node name="MainMenu" type="Control"]
            script = ExtResource("1_menu")

            [node name="PlayButton" type="Button" parent="."]
            text = "Play 3D Game"
        """.trimIndent() + "\n"

        assertTrue(registry.executeTool("Mini3DAdventure", AgentToolCall("create_script", mapOf("path" to "scripts/player_controller.gd", "content" to playerScript))).success)
        assertTrue(registry.executeTool("Mini3DAdventure", AgentToolCall("create_script", mapOf("path" to "scripts/main_menu.gd", "content" to menuScript))).success)
        assertTrue(registry.executeTool("Mini3DAdventure", AgentToolCall("create_scene", mapOf("path" to "scenes/Main.tscn", "content" to mainScene))).success)
        assertTrue(registry.executeTool("Mini3DAdventure", AgentToolCall("create_scene", mapOf("path" to "scenes/MainMenu.tscn", "content" to mainMenuScene))).success)

        // Surgical modify_file verification
        val modRes = registry.executeTool(
            "Mini3DAdventure",
            AgentToolCall("modify_file", mapOf("path" to "scripts/player_controller.gd", "target" to "move_speed: float = 6.5", "replacement" to "move_speed: float = 7.5"))
        )
        assertTrue(modRes.success)
        assertTrue(File(projectRoot, "scripts/player_controller.gd").readText().contains("7.5"))

        val valRes = registry.executeTool("Mini3DAdventure", AgentToolCall("validate_project"))
        assertTrue("Expected zero Godot 4 validation errors: ${valRes.output}", valRes.success)

        val logRes = registry.executeTool("Mini3DAdventure", AgentToolCall("read_engine_logs"))
        assertTrue(logRes.success)
        assertTrue(logRes.output.contains("GodotBridge"))

        val testRes = registry.executeTool("Mini3DAdventure", AgentToolCall("run_tests"))
        assertTrue("Expected project tests to pass: ${testRes.output}", testRes.success)

        val exportRes = registry.executeTool("Mini3DAdventure", AgentToolCall("export_game"))
        assertTrue("Expected project export pre-flight to pass: ${exportRes.output}", exportRes.success)
    }

    @Test
    fun createShaderToolValidatesGodot4SyntaxAndDiagnosticsDetectBrokenShaders() {
        val projectRoot = File(tempFolder.root, "shader_game").apply { mkdirs() }
        val bridge = GodotExecutionBridge()
        val registry = AgentToolRegistry(projectRootProvider = { projectRoot }, godotBridge = bridge)

        assertTrue(registry.executeTool("shader_game", AgentToolCall("create_project", mapOf("name" to "ShaderTest"))).success)

        // Reject shader missing valid shader_type declaration
        val badTypeRes = registry.executeTool(
            "shader_game",
            AgentToolCall("create_shader", mapOf("path" to "shaders/invalid.gdshader", "content" to "void fragment() { ALBEDO = vec3(1.0); }"))
        )
        assertFalse("create_shader must reject missing shader_type", badTypeRes.success)

        // Valid Godot 4 spatial shader
        val validShader = """
            shader_type spatial;
            uniform vec3 road_tint : source_color = vec3(0.15, 0.16, 0.18);
            void fragment() {
                ALBEDO = road_tint;
                ROUGHNESS = 0.72;
            }
        """.trimIndent() + "\n"
        val goodRes = registry.executeTool(
            "shader_game",
            AgentToolCall("create_shader", mapOf("path" to "shaders/asphalt_wet.gdshader", "content" to validShader))
        )
        assertTrue("Valid spatial shader should succeed: ${goodRes.output}", goodRes.success)
        assertTrue(registry.executeTool("shader_game", AgentToolCall("validate_project")).success)

        // Write broken shader with unbalanced brace directly and verify GodotExecutionBridge catches it
        File(projectRoot, "shaders/broken_braces.gdshader").writeText("shader_type spatial;\nvoid fragment() {\n    ALBEDO = vec3(1.0);\n")
        val diagRes = registry.executeTool("shader_game", AgentToolCall("diagnose_error"))
        assertFalse("diagnose_error must detect unbalanced shader braces", diagRes.success)
        assertTrue(diagRes.output.contains("FILE=shaders/broken_braces.gdshader"))
    }

    @Test
    fun parseToolCallsRecoversFencedAndTruncatedJsonBatches() {
        val registry = AgentToolRegistry(projectRootProvider = { File(tempFolder.root, it) })
        val truncatedModelOutput = """
            Here are the world files:
            ```json
            [
              {
                "tool": "create_shader",
                "arguments": {
                  "path": "shaders/sky_glow.gdshader",
                  "content": "shader_type sky;\nvoid sky() { COLOR = vec3(0.2, 0.4, 0.8); }\n"
                }
              },
              {
                "tool": "create_script",
                "arguments": {
                  "path": "scripts/city_world.gd",
                  "content": "extends Node3D\n"
                }
              },
              {
                "tool": "create_scene",
                "arguments": {
                  "path": "scenes/World.tscn",
                  "content": "[gd_scene format=3
        """.trimIndent()

        val calls = registry.parseToolCalls(truncatedModelOutput)
        assertEquals("Both complete JSON objects before truncation must be recovered", 2, calls.size)
        assertEquals("create_shader", calls[0].tool)
        assertEquals("shaders/sky_glow.gdshader", calls[0].arguments["path"])
        assertEquals("create_script", calls[1].tool)
        assertEquals("scripts/city_world.gd", calls[1].arguments["path"])
    }

    @Test
    fun taskCheckpointStatePersistsAcrossStoreRestartsAndTracksPhaseTimings() {
        val projectRoot = File(tempFolder.root, "checkpoint_game").apply { mkdirs() }
        val store = ProjectSessionStore()

        val checkpoint = TaskCheckpointState(
            projectId = "checkpoint_game",
            originalPrompt = "Build a 3D city racer",
            mode = "NEW_GAME",
            completedPhases = listOf(
                GameCreationPhase.DEEP_PROMPT_ANALYSIS.name,
                GameCreationPhase.GAME_DESIGN_DOCUMENT.name,
                GameCreationPhase.PROJECT_CREATION.name
            ),
            failedPhase = GameCreationPhase.WORLD_CREATION.name,
            lastError = "Local model inference timed out after 90000 ms",
            generatedFiles = listOf("project.godot", "scenes/Main.tscn"),
            phaseRecords = listOf(
                PhaseCheckpointRecord(
                    phase = GameCreationPhase.WORLD_CREATION.name,
                    state = TaskExecutionState.FAILED.name,
                    detail = "Local model inference timed out after 90000 ms",
                    startedAtEpochMs = 1000L,
                    endedAtEpochMs = 91000L,
                    attempts = 1,
                    error = "Local model inference timed out after 90000 ms"
                )
            ),
            isComplete = false,
            updatedAtEpochMs = 91000L
        )
        store.saveCheckpoint("checkpoint_game", checkpoint, explicitRoot = projectRoot)

        val freshStore = ProjectSessionStore()
        val restored = freshStore.loadCheckpoint("checkpoint_game", explicitRoot = projectRoot)
        assertNotNull(restored)
        assertFalse(restored!!.isComplete)
        assertEquals("Build a 3D city racer", restored.originalPrompt)
        assertEquals(3, restored.completedPhases.size)
        assertEquals(GameCreationPhase.WORLD_CREATION.name, restored.failedPhase)
        assertEquals(90_000L, restored.phaseRecords.first().endedAtEpochMs - restored.phaseRecords.first().startedAtEpochMs)

        val phaseStatus = PhaseStatusRecord(
            phase = GameCreationPhase.WORLD_CREATION,
            state = TaskExecutionState.FAILED,
            startedAtEpochMs = 1000L,
            endedAtEpochMs = 3600L
        )
        assertEquals(2600L, phaseStatus.elapsedMs)

        freshStore.clearCheckpoint("checkpoint_game", explicitRoot = projectRoot)
        assertEquals(null, freshStore.loadCheckpoint("checkpoint_game", explicitRoot = projectRoot))
    }

    @Test
    fun resumableDownloaderRecoversFromAbruptSocketAbortViaHttpRange206AndVerifiesZip() {
        // Build a valid > 4 KB ZIP payload (simulating a Godot .tpz export template archive)
        val zipBaos = ByteArrayOutputStream()
        ZipOutputStream(zipBaos).use { zos ->
            zos.putNextEntry(ZipEntry("version.txt"))
            zos.write("4.8.0.stable\n".toByteArray(StandardCharsets.UTF_8))
            zos.closeEntry()
            zos.putNextEntry(ZipEntry("android_release.apk"))
            zos.write(ByteArray(8192) { idx -> (idx % 251).toByte() })
            zos.closeEntry()
        }
        val fullPayload = zipBaos.toByteArray()
        val splitPoint = fullPayload.size / 2
        val attemptsSeen = AtomicInteger(0)

        val server = ServerSocket(0)
        val port = server.localPort
        val serverThread = thread(isDaemon = true) {
            while (!server.isClosed) {
                val client = runCatching { server.accept() }.getOrNull() ?: break
                thread(isDaemon = true) {
                    client.use { sock ->
                        val reader = sock.getInputStream().bufferedReader(StandardCharsets.US_ASCII)
                        var rangeStart = 0L
                        while (true) {
                            val line = reader.readLine() ?: break
                            if (line.isEmpty()) break
                            if (line.startsWith("Range:", ignoreCase = true)) {
                                val m = Regex("""bytes=(\d+)-""").find(line)
                                rangeStart = m?.groupValues?.get(1)?.toLongOrNull() ?: 0L
                            }
                        }
                        val out = sock.getOutputStream()
                        val attemptNum = attemptsSeen.incrementAndGet()
                        if (attemptNum == 1) {
                            // First connection sends Content-Length and first half, then aborts socket mid-body!
                            val header = "HTTP/1.1 200 OK\r\n" +
                                "Content-Length: ${fullPayload.size}\r\n" +
                                "Accept-Ranges: bytes\r\n" +
                                "Connection: close\r\n\r\n"
                            out.write(header.toByteArray(StandardCharsets.US_ASCII))
                            out.write(fullPayload, 0, splitPoint)
                            out.flush()
                            // Abrupt close before remaining bytes are sent
                        } else {
                            // Second connection honors Range header with 206 Partial Content
                            val remaining = fullPayload.size - rangeStart.toInt()
                            val header = "HTTP/1.1 206 Partial Content\r\n" +
                                "Content-Length: $remaining\r\n" +
                                "Content-Range: bytes $rangeStart-${fullPayload.size - 1}/${fullPayload.size}\r\n" +
                                "Connection: close\r\n\r\n"
                            out.write(header.toByteArray(StandardCharsets.US_ASCII))
                            out.write(fullPayload, rangeStart.toInt(), remaining)
                            out.flush()
                        }
                    }
                }
            }
        }

        try {
            val destFile = File(tempFolder.root, "godot_templates.tpz")
            val partFile = File(tempFolder.root, "godot_templates.tpz.part")
            val client = ResumableDownloader.createClient()

            val outcome = runBlocking {
                ResumableDownloader.downloadWithResume(
                    client = client,
                    url = "http://127.0.0.1:$port/godot_templates.tpz",
                    destFile = destFile,
                    partFile = partFile,
                    expectedSizeBytes = fullPayload.size.toLong(),
                    maxAttempts = 4
                )
            }

            assertTrue("Download must take >= 2 attempts after socket abort", outcome.attemptsUsed >= 2)
            assertFalse(".part file must be finalized into destination", partFile.exists())
            assertTrue(destFile.exists())
            assertArrayEquals("Resumed file bytes must match original ZIP payload verbatim", fullPayload, destFile.readBytes())
            assertTrue(
                "Finalized archive must pass real ZipFile verification",
                ResumableDownloader.isValidZipArchive(destFile, minSizeBytes = 512L, minEntries = 2)
            )
        } finally {
            server.close()
            serverThread.join(1000L)
        }
    }
}
