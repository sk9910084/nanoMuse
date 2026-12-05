package io.github.nanomuse.agents

import android.content.Context
import com.openminis.app.data.model.AgentToolDefinition
import com.openminis.app.data.model.AgentToolParam
import com.openminis.app.data.repository.ChatRepository
import com.openminis.app.tools.ToolExecutionResult
import kotlinx.coroutines.CancellationException
import org.json.JSONObject

object CollectAgentTool {
    const val NAME = "collect_agent"

    fun definition(): AgentToolDefinition = AgentToolDefinition(
        name = NAME,
        description = "Collect the result of a subagent started with spawn_agent. Pass the agent_id from the spawn call, or the subagent session_id to re-attach to a finished session after a restart. When the subagent is still running, this waits up to timeout_seconds and then reports whether it finished or is still running. Pass cancel true to stop a running subagent and return whatever it produced so far.",
        parameters = mapOf(
            "tool_title" to AgentToolParam("string", "A concise 5-10 word summary of what this tool call does, shown to the user (e.g. 'Collect research result'). Use the same language as the user."),
            "agent_id" to AgentToolParam("string", "The agent_id returned by spawn_agent."),
            "session_id" to AgentToolParam("string", "Alternatively, the session id of a subagent session, to re-attach after a restart. Use this only when the agent_id is lost."),
            "timeout_seconds" to AgentToolParam("integer", "Seconds to wait for the result. 0 returns the current status immediately (default 0, max 600)."),
            "cancel" to AgentToolParam("boolean", "When true, stop the running subagent and return whatever it produced so far. Default false."),
        ),
        required = listOf("tool_title"),
        propertyOrdering = listOf("tool_title", "agent_id", "session_id", "timeout_seconds", "cancel"),
    )

    suspend fun execute(
        argsJson: String,
        context: Context,
        chatRepository: ChatRepository,
    ): ToolExecutionResult {
        return try {
            val args = JSONObject(argsJson)
            val toolTitle = args.optString("tool_title", NAME)
            val agentId = args.optString("agent_id", "").ifBlank { null }
            val sessionId = args.optString("session_id", "").ifBlank { null }
            if (agentId == null && sessionId == null) {
                return ToolExecutionResult(
                    "Error: pass 'agent_id' from spawn_agent, or 'session_id' to re-attach.",
                    false,
                    toolTitle = toolTitle,
                )
            }
            val timeoutSeconds = args.optInt("timeout_seconds", 0).coerceIn(0, 600)
            val cancel = args.optBoolean("cancel", false)
            val outcome = SubagentRunner.collect(
                context = context,
                chatRepository = chatRepository,
                agentId = agentId,
                sessionId = sessionId,
                timeoutMs = timeoutSeconds * 1000L,
                cancel = cancel,
            )
            val text = when (outcome.status) {
                "running" -> "Subagent ${outcome.agentId} is still running (${outcome.elapsedMs / 1000}s so far). Call collect_agent again later with the same agent_id."
                "unknown" -> "Error: ${outcome.resultText ?: "unknown subagent"}"
                "error" -> "Error: ${outcome.resultText ?: "collect failed"}"
                else -> "Subagent ${outcome.status}: agent_id=${outcome.agentId} session_id=${outcome.sessionId ?: ""}\n${outcome.resultText ?: "(no result text)"}"
            }
            ToolExecutionResult(text, outcome.status != "unknown" && outcome.status != "error", toolTitle = toolTitle)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ToolExecutionResult("Error collecting subagent result: ${e.message}", false)
        }
    }
}
