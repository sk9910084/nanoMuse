package io.github.nanomuse.agents

import android.content.Context
import com.openminis.app.data.repository.ChatRepository
import com.openminis.app.debug.HeadlessChatRunner
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import java.util.UUID

/**
 * Runs subagent sessions the agent spawns for parallel subtasks.
 *
 * A spawned agent is a real agent session: it gets its own chat session and
 * its own ChatViewModel, runs the same agent loop with the same tools, and
 * writes its turns to the database, so the person can open its session and
 * read the whole trace. The parent gets the result back through [collect]
 * (or directly when it spawned with wait=true).
 *
 * Parallelism is real but bounded: at most 20 agent loops run at once
 * (SessionConcurrencyManager.MAX_CONCURRENT, the calling turn included),
 * and the rest queue in first-in-first-out order. Each loop is a full model
 * call, so the cap is what keeps the phone usable. The registry itself is
 * capped at 100 live handles so a runaway fan-out cannot grow it without
 * bound; collect finished agents to make room.
 */
object SubagentRunner {

    // nanoMuse: internal, not public. Its job field is a
    // Deferred<HeadlessChatRunner.PromptResult> and HeadlessChatRunner is
    // internal, so a public SpawnedAgent would expose an internal type.
    internal data class SpawnedAgent(
        val agentId: String,
        val sessionId: String,
        val goal: String,
        val startedAtMs: Long,
        val job: Deferred<HeadlessChatRunner.PromptResult>,
    )

    data class SpawnOutcome(
        val agentId: String,
        val sessionId: String,
        val status: String,
        val resultText: String?,
        val timedOut: Boolean,
    )

