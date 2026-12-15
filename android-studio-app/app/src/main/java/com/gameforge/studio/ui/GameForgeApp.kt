package com.gameforge.studio.ui

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import com.gameforge.studio.ui.navigation.AppNavigation
import com.gameforge.studio.ui.state.StudioViewModel
import com.gameforge.studio.ui.theme.GameForgeTheme

@Composable
fun GameForgeApp(appContext: Context) {
    val viewModel = remember { StudioViewModel(appContext) }
    val ui by viewModel.uiState.collectAsState()

    GameForgeTheme(themeMode = ui.themeMode) {
        AppNavigation(viewModel = viewModel)
    }
}
