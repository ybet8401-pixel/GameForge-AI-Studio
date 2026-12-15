package com.gameforge.studio

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.gameforge.studio.ui.GameForgeApp
import com.gameforge.studio.ui.theme.GameForgeTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            GameForgeTheme {
                GameForgeApp(applicationContext)
            }
        }
    }
}
