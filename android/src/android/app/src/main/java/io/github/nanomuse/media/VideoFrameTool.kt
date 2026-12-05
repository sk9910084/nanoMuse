package io.github.nanomuse.media

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import com.openminis.app.data.model.AgentToolDefinition
import com.openminis.app.data.model.AgentToolParam
import com.openminis.app.sandbox.PRootKernel
import com.openminis.app.tools.ToolExecutionResult
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream

/**
 * Agent tool `video_frames`: watch a video by its own frames.
 *
 * Given a video file the agent can already reach (a Linux path or a minis://
 * URL), this pulls frames straight from the file with MediaMetadataRetriever
 * at regular intervals and saves them under the session attachments folder,
 * so the agent can then call read_image on any frame it wants to look at.
 * That is direct media understanding: the frames come from the video file
 * itself, not from a screenshot loop. The first frame is also returned
 * inline so the agent sees something right away.
 *
 * Registration follows ReadImageTool exactly: [definition] goes into
 * AgentTools.makeAgentTools and [execute] is called from the ChatViewModel
 * tool dispatch, both one line each.
 *
 * nanoMuse: seeing engine, part 2 (video and audio analysis tools).
 */
object VideoFrameTool {
    const val NAME = "video_frames"

    private const val DEFAULT_INTERVAL_SECONDS = 5
    private const val DEFAULT_MAX_FRAMES = 24
    private const val HARD_MAX_FRAMES = 48
    private const val MAX_EDGE_PX = 1280
    private const val JPEG_QUALITY = 80

    fun definition(): AgentToolDefinition = AgentToolDefinition(
        name = NAME,
        description = "Watch a video by extracting frames from the file itself. " +
            "Pass a video the agent can reach (a Linux path such as /var/minis/attachments/clip.mp4 or a minis:// URL). " +
            "Frames are saved under the session attachments folder and their paths are returned, so call read_image on the frames you want to look at closely. " +
            "Use this to study every part of a video before editing it: scene changes, on screen text, framing, what happens and when. " +
            "The first frame is returned inline. For the spoken words, use audio_analyze on the same file.",
        parameters = mapOf(
            "tool_title" to AgentToolParam("string", "A concise 5-10 word summary of what this tool call does, shown to the user (e.g. 'Watch the clip frame by frame'). Use the same language as the user."),
            "path" to AgentToolParam("string", "Linux path (e.g. /var/minis/attachments/clip.mp4) or minis:// URL (e.g. minis://attachments/clip.mp4) of the video file"),
            "interval_seconds" to AgentToolParam("integer", "Seconds between frames (default: 5). Smaller intervals give a finer view of the video."),
            "max_frames" to AgentToolParam("integer", "Most frames to extract (default: 24, max: 48). When the video is longer than interval times max frames, frames are spaced evenly across the whole video."),
        ),
        required = listOf("tool_title", "path"),
        propertyOrdering = listOf("tool_title", "path", "interval_seconds", "max_frames"),
    )

