package com.gameforge.studio.ui.navigation

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.gameforge.studio.data.StudioTab
import com.gameforge.studio.ui.screens.*
import com.gameforge.studio.ui.state.StudioViewModel
import com.gameforge.studio.ui.theme.computeLayoutMetrics

object DetailRoutes {
    const val PROJECT_EXPLORER = "project_explorer"
    const val CODE_EDITOR = "code_editor"
    const val LIVE_MONITOR = "live_monitor"
    const val GAME_PREVIEW = "game_preview"
    const val BUILD_CONSOLE = "build_console"
    const val PROJECT_HISTORY = "project_history"
}

private fun StudioTab.icon(): ImageVector = when (this) {
    StudioTab.HOME -> Icons.Rounded.Home
    StudioTab.PROJECTS -> Icons.Rounded.Folder
    StudioTab.AI_STUDIO -> Icons.Rounded.AutoAwesome
    StudioTab.ENGINES -> Icons.Rounded.SportsEsports
    StudioTab.SETTINGS -> Icons.Rounded.Settings
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppNavigation(viewModel: StudioViewModel) {
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route ?: StudioTab.HOME.route
    val ui by viewModel.uiState.collectAsState()

    val snackbarHostState = remember { SnackbarHostState() }
    var showCreateProjectDialog by remember { mutableStateOf(false) }

    LaunchedEffect(ui.bannerMessage) {
        val msg = ui.bannerMessage
        if (!msg.isNullOrBlank()) {
            snackbarHostState.showSnackbar(msg)
            viewModel.clearBanner()
        }
    }

    val isTopLevel = StudioTab.entries.any { it.route == currentRoute }

    fun navigateToTab(tab: StudioTab) {
        navController.navigate(tab.route) {
            popUpTo(navController.graph.findStartDestination().id) {
                saveState = true
            }
            launchSingleTop = true
            restoreState = true
        }
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .windowInsetsPadding(WindowInsets.displayCutout)
    ) {
        val layout = computeLayoutMetrics(maxWidth)

        Scaffold(
            snackbarHost = { SnackbarHost(snackbarHostState) },
            containerColor = MaterialTheme.colorScheme.background,
            topBar = {
                if (!isTopLevel) {
                    TopAppBar(
                        title = {
                            Text(
                                text = when (currentRoute) {
                                    DetailRoutes.PROJECT_EXPLORER -> "Project Explorer"
                                    DetailRoutes.CODE_EDITOR -> "Code Editor"
                                    DetailRoutes.LIVE_MONITOR -> "Live Development Monitor"
                                    DetailRoutes.GAME_PREVIEW -> "Real Game Preview"
                                    DetailRoutes.BUILD_CONSOLE -> "APK Build Console"
                                    DetailRoutes.PROJECT_HISTORY -> "Version History"
                                    else -> "GAMEFORGE AI STUDIO"
                                },
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        },
                        navigationIcon = {
                            IconButton(onClick = { navController.popBackStack() }) {
                                Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
                            }
                        },
                        colors = TopAppBarDefaults.topAppBarColors(
                            containerColor = MaterialTheme.colorScheme.surface
                        )
                    )
                }
            },
            bottomBar = {
                if (!layout.useNavigationRail) {
                    NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
                        StudioTab.entries.forEach { tab ->
                            val selected = currentRoute == tab.route
                            NavigationBarItem(
                                selected = selected,
                                onClick = { navigateToTab(tab) },
                                icon = { Icon(tab.icon(), contentDescription = tab.label) },
                                label = {
                                    Text(
                                        text = tab.label,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            )
                        }
                    }
                }
            }
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                if (layout.useNavigationRail) {
                    NavigationRail(
                        containerColor = MaterialTheme.colorScheme.surface,
                        modifier = Modifier.fillMaxHeight()
                    ) {
                        Spacer(Modifier.height(12.dp))
                        StudioTab.entries.forEach { tab ->
                            val selected = currentRoute == tab.route
                            NavigationRailItem(
                                selected = selected,
                                onClick = { navigateToTab(tab) },
                                icon = { Icon(tab.icon(), contentDescription = tab.label) },
                                label = { Text(tab.label, maxLines = 1) }
                            )
                        }
                    }
                    VerticalDivider()
                }

                NavHost(
                    navController = navController,
                    startDestination = StudioTab.HOME.route,
                    modifier = Modifier.weight(1f).fillMaxHeight()
                ) {
                    composable(StudioTab.HOME.route) {
                        DashboardScreen(
                            viewModel = viewModel,
                            layout = layout,
                            onNavigateTab = ::navigateToTab,
                            onOpenRoute = { route -> navController.navigate(route) },
                            onCreateProjectClick = { showCreateProjectDialog = true }
                        )
                    }
                    composable(StudioTab.PROJECTS.route) {
                        ProjectsScreen(
                            viewModel = viewModel,
                            layout = layout,
                            onNavigateTab = ::navigateToTab,
                            onOpenRoute = { route -> navController.navigate(route) },
                            onCreateProjectClick = { showCreateProjectDialog = true }
                        )
                    }
                    composable(StudioTab.AI_STUDIO.route) {
                        AIStudioScreen(
                            viewModel = viewModel,
                            layout = layout,
                            onNavigateTab = ::navigateToTab,
                            onOpenRoute = { route -> navController.navigate(route) }
                        )
                    }
                    composable(StudioTab.ENGINES.route) {
                        EnginesScreen(
                            viewModel = viewModel,
                            layout = layout
                        )
                    }
                    composable(StudioTab.SETTINGS.route) {
                        SettingsScreen(
                            viewModel = viewModel,
                            layout = layout
                        )
                    }
                    composable(DetailRoutes.PROJECT_EXPLORER) {
                        ProjectExplorerScreen(
                            viewModel = viewModel,
                            layout = layout,
                            onOpenCodeEditor = { navController.navigate(DetailRoutes.CODE_EDITOR) }
                        )
                    }
                    composable(DetailRoutes.CODE_EDITOR) {
                        CodeEditorScreen(
                            viewModel = viewModel,
                            layout = layout,
                            onOpenExplorer = { navController.navigate(DetailRoutes.PROJECT_EXPLORER) }
                        )
                    }
                    composable(DetailRoutes.LIVE_MONITOR) {
                        LiveMonitorScreen(
                            viewModel = viewModel,
                            layout = layout,
                            onOpenExplorer = { navController.navigate(DetailRoutes.PROJECT_EXPLORER) },
                            onOpenPreview = { navController.navigate(DetailRoutes.GAME_PREVIEW) }
                        )
                    }
                    composable(DetailRoutes.GAME_PREVIEW) {
                        GamePreviewScreen(
                            viewModel = viewModel,
                            layout = layout,
                            onNavigateTab = ::navigateToTab
                        )
                    }
                    composable(DetailRoutes.BUILD_CONSOLE) {
                        BuildConsoleScreen(
                            viewModel = viewModel,
                            layout = layout,
                            onNavigateTab = ::navigateToTab
                        )
                    }
                    composable(DetailRoutes.PROJECT_HISTORY) {
                        ProjectHistoryScreen(
                            viewModel = viewModel,
                            layout = layout
                        )
                    }
                }
            }
        }
    }

    if (showCreateProjectDialog) {
        CreateProjectDialog(
            onDismiss = { showCreateProjectDialog = false },
            onConfirm = { name, genre, description ->
                viewModel.createNewProject(name, genre, description)
            }
        )
    }
}
