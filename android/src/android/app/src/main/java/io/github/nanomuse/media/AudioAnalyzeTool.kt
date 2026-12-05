package io.github.nanomuse.media

import android.content.Context
import com.openminis.app.MinisApp
import com.openminis.app.data.model.AgentToolDefinition
import com.openminis.app.data.model.AgentToolParam
import com.openminis.app.provider.voice.VoiceInputRequest
import com.openminis.app.provider.voice.VoiceProvider
import com.openminis.app.provider.voice.VoiceProviderException
import com.openminis.app.provider.voice.VoiceProviderFactory
import com.openminis.app.sandbox.PRootKernel
import com.openminis.app.tools.ToolExecutionResult
import org.json.JSONObject
import kotlin.math.min

/**
 * Agent tool `audio_analyze`: listen to a video or audio file for editing.
 *
 * The audio track is decoded on the phone (MediaExtractor + MediaCodec, see
 * [MediaDecode]) and two honest things come back:
 *
 * 1. Measurements from the file itself, which never need a provider: peak
 *    and RMS level, clipped samples, and the silent gaps (start and end
 *    times) so the agent can plan cuts, pauses and ducking.
 * 2. A transcript with per-chunk timestamps, from the provider the person
 *    already picked for voice input (ProviderRepository.resolveVoiceInputEntry
 *    plus VoiceProvider.transcribe, the same path live speech recognition
 *    uses). When no voice input provider is configured the tool says so
 *    plainly and still returns the measurements. It never invents a
 *    transcript.
 *
 * Audio is transcribed in 60 second chunks, the same cap live speech
 * recognition uses for one take. Long files are capped by max_minutes and
 * the reply says how much was skipped.
 *
 * Registration follows ReadImageTool exactly: [definition] goes into
 * AgentTools.makeAgentTools and [execute] is called from the ChatViewModel
 * tool dispatch, both one line each. [execute] is suspend because the
 * transcription call is a network call.
 *
 * nanoMuse: seeing engine, part 2 (video and audio analysis tools).
 */
object AudioAnalyzeTool {
    const val NAME = "audio_analyze"

    private const val DEFAULT_MAX_MINUTES = 10
    private const val HARD_MAX_MINUTES = 30
    private const val CHUNK_SECONDS = 60

    fun definition(): AgentToolDefinition = AgentToolDefinition(
        name = NAME,
        description = "Listen to a video or audio file for editing. " +
            "Pass a file the agent can reach (a Linux path such as /var/minis/attachments/clip.mp4 or a minis:// URL). " +
            "Returns edit measurements taken from the file itself (peak and RMS level, clipped samples, silent gaps with start and end times) plus a timestamped transcript of the spoken words, using the voice input provider already configured on this phone. " +
            "Use this to hear what is said and where the pauses are before editing a video or a voiceover. " +
            "When no voice input provider is configured the transcript is reported as unavailable and the measurements are still returned. " +
            "For the pictures, use video_frames on the same file.",
        parameters = mapOf(
            "tool_title" to AgentToolParam("string", "A concise 5-10 word summary of what this tool call does, shown to the user (e.g. 'Listen to the clip and transcribe it'). Use the same language as the user."),
            "path" to AgentToolParam("string", "Linux path (e.g. /var/minis/attachments/clip.mp4) or minis:// URL (e.g. minis://attachments/clip.mp4) of the video or audio file"),
            "language" to AgentToolParam("string", "Optional. Spoken language as an ISO code (e.g. 'en', 'hi'). Omit it to let the provider detect the language."),
            "transcribe" to AgentToolParam("boolean", "When false, only the measurements are returned and no transcription request is made (default: true)."),
            "max_minutes" to AgentToolParam("integer", "Most minutes of audio to analyze (default: 10, max: 30). Longer files are analyzed from the start and the reply says how much was skipped."),
        ),
        required = listOf("tool_title", "path"),
        propertyOrdering = listOf("tool_title", "path", "language", "transcribe", "max_minutes"),
    )

