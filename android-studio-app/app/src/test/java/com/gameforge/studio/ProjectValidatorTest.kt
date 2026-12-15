package com.gameforge.studio

import com.gameforge.studio.core.GodotWorkspaceManager
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ProjectValidatorTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun failsWhenProjectGodotMissing() {
        val report = GodotWorkspaceManager.validateGodotDirectory(tempFolder.root)
        assertFalse(report.passed)
        assertTrue(report.errors.any { it.contains("project.godot") })
    }

    @Test
    fun passesWhenManifestAndReferencedSceneExist() {
        File(tempFolder.root, "project.godot").writeText(
            """
            config_version=5
            [application]
            config/name="OpenWorldRacer"
            run/main_scene="res://scenes/Main.tscn"
            """.trimIndent()
        )
        val scenesDir = File(tempFolder.root, "scenes").apply { mkdirs() }
        File(scenesDir, "Main.tscn").writeText("[gd_scene format=3]\n[node name=\"Main\" type=\"Node3D\"]\n")

        val report = GodotWorkspaceManager.validateGodotDirectory(tempFolder.root)
        assertTrue(report.passed)
        assertTrue(report.errors.isEmpty())
    }

    @Test
    fun catchesBrokenResourceReference() {
        File(tempFolder.root, "project.godot").writeText(
            """
            config_version=5
            [application]
            config/name="BrokenRefTest"
            run/main_scene="res://scenes/MissingScene.tscn"
            """.trimIndent()
        )

        val report = GodotWorkspaceManager.validateGodotDirectory(tempFolder.root)
        assertFalse(report.passed)
        assertTrue(report.errors.any { it.contains("MissingScene.tscn") })
    }
}
