package io.github.nanomuse.voice

import android.content.Context
import com.openminis.app.data.model.AgentToolDefinition
import com.openminis.app.data.model.AgentToolParam
import com.openminis.app.sandbox.PRootKernel
import com.openminis.app.tools.ToolExecutionResult
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream

/**
 * Agent tool `offline_tts`: speak text with a free voice that lives on the
 * phone. No account, no credits, no internet once the model is downloaded.
 *
 * Two engines, picked by the `voice` argument:
 *
 * - `kokoro` (default): Kokoro-82M, studio-grade, 53 speakers, Hindi and
 *   English from one model. Default speakers are Adam (American English,
 *   male) and Omega (Hindi, male); any Kokoro voice key works through the
 *   `speaker` argument. First use downloads about 354 MB once.
 * - `piper`: fast and light VITS, Amy for English and Pratham for Hindi.
 *   First use downloads about 63 MB once.
 *
 * The first call for an engine whose model is not on the phone yet does
 * NOT start a download on its own: it reports what is missing, how big it
 * is, and that calling again with `download` true fetches it. The model
 * files land in the app files dir and stay there, so later calls need no
 * internet at all. The result is always a real WAV file under the session
 * attachments folder, with its Linux path and duration, ready to use as a
 * voiceover track. When synthesis fails the tool says so; it never returns
 * a fake or silent file.
 *
 * One call is capped at 4,000 characters: a voiceover script is spoken
 * line by line, one call per line, and the lines are mixed afterwards.
 *
 * Registration follows ReadImageTool exactly: [definition] goes into
 * AgentTools.makeAgentTools and [execute] is called from the ChatViewModel
 * tool dispatch, both one line each. [execute] is suspend because model
 * download and synthesis are blocking work.
 *
 * nanoMuse: free offline voice (Kokoro and Piper).
 */
object OfflineTtsTool {
    const val NAME = "offline_tts"

    private const val MAX_CHARS_PER_CALL = 4000
    private const val DEFAULT_SPEED = 1.0f

    fun definition(): AgentToolDefinition = AgentToolDefinition(
        name = NAME,
        description = "Speak text with a free voice that runs on the phone, no account, no credits, no internet once the model is downloaded. " +
            "Use this for voiceovers: call once per line of the script, then mix the returned WAV files over the video. " +
            "Engines: kokoro (default, studio-grade, Hindi and English, 53 speakers) and piper (fast and light, Amy for English, Pratham for Hindi). " +
            "The first use of an engine downloads its model once (Kokoro about 354 MB, Piper about 63 MB); after that synthesis is fully offline. " +
            "Returns a real WAV file path and duration. When the model is not on the phone yet the tool says so and tells you how to download it; it never returns a fake file.",
        parameters = mapOf(
            "tool_title" to AgentToolParam("string", "A concise 5-10 word summary of what this tool call does, shown to the user (e.g. 'Speak the intro line in Hindi'). Use the same language as the user."),
            "text" to AgentToolParam("string", "The text to speak, up to 4,000 characters per call. Split longer scripts into lines and call once per line."),
            "language" to AgentToolParam("string", "Spoken language: 'hi' for Hindi, 'en' for English (default: 'en')."),
            "voice" to AgentToolParam("string", "Engine: 'kokoro' for studio-grade (default) or 'piper' for fast and light."),
            "speaker" to AgentToolParam("string", "Optional. Kokoro voice key, e.g. 'am_adam' (English male), 'af_heart' (English female), 'hm_omega' (Hindi male), 'hf_alpha' (Hindi female). Only used with voice 'kokoro'. Omit it for the default speaker of the language."),
            "speed" to AgentToolParam("number", "Speaking speed, 0.5 to 2.0 (default: 1.0). Above 1.0 speaks faster, below 1.0 slower."),
            "download" to AgentToolParam("boolean", "When true and the model is not on the phone yet, download it now (needs internet, one time only). When false (default) and the model is missing, the tool reports what to download instead of fetching it."),
        ),
        required = listOf("tool_title", "text"),
        propertyOrdering = listOf("tool_title", "text", "language", "voice", "speaker", "speed", "download"),
    )

