package io.github.nanomuse.voice

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.ZipInputStream

/**
 * Free offline voice models: where they come from, where they live on the
 * phone, and how they get there.
 *
 * Two engines, both from VoxSherpa-TTS (GPL-3.0, CodeBySonu95) via the
 * Sherpa-ONNX runtime:
 *
 * 1. Kokoro-82M, studio-grade multilingual neural TTS, 53 speakers. One
 *    model covers Hindi and English. Files from the sherpa-onnx release
 *    `csukuangfj/kokoro-multi-lang-v1_0` on HuggingFace: model.onnx
 *    (325,560,556 bytes), tokens.txt (687 bytes) and voices.bin
 *    (28,200,960 bytes). Verified live 2026-12-05.
 * 2. Piper/VITS, fast and light, one voice per language. Files from the
 *    Piper project repo `rhasspy/piper-voices` on HuggingFace: English
 *    Amy (medium, 63.2 MB) and Hindi Pratham (medium, about 60 MB), each
 *    an .onnx model plus its .onnx.json config (which Sherpa-ONNX takes as
 *    the tokens file). Verified live 2026-12-05.
 *
 * Both engines need the espeak-ng phoneme data. It ships inside the APK as
 * `espeak-ng-data.zip` (9.2 MB, the same file VoxSherpa-TTS bundles, GPL-3.0
 * data from the espeak-ng project) and is extracted to the app files dir on
 * first use. The neural models themselves are never bundled: they download
 * once, on first use, into the app files dir, and synthesis after that
 * needs no internet and no credits.
 *
 * nanoMuse: free offline voice (Kokoro and Piper).
 */
object OfflineTtsModels {

    private const val KOKORO_BASE =
        "https://huggingface.co/csukuangfj/kokoro-multi-lang-v1_0/resolve/main"
    private const val PIPER_BASE =
        "https://huggingface.co/rhasspy/piper-voices/resolve/main"

    const val KOKORO_MODEL_BYTES = 325_560_556L
    const val KOKORO_VOICES_BYTES = 28_200_960L
    const val KOKORO_TOKENS_BYTES = 687L

    data class ModelFile(val url: String, val fileName: String, val expectedBytes: Long) {
        /** Exact size known: the file counts as present only at full size. */
        fun isPresent(dir: File): Boolean {
            val f = File(dir, fileName)
            return if (expectedBytes > 0) {
                f.exists() && f.length() == expectedBytes
            } else {
                f.exists() && f.length() > 0
            }
        }
    }

    fun kokoroFiles(): List<ModelFile> = listOf(
        ModelFile("$KOKORO_BASE/model.onnx", "model.onnx", KOKORO_MODEL_BYTES),
        ModelFile("$KOKORO_BASE/tokens.txt", "tokens.txt", KOKORO_TOKENS_BYTES),
        ModelFile("$KOKORO_BASE/voices.bin", "voices.bin", KOKORO_VOICES_BYTES),
    )

    fun piperFiles(language: String): List<ModelFile> = when (language) {
        "hi" -> listOf(
            ModelFile(
                "$PIPER_BASE/hi/hi_IN/pratham/medium/hi_IN-pratham-medium.onnx",
                "hi_IN-pratham-medium.onnx",
                -1,
            ),
            ModelFile(
                "$PIPER_BASE/hi/hi_IN/pratham/medium/hi_IN-pratham-medium.onnx.json",
                "hi_IN-pratham-medium.onnx.json",
                -1,
            ),
        )
        else -> listOf(
            ModelFile(
                "$PIPER_BASE/en/en_US/amy/medium/en_US-amy-medium.onnx",
                "en_US-amy-medium.onnx",
                -1,
            ),
            ModelFile(
                "$PIPER_BASE/en/en_US/amy/medium/en_US-amy-medium.onnx.json",
                "en_US-amy-medium.onnx.json",
                -1,
            ),
        )
    }

    fun modelsDir(context: Context): File = File(context.filesDir, "offline-tts")
    fun kokoroDir(context: Context): File = File(modelsDir(context), "kokoro")
    fun piperDir(context: Context, language: String): File =
        File(modelsDir(context), "piper-$language")
    fun espeakDir(context: Context): File = File(modelsDir(context), "espeak-ng-data")

    fun isKokoroReady(context: Context): Boolean {
        val dir = kokoroDir(context)
        return kokoroFiles().all { it.isPresent(dir) }
    }

    fun isPiperReady(context: Context, language: String): Boolean {
        val dir = piperDir(context, language)
        return piperFiles(language).all { it.isPresent(dir) }
    }

    fun missingKokoro(context: Context): List<ModelFile> {
        val dir = kokoroDir(context)
        return kokoroFiles().filter { !it.isPresent(dir) }
    }

