package com.gameforge.studio.core

import android.content.Context
import android.net.Uri
import com.gameforge.studio.data.AssetMetadataRecord
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.security.MessageDigest

/**
 * Real Godot 4 Asset Pipeline Manager.
 * Supports GLB, glTF, PNG, JPG, WAV, OGG, and SVG with binary header verification,
 * SHA-256 integrity tracking, license recording, PBR StandardMaterial3D (.tres) creation,
 * and Android Storage Access Framework (ContentResolver) import.
 * Never fabricates download links or claims a 3D model exists without a verified file on disk.
 */
class AssetManager(private val workspaceManager: WorkspaceManager? = null) {
    private val json = Json { prettyPrint = true; ignoreUnknownKeys = true }

    fun importAssetFromUri(
        context: Context,
        projectId: String,
        uri: Uri,
        displayName: String,
        license: String = "User-Provided / Verified Local Asset"
    ): Result<AssetMetadataRecord> = runCatching {
        val ws = workspaceManager ?: error("WorkspaceManager is required for URI import.")
        val projectRoot = ws.getProjectDir(projectId, createIfMissing = true)
        val inputBytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            ?: error("Unable to read asset stream from URI: $uri")
        importAssetBytes(projectRoot, displayName, inputBytes, license).getOrThrow()
    }

    fun importAssetFile(
        projectRoot: File,
        sourceFile: File,
        license: String = "Local Licensed Asset"
    ): Result<AssetMetadataRecord> = runCatching {
        require(sourceFile.exists() && sourceFile.isFile) { "Source asset file does not exist: ${sourceFile.absolutePath}" }
        importAssetBytes(projectRoot, sourceFile.name, sourceFile.readBytes(), license).getOrThrow()
    }

    fun importAssetBytes(
        projectRoot: File,
        filename: String,
        bytes: ByteArray,
        license: String = "CC0 / Local Verified Asset"
    ): Result<AssetMetadataRecord> = runCatching {
        val cleanName = filename.trim().replace(Regex("[^A-Za-z0-9._-]"), "_")
        require(cleanName.contains('.')) { "Asset filename must include a valid extension: $filename" }
        val ext = cleanName.substringAfterLast('.').lowercase()
        require(ext in SUPPORTED_FORMATS) {
            "Unsupported asset format '.$ext'. Supported Godot formats: ${SUPPORTED_FORMATS.joinToString(", ")}"
        }
        require(bytes.isNotEmpty()) { "Asset file '$cleanName' is empty (0 bytes)." }
        require(bytes.size <= MAX_ASSET_BYTES) {
            "Asset '$cleanName' (${bytes.size / (1024 * 1024)} MB) exceeds mobile budget (${MAX_ASSET_BYTES / (1024 * 1024)} MB)."
        }

        val validationError = validateAssetHeader(ext, bytes)
        require(validationError == null) { validationError ?: "Invalid asset header" }

        val category = categoryForExtension(ext)
        val relativePath = "assets/$category/$cleanName"
        val destFile = File(projectRoot, relativePath)
        destFile.parentFile?.mkdirs()
        destFile.writeBytes(bytes)

        val record = AssetMetadataRecord(
            relativePath = relativePath,
            format = ext.uppercase(),
            category = category,
            sizeBytes = destFile.length(),
            sha256 = sha256Hex(bytes),
            license = license.trim().ifBlank { "Unspecified — Verify Before Distribution" },
            verified = true,
            importedAtEpochMs = System.currentTimeMillis()
        )
        upsertManifestRecord(projectRoot, record)
        record
    }

    /**
     * Creates a real Godot 4 PBR StandardMaterial3D (.tres) resource.
     * Rejects any albedo/normal texture res:// path that does not actually exist inside the project.
     */
    fun createPbrMaterial(
        projectRoot: File,
        materialName: String,
        albedoHex: String = "#7A8494",
        roughness: Float = 0.65f,
        metallic: Float = 0.1f,
        albedoTextureResPath: String? = null,
        normalTextureResPath: String? = null
    ): Result<File> = runCatching {
        val safeName = materialName.trim()
            .replace(Regex("[^A-Za-z0-9_-]"), "_")
            .ifBlank { "pbr_material" }
        val cleanHex = albedoHex.trim().removePrefix("#").takeIf { it.length == 6 && it.all { c -> c in "0123456789abcdefABCDEF" } }
            ?: "7A8494"

        val r = cleanHex.substring(0, 2).toInt(16) / 255f
        val g = cleanHex.substring(2, 4).toInt(16) / 255f
        val b = cleanHex.substring(4, 6).toInt(16) / 255f

        val extResources = mutableListOf<String>()
        val properties = mutableListOf<String>()
        var loadSteps = 1

        if (!albedoTextureResPath.isNullOrBlank()) {
            val rel = albedoTextureResPath.removePrefix("res://")
            require(File(projectRoot, rel).isFile) {
                "Cannot bind albedo texture '$albedoTextureResPath': file does not exist in project."
            }
            loadSteps++
            extResources.add("""[ext_resource type="Texture2D" path="res://$rel" id="1_albedo"]""")
            properties.add("""albedo_texture = ExtResource("1_albedo")""")
        }

        if (!normalTextureResPath.isNullOrBlank()) {
            val rel = normalTextureResPath.removePrefix("res://")
            require(File(projectRoot, rel).isFile) {
                "Cannot bind normal map '$normalTextureResPath': file does not exist in project."
            }
            loadSteps++
            extResources.add("""[ext_resource type="Texture2D" path="res://$rel" id="2_normal"]""")
            properties.add("normal_enabled = true")
            properties.add("""normal_texture = ExtResource("2_normal")""")
        }

        val content = buildString {
            append("[gd_resource type=\"StandardMaterial3D\" load_steps=$loadSteps format=3]\n\n")
            extResources.forEach { append(it).append("\n") }
            if (extResources.isNotEmpty()) append("\n")
            append("[resource]\n")
            append("resource_name = \"$safeName\"\n")
            append("albedo_color = Color(${java.lang.String.format(java.util.Locale.US, "%.3f", r)}, ${java.lang.String.format(java.util.Locale.US, "%.3f", g)}, ${java.lang.String.format(java.util.Locale.US, "%.3f", b)}, 1.0)\n")
            append("metallic = ${java.lang.String.format(java.util.Locale.US, "%.2f", metallic.coerceIn(0f, 1f))}\n")
            append("roughness = ${java.lang.String.format(java.util.Locale.US, "%.2f", roughness.coerceIn(0.02f, 1f))}\n")
            properties.forEach { append(it).append("\n") }
        }

        val target = File(projectRoot, "assets/materials/$safeName.tres")
        target.parentFile?.mkdirs()
        target.writeText(content, Charsets.UTF_8)
        target
    }

