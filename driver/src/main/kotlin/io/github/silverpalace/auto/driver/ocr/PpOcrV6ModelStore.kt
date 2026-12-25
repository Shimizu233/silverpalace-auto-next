package io.github.silverpalace.auto.driver.ocr

import android.content.Context
import android.content.res.AssetManager
import java.io.File
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest

/**
 * Verifies and provisions bundled PP-OCRv6 small ONNX assets into `filesDir/models/ppocrv6/`.
 *
 * Extracting to regular files lets ONNX Runtime open sessions by path (`createSession(String)`)
 * instead of buffering model bytes on the JVM heap.
 */
object PpOcrV6ModelStore {
    const val ASSET_DIR = "models/ppocrv6"
    const val FILES_SUBDIR = "models/ppocrv6"
    const val MANIFEST_FILE = ".bundle_manifest"

    data class ModelSpec(
        val fileName: String,
        val expectedBytes: Long,
        val sha256: String,
    )

    enum class Status {
        READY_EXTRACTED,
        READY_BUNDLED,
        MISSING,
    }

    val DEFAULT_SPECS: List<ModelSpec> = listOf(
        ModelSpec(
            fileName = PpOcrV6Engine.DET_FILE,
            expectedBytes = 9_880_512L,
            sha256 = "d73e0058b7a8086bbd57f3d10b8bcd4ff95363f67e06e2762b5e814fe9c9410e",
        ),
        ModelSpec(
            fileName = PpOcrV6Engine.REC_FILE,
            expectedBytes = 21_159_378L,
            sha256 = "5435fd747c9e0efe15a96d0b378d5bd157e9492ed8fd80edf08f30d02fa24634",
        ),
        ModelSpec(
            fileName = PpOcrV6Engine.DICT_FILE,
            expectedBytes = 74_947L,
            sha256 = "b5f2bfe2bdd9448429e3e82b51c789775d9b42f2403d082b00662eb77e401c5d",
        ),
    )

    fun modelDir(filesDir: File): File = File(filesDir, FILES_SUBDIR)

    fun signature(specs: List<ModelSpec> = DEFAULT_SPECS): String =
        specs.joinToString("\n") { "${it.fileName}:${it.expectedBytes}:${it.sha256}" }

    fun isBundleUpToDate(targetDir: File, specs: List<ModelSpec> = DEFAULT_SPECS): Boolean {
        val manifest = File(targetDir, MANIFEST_FILE)
        if (!manifest.isFile) return false
        val actualSig = runCatching { manifest.readText(Charsets.UTF_8) }.getOrNull() ?: return false
        if (actualSig != signature(specs)) return false
        return specs.all { spec ->
            val file = File(targetDir, spec.fileName)
            file.isFile && file.length() == spec.expectedBytes
        }
    }

    fun hasExtractedFiles(targetDir: File, specs: List<ModelSpec> = DEFAULT_SPECS): Boolean =
        specs.all { spec ->
            val file = File(targetDir, spec.fileName)
            file.isFile && file.length() > 0L
        }

    fun hasBundledAssets(assets: AssetManager, specs: List<ModelSpec> = DEFAULT_SPECS): Boolean {
        val entries = runCatching { assets.list(ASSET_DIR)?.toSet() }.getOrNull() ?: emptySet()
        return specs.all { it.fileName in entries }
    }

    fun status(context: Context): Status {
        val dir = modelDir(context.filesDir)
        return when {
            isBundleUpToDate(dir) -> Status.READY_EXTRACTED
            hasBundledAssets(context.assets) -> Status.READY_BUNDLED
            hasExtractedFiles(dir) -> Status.READY_EXTRACTED
            else -> Status.MISSING
        }
    }

    @Synchronized
    fun ensureReady(
        targetDir: File,
        specs: List<ModelSpec> = DEFAULT_SPECS,
        openAsset: (String) -> InputStream?,
    ): Boolean {
        if (isBundleUpToDate(targetDir, specs)) return true
        if (!targetDir.exists() && !targetDir.mkdirs()) {
            throw IllegalStateException("Failed to create model directory: ${targetDir.absolutePath}")
        }
        val buffer = ByteArray(64 * 1024)
        for (spec in specs) {
            val stream = openAsset("$ASSET_DIR/${spec.fileName}")
                ?: return hasExtractedFiles(targetDir, specs)
            val dest = File(targetDir, spec.fileName)
            val tmp = File(targetDir, "${spec.fileName}.tmp")
            var succeeded = false
            try {
                val digest = MessageDigest.getInstance("SHA-256")
                var bytesCopied = 0L
                stream.use { input ->
                    tmp.outputStream().use { output ->
                        while (true) {
                            val read = input.read(buffer)
                            if (read < 0) break
                            if (read == 0) continue
                            output.write(buffer, 0, read)
                            digest.update(buffer, 0, read)
                            bytesCopied += read
                        }
                    }
                }
                val digestHex = digest.digest().joinToString("") { "%02x".format(it) }
                if (bytesCopied != spec.expectedBytes || digestHex != spec.sha256) {
                    throw IllegalStateException(
                        "PP-OCRv6 asset integrity mismatch for ${spec.fileName}: " +
                            "expected ${spec.expectedBytes}/${spec.sha256}, got $bytesCopied/$digestHex",
                    )
                }
                Files.move(tmp.toPath(), dest.toPath(), StandardCopyOption.REPLACE_EXISTING)
                succeeded = true
            } finally {
                if (!succeeded && tmp.exists()) {
                    tmp.delete()
                }
            }
        }
        val manifest = File(targetDir, MANIFEST_FILE)
        val manifestTmp = File(targetDir, "$MANIFEST_FILE.tmp")
        var manifestWritten = false
        try {
            manifestTmp.writeText(signature(specs), Charsets.UTF_8)
            Files.move(manifestTmp.toPath(), manifest.toPath(), StandardCopyOption.REPLACE_EXISTING)
            manifestWritten = true
        } finally {
            if (!manifestWritten && manifestTmp.exists()) {
                manifestTmp.delete()
            }
        }
        return true
    }

    fun ensureReady(context: Context): File? {
        val dir = modelDir(context.filesDir)
        val ok = ensureReady(dir) { path ->
            runCatching { context.assets.open(path) }.getOrNull()
        }
        return if (ok) dir else null
    }
}
