package com.gameforge.studio

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.os.Process
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import org.godotengine.godot.GodotActivity

/**
 * True In-App Embedded Godot 4.8.0 Runtime Preview Activity.
 * Runs inside GAMEFORGE AI STUDIO itself (in isolated process :godot_preview so stopping or
 * reloading a game cleanly resets the native Godot engine without killing MainActivity or
 * unloading the local llama.cpp AI model).
 */
class GodotRuntimePreviewActivity : GodotActivity() {
    private var statusTextView: TextView? = null
    private var overlayBar: LinearLayout? = null
    private var isFullscreen: Boolean = false
    private var projectPath: String = ""
    private var projectTitle: String = "Game Preview"

    protected override fun shouldSanitizeLaunchIntent(): Boolean = false

    override fun onCreate(savedInstanceState: Bundle?) {
        projectPath = intent.getStringExtra(EXTRA_PROJECT_PATH).orEmpty()
        projectTitle = intent.getStringExtra(EXTRA_PROJECT_TITLE).orEmpty().ifBlank { "Godot 4.8 Preview" }

        // Ensure GodotActivity receives real --path CLI args to boot the user's project.godot directly
        if (intent.getStringArrayExtra(GodotActivity.EXTRA_COMMAND_LINE_PARAMS) == null && projectPath.isNotBlank()) {
            intent.putExtra(
                GodotActivity.EXTRA_COMMAND_LINE_PARAMS,
                arrayOf("--path", projectPath, "--rendering-driver", "opengl3")
            )
        }

        super.onCreate(savedInstanceState)
        attachStudioControlOverlay()
    }

    override fun onGodotSetupCompleted() {
        super.onGodotSetupCompleted()
        runOnUiThread {
            statusTextView?.text = "$projectTitle · Godot 4.8.0 Initialized"
        }
    }

    override fun onGodotMainLoopStarted() {
        super.onGodotMainLoopStarted()
        runOnUiThread {
            statusTextView?.text = "$projectTitle · Live 3D/2D Runtime Active"
        }
    }

    private fun attachStudioControlOverlay() {
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Color.argb(210, 15, 23, 42))
            setPadding(24, 28, 24, 16)
        }

        val titleView = TextView(this).apply {
            text = "$projectTitle · Starting Godot 4.8.0..."
            setTextColor(Color.WHITE)
            textSize = 13f
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        statusTextView = titleView

        val restartBtn = Button(this).apply {
            text = "Restart"
            textSize = 11f
            setOnClickListener {
                val relaunch = createIntent(this@GodotRuntimePreviewActivity, projectPath, projectTitle)
                triggerRebirth(null, relaunch)
            }
        }

        val fullBtn = Button(this).apply {
            text = "Full"
            textSize = 11f
            setOnClickListener { toggleFullscreenOverlay() }
        }

        val stopBtn = Button(this).apply {
            text = "Stop"
            textSize = 11f
            setBackgroundColor(Color.rgb(234, 88, 12))
            setTextColor(Color.WHITE)
            setOnClickListener {
                finish()
                Process.killProcess(Process.myPid())
            }
        }

        bar.addView(titleView)
        bar.addView(restartBtn)
        bar.addView(fullBtn)
        bar.addView(stopBtn)
        overlayBar = bar

        val params = FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.WRAP_CONTENT,
            Gravity.TOP
        )
        addContentView(bar, params)
    }

    private fun toggleFullscreenOverlay() {
        isFullscreen = !isFullscreen
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        if (isFullscreen) {
            controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(WindowInsetsCompat.Type.systemBars())
            overlayBar?.alpha = 0.45f
        } else {
            controller.show(WindowInsetsCompat.Type.systemBars())
            overlayBar?.alpha = 1.0f
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        if (isFinishing) {
            // Cleanly release Godot static native runtime in isolated :godot_preview process
            Process.killProcess(Process.myPid())
        }
    }

    companion object {
        const val EXTRA_PROJECT_PATH = "com.gameforge.studio.EXTRA_PROJECT_PATH"
        const val EXTRA_PROJECT_TITLE = "com.gameforge.studio.EXTRA_PROJECT_TITLE"

        fun createIntent(context: Context, projectDirPath: String, projectTitle: String): Intent {
            return Intent(context, GodotRuntimePreviewActivity::class.java).apply {
                putExtra(EXTRA_PROJECT_PATH, projectDirPath)
                putExtra(EXTRA_PROJECT_TITLE, projectTitle)
                putExtra(
                    GodotActivity.EXTRA_COMMAND_LINE_PARAMS,
                    arrayOf("--path", projectDirPath, "--rendering-driver", "opengl3")
                )
            }
        }
    }
}