    fun missingPiper(context: Context, language: String): List<ModelFile> {
        val dir = piperDir(context, language)
        return piperFiles(language).filter { !it.isPresent(dir) }
    }

    /** Total bytes still to fetch for the given files (unknown sizes count as 0). */
    fun missingBytes(files: List<ModelFile>): Long =
        files.sumOf { if (it.expectedBytes > 0) it.expectedBytes else 0L }

    /** One line the agent can show the person: what is installed and what is not. */
    fun installedSummary(context: Context): String {
        val kokoro = if (isKokoroReady(context)) "ready" else "not downloaded"
        val piperEn = if (isPiperReady(context, "en")) "ready" else "not downloaded"
        val piperHi = if (isPiperReady(context, "hi")) "ready" else "not downloaded"
        return "Kokoro (Hindi and English): $kokoro. Piper English (Amy): $piperEn. Piper Hindi (Pratham): $piperHi."
    }

    /**
     * Extract the bundled espeak-ng phoneme data to the app files dir.
     * Runs once; afterwards the presence of `phontab` means it is done.
     * Returns the data dir, or null when extraction failed. Zip entries are
     * checked against the destination so a crafted archive cannot escape it.
     */
    fun ensureEspeakData(context: Context): File? {
        val destDir = espeakDir(context)
        val phontab = File(destDir, "phontab")
        if (phontab.exists() && phontab.length() > 0) return destDir
        destDir.mkdirs()
        try {
            context.assets.open("espeak-ng-data.zip").use { input ->
                ZipInputStream(input).use { zip ->
                    val buffer = ByteArray(32768)
                    var entry = zip.nextEntry
                    while (entry != null) {
                        val out = File(destDir, entry.name)
                        val canonicalDest = destDir.canonicalPath
                        if (!out.canonicalPath.startsWith(canonicalDest)) {
                            zip.closeEntry()
                            entry = zip.nextEntry
                            continue
                        }
                        if (entry.isDirectory) {
                            out.mkdirs()
                        } else {
                            out.parentFile?.mkdirs()
                            FileOutputStream(out).use { fos ->
                                var len = zip.read(buffer)
                                while (len > 0) {
                                    fos.write(buffer, 0, len)
                                    len = zip.read(buffer)
                                }
                            }
                        }
                        zip.closeEntry()
                        entry = zip.nextEntry
                    }
                }
            }
        } catch (_: Exception) {
            return null
        }
        // The archive nests its files one level deep; take the inner dir when present.
        val nested = File(destDir, "espeak-ng-data")
        return if (File(nested, "phontab").exists()) nested else destDir
    }

    /**
     * Download the given files into [dir], resuming nothing: a partial file
     * is deleted and fetched whole, then renamed into place only when its
     * size matches (when the size is known). Follows HuggingFace redirects.
     * Reports downloaded and total bytes through [onProgress]. Must be called
     * off the main thread. Returns an error string, or null on success.
     */
    suspend fun downloadFiles(
        dir: File,
        files: List<ModelFile>,
        onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit,
    ): String? = withContext(Dispatchers.IO) {
        dir.mkdirs()
        val total = files.sumOf { if (it.expectedBytes > 0) it.expectedBytes else 0L }
        var downloaded = 0L
        for (file in files) {
            val dest = File(dir, file.fileName)
            val temp = File(dir, file.fileName + ".part")
            try {
                runCatching { temp.delete() }
                val connection = URL(file.url).openConnection() as HttpURLConnection
                connection.instanceFollowRedirects = true
                connection.connectTimeout = 30_000
                connection.readTimeout = 120_000
                connection.setRequestProperty("User-Agent", "nanoMuse offline-tts")
                connection.connect()
                if (connection.responseCode !in 200..299) {
                    return@withContext "Download failed for ${file.fileName}: HTTP ${connection.responseCode}"
                }
                val contentLength = connection.contentLengthLong.takeIf { it > 0 }
                    ?: file.expectedBytes.takeIf { it > 0 }
                    ?: -1L
                connection.inputStream.use { input ->
                    FileOutputStream(temp).use { output ->
                        val buffer = ByteArray(65536)
                        var read = input.read(buffer)
                        var written = 0L
                        while (read > 0) {
                            output.write(buffer, 0, read)
                            written += read
                            downloaded += read
                            onProgress(downloaded, total)
                            read = input.read(buffer)
                        }
                        if (contentLength > 0 && written != contentLength) {
                            return@withContext "Download failed for ${file.fileName}: got $written bytes, expected $contentLength"
                        }
                    }
                }
                if (!temp.renameTo(dest)) {
                    return@withContext "Download failed for ${file.fileName}: could not save the file"
                }
            } catch (e: Exception) {
                runCatching { temp.delete() }
                return@withContext "Download failed for ${file.fileName}: ${e.message ?: e.javaClass.simpleName}"
            }
        }
        null
    }
}