    data class CollectOutcome(
        val agentId: String,
        val sessionId: String?,
        val status: String,
        val resultText: String?,
        val timedOut: Boolean,
        val elapsedMs: Long,
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private const val MAX_LIVE_AGENTS = 100
    private const val RESULT_CHAR_CAP = 8000

    private val agents = LinkedHashMap<String, SpawnedAgent>()
    private val lock = Any()

    suspend fun spawn(
        context: Context,
        chatRepository: ChatRepository,
        goal: String,
        title: String?,
        wait: Boolean,
        timeoutMs: Long,
    ): SpawnOutcome {
        val liveCount = synchronized(lock) { agents.values.count { !it.job.isCompleted } }
        if (liveCount >= MAX_LIVE_AGENTS) {
            return SpawnOutcome(
                agentId = "",
                sessionId = "",
                status = "error",
                resultText = "Too many live subagents ($liveCount). Collect finished ones with collect_agent first, then spawn again.",
                timedOut = false,
            )
        }
        val sessionId = try {
            HeadlessChatRunner.ensureSession(context)
        } catch (e: Exception) {
            return SpawnOutcome(
                agentId = "",
                sessionId = "",
                status = "error",
                resultText = "Could not create a subagent session: ${e.message}",
                timedOut = false,
            )
        }
        runCatching { chatRepository.dao.updateSource(sessionId, "subagent") }
        if (title != null) {
            runCatching { chatRepository.updateSessionTitle(sessionId, title) }
        }
        val agentId = "agent_" + UUID.randomUUID().toString().take(8)
        val job = scope.async {
            HeadlessChatRunner.prompt(
                context = context,
                sessionId = sessionId,
                text = goal,
                wait = true,
                timeoutMs = timeoutMs,
            )
        }
        val agent = SpawnedAgent(agentId, sessionId, goal, System.currentTimeMillis(), job)
        synchronized(lock) { agents[agentId] = agent }
        if (!wait) {
            return SpawnOutcome(agentId, sessionId, "running", null, false)
        }
        return try {
            val result = job.await()
            synchronized(lock) { agents.remove(agentId) }
            SpawnOutcome(
                agentId = agentId,
                sessionId = sessionId,
                status = result.status.lowercase(),
                resultText = result.responseText?.let(::capResultText),
                timedOut = result.timedOut,
            )
        } catch (e: CancellationException) {
            // The parent turn was stopped: the subagent keeps running in its
            // own scope and its session stays in the chat list, but this
            // wait must not turn the stop into a fake result.
            synchronized(lock) { agents.remove(agentId) }
            throw e
        } catch (e: Exception) {
            synchronized(lock) { agents.remove(agentId) }
            SpawnOutcome(agentId, sessionId, "error", "Subagent failed: ${e.message}", false)
        }
    }

    suspend fun collect(
        context: Context,
        chatRepository: ChatRepository,
        agentId: String?,
        sessionId: String?,
        timeoutMs: Long,
        cancel: Boolean,
    ): CollectOutcome {
        val agent = synchronized(lock) {
            when {
                agentId != null -> agents[agentId]
                sessionId != null -> agents.values.firstOrNull { it.sessionId == sessionId }
                else -> null
            }
        }
        if (agent != null) return collectLive(context, chatRepository, agent, timeoutMs, cancel)
        // No live handle: re-attach by session id, for handles lost to a
        // restart or dropped after completion.
        val sid = sessionId ?: return CollectOutcome(
            agentId = agentId ?: "",
            sessionId = null,
            status = "unknown",
            resultText = "No live subagent with that agent_id. Pass the subagent session_id to re-attach to a finished session.",
            timedOut = false,
            elapsedMs = 0,
        )
        return reattach(chatRepository, agentId, sid)
    }

    private suspend fun collectLive(
        context: Context,
        chatRepository: ChatRepository,
        agent: SpawnedAgent,
        timeoutMs: Long,
        cancel: Boolean,
    ): CollectOutcome {
        val elapsed = { System.currentTimeMillis() - agent.startedAtMs }
        if (cancel && !agent.job.isCompleted) {
            HeadlessChatRunner.cancel(context, agent.sessionId)
            withTimeoutOrNull(10_000L) { agent.job.join() }
            synchronized(lock) { agents.remove(agent.agentId) }
            val partial = lastAssistantText(chatRepository, agent.sessionId)
            return CollectOutcome(
                agentId = agent.agentId,
                sessionId = agent.sessionId,
                status = "cancelled",
                resultText = partial?.let(::capResultText)
                    ?: "Subagent stopped before it wrote a reply.",
                timedOut = false,
                elapsedMs = elapsed(),
            )
        }
        if (!agent.job.isCompleted && timeoutMs > 0) {
            withTimeoutOrNull(timeoutMs) { agent.job.join() }
        }
        if (!agent.job.isCompleted) {
            return CollectOutcome(
                agentId = agent.agentId,
                sessionId = agent.sessionId,
                status = "running",
                resultText = null,
                timedOut = false,
                elapsedMs = elapsed(),
            )
        }
        val result = try {
            agent.job.await()
        } catch (e: CancellationException) {
            // The parent turn was stopped, not the subagent: leave the
            // registry entry so a later collect with the same agent_id works.
            throw e
        } catch (e: Exception) {
            synchronized(lock) { agents.remove(agent.agentId) }
            return CollectOutcome(
                agentId = agent.agentId,
                sessionId = agent.sessionId,
                status = "error",
                resultText = "Subagent failed: ${e.message}",
                timedOut = false,
                elapsedMs = elapsed(),
            )
        }
        synchronized(lock) { agents.remove(agent.agentId) }
        return CollectOutcome(
            agentId = agent.agentId,
            sessionId = agent.sessionId,
            status = result.status.lowercase(),
            resultText = result.responseText?.let(::capResultText),
            timedOut = result.timedOut,
            elapsedMs = elapsed(),
        )
    }

    private suspend fun reattach(
        chatRepository: ChatRepository,
        agentId: String?,
        sessionId: String,
    ): CollectOutcome {
        val session = chatRepository.getSession(sessionId)
            ?: return CollectOutcome(
                agentId = agentId ?: "",
                sessionId = sessionId,
                status = "unknown",
                resultText = "No session with that id.",
                timedOut = false,
                elapsedMs = 0,
            )
        val text = lastAssistantText(chatRepository, session.id)
        return if (text != null) {
            CollectOutcome(
                agentId = agentId ?: "",
                sessionId = sessionId,
                status = "completed",
                resultText = capResultText(text),
                timedOut = false,
                elapsedMs = 0,
            )
        } else {
            CollectOutcome(
                agentId = agentId ?: "",
                sessionId = sessionId,
                status = "error",
                resultText = "That subagent session has no assistant reply recorded, so there is no result to return.",
                timedOut = false,
                elapsedMs = 0,
            )
        }
    }

    private suspend fun lastAssistantText(
        chatRepository: ChatRepository,
        sessionId: String,
    ): String? {
        val msgs = chatRepository.dao.loadMessages(sessionId)
        val lastAssistant = msgs.lastOrNull { it.role == "assistant" } ?: return null
        return extractText(lastAssistant.partsJson)
    }

    private fun extractText(partsJson: String): String? {
        return try {
            val arr = JSONArray(partsJson)
            val sb = StringBuilder()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                if (o.optString("type") == "text") sb.append(o.optString("value", ""))
            }
            sb.toString().ifEmpty { null }
        } catch (_: Exception) {
            partsJson.ifEmpty { null }
        }
    }

    private fun capResultText(text: String): String {
        if (text.length <= RESULT_CHAR_CAP) return text
        return text.take(RESULT_CHAR_CAP) +
            "\n[result truncated to $RESULT_CHAR_CAP characters, open the subagent session for the full text]"
    }
}
