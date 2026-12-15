package com.gameforge.studio

import androidx.compose.ui.unit.dp
import com.gameforge.studio.core.ProjectManager
import com.gameforge.studio.core.WorkspaceManager
import com.gameforge.studio.data.FileLifecycleStatus
import com.gameforge.studio.data.GodotEnvironmentStatus
import com.gameforge.studio.data.ModelDownloadState
import com.gameforge.studio.data.ProjectFileRecord
import com.gameforge.studio.ui.theme.StudioWindowSize
import com.gameforge.studio.ui.theme.computeLayoutMetrics
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class StudioArchitectureTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun defaultProjectScaffoldPassesGodotValidationWithZeroErrors() {
        val root = tempFolder.root
        File(root, "project.godot").writeText(ProjectManager.defaultProjectGodot("ApexCityRacer"))
        File(root, "icon.svg").writeText(ProjectManager.defaultIconSvg())
        File(root, "scenes").apply { mkdirs() }
        File(root, "scripts").apply { mkdirs() }
        File(root, "scenes/Main.tscn").writeText(ProjectManager.defaultMainSceneTscn("ApexCityRacer"))
        File(root, "scripts/main.gd").writeText(ProjectManager.defaultMainScriptGd("ApexCityRacer"))
        File(root, "export_presets.cfg").writeText(ProjectManager.defaultExportPresetsCfg("ApexCityRacer", "ApexCityRacer"))

        val report = WorkspaceManager.validateGodotDirectory(root)
        assertTrue("Expected scaffold to pass validation: ${report.errors}", report.passed)
        assertTrue(report.errors.isEmpty())
        assertTrue(report.warnings.isEmpty())
        assertEquals(5, report.checkedFiles)
    }

    @Test
    fun responsiveLayoutMetricsAdaptAcrossPhoneAndTabletWidths() {
        val smallPhone = computeLayoutMetrics(360.dp)
        assertEquals(StudioWindowSize.COMPACT, smallPhone.windowSize)
        assertFalse(smallPhone.useNavigationRail)

        val largePhone = computeLayoutMetrics(412.dp)
        assertEquals(StudioWindowSize.COMPACT, largePhone.windowSize)
        assertFalse(largePhone.useNavigationRail)

        val foldableOrLandscape = computeLayoutMetrics(640.dp)
        assertEquals(StudioWindowSize.MEDIUM, foldableOrLandscape.windowSize)
        assertTrue(foldableOrLandscape.useNavigationRail)

        val tablet = computeLayoutMetrics(960.dp)
        assertEquals(StudioWindowSize.EXPANDED, tablet.windowSize)
        assertTrue(tablet.useNavigationRail)
        assertEquals(3, tablet.gridColumns)
    }

    @Test
    fun modelAndEngineReadinessNeverReportFalsePositives() {
        val unverifiedModel = ModelDownloadState(sha256Verified = true, inferenceVerified = false)
        assertFalse(unverifiedModel.isReady)

        val verifiedModel = ModelDownloadState(sha256Verified = true, inferenceVerified = true, error = null)
        assertTrue(verifiedModel.isReady)

        val unverifiedGodot = GodotEnvironmentStatus(editorPackageInstalled = false, exportTemplatesInstalled = true)
        assertFalse(unverifiedGodot.isEngineReady)

        val installedGodot = GodotEnvironmentStatus(editorPackageInstalled = true, error = null)
        assertTrue(installedGodot.isEngineReady)
    }

    @Test
    fun fileLifecycleStatusesMapAccurately() {
        assertEquals(FileLifecycleStatus.CREATING, ProjectFileRecord("a.gd", "CREATING", 0, 0).lifecycleStatus)
        assertEquals(FileLifecycleStatus.WRITING, ProjectFileRecord("a.gd", "WRITING", 0, 0).lifecycleStatus)
        assertEquals(FileLifecycleStatus.MODIFYING, ProjectFileRecord("a.gd", "MODIFYING", 0, 0).lifecycleStatus)
        assertEquals(FileLifecycleStatus.ERROR, ProjectFileRecord("a.gd", "ERROR", 0, 0).lifecycleStatus)
        assertEquals(FileLifecycleStatus.COMPLETED, ProjectFileRecord("a.gd", "COMPLETED", 12, 0).lifecycleStatus)
    }
}
