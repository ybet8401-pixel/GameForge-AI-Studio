package com.gameforge.studio.ui

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.gameforge.studio.core.*
import com.gameforge.studio.data.*
import com.gameforge.studio.ui.theme.*
import kotlinx.coroutines.launch
import java.io.File

object StudioRoutes {
    const val WELCOME = "welcome"
    const val DOWNLOAD_MODEL = "download_model"
    const val ENGINE_SELECTION = "engine_selection"
    const val ENVIRONMENT_SETUP = "environment_setup"
    const val GAME_STUDIO = "game_studio"
    const val PROJECT_EXPLORER = "project_explorer"
    const val LIVE_PROGRESS = "live_progress"
    const val GAME_PREVIEW = "game_preview"
    const val BUILD_CONSOLE = "build_console"
    const val APK_DOWNLOAD = "apk_download"
    const val PROJECT_HISTORY = "project_history"
    const val SETTINGS = "settings"
}

@Composable
fun GameForgeApp(appContext: Context) {
    val navController = rememberNavController()
    val scope = rememberCoroutineScope()

    val inferenceEngine = remember { LlamaInferenceEngine() }
    val modelManager = remember { ModelDownloadManager(appContext, inferenceEngine) }
    val engineDiscovery = remember { EngineDiscoveryService() }
    val workspaceManager = remember { GodotWorkspaceManager(appContext) }
    val agent = remember { CodingAgentOrchestrator(inferenceEngine, workspaceManager) }
    val apkPipeline = remember { ApkBuildPipeline(appContext, workspaceManager) }

    val modelState by modelManager.state.collectAsState()
    val agentState by agent.progress.collectAsState()

    var modelSpec by remember { mutableStateOf(AiModelSpec()) }
    var engines by remember { mutableStateOf<List<GameEngineInfo>>(emptyList()) }
    var selectedEngine by remember { mutableStateOf(EngineType.GODOT) }
    var activeProjectId by remember { mutableStateOf("open_world_racer") }
    var gamePrompt by remember {
        mutableStateOf("أنشئ لعبة سيارات ثلاثية الأبعاد واقعية بعالم مفتوح، مع طرق ومدن ومبانٍ وفيزياء سيارات ونظام قيادة واقعي وكاميرات متعددة.")
    }
    var buildLogs by remember { mutableStateOf<List<String>>(emptyList()) }
    var buildArtifact by remember { mutableStateOf<ApkBuildArtifact?>(null) }

    Surface(modifier = Modifier.fillMaxSize(), color = StudioCanvas) {
        NavHost(navController = navController, startDestination = StudioRoutes.WELCOME) {
            // 1. Welcome Screen
            composable(StudioRoutes.WELCOME) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(32.dp),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = "GAMEFORGE AI STUDIO",
                        fontSize = 28.sp,
                        fontWeight = FontWeight.ExtraBold,
                        color = InkPrimary
                    )
                    Spacer(Modifier.height(12.dp))
                    Text(
                        text = "Real AI Game Development Studio for Android",
                        fontSize = 15.sp,
                        color = InkSecondary
                    )
                    Spacer(Modifier.height(36.dp))
                    Button(
                        onClick = { navController.navigate(StudioRoutes.DOWNLOAD_MODEL) },
                        colors = ButtonDefaults.buttonColors(containerColor = ForgeOrange),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth().height(52.dp)
                    ) {
                        Text("DOWNLOAD DEVELOPMENT ENVIRONMENT", fontWeight = FontWeight.Bold)
                    }
                }
            }

            // 2. Download AI Model Screen
            composable(StudioRoutes.DOWNLOAD_MODEL) {
                LaunchedEffect(Unit) {
                    modelManager.fetchOfficialModelMetadata().onSuccess { modelSpec = it }
                }
                Column(modifier = Modifier.fillMaxSize().padding(24.dp)) {
                    Text("Download AI Model", fontSize = 22.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(8.dp))
                    Text("${modelSpec.displayName} · ${modelSpec.license} · ${modelSpec.runtimeEngine}", color = InkSecondary)
                    Spacer(Modifier.height(16.dp))
                    LinearProgressIndicator(
                        progress = { modelState.progress },
                        modifier = Modifier.fillMaxWidth().height(8.dp),
                        color = StudioBlue
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(modelState.status, fontFamily = FontFamily.Monospace, fontSize = 13.sp)
                    modelState.memoryWarning?.let { warn ->
                        Spacer(Modifier.height(12.dp))
                        Text(warn, color = Color(0xFFB45309))
                    }
                    modelState.error?.let { err ->
                        Spacer(Modifier.height(12.dp))
                        Text(err, color = Color(0xFFDC2626))
                    }
                    Spacer(Modifier.height(24.dp))
                    Button(
                        onClick = {
                            scope.launch { modelManager.downloadAndVerifyModel(modelSpec, acknowledgeLowMemoryWarning = modelState.memoryWarning != null) }
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = ForgeOrange)
                    ) {
                        Text(if (modelState.memoryWarning != null) "Acknowledge Warning & Download" else "Download & Verify Model")
                    }
                    Spacer(Modifier.height(12.dp))
                    Button(
                        onClick = { navController.navigate(StudioRoutes.ENGINE_SELECTION) },
                        enabled = modelState.isReady,
                        colors = ButtonDefaults.buttonColors(containerColor = StudioBlue)
                    ) {
                        Text("Continue to Engine Selection")
                    }
                }
            }

            // 3. Engine Selection Screen
            composable(StudioRoutes.ENGINE_SELECTION) {
                LaunchedEffect(Unit) {
                    engineDiscovery.discoverLatestEngines().onSuccess { engines = it }
                }
                Column(modifier = Modifier.fillMaxSize().padding(24.dp)) {
                    Text("Select Game Engine", fontSize = 22.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(16.dp))
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.weight(1f)) {
                        items(engines) { engine ->
                            Card(
                                modifier = Modifier.fillMaxWidth().clickable(enabled = engine.androidEditorSupported) {
                                    selectedEngine = engine.type
                                },
                                colors = CardDefaults.cardColors(containerColor = StudioSurface)
                            ) {
                                Column(Modifier.padding(16.dp)) {
                                    Text("${engine.name} (${engine.stableVersion})", fontWeight = FontWeight.Bold)
                                    Text("Android Editor: ${if (engine.androidEditorSupported) "Supported" else "Desktop/CI Only"}", color = InkSecondary)
                                    Text("Requirements: ${engine.requirements}", fontSize = 12.sp, color = InkSecondary)
                                    engine.honestLimitationNote?.let {
                                        Text(it, fontSize = 12.sp, color = Color(0xFFB45309))
                                    }
                                }
                            }
                        }
                    }
                    Button(
                        onClick = { navController.navigate(StudioRoutes.ENVIRONMENT_SETUP) },
                        colors = ButtonDefaults.buttonColors(containerColor = ForgeOrange),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Setup ${selectedEngine.name} Environment")
                    }
                }
            }

            // 4. Environment Setup Screen
            composable(StudioRoutes.ENVIRONMENT_SETUP) {
                Column(modifier = Modifier.fillMaxSize().padding(24.dp)) {
                    Text("Environment Setup", fontSize = 22.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(12.dp))
                    Text("Workspace directory: ${workspaceManager.getProjectsRoot().absolutePath}", fontFamily = FontFamily.Monospace, fontSize = 12.sp)
                    Spacer(Modifier.height(24.dp))
                    Button(
                        onClick = { navController.navigate(StudioRoutes.GAME_STUDIO) },
                        colors = ButtonDefaults.buttonColors(containerColor = ForgeOrange)
                    ) {
                        Text("Open Game Studio")
                    }
                }
            }

            // 5. Game Studio Screen
            composable(StudioRoutes.GAME_STUDIO) {
                Column(modifier = Modifier.fillMaxSize().padding(24.dp)) {
                    Text("GAMEFORGE AI STUDIO", fontSize = 22.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(16.dp))
                    OutlinedTextField(
                        value = gamePrompt,
                        onValueChange = { gamePrompt = it },
                        label = { Text("Describe your game") },
                        modifier = Modifier.fillMaxWidth().height(160.dp)
                    )
                    Spacer(Modifier.height(16.dp))
                    Button(
                        onClick = {
                            navController.navigate(StudioRoutes.LIVE_PROGRESS)
                            scope.launch { agent.generateProject(activeProjectId, gamePrompt) }
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = ForgeOrange),
                        modifier = Modifier.fillMaxWidth().height(50.dp)
                    ) {
                        Text("GENERATE MY GAME", fontWeight = FontWeight.Bold)
                    }
                    Spacer(Modifier.height(16.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { navController.navigate(StudioRoutes.PROJECT_EXPLORER) }) { Text("Explorer") }
                        OutlinedButton(onClick = { navController.navigate(StudioRoutes.GAME_PREVIEW) }) { Text("Preview") }
                        OutlinedButton(onClick = { navController.navigate(StudioRoutes.BUILD_CONSOLE) }) { Text("Build APK") }
                        OutlinedButton(onClick = { navController.navigate(StudioRoutes.SETTINGS) }) { Text("Settings") }
                    }
                }
            }

            // 6. Project Explorer Screen
            composable(StudioRoutes.PROJECT_EXPLORER) {
                val files = remember(agentState.files) { workspaceManager.listProjectFiles(activeProjectId) }
                var selectedPath by remember { mutableStateOf(files.firstOrNull()?.relativePath ?: "") }
                val fileContent = remember(selectedPath) {
                    if (selectedPath.isNotBlank()) workspaceManager.readProjectFile(activeProjectId, selectedPath) else ""
                }
                Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
                    Text("Project Explorer", fontSize = 20.sp, fontWeight = FontWeight.Bold)
                    LazyColumn(modifier = Modifier.height(180.dp)) {
                        items(files) { file ->
                            Text(
                                text = "${file.relativePath} (${file.sizeBytes} B)",
                                modifier = Modifier.fillMaxWidth().clickable { selectedPath = file.relativePath }.padding(6.dp),
                                fontFamily = FontFamily.Monospace,
                                fontSize = 12.sp
                            )
                        }
                    }
                    HorizontalDivider()
                    Text(fileContent, fontFamily = FontFamily.Monospace, fontSize = 11.sp, modifier = Modifier.padding(top = 8.dp))
                }
            }

            // 7. Live Coding Progress Screen
            composable(StudioRoutes.LIVE_PROGRESS) {
                Column(modifier = Modifier.fillMaxSize().padding(24.dp)) {
                    Text("Live Coding Progress (${agentState.progressPercent}%)", fontSize = 20.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(8.dp))
                    LinearProgressIndicator(progress = { agentState.progressPercent / 100f }, modifier = Modifier.fillMaxWidth(), color = AgentViolet)
                    Spacer(Modifier.height(12.dp))
                    LazyColumn(modifier = Modifier.weight(1f)) {
                        items(agentState.logs) { line ->
                            Text(line, fontFamily = FontFamily.Monospace, fontSize = 12.sp, modifier = Modifier.padding(vertical = 2.dp))
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { navController.navigate(StudioRoutes.PROJECT_EXPLORER) }) { Text("Inspect Files") }
                        Button(onClick = { navController.navigate(StudioRoutes.GAME_PREVIEW) }) { Text("Open Preview") }
                    }
                }
            }

            // 8. Game Preview Screen
            composable(StudioRoutes.GAME_PREVIEW) {
                var launchError by remember { mutableStateOf<String?>(null) }
                Column(modifier = Modifier.fillMaxSize().padding(24.dp)) {
                    Text("Game Preview (Godot Android Runtime)", fontSize = 20.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(12.dp))
                    Button(
                        onClick = {
                            workspaceManager.launchInGodotAndroidRuntime(activeProjectId)
                                .onFailure { launchError = it.message }
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = StudioBlue)
                    ) {
                        Text("Launch in Godot Android Runtime")
                    }
                    launchError?.let {
                        Spacer(Modifier.height(12.dp))
                        Text(it, color = Color(0xFFDC2626))
                    }
                }
            }

            // 9. Build Console Screen
            composable(StudioRoutes.BUILD_CONSOLE) {
                Column(modifier = Modifier.fillMaxSize().padding(24.dp)) {
                    Text("Build Console", fontSize = 20.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(12.dp))
                    Button(
                        onClick = {
                            buildLogs = emptyList()
                            scope.launch {
                                val godotVer = engines.firstOrNull { it.type == EngineType.GODOT }?.stableVersion ?: "latest"
                                apkPipeline.runBuildPreflight(activeProjectId, "GameForge Project", godotVer) { msg ->
                                    buildLogs = buildLogs + msg
                                }.onSuccess {
                                    buildArtifact = it
                                    navController.navigate(StudioRoutes.APK_DOWNLOAD)
                                }.onFailure {
                                    buildLogs = buildLogs + "ERROR: ${it.message}"
                                }
                            }
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = ForgeOrange)
                    ) {
                        Text("BUILD AND DOWNLOAD APK")
                    }
                    Spacer(Modifier.height(12.dp))
                    LazyColumn(modifier = Modifier.weight(1f)) {
                        items(buildLogs) { line -> Text(line, fontFamily = FontFamily.Monospace, fontSize = 12.sp) }
                    }
                }
            }

            // 10. APK Download Screen
            composable(StudioRoutes.APK_DOWNLOAD) {
                Column(modifier = Modifier.fillMaxSize().padding(24.dp)) {
                    Text("APK Download", fontSize = 20.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(12.dp))
                    buildArtifact?.let { artifact ->
                        Text("Game: ${artifact.gameName}")
                        Text("Version: ${artifact.versionName}")
                        Text("ABIs: ${artifact.targetAbis.joinToString(", ")}")
                        Text("Status: ${artifact.statusMessage}", color = InkSecondary)
                        Spacer(Modifier.height(16.dp))
                        if (artifact.apkPath != null) {
                            Button(onClick = { apkPipeline.installVerifiedApk(File(artifact.apkPath)) }) {
                                Text("Install Verified APK")
                            }
                        }
                    }
                }
            }

            // 11. Project History Screen
            composable(StudioRoutes.PROJECT_HISTORY) {
                Column(modifier = Modifier.fillMaxSize().padding(24.dp)) {
                    Text("Project Version History", fontSize = 20.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(8.dp))
                    Text("Snapshots stored under ${workspaceManager.getProjectDir(activeProjectId).absolutePath}/.history", fontFamily = FontFamily.Monospace, fontSize = 12.sp)
                }
            }

            // 12. Settings Screen
            composable(StudioRoutes.SETTINGS) {
                Column(modifier = Modifier.fillMaxSize().padding(24.dp)) {
                    Text("Studio Settings", fontSize = 20.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(8.dp))
                    Text("Device RAM: ${modelManager.getAvailableRamMb()} MB free / ${modelManager.getTotalRamMb()} MB total")
                    Text("Local Model: ${modelSpec.displayName}")
                    Text("Native llama.cpp JNI: ${if (LlamaNativeBridge.isLibraryAvailable()) "Loaded" else "Pending CI Build"}")
                }
            }
        }
    }
}