    fun execute(argsJson: String, sessionId: String? = null, context: Context? = null): ToolExecutionResult {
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

            val intervalSeconds = args.optInt("interval_seconds", DEFAULT_INTERVAL_SECONDS)
                .coerceIn(1, 3600)
            val maxFrames = args.optInt("max_frames", DEFAULT_MAX_FRAMES)
                .coerceIn(1, HARD_MAX_FRAMES)

            val retriever = MediaMetadataRetriever()
            val durationMs: Long
            val mime: String?
            try {
                retriever.setDataSource(file.absolutePath)
                val hasVideo = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO)
                if (hasVideo != null && hasVideo != "yes") {
                    runCatching { retriever.release() }
                    return ToolExecutionResult("Error: $linuxPath has no video track", false, toolTitle = toolTitle)
                }
                durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                    ?.toLongOrNull() ?: 0L
                mime = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_MIMETYPE)
            } catch (e: Exception) {
                runCatching { retriever.release() }
                return ToolExecutionResult("Error: Cannot read video metadata: ${e.message}", false, toolTitle = toolTitle)
            }
            if (durationMs <= 0) {
                runCatching { retriever.release() }
                return ToolExecutionResult("Error: Cannot read duration of $linuxPath", false, toolTitle = toolTitle)
            }

            val intervalMs = intervalSeconds * 1000L
            val wanted = (durationMs / intervalMs + 1).toInt().coerceAtLeast(1)
            val count = minOf(wanted, maxFrames)
            val stepMs = if (wanted <= maxFrames) intervalMs else durationMs / maxFrames
            val timestampsMs = (0 until count).map { i ->
                (i * stepMs).coerceAtMost(durationMs - 100)
            }.distinct()

            val outDirLinux = "/var/minis/attachments/video_frames/${sanitizeStem(file.nameWithoutExtension)}_${System.currentTimeMillis()}"
            val outDir = (
                if (sessionId != null && context != null) {
                    PRootKernel.resolveSessionHostPath(sessionId, outDirLinux, context)
                } else {
                    null
                }
            ) ?: PRootKernel.resolveHostPath(outDirLinux)
                ?: run {
                    runCatching { retriever.release() }
                    return ToolExecutionResult(
                        "Error: Cannot resolve the attachments folder for saving frames",
                        false,
                        toolTitle = toolTitle,
                    )
                }
            if (!outDir.mkdirs() && !outDir.isDirectory) {
                runCatching { retriever.release() }
                return ToolExecutionResult("Error: Cannot create the frames folder", false, toolTitle = toolTitle)
            }

            val frames = mutableListOf<FrameInfo>()
            var firstImageBytes: ByteArray? = null
            var firstImagePath: String? = null
            try {
                for ((index, atMs) in timestampsMs.withIndex()) {
                    val bitmap = runCatching {
                        retriever.getFrameAtTime(atMs * 1000, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                    }.getOrNull() ?: continue
                    val scaled = if (bitmap.width > MAX_EDGE_PX || bitmap.height > MAX_EDGE_PX) {
                        val scale = MAX_EDGE_PX.toFloat() / maxOf(bitmap.width, bitmap.height)
                        Bitmap.createScaledBitmap(
                            bitmap,
                            (bitmap.width * scale).toInt(),
                            (bitmap.height * scale).toInt(),
                            true,
                        )
                    } else {
                        bitmap
                    }
                    val name = "frame_%03d_t%ss.jpg".format(index + 1, (atMs / 1000.0).let { "%.1f".format(it) })
                    val outFile = File(outDir, name)
                    val frameWidth = scaled.width
                    val frameHeight = scaled.height
                    var bytes: ByteArray? = null
                    runCatching {
                        FileOutputStream(outFile).use { stream ->
                            scaled.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, stream)
                        }
                        if (index == 0) bytes = outFile.readBytes()
                    }.onFailure {
                        runCatching { outFile.delete() }
                    }
                    if (scaled !== bitmap) scaled.recycle()
                    bitmap.recycle()
                    if (!outFile.exists()) continue
                    frames.add(FrameInfo(atMs / 1000.0, "$outDirLinux/$name", frameWidth, frameHeight))
                    if (index == 0 && bytes != null) {
                        firstImageBytes = bytes
                        firstImagePath = outFile.absolutePath
                    }
                }
            } finally {
                runCatching { retriever.release() }
            }
            if (frames.isEmpty()) {
                return ToolExecutionResult(
                    "Error: No frames could be extracted from $linuxPath",
                    false,
                    toolTitle = toolTitle,
                )
            }
            val lines = StringBuilder()
            lines.append("Video: $linuxPath | ${mime ?: "video"} | duration ${"%.1f".format(durationMs / 1000.0)}s | ${frames.size} frames")
            if (wanted > maxFrames) {
                lines.append(" (spaced evenly, every ${"%.1f".format(stepMs / 1000.0)}s, because the video is longer than interval times max frames)")
            }
            lines.append("\nFirst frame is attached inline. Call read_image on any frame below to look at it closely:")
            for (frame in frames) {
                lines.append("\n- ${"%.1f".format(frame.seconds)}s: ${frame.linuxPath} (${frame.width}x${frame.height})")
            }
            ToolExecutionResult(
                output = lines.toString(),
                success = true,
                imageData = firstImageBytes,
                imageMimeType = if (firstImageBytes != null) "image/jpeg" else null,
                toolTitle = toolTitle,
                imageFilePath = firstImagePath,
                imageLinuxPath = frames.firstOrNull()?.linuxPath,
            )
        } catch (e: Exception) {
            ToolExecutionResult("Error extracting video frames: ${e.message}", false)
        }
    }

    private data class FrameInfo(
        val seconds: Double,
        val linuxPath: String,
        val width: Int,
        val height: Int,
    )

    private fun sanitizeStem(stem: String): String {
        val cleaned = stem.map { c -> if (c.isLetterOrDigit() || c == '-' || c == '_') c else '_' }.joinToString("")
        return cleaned.take(40).ifEmpty { "video" }
    }
}