    fun listVerifiedAssets(projectRoot: File): List<AssetMetadataRecord> {
        val manifest = File(projectRoot, MANIFEST_RELATIVE_PATH)
        if (!manifest.exists()) return emptyList()
        return runCatching {
            json.decodeFromString<List<AssetMetadataRecord>>(manifest.readText(Charsets.UTF_8))
                .filter { File(projectRoot, it.relativePath).isFile }
        }.getOrDefault(emptyList())
    }

    private fun upsertManifestRecord(projectRoot: File, record: AssetMetadataRecord) {
        val manifest = File(projectRoot, MANIFEST_RELATIVE_PATH)
        manifest.parentFile?.mkdirs()
        val updated = listVerifiedAssets(projectRoot).filterNot { it.relativePath == record.relativePath } + record
        manifest.writeText(json.encodeToString(updated), Charsets.UTF_8)
    }

    companion object {
        const val MANIFEST_RELATIVE_PATH = "assets/asset_manifest.json"
        const val MAX_ASSET_BYTES = 64 * 1024 * 1024 // 64 MB mobile asset safety cap
        val SUPPORTED_FORMATS = setOf("glb", "gltf", "png", "jpg", "jpeg", "wav", "ogg", "svg")

        fun categoryForExtension(ext: String): String = when (ext.lowercase()) {
            "glb", "gltf" -> "models"
            "png", "jpg", "jpeg", "svg" -> "textures"
            "wav", "ogg" -> "audio"
            else -> "misc"
        }

        fun validateAssetHeader(ext: String, bytes: ByteArray): String? {
            return when (ext.lowercase()) {
                "glb" -> {
                    if (bytes.size < 12 ||
                        bytes[0] != 0x67.toByte() || bytes[1] != 0x6C.toByte() ||
                        bytes[2] != 0x54.toByte() || bytes[3] != 0x46.toByte()
                    ) "Invalid GLB file: missing 'glTF' binary magic header." else null
                }
                "gltf" -> {
                    val text = bytes.toString(Charsets.UTF_8).trim()
                    if (!text.startsWith("{") || !text.contains("\"asset\"")) {
                        "Invalid glTF JSON: missing root object or 'asset' section."
                    } else null
                }
                "png" -> {
                    val sig = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
                    if (bytes.size < 8 || !sig.indices.all { bytes[it] == sig[it] }) {
                        "Invalid PNG file: corrupted PNG magic signature."
                    } else null
                }
                "jpg", "jpeg" -> {
                    if (bytes.size < 3 ||
                        bytes[0] != 0xFF.toByte() || bytes[1] != 0xD8.toByte() || bytes[2] != 0xFF.toByte()
                    ) "Invalid JPEG file: missing SOI header." else null
                }
                "wav" -> {
                    val riff = bytes.size >= 12 &&
                        bytes[0] == 'R'.code.toByte() && bytes[1] == 'I'.code.toByte() &&
                        bytes[2] == 'F'.code.toByte() && bytes[3] == 'F'.code.toByte() &&
                        bytes[8] == 'W'.code.toByte() && bytes[9] == 'A'.code.toByte() &&
                        bytes[10] == 'V'.code.toByte() && bytes[11] == 'E'.code.toByte()
                    if (!riff) "Invalid WAV file: missing RIFF/WAVE header." else null
                }
                "ogg" -> {
                    val ogg = bytes.size >= 4 &&
                        bytes[0] == 'O'.code.toByte() && bytes[1] == 'g'.code.toByte() &&
                        bytes[2] == 'g'.code.toByte() && bytes[3] == 'S'.code.toByte()
                    if (!ogg) "Invalid OGG file: missing OggS capture pattern." else null
                }
                "svg" -> {
                    val text = bytes.toString(Charsets.UTF_8)
                    if (!text.contains("<svg", ignoreCase = true)) {
                        "Invalid SVG file: missing <svg> root tag."
                    } else null
                }
                else -> "Unsupported format: $ext"
            }
        }

        fun sha256Hex(bytes: ByteArray): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
            return digest.joinToString("") { "%02x".format(it) }
        }
    }
}