    suspend fun execute(argsJson: String, sessionId: String? = null, context: Context? = null): ToolExecutionResult {
        return try {
            val args = JSONObject(argsJson)
            val toolTitle = args.optString("tool_title", NAME)
            val text = args.optString("text", "").trim()
            if (text.isBlank()) {
                return ToolExecutionResult("Error: 'text' is required", false, toolTitle = toolTitle)
            }
            if (text.length > MAX_CHARS_PER_CALL) {
                return ToolExecutionResult(
                    "Error: text is ${text.length} characters, the limit is $MAX_CHARS_PER_CALL per call. " +
                        "Split the script into shorter lines and call $NAME once per line.",
                    false,
                    toolTitle = toolTitle,
                )
            }
            val language = when (args.optString("language", "en").trim().lowercase()) {
                "hi", "hin", "hindi" -> "hi"
                else -> "en"
            }
            val voice = when (args.optString("voice", "kokoro").trim().lowercase()) {
                "piper", "vits" -> "piper"
                else -> "kokoro"
            }
            val speed = args.optDouble("speed", DEFAULT_SPEED.toDouble()).toFloat()
                .coerceIn(0.5f, 2.0f)
            val wantDownload = args.optBoolean("download", false)
            val appContext = context?.applicationContext ?: context
                ?: return ToolExecutionResult(
                    "Error: no app context, offline voice cannot run",
                    false,
                    toolTitle = toolTitle,
                )

            val speakerKey = args.optString("speaker", "").trim().lowercase()
                .takeIf { it.isNotEmpty() }
            val speakerId = if (voice == "kokoro") {
                speakerKey?.let { OfflineTtsEngine.KOKORO_VOICES[it] }
                    ?: if (language == "hi") {
                        OfflineTtsEngine.KOKORO_VOICES[OfflineTtsEngine.DEFAULT_HINDI_SPEAKER]!!
                    } else {
                        OfflineTtsEngine.KOKORO_VOICES[OfflineTtsEngine.DEFAULT_ENGLISH_SPEAKER]!!
                    }
            } else {
                0
            }
            if (voice == "kokoro" && speakerKey != null && speakerKey !in OfflineTtsEngine.KOKORO_VOICES) {
                return ToolExecutionResult(
                    "Error: unknown Kokoro speaker '$speakerKey'. " +
                        "English speakers include am_adam, am_fenrir, am_michael, af_heart, af_bella, bf_emma, bm_george. " +
                        "Hindi speakers are hf_alpha, hf_beta, hm_omega, hm_psi.",
                    false,
                    toolTitle = toolTitle,
                )
            }

            // Model present? If not, either fetch it (download=true) or say how.
            val ready = if (voice == "kokoro") {
                OfflineTtsModels.isKokoroReady(appContext)
            } else {
                OfflineTtsModels.isPiperReady(appContext, language)
            }
            if (!ready) {
                val missing = if (voice == "kokoro") {
                    OfflineTtsModels.missingKokoro(appContext)
                } else {
                    OfflineTtsModels.missingPiper(appContext, language)
                }
                val missingMb = OfflineTtsModels.missingBytes(missing)
                val modelName = if (voice == "kokoro") {
                    "Kokoro-82M (Hindi and English)"
                } else if (language == "hi") {
                    "Piper Hindi (Pratham)"
                } else {
                    "Piper English (Amy)"
                }
                if (!wantDownload) {
                    val sizeNote = if (missingMb > 0) {
                        "about ${missingMb / 1_000_000} MB"
                    } else {
                        "about 63 MB"
                    }
                    return ToolExecutionResult(
                        "The $modelName voice model is not on the phone yet. " +
                            "First use downloads $sizeNote once from HuggingFace, then synthesis is fully offline and free. " +
                            "Call $NAME again with the same text and download=true to fetch it now (needs internet for this one download). " +
                            "Installed now: ${OfflineTtsModels.installedSummary(appContext)}",
                        false,
                        toolTitle = toolTitle,
                    )
                }
                val dir = if (voice == "kokoro") {
                    OfflineTtsModels.kokoroDir(appContext)
                } else {
                    OfflineTtsModels.piperDir(appContext, language)
                }
                val startedAt = System.currentTimeMillis()
                var lastReport = 0L
                val error = OfflineTtsModels.downloadFiles(dir, missing) { downloaded, total ->
                    val now = System.currentTimeMillis()
                    if (now - lastReport > 5_000) {
                        lastReport = now
                        val totalNote = if (total > 0) " of ${total / 1_000_000} MB" else ""
                        android.util.Log.i(
                            "OfflineTts",
                            "Downloading $modelName: ${downloaded / 1_000_000} MB$totalNote",
                        )
                    }
                }
                if (error != null) {
                    return ToolExecutionResult(
                        "Error: $error. Check the internet connection and call $NAME again with download=true to retry.",
                        false,
                        toolTitle = toolTitle,
                    )
                }
                val downloadSeconds = (System.currentTimeMillis() - startedAt) / 1000.0
                android.util.Log.i(
                    "OfflineTts",
                    "Downloaded $modelName in ${"%.0f".format(downloadSeconds)}s",
                )
            }

            // Load the engine (reuses the loaded one when it matches).
            val loadResult = if (voice == "kokoro") {
                OfflineTtsEngine.loadKokoro(appContext, language, speakerId)
            } else {
                OfflineTtsEngine.loadPiper(appContext, language)
            }
            if (loadResult != "Success") {
                return ToolExecutionResult(
                    "Error: $loadResult",
                    false,
                    toolTitle = toolTitle,
                )
            }

            val result = OfflineTtsEngine.synthesize(text, speed)
                ?: return ToolExecutionResult(
                    "Error: the voice engine produced no audio for this text. Try shorter text or a different speaker.",
                    false,
                    toolTitle = toolTitle,
                )

            val outDirLinux = "/var/minis/attachments/offline_tts"
            val outDir = (
                if (sessionId != null && context != null) {
                    PRootKernel.resolveSessionHostPath(sessionId, outDirLinux, context)
                } else {
                    null
                }
            ) ?: PRootKernel.resolveHostPath(outDirLinux)
                ?: return ToolExecutionResult(
                    "Error: Cannot resolve the attachments folder for saving the voice file",
                    false,
                    toolTitle = toolTitle,
                )
            if (!outDir.mkdirs() && !outDir.isDirectory) {
                return ToolExecutionResult(
                    "Error: Cannot create the voice folder",
                    false,
                    toolTitle = toolTitle,
                )
            }
            val stem = sanitizeStem(text)
            val name = "tts_${stem}_${System.currentTimeMillis()}.wav"
            val outFile = File(outDir, name)
            runCatching {
                FileOutputStream(outFile).use { it.write(result.wavBytes) }
            }.onFailure {
                runCatching { outFile.delete() }
                return ToolExecutionResult(
                    "Error: Could not save the voice file: ${it.message}",
                    false,
                    toolTitle = toolTitle,
                )
            }
            if (!outFile.exists() || outFile.length() == 0L) {
                return ToolExecutionResult(
                    "Error: the voice file was not saved",
                    false,
                    toolTitle = toolTitle,
                )
            }
            val label = OfflineTtsEngine.loadedLabel()
            ToolExecutionResult(
                output = "Offline voice: $label | ${"%.1f".format(result.durationSeconds)}s | ${result.sampleRate} Hz | saved to $outDirLinux/$name. " +
                    "This is a real WAV file, use it as the voiceover track: mix it over the video with the video tools. " +
                    "The model stays on the phone, so the next line needs no download and no internet.",
                success = true,
                toolTitle = toolTitle,
            )
        } catch (e: Exception) {
            ToolExecutionResult("Error generating offline voice: ${e.message}", false)
        }
    }

    private fun sanitizeStem(text: String): String {
        val words = text.split(Regex("\\s+")).take(4).joinToString("_")
        val cleaned = words.map { c ->
            if (c.isLetterOrDigit() || c == '-' || c == '_') c else '_'
        }.joinToString("")
        return cleaned.take(40).ifEmpty { "voice" }
    }
}
