package io.github.nanomuse.models

import android.content.Context
import com.google.common.util.concurrent.FutureCallback
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.MoreExecutors
import com.google.mediapipe.tasks.genai.llminference.LlmInferenceSession
import com.openminis.app.data.model.AgentContentPart
import com.openminis.app.data.model.AgentToolDefinition
import com.openminis.app.data.model.LLMError
import com.openminis.app.data.model.LLMMessage
import com.openminis.app.data.model.LLMModel
import com.openminis.app.data.model.LLMResponse
import com.openminis.app.data.model.LLMStreamChunk
import com.openminis.app.data.model.LLMUsage
import com.openminis.app.data.model.ThinkingLevel
import com.openminis.app.provider.LLMProvider
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow

/**
 * The on-device model as an [LLMProvider], so the agent loop talks to it
 * exactly like a cloud provider: the chat slot's picker offers it under
 * the `On-device` instance, and [ProviderFactory] builds this class for
 * it. The model file is loaded once by [LocalModelManager] and stays
 * resident until another model loads or the person unloads it.
 *
 * Honest limits, by design of a small model on a phone:
 * - Text only. The model cannot call tools, so a turn that passes tools
 *   still gets a plain text answer; the agent cannot operate the screen
 *   with it, which is why the picker offers it for chat only, never for
 *   the hands slot. Pictures in a message are refused rather than
 *   dropped silently.
 * - The prompt is the history in the model's own chat template
 *   ([LocalModels.formatPrompt]); the model never sees a system role
 *   the template has no form for.
 * - MediaPipe does not report token counts, so usage is zeroed; the
 *   reply still carries the stop reason.
 * - The reply streams token by token. MediaPipe's docs do not say
 *   whether a partial result is the whole answer so far or only the new
 *   fragment, so the listener treats a partial that starts with what
 *   arrived before as cumulative and anything else as a fragment.
 */
class LocalModelProvider(
    private val context: Context,
    override var model: LLMModel,
) : LLMProvider {
    override val name: String = "On-device"
    override val defaultMaxOutputTokens: Int = 512

    override suspend fun sendMessageClamped(
        messages: List<LLMMessage>,
        systemPrompt: String?,
        maxTokens: Int,
        temperature: Double?,
        imageParts: List<LLMMessage.ImagePart>,
        tools: List<AgentToolDefinition>,
        thinkingLevel: ThinkingLevel,
    ): LLMResponse {
        val text = StringBuilder()
        streamMessageClamped(messages, systemPrompt, maxTokens, temperature, imageParts, tools, thinkingLevel)
            .collect { chunk -> if (chunk is LLMStreamChunk.Text) text.append(chunk.text) }
        return LLMResponse(text.toString(), "stop", LLMUsage(inputTokens = 0, outputTokens = 0))
    }

    override fun streamMessageClamped(
        messages: List<LLMMessage>,
        systemPrompt: String?,
        maxTokens: Int,
        temperature: Double?,
        imageParts: List<LLMMessage.ImagePart>,
        tools: List<AgentToolDefinition>,
        thinkingLevel: ThinkingLevel,
    ): Flow<LLMStreamChunk> = callbackFlow {
        // Pictures reach a provider two ways: the separate imageParts
        // argument and images carried on the messages themselves. Refuse
        // either rather than dropping the picture silently.
        val messageHasImage = messages.any { message ->
            message.imageParts.isNotEmpty() ||
                message.contentParts.any { part -> part is AgentContentPart.ImageData }
        }
        if (imageParts.isNotEmpty() || messageHasImage) {
            close(LLMError.TransientError("On-device models cannot see images"))
            return@callbackFlow
        }
        val local = LocalModels.byId(model.id)
        if (local == null) {
            close(LLMError.TransientError("Unknown on-device model: ${model.id}"))
            return@callbackFlow
        }
        val inference = try {
            LocalModelManager.acquire(context, local.id)
        } catch (e: Exception) {
            close(e)
            return@callbackFlow
        }
        val prompt = LocalModels.formatPrompt(local, systemPrompt, messages)
        val sessionOptions = LlmInferenceSession.LlmInferenceSessionOptions.builder()
            .setTopK(40)
            .setTemperature((temperature ?: 0.8).toFloat())
            .build()
        val session = try {
            LlmInferenceSession.createFromOptions(inference, sessionOptions)
        } catch (e: Exception) {
            close(LLMError.TransientError("Could not start an on-device session: ${e.message}"))
            return@callbackFlow
        }
        var accumulated = ""
        try {
            session.addQueryChunk(prompt)
            // ProgressListener is a Java SAM interface (run(String, boolean)),
            // so the trailing lambda is the listener. Its done flag ends the
            // stream; the returned future only matters when generation fails
            // without the listener firing, so a failure there closes the flow
            // too instead of leaving the chat waiting forever.
            val future = session.generateResponseAsync { partialResult, done ->
                val delta = if (partialResult.startsWith(accumulated)) {
                    partialResult.substring(accumulated.length).also { accumulated = partialResult }
                } else {
                    accumulated += partialResult
                    partialResult
                }
                if (delta.isNotEmpty()) trySend(LLMStreamChunk.Text(delta))
                if (done) {
                    trySend(LLMStreamChunk.Finished("stop"))
                    close()
                }
            }
            Futures.addCallback(
                future,
                object : FutureCallback<String> {
                    override fun onSuccess(result: String?) = Unit
                    override fun onFailure(t: Throwable) {
                        close(t)
                    }
                },
                MoreExecutors.directExecutor(),
            )
        } catch (e: Exception) {
            close(e)
        }
        awaitClose { runCatching { session.close() } }
    }
}
