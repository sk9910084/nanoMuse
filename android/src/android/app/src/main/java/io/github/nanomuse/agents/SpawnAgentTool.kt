package io.github.nanomuse.agents

import android.content.Context
import com.openminis.app.data.model.AgentToolDefinition
import com.openminis.app.data.model.AgentToolParam
import com.openminis.app.data.repository.ChatRepository
import com.openminis.app.tools.ToolExecutionResult
import kotlinx.coroutines.CancellationException
import org.json.JSONObject

object SpawnAgentTool {
    const val NAME = "spawn_agent"

    fun definition(): AgentToolDefinition = AgentToolDefinition(
        name = NAME,
        description = "Start a subagent in its own session to work on a subtask in parallel, then get its result with collect_agent. The subagent is a real agent session with the same tools, and it writes its turns to its own chat session, so the person can open it and read the whole trace. Give it a complete standalone goal: what to do, which files or accounts it concerns, and what counts as done. Fan out several subagents for independent subtasks and collect each result. At most 20 agent loops run at once, the calling turn included, and the rest wait in first-in-first-out order, so spawning more than about 19 at once only queues them. Each subagent is a full model call, so keep the count to what the job needs.",
        parameters = mapOf(
            "tool_title" to AgentToolParam("string", "A concise 5-10 word summary of what this tool call does, shown to the user (e.g. 'Research visa rules in parallel'). Use the same language as the user."),
            "goal" to AgentToolParam("string", "The subtask for the subagent, as a complete standalone prompt. Write it so the subagent needs nothing else: what to do, which files or accounts it concerns, and what counts as done. Keep it focused on one job."),
            "title" to AgentToolParam("string", "Short label for the subagent session, shown in the chat list (e.g. 'Research visa rules'). Optional."),
            "wait" to AgentToolParam("boolean", "When true, block until the subagent finishes and return its result (use for one subtask whose answer you need now). When false (default), return immediately with an agent_id and keep working; collect the result later with collect_agent. Use false to fan out several subagents in parallel."),
            "timeout_seconds" to AgentToolParam("integer", "Maximum seconds the subagent may run (default 600, max 1800). After that it reports a timeout with whatever it produced so far."),
        ),
        required = listOf("tool_title", "goal"),
        propertyOrdering = listOf("tool_title", "goal", "title", "wait", "timeout_seconds"),
    )

    suspend fun execute(
        argsJson: String,
        context: Context,
        chatRepository: ChatRepository,
    ): ToolExecutionResult {
        return try {
            val args = JSONObject(argsJson)
            val toolTitle = args.optString("tool_title", NAME)
            val goal = args.optString("goal", "")
            if (goal.isBlank()) {
                return ToolExecutionResult("Error: 'goal' is required", false, toolTitle = toolTitle)
            }
            val title = args.optString("title", "").ifBlank { null }
            val wait = args.optBoolean("wait", false)
            val timeoutSeconds = args.optInt("timeout_seconds", 600).coerceIn(30, 1800)
            val outcome = SubagentRunner.spawn(
                context = context,
                chatRepository = chatRepository,
                goal = goal,
                title = title,
                wait = wait,
                timeoutMs = timeoutSeconds * 1000L,
            )
            val text = when (outcome.status) {
                "running" -> "Subagent started: agent_id=${outcome.agentId} session_id=${outcome.sessionId}. It is running in parallel. Use collect_agent with this agent_id to get its result."
                "error" -> "Error: ${outcome.resultText ?: "spawn failed"}"
                else -> "Subagent ${outcome.status}: agent_id=${outcome.agentId} session_id=${outcome.sessionId}\n${outcome.resultText ?: "(no result text)"}"
            }
            ToolExecutionResult(text, outcome.status != "error", toolTitle = toolTitle)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ToolExecutionResult("Error spawning subagent: ${e.message}", false)
        }
    }
}
