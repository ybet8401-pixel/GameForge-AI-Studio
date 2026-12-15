# GAMEFORGE AI STUDIO — Android (Kotlin + Jetpack Compose)

Native Android Studio project implementing GAMEFORGE AI STUDIO with:
- **Jetpack Compose + Material 3** light futuristic UI (12 screens).
- **Resumable GGUF AI Model Downloader** (`Qwen/Qwen2.5-Coder-3B-Instruct-GGUF`, Apache-2.0) with device RAM guard, SHA-256 verification, and real inference verification via `llama.cpp` Android NDK JNI.
- **Dynamic Engine Discovery** querying GitHub Releases API for the latest stable Godot Android Editor and matching Export Templates, plus honest compatibility reporting for Unity & Unreal Engine.
- **7-Stage Local Coding Agent** writing real Godot 4 files (`project.godot`, `scenes/`, `scripts/`, `shaders/`, `UI/`, `tests/`, `export_presets.cfg`) to local persistent storage with Version History snapshots.
- **GitHub Actions CI APK Build** (`.github/workflows/build-android-apk.yml`) compiling `llama.cpp` JNI, running JUnit tests, assembling the APK, verifying SHA-256 integrity, and uploading the APK artifact.

## Building on GitHub Actions
Push this repository to GitHub. The workflow clones pinned `llama.cpp`, runs `gradle testDebugUnitTest` and `gradle assembleDebug`, and uploads `gameforge-ai-studio-android-apk`.
For signed release builds, configure GitHub Secrets (`KEYSTORE_FILE`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD`) — never commit keystores or API keys.