    suspend fun execute(argsJson: String, sessionId: String? = null, context: Context? = null): ToolExecutionResult {
        return try {
            val args = JSONObject(argsJson)
            val rawPath = args.optString("path", "")
            val toolTitle = args.optString("tool_title", NAME)
            if (rawPath.isBlank()) {
                return ToolExecutionResult("Error: 'path' is required", false, toolTitle = toolTitle)
            }
            val linuxPath = if (rawPath.startsWith("minis://")) {
                "/var/minis/" + java.net.URLDecoder.decode(rawPath.removePrefix("minis://"), "UTF-8")
            } else {
                rawPath
            }
            val file = (
                if (sessionId != null && context != null) {
                    PRootKernel.resolveSessionHostPath(sessionId, linuxPath, context)
                } else {
                    null
                }
            ) ?: PRootKernel.resolveHostPath(linuxPath)
                ?: return ToolExecutionResult("Error: Cannot resolve path: $linuxPath", false, toolTitle = toolTitle)
            if (!file.exists()) {
                return ToolExecutionResult("Error: File not found: $linuxPath", false, toolTitle = toolTitle)
            }

            val wantTranscript = !args.has("transcribe") || args.optBoolean("transcribe", true)
            val language = args.optString("language", "").trim().takeIf { it.isNotEmpty() && it != "auto" }
            val maxMinutes = args.optInt("max_minutes", DEFAULT_MAX_MINUTES).coerceIn(1, HARD_MAX_MINUTES)

            val decoded = MediaDecode.decodeAudioToPcm16Mono16k(file, maxMinutes * 60)
            val audio = decoded.audio
                ?: return ToolExecutionResult(
                    "Error: ${decoded.error ?: "Cannot decode audio from $linuxPath"}",
                    false,
                    toolTitle = toolTitle,
                )
            val metrics = MediaDecode.computeMetrics(audio.pcm, audio.durationSeconds)

            val out = StringBuilder()
            out.append("Audio: $linuxPath | duration ${"%.1f".format(audio.durationSeconds)}s")
            if (audio.truncated) {
                out.append(" (only the first $maxMinutes minutes were analyzed)")
            }
            out.append(" | source ${audio.sourceSampleRate} Hz ${audio.sourceChannels}ch, decoded to 16 kHz mono")
            out.append("\nPeak: ${MediaDecode.formatDbfs(metrics.peakDbfs)} | RMS: ${MediaDecode.formatDbfs(metrics.rmsDbfs)} | Clipped samples: ${metrics.clippedSamples} (${"%.2f".format(metrics.clippedPercent)}%)")
            if (metrics.silentGapCount == 0) {
                out.append("\nSilent gaps (below -45 dBFS, 0.5s or longer): none")
            } else {
                out.append("\nSilent gaps (below -45 dBFS, 0.5s or longer): ${metrics.silentGapCount}")
                for ((start, end) in metrics.silentGaps) {
                    out.append("\n  ${"%.1f".format(start)}s-${"%.1f".format(end)}s (${"%.1f".format(end - start)}s)")
                }
                if (metrics.silentGapCount > metrics.silentGaps.size) {
                    out.append("\n  ... and ${metrics.silentGapCount - metrics.silentGaps.size} more")
                }
            }

            if (!wantTranscript) {
                out.append("\nTranscript: skipped (transcribe was false).")
                return ToolExecutionResult(out.toString(), true, toolTitle = toolTitle)
            }

            val app = context?.applicationContext as? MinisApp
            val repo = app?.providerRepositoryOrNull
            val entry = repo?.resolveVoiceInputEntry()
            if (entry == null) {
                out.append("\nTranscript: unavailable. No voice input provider is configured, so the agent cannot transcribe speech yet. Set one in Settings, then call this tool again. The levels and gaps above are still measured from the file itself.")
                return ToolExecutionResult(out.toString(), true, toolTitle = toolTitle)
            }
            val (instance, modelEntry) = entry
            val provider = runCatching {
                VoiceProviderFactory.make(instance, repo?.loadApiKey(instance.id))
            }.getOrNull()
            if (provider == null) {
                out.append("\nTranscript: unavailable. The configured voice input provider (${instance.label}) could not be built. The levels and gaps above are still measured from the file itself.")
                return ToolExecutionResult(out.toString(), true, toolTitle = toolTitle)
            }

            out.append("\nTranscript (${modelEntry.model.displayName}):")
            val chunkBytes = CHUNK_SECONDS * MediaDecode.TARGET_SAMPLE_RATE * 2
            val chunkCount = (audio.pcm.size + chunkBytes - 1) / chunkBytes
            var anyText = false
            var stopTranscribing = false
            for (chunk in 0 until chunkCount) {
                if (stopTranscribing) break
                val from = chunk * chunkBytes
                val to = min(from + chunkBytes, audio.pcm.size)
                val chunkPcm = audio.pcm.copyOfRange(from, to)
                val startSeconds = from.toDouble() / (MediaDecode.TARGET_SAMPLE_RATE * 2)
                val endSeconds = to.toDouble() / (MediaDecode.TARGET_SAMPLE_RATE * 2)
                val wav = VoiceProvider.wrapPcm16InWav(chunkPcm, MediaDecode.TARGET_SAMPLE_RATE)
                val result = runCatching {
                    provider.transcribe(
                        VoiceInputRequest(
                            audioData = wav,
                            model = modelEntry.baseModel.id,
                            language = language,
                            resolvedModel = modelEntry.model,
                        ),
                    )
                }
                val text = result.getOrNull()?.text?.trim().orEmpty()
                if (result.isSuccess && text.isNotEmpty()) {
                    anyText = true
                    out.append("\n[${"%.1f".format(startSeconds)}s-${"%.1f".format(endSeconds)}s] $text")
                } else if (result.isSuccess) {
                    out.append("\n[${"%.1f".format(startSeconds)}s-${"%.1f".format(endSeconds)}s] (no speech detected)")
                } else {
                    val error = result.exceptionOrNull()
                    out.append("\n[${"%.1f".format(startSeconds)}s-${"%.1f".format(endSeconds)}s] (transcription failed: ${error?.message ?: "unknown error"})")
                    if (error is VoiceProviderException.Auth || error is VoiceProviderException.Unsupported) {
                        stopTranscribing = true
                    }
                }
            }
            if (!anyText && chunkCount > 0) {
                out.append("\nNo speech was transcribed. Check that the voice input provider key is valid and the file has speech.")
            }
            ToolExecutionResult(out.toString(), true, toolTitle = toolTitle)
        } catch (e: Exception) {
            ToolExecutionResult("Error analyzing audio: ${e.message}", false)
        }
    }
}
