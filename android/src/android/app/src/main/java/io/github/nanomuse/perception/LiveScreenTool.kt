package io.github.nanomuse.perception

import android.content.Context
import com.openminis.app.data.model.AgentToolDefinition
import com.openminis.app.data.model.AgentToolParam
import com.openminis.app.data.model.ToolExecutionResult
import org.json.JSONObject

/**
 * nanoMuse: live screen tool. The agent watches the phone screen continuously
 * through MediaProjection instead of taking repeated screenshots. Action start
 * asks MainActivity to launch the system consent intent (the user grants it
 * once per capture); action frame returns the newest screen frame as an image;
 * action status reports the capture state; action stop ends capture.
 */
object LiveScreenTool {

    const val NAME = "live_screen"

    fun definition(): AgentToolDefinition = AgentToolDefinition(
        name = NAME,
        description = "Watch the phone screen live through MediaProjection, instead of taking repeated screenshots. Action start asks for the screen-capture permission once, then the agent can read frames. Action frame returns the newest screen frame as an image. Action status reports whether capture is running. Action stop ends capture.",
        parameters = mapOf(
            "tool_title" to AgentToolParam(
                "string",
                "A concise 5-10 word summary of what this tool call does, shown to the user. Use the same language as the user.",
            ),
            "action" to AgentToolParam(
                "string",
                "What to do: start asks for the screen-capture permission, frame returns the newest screen frame as an image, status reports the capture state, stop ends capture.",
                enumValues = listOf("start", "status", "frame", "stop"),
            ),
        ),
        required = listOf("tool_title", "action"),
        propertyOrdering = listOf("tool_title", "action"),
    )

    fun execute(argsJson: String, sessionId: String? = null, context: Context? = null): ToolExecutionResult {
        val toolTitle = try { JSONObject(argsJson).optString("tool_title", NAME) } catch (_: Exception) { NAME }
        val action = try { JSONObject(argsJson).optString("action", "status") } catch (_: Exception) { "status" }
        return when (action) {
            "start" -> {
                LiveScreenCapture.requestStart()
                ToolExecutionResult(
                    "Live screen capture requested. The system screen-capture permission dialog will appear; grant it once, then call live_screen with action frame to see the screen.",
                    true,
                    toolTitle = toolTitle,
                )
            }
            "frame" -> {
                val jpeg = LiveScreenCapture.latestFrameJpeg()
                    ?: return ToolExecutionResult(
                        "No live screen frame yet. Capture is ${LiveScreenCapture.state.value}. Call live_screen with action start first, grant the permission, then try again.",
                        false,
                        toolTitle = toolTitle,
                    )
                ToolExecutionResult(
                    output = "[live screen | frame ${LiveScreenCapture.frameCount.value} | ${LiveScreenCapture.captureWidthPx.value}x${LiveScreenCapture.captureHeightPx.value}]",
                    success = true,
                    imageData = jpeg,
                    imageMimeType = "image/jpeg",
                    toolTitle = toolTitle,
                )
            }
            "stop" -> {
                if (context != null) LiveScreenCapture.stop(context)
                ToolExecutionResult("Live screen capture stopped.", true, toolTitle = toolTitle)
            }
            else -> {
                val state = LiveScreenCapture.state.value
                val err = LiveScreenCapture.lastError.value
                ToolExecutionResult(
                    "Live screen: state=$state, frames=${LiveScreenCapture.frameCount.value}, size=${LiveScreenCapture.captureWidthPx.value}x${LiveScreenCapture.captureHeightPx.value}" +
                        if (err != null) ", error=$err" else "",
                    true,
                    toolTitle = toolTitle,
                )
            }
        }
    }
}
