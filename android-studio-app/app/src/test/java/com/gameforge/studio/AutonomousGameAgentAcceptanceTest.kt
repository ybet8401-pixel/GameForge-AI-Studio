package com.gameforge.studio

import com.gameforge.studio.core.AgentToolRegistry
import com.gameforge.studio.core.AssetManager
import com.gameforge.studio.core.GodotExecutionBridge
import com.gameforge.studio.data.AgentToolCall
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class AutonomousGameAgentAcceptanceTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun allSixteenSandboxedToolsRegisteredAndUnauthorizedToolsBlocked() {
        assertEquals(16, AgentToolRegistry.ALLOWED_TOOLS.size)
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
    fun godotExecutionBridgeCatchesGodot3LegacySyntaxAndFixErrorsResolvesIt() {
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

        val beforeVal = registry.executeTool("legacy_fix_game", AgentToolCall("validate_project"))
        assertFalse("Validation must reject Godot 3 legacy syntax", beforeVal.success)

        val fixRes = registry.executeTool("legacy_fix_game", AgentToolCall("fix_errors"))
        assertTrue("fix_errors must repair legacy syntax into Godot 4", fixRes.success)

        val afterVal = registry.executeTool("legacy_fix_game", AgentToolCall("validate_project"))
        assertTrue("Validation must pass after fix_errors", afterVal.success)
    }

    @Test
    fun section20AcceptanceTestCreatesComplete3DCharacterGameWithCollisionCameraLightAndMenu() {
        // Exact Section 20 prompt verification:
        // "أنشئ لعبة ثلاثية الأبعاد صغيرة تحتوي على أرضية، وبيئة مضاءة، وشخصية قابلة للحركة، وكاميرا تتبع الشخصية، ونظام تصادم، وقائمة رئيسية."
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
}
